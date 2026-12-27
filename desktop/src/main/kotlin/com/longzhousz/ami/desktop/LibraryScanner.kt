package com.longzhousz.ami.desktop

import com.longzhousz.ami.core.Cue
import com.longzhousz.ami.core.LyricLine
import com.longzhousz.ami.core.NeteaseLyrics
import com.longzhousz.ami.core.Song
import com.longzhousz.ami.core.digest
import com.longzhousz.ami.core.parseLrc
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import java.io.File
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.CancellationException
import java.util.logging.Level
import java.util.logging.Logger
import kotlin.math.roundToLong

private const val MAX_COVER = 16 * 1024 * 1024
private const val MAX_TEXT = 2 * 1024 * 1024
private val audio = setOf("mp3", "wav", "flac", "m4a", "aac", "wma", "ogg", "opus", "aiff")
private val images = listOf("jpg", "jpeg", "png", "webp")

// The tag reader logs full local paths even on a successful read. Keep its logger private.
private val tagLog = Logger.getLogger("org.jaudiotagger").apply { level = Level.OFF }

internal fun checkActive() {
    if (Thread.currentThread().isInterrupted) throw CancellationException()
}

@Suppress("TooGenericExceptionCaught") // Third-party metadata readers throw format-dependent exceptions for broken tags.
private inline fun <T> readOptional(read: () -> T): T? =
    try {
        read()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        checkActive()
        null
    }

private fun File.bounded(limit: Int): ByteArray {
    require(isFile && !Files.isSymbolicLink(toPath()) && length() <= limit)
    return inputStream().use { it.readNBytes(limit + 1) }.also { require(it.size <= limit) }
}

private fun File.readSidecar(): String = NeteaseLyrics.text(bounded(MAX_TEXT))

private fun Song.embeddedTag() =
    readOptional {
        require(!Files.isSymbolicLink(File(uri).toPath()))
        AudioFileIO.read(File(uri)).tag
    }

internal fun loadCover(song: Song): ByteArray? {
    val sidecar = song.cover?.let { readOptional { File(it).bounded(MAX_COVER) } }
    return sidecar ?: readOptional {
        song
            .embeddedTag()
            ?.firstArtwork
            ?.binaryData
            ?.takeIf { it.size in 1..MAX_COVER }
    }
}

internal fun loadLyrics(
    song: Song,
    manual: String?,
): List<LyricLine> {
    val text =
        manual?.takeIf { it.isNotBlank() }
            ?: song.lyricsSource.takeIf { it.isNotBlank() }?.let { readOptional { File(it).readSidecar() } }
            ?: readOptional { song.embeddedTag()?.getFirst(FieldKey.LYRICS)?.take(MAX_TEXT) }
            ?: return emptyList()
    val lines = parseLrc(text)
    if (!manual.isNullOrBlank() || song.sourceUri == song.uri) return lines
    return lines.mapNotNull { line ->
        val time = line.time ?: return@mapNotNull line
        val end = song.end ?: Long.MAX_VALUE
        if (time !in song.start until end) return@mapNotNull null
        line.copy(
            time = time - song.start,
            words =
                line.words.mapNotNull clip@{ word ->
                    if (word.start >= end || word.end <= song.start) return@clip null
                    word.copy(start = maxOf(word.start, song.start) - song.start, end = minOf(word.end, end) - song.start)
                },
        )
    }
}

internal class ScanRequest(
    val root: File,
    private val previous: MutableMap<String, String>,
) {
    fun read(onFile: () -> Unit = {}): ScanChanges = scanDirectory(root, previous, onFile)
}

internal data class ScanChanges(
    val root: File,
    val tracks: Int,
    val changed: List<Song>,
    val removed: Set<String>,
)

private class DiskFile(
    val file: File,
    attributes: BasicFileAttributes,
) {
    // File identity also detects a replacement with the original timestamp and size.
    val stamp = "${file.path}\u0000${attributes.fileKey()}/${attributes.lastModifiedTime()}/${attributes.size()}"
}

private class AudioEntry(
    val media: DiskFile,
    val cover: DiskFile?,
    val lyrics: DiskFile?,
) {
    val version = digest(listOf(media, cover, lyrics).joinToString("\u0000") { it?.stamp.orEmpty() })
}

/** Read attributes and tags before acquiring a write lock. Never follow links or junctions. */
private fun scanDirectory(
    root: File,
    previous: MutableMap<String, String>,
    onFile: () -> Unit,
): ScanChanges {
    val rootPath = root.toPath()
    require(root.isDirectory && rootPath.toRealPath() == rootPath) { "音乐目录不可用" }
    val files = mutableMapOf<Path, DiskFile>()
    Files.walkFileTree(
        rootPath,
        object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(
                dir: Path,
                attrs: BasicFileAttributes,
            ): FileVisitResult {
                checkActive()
                return if (attrs.isOther || !dir.toRealPath().startsWith(rootPath)) FileVisitResult.SKIP_SUBTREE else FileVisitResult.CONTINUE
            }

            override fun visitFile(
                file: Path,
                attrs: BasicFileAttributes,
            ): FileVisitResult {
                checkActive()
                val extension = file.toFile().extension.lowercase()
                if (attrs.isRegularFile && (extension in audio || extension in images || extension == "cue" || extension == "lrc")) {
                    files[file] = DiskFile(file.toFile(), attrs)
                }
                return FileVisitResult.CONTINUE
            }
        },
    )
    return MediaFiles(root, files).changes(previous, onFile)
}

private class MediaFiles(
    private val root: File,
    private val files: Map<Path, DiskFile>,
) {
    fun changes(
        previous: MutableMap<String, String>,
        onFile: () -> Unit,
    ): ScanChanges {
        val changed = mutableListOf<Song>()
        val included = mutableSetOf<File>()
        var count = 0
        for (item in files.values) {
            if (!item.file.extension.equals("cue", true)) continue
            checkActive()
            // Only claim the underlying files after validating the entire sheet.
            onFile()
            val group = readOptional { cue(item.file, previous) } ?: continue
            changed += group.changes
            included += group.media
            group.ids.forEach(previous::remove)
            count += group.ids.size
        }
        for (item in files.values) {
            val file = item.file
            if (file.extension.lowercase() !in audio || file in included) continue
            checkActive()
            onFile()
            val entry = entry(item)
            if (previous.remove(digest(file.path)) != entry.version) changed += song(entry)
            count++
        }
        return ScanChanges(root, count, changed, previous.keys.toSet())
    }

    private fun entry(media: DiskFile): AudioEntry {
        val path = media.file.parentFile.toPath()
        val stem = media.file.nameWithoutExtension
        val cover =
            listOf(stem, "cover", "folder", "front").firstNotNullOfOrNull { name ->
                images.firstNotNullOfOrNull { files[path.resolve(name + "." + it)] }
            }
        return AudioEntry(media, cover, files[path.resolve(stem + ".lrc")])
    }

    private class CueGroup(
        val ids: List<String>,
        val media: List<File>,
        val changes: List<Song>,
    )

    private fun cue(
        cue: File,
        previous: Map<String, String>,
    ): CueGroup {
        val text = cue.readSidecar()
        val sheet = Cue.parse(text)
        val inputs =
            sheet.tracks.map { it.file }.distinct().associateWith { name ->
                val path =
                    cue.parentFile
                        .toPath()
                        .resolve(name)
                        .normalize()
                val media = requireNotNull(files[path])
                require(media.file.extension.lowercase() in audio)
                entry(media)
            }
        val version = digest(text + "\u0000" + inputs.values.joinToString { it.version })
        val ids = sheet.tracks.map { digest(cue.path + "#" + it.number) }
        val media = inputs.values.map { it.media.file }
        if (ids.all { previous[it] == version }) return CueGroup(ids, media, emptyList())
        val audioByName = inputs.mapValues { song(it.value) }
        val changes =
            sheet.tracks.mapIndexed { index, track ->
                checkActive()
                require(track.number in 1..100_000 && track.start in 0L..604_800_000L)
                val base = audioByName.getValue(track.file)
                val next =
                    sheet.tracks
                        .getOrNull(index + 1)
                        ?.takeIf { it.file == track.file }
                        ?.start
                val end = next ?: base.duration.takeIf { it > track.start }
                require(base.duration == 0L || track.start < base.duration)
                require(end == null || end in track.start..604_800_000L)
                base.copy(
                    id = ids[index],
                    title = track.title.take(2048),
                    artist = track.artist.ifBlank { base.artist }.take(2048),
                    album = sheet.title.ifBlank { cue.nameWithoutExtension }.take(2048),
                    albumArtist = sheet.artist.ifBlank { base.albumArtist }.take(2048),
                    sourceUri = cue.path,
                    track = track.number,
                    start = track.start,
                    end = end,
                    duration = end?.minus(track.start) ?: 0,
                    format = "CUE · " + base.format,
                    lyricsVersion = version,
                )
            }
        return CueGroup(ids, media, changes)
    }

    private fun song(entry: AudioEntry): Song {
        val file = entry.media.file
        val stem = file.nameWithoutExtension
        val folder = file.parentFile.relativeTo(root).invariantSeparatorsPath
        val tagFile = readOptional { AudioFileIO.read(file) }

        fun text(field: FieldKey) =
            readOptional {
                tagFile
                    ?.tag
                    ?.getFirst(field)
                    ?.trim()
                    ?.take(2048)
            }.orEmpty()

        fun number(field: FieldKey) = text(field).substringBefore('/').toIntOrNull()?.takeIf { it in 0..100000 }
        return Song(
            id = digest(file.path),
            uri = file.path,
            folder = folder,
            title = text(FieldKey.TITLE).ifBlank { stem },
            artist = text(FieldKey.ARTIST).ifBlank { "未知艺人" },
            album = text(FieldKey.ALBUM).ifBlank { folder.substringAfterLast('/').ifBlank { "未知专辑" } },
            albumArtist = text(FieldKey.ALBUM_ARTIST),
            releaseYear = text(FieldKey.YEAR).take(4).toIntOrNull()?.takeIf { it in 1000..9999 },
            track = number(FieldKey.TRACK) ?: 0,
            disc = number(FieldKey.DISC_NO) ?: 1,
            duration = readOptional { (tagFile!!.audioHeader.preciseTrackLength * 1000).roundToLong().coerceAtLeast(0L) } ?: 0L,
            format = file.extension.uppercase(),
            cover = entry.cover?.file?.path,
            lyricsSource =
                entry.lyrics
                    ?.file
                    ?.path
                    .orEmpty(),
            lyricsVersion = entry.version,
            importedAt = System.currentTimeMillis(),
        )
    }
}

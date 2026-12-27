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
        if (time < song.start || time >= (song.end ?: Long.MAX_VALUE)) null else line.copy(time = time - song.start)
    }
}

/** Resolve references only against the files discovered under this root. No links or junctions. */
internal fun scanDirectory(
    root: File,
    save: (Song) -> Unit,
): Int {
    val files = mutableMapOf<Path, File>()
    val rootPath = root.toPath()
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
                    files[file] = file.toFile()
                }
                return FileVisitResult.CONTINUE
            }
        },
    )

    val scanner = MediaFiles(root, files)
    val included = mutableSetOf<String>()
    var count = 0
    for (cue in files.values.filter { it.extension.equals("cue", true) }) {
        checkActive()
        val songs = readOptional { scanner.cue(cue) } ?: continue
        for (song in songs) {
            included += song.uri
            save(song)
            count++
        }
    }
    for (file in files.values) {
        if (file.extension.lowercase() !in audio || file.path in included) continue
        checkActive()
        save(scanner.song(file))
        count++
    }
    return count
}

private class MediaFiles(
    private val root: File,
    private val files: Map<Path, File>,
) {
    fun cue(cue: File): List<Song> {
        val sheet = Cue.parse(cue.readSidecar())
        val audioByName = mutableMapOf<String, Song>()
        return sheet.tracks.mapIndexed { index, track ->
            require(track.number in 1..100_000 && track.start in 0L..604_800_000L)
            val base =
                audioByName.getOrPut(track.file) {
                    val path =
                        cue.parentFile
                            .toPath()
                            .resolve(track.file)
                            .normalize()
                    val file = requireNotNull(files[path])
                    require(file.extension.lowercase() in audio)
                    song(file)
                }
            val next =
                sheet.tracks
                    .getOrNull(index + 1)
                    ?.takeIf { it.file == track.file }
                    ?.start
            val end = next ?: base.duration.takeIf { it > track.start }
            require(base.duration == 0L || track.start < base.duration)
            require(end == null || end in track.start..604_800_000L)
            base.copy(
                id = digest(cue.path + "#" + track.number),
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
            )
        }
    }

    fun song(file: File): Song {
        val path = file.parentFile.toPath()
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
        val cover =
            listOf(stem, "cover", "folder", "front").firstNotNullOfOrNull { name ->
                images.firstNotNullOfOrNull { files[path.resolve(name + "." + it)] }
            }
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
            cover = cover?.path,
            lyricsSource = files[path.resolve(stem + ".lrc")]?.path.orEmpty(),
            importedAt = System.currentTimeMillis(),
        )
    }
}

package com.longzhousz.ami.desktop

import com.longzhousz.ami.data.NeteaseAccount
import com.longzhousz.ami.data.NeteaseAudioUnavailable
import com.longzhousz.ami.data.downloadTo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/** Short-lived, session-bound playback files. Always ask for current rights, including on cache hits. */
internal class CloudAudioCache(
    private val directory: Path,
    private val open: (String) -> HttpURLConnection = { URI(it).toURL().openConnection() as HttpURLConnection },
) : AutoCloseable {
    private data class Entry(
        val file: File,
        val bytes: Long,
        val duration: Long,
        val session: Long,
    )

    private val entries = LinkedHashMap<String, Entry>(4, .75f, true)
    private val downloads = Mutex()

    @Volatile private var closed = false

    suspend fun resolve(
        account: NeteaseAccount,
        id: String,
        session: Long,
    ): File =
        withContext(Dispatchers.IO) {
            val context = currentCoroutineContext()

            fun checkActive() {
                context.ensureActive()
                if (closed || account.likes.state.value.session != session) throw CancellationException("已停止加载")
            }
            downloads.withLock {
                checkActive()
                val access = account.trackAccess(id, session)
                checkActive()
                if (access?.canUseCachedAudio != true) {
                    synchronized(this@CloudAudioCache) { entries.remove(id)?.file?.delete() }
                    throw NeteaseAudioUnavailable()
                }
                cached(id, session, access.duration)?.let { return@withLock it }
                val source = runInterruptible { account.stream(id, access.duration) }
                checkActive()
                require(source.bytes in 1..MAX_FILE) { "无法安全缓存这首歌" }
                val extension = source.codec.takeIf { it in SUPPORTED } ?: error("暂不支持这个音频格式")
                Files.createDirectories(directory)
                require(!Files.isSymbolicLink(directory) && directory.toFile().usableSpace > source.bytes + RESERVE)
                val partial = Files.createTempFile(directory, "play-", ".part").toFile()
                try {
                    runInterruptible { source.downloadTo(partial, open, checkActive = ::checkActive) }
                    synchronized(this@CloudAudioCache) {
                        checkActive()
                        val file = File(partial.parentFile, "${partial.nameWithoutExtension}.$extension")
                        Files.move(partial.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE)
                        entries[id] = Entry(file, source.bytes, access.duration, session)
                        trim()
                        file
                    }
                } finally {
                    partial.delete()
                }
            }
        }

    @Synchronized private fun cached(
        id: String,
        session: Long,
        duration: Long,
    ): File? {
        val hit = entries[id] ?: return null
        if (!closed && hit.session == session && hit.duration == duration &&
            Files.isRegularFile(hit.file.toPath(), LinkOption.NOFOLLOW_LINKS) && hit.file.length() == hit.bytes
        ) {
            return hit.file
        }
        entries.remove(id)
        hit.file.delete()
        return null
    }

    private fun trim() {
        var bytes = entries.values.sumOf { it.bytes }
        val iterator = entries.values.iterator()
        while (bytes > BUDGET && iterator.hasNext()) {
            val oldest = iterator.next()
            oldest.file.delete()
            bytes -= oldest.bytes
            iterator.remove()
        }
    }

    @Synchronized fun clear() {
        entries.values.forEach { it.file.delete() }
        entries.clear()
        // Remove only this cache's temporary files left by an interrupted previous run.
        if (Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
            directory
                .toFile()
                .listFiles()
                ?.filter { it.name.matches(CACHE_FILE) }
                ?.forEach { it.delete() }
        }
    }

    @Synchronized override fun close() {
        closed = true
        clear()
    }

    private companion object {
        const val MAX_FILE = 256L * 1024 * 1024
        const val BUDGET = 512L * 1024 * 1024
        const val RESERVE = 256L * 1024 * 1024
        val SUPPORTED = setOf("flac", "alac", "wav", "mp3", "aac", "m4a")
        val CACHE_FILE = Regex("""play-\d+\.(?:part|flac|alac|wav|mp3|aac|m4a)""")
    }
}

package com.longzhousz.ami.desktop

import com.longzhousz.ami.core.digest
import com.longzhousz.ami.core.scenes.*
import com.longzhousz.ami.data.SceneCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.channels.OverlappingFileLockException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

/** Only local scenes may enter this store. Never overwrite an unreadable or externally modified file. */
internal class DesktopSceneStore(
    directory: File,
) : ScenePersistence {
    private val file = directory.toPath().resolve("listening-scenes.json")
    private var loaded = false
    private var stamp: String? = null

    private fun read(): ByteArray? =
        try {
            Files.newInputStream(file).use { stream ->
                val bytes = stream.readNBytes(MAX_BYTES + 1)
                require(bytes.size <= MAX_BYTES)
                bytes
            }
        } catch (_: NoSuchFileException) {
            null
        }

    override suspend fun load(): List<SavedScene> =
        withContext(Dispatchers.IO) {
            loaded = false
            val bytes = read()
            val scenes = if (bytes == null) emptyList() else decode(bytes)
            stamp = bytes?.let(::digest)
            loaded = true
            scenes
        }

    private fun decode(bytes: ByteArray): List<SavedScene> {
        val text =
            Charsets.UTF_8
                .newDecoder()
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        return SceneCodec.decode(text).onEach { scene ->
            require(scene.id.isNotBlank() && scene.spec.sources.all { it.source == SceneSource.LOCAL && it.owner == null })
            require((scene.tracks.map { it.ref } + scene.excluded).all { it.source == SceneSource.LOCAL && it.owner == null && it.id.isNotBlank() })
        }
    }

    override suspend fun save(scenes: List<SavedScene>) {
        withContext(Dispatchers.IO) {
            check(loaded)
            val bytes = SceneCodec.encode(scenes).toByteArray()
            require(bytes.size <= MAX_BYTES && decode(bytes) == scenes)
            Files.createDirectories(file.parent)
            val lock = file.resolveSibling("listening-scenes.lock")
            FileChannel.open(lock, StandardOpenOption.CREATE, StandardOpenOption.WRITE).use { channel ->
                val held =
                    try {
                        channel.tryLock()
                    } catch (_: OverlappingFileLockException) {
                        null
                    }
                if (held == null) throw IOException("scene_store_busy")
                held.use {
                    if (read()?.let(::digest) != stamp) throw IOException("scene_store_changed")
                    replace(bytes)
                }
            }
        }
    }

    private fun replace(bytes: ByteArray) {
        val temp = Files.createTempFile(file.parent, ".scene-", ".tmp")
        try {
            temp.toFile().outputStream().use { stream ->
                stream.write(bytes)
                stream.fd.sync()
            }
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            stamp = digest(bytes)
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    private companion object {
        const val MAX_BYTES = 8 * 1024 * 1024
    }
}

package com.longzhousz.ami.data

import android.content.Context
import android.util.AtomicFile
import com.longzhousz.ami.core.scenes.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.ByteBuffer

/** This private, account-scoped data stays separate from portable UI layouts. */
internal class SceneStore(
    context: Context,
) : ScenePersistence {
    private val file = AtomicFile(File(context.applicationContext.noBackupFilesDir, "listening-scenes.json"))

    override suspend fun load(): List<SavedScene> =
        withContext(Dispatchers.IO) {
            try {
                val bytes = file.openRead().use { it.readNBytes(MAX_BYTES + 1) }
                require(bytes.size <= MAX_BYTES)
                SceneCodec.decode(
                    Charsets.UTF_8
                        .newDecoder()
                        .decode(ByteBuffer.wrap(bytes))
                        .toString(),
                )
            } catch (error: FileNotFoundException) {
                if (file.baseFile.exists() || File(file.baseFile.path + ".bak").exists()) throw error
                emptyList()
            }
        }

    override suspend fun save(scenes: List<SavedScene>) =
        withContext(Dispatchers.IO) {
            val bytes = SceneCodec.encode(scenes).toByteArray(Charsets.UTF_8)
            if (bytes.size > MAX_BYTES) throw IOException("scene_store_full")
            val output = file.startWrite()
            var finished = false
            try {
                output.write(bytes)
                output.fd.sync()
                file.finishWrite(output)
                finished = true
            } finally {
                if (!finished) file.failWrite(output)
            }
            if (!file.openRead().use { it.readNBytes(bytes.size + 1) }.contentEquals(bytes)) throw IOException("scene_store_write")
        }

    private companion object {
        const val MAX_BYTES = 8 * 1024 * 1024
    }
}

package com.longzhousz.ami.data

import android.content.Context
import android.util.AtomicFile
import com.longzhousz.ami.core.experience.ExperienceDocument
import com.longzhousz.ami.core.experience.ExperienceLimits
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.ByteBuffer

internal class ExperienceStore(
    private val readBytes: () -> ByteArray?,
    private val writeBytes: (ByteArray) -> Unit,
) {
    constructor(context: Context) : this(ExperienceFile(context.applicationContext))

    private constructor(file: ExperienceFile) : this(file::read, file::write)

    /** Absent data starts with the default. An unreadable document disables writes. */
    suspend fun load(): ExperienceDocument? =
        withContext(Dispatchers.IO) {
            try {
                val bytes = readBytes() ?: return@withContext ExperienceDocument()
                if (bytes.size > ExperienceLimits.FILE_BYTES) return@withContext null
                ExperienceDocument.decode(
                    Charsets.UTF_8
                        .newDecoder()
                        .decode(ByteBuffer.wrap(bytes))
                        .toString(),
                )
            } catch (_: IOException) {
                null
            } catch (_: SecurityException) {
                null
            } catch (_: JSONException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
        }

    suspend fun save(document: ExperienceDocument): Boolean =
        withContext(Dispatchers.IO) {
            val bytes = document.encode().toByteArray(Charsets.UTF_8)
            if (bytes.size > ExperienceLimits.FILE_BYTES) return@withContext false
            try {
                writeBytes(bytes)
                true
            } catch (_: IOException) {
                false
            } catch (_: SecurityException) {
                false
            }
        }
}

private class ExperienceFile(
    context: Context,
) {
    private val file by lazy { AtomicFile(File(context.noBackupFilesDir, "experiences.json")) }

    fun read(): ByteArray? =
        try {
            file.openRead().use { it.readNBytes(ExperienceLimits.FILE_BYTES + 1) }
        } catch (failure: FileNotFoundException) {
            val base = file.baseFile
            if (base.exists() || File(base.path + ".bak").exists()) throw failure
            null
        }

    fun write(bytes: ByteArray) {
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
        // AtomicFile's finishWrite can return after a failed rename.
        if (read()?.contentEquals(bytes) != true) throw IOException()
    }
}

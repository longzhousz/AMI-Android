package com.longzhousz.ami.data

import android.content.Context
import android.content.ContextWrapper
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import java.io.File
import kotlin.io.path.createTempDirectory

internal class LocalLibraryFixture(
    private val base: Context,
    repositoryFactory: (Context) -> LibraryRepository = { LibraryRepository(it) },
) : AutoCloseable {
    val directory = createTempDirectory(base.cacheDir.toPath(), "qa-local-library-").toFile()
    val context =
        object : ContextWrapper(base) {
            override fun getDatabasePath(name: String) = File(directory, name)

            override fun getFilesDir() = directory

            override fun getNoBackupFilesDir() = directory

            override fun getSharedPreferences(
                name: String,
                mode: Int,
            ) = base.getSharedPreferences("${directory.name}-$name", mode)
        }
    val repository = repositoryFactory(context)

    suspend fun load() {
        repository.load()
        withTimeout(5_000) { repository.loading.first { !it } }
    }

    override fun close() {
        repository.scope.cancel()
        repository.db.close()
        base.deleteSharedPreferences("${directory.name}-ami")
        directory.deleteRecursively()
    }
}

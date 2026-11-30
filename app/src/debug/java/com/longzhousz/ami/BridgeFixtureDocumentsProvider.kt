package com.longzhousz.ami

import android.content.Context
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import java.io.File
import java.io.FileNotFoundException

/** Writable SAF exchange folders for debug instrumentation, isolated from the imported music fixtures. */
class BridgeFixtureDocumentsProvider : DocumentsProvider() {
    override fun onCreate() = true

    override fun queryRoots(projection: Array<out String>?) = MatrixCursor(projection ?: arrayOf(Root.COLUMN_ROOT_ID))

    override fun queryDocument(
        documentId: String,
        projection: Array<out String>?,
    ) = documents(projection, listOf(resolve(documentId)))

    override fun queryChildDocuments(
        parentDocumentId: String,
        projection: Array<out String>?,
        sortOrder: String?,
    ) = documents(projection, resolve(parentDocumentId).listFiles().orEmpty().toList())

    override fun isChildDocument(
        parentDocumentId: String,
        documentId: String,
    ): Boolean = documentId.substringBeforeLast('/', "") == parentDocumentId

    override fun createDocument(
        parentDocumentId: String,
        mimeType: String,
        displayName: String,
    ): String {
        val id = "$parentDocumentId/$displayName"
        if (mimeType != "application/json" || !resolve(id).createNewFile()) throw FileNotFoundException()
        return id
    }

    override fun deleteDocument(documentId: String) {
        if ('/' !in documentId || !resolve(documentId).delete()) throw FileNotFoundException()
    }

    override fun openDocument(
        documentId: String,
        mode: String,
        signal: CancellationSignal?,
    ): ParcelFileDescriptor {
        val file = resolve(documentId)
        if (!file.isFile) throw FileNotFoundException()
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode))
    }

    private fun resolve(id: String): File {
        val parts = id.split('/')
        if (parts.size !in 1..2 || !folderName.matches(parts.first())) throw FileNotFoundException()
        val folder = File(directory(requireNotNull(context)), parts.first())
        if (parts.size == 1) return folder
        val name = parts.last()
        if (!documentName.matches(name)) throw FileNotFoundException()
        return File(folder, name)
    }

    private fun documents(
        projection: Array<out String>?,
        files: List<File>,
    ): MatrixCursor {
        val columns = projection ?: arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_SIZE)
        return MatrixCursor(columns).apply {
            for (file in files) {
                val id = file.relativeTo(directory(requireNotNull(context))).invariantSeparatorsPath
                val row =
                    columns.map { column ->
                        when (column) {
                            Document.COLUMN_DOCUMENT_ID -> id
                            Document.COLUMN_DISPLAY_NAME -> file.name
                            Document.COLUMN_SIZE -> file.length()
                            Document.COLUMN_MIME_TYPE -> if (file.isDirectory) Document.MIME_TYPE_DIR else "application/json"
                            Document.COLUMN_FLAGS -> if (file.isDirectory) Document.FLAG_DIR_SUPPORTS_CREATE else Document.FLAG_SUPPORTS_DELETE or Document.FLAG_SUPPORTS_WRITE
                            else -> null
                        }
                    }
                addRow(row)
            }
        }
    }

    companion object {
        const val AUTHORITY = "com.longzhousz.ami.test.bridge-fixtures"
        private val folderName = Regex("fixture-[A-Za-z0-9_-]{1,48}")
        private val documentName = Regex("[A-Za-z0-9_-]{1,80}\\.(request|result|pending)\\.json")

        fun directory(context: Context) = File(context.cacheDir, "bridge-saf-fixtures")
    }
}

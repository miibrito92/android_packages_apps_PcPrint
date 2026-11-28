package org.lineageos.pcprint

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

/**
 * content:// URIs for scans shared without saving them. Not exported: other apps read only what the share
 * sheet granted. Only files in the cache's shared folder are served.
 */
class ShareProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    private fun fileFor(uri: Uri): File {
        val dir = File(context?.cacheDir ?: throw FileNotFoundException(), "shared")
        val name = uri.lastPathSegment ?: throw FileNotFoundException(uri.toString())
        val file = File(dir, name)
        if (file.parentFile?.canonicalPath != dir.canonicalPath || !file.isFile) throw FileNotFoundException(uri.toString())
        return file
    }

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, sort: String?): Cursor {
        val file = fileFor(uri)
        val values: Map<String, Any> = mapOf(OpenableColumns.DISPLAY_NAME to file.name, OpenableColumns.SIZE to file.length())
        val columns = (projection ?: values.keys.toTypedArray()).filter { it in values }.toTypedArray()
        return MatrixCursor(columns, 1).apply { addRow(columns.map { values[it] }) }
    }

    override fun getType(uri: Uri): String = TYPES[fileFor(uri).extension.lowercase()] ?: "application/octet-stream"

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
        ParcelFileDescriptor.open(fileFor(uri), ParcelFileDescriptor.MODE_READ_ONLY)

    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()

    override fun delete(uri: Uri, selection: String?, args: Array<String>?): Int = throw UnsupportedOperationException()

    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?): Int = throw UnsupportedOperationException()

    companion object {
        const val AUTHORITY = "org.lineageos.pcprint.share"
        private val TYPES = mapOf("pdf" to "application/pdf", "jpg" to "image/jpeg", "png" to "image/png")

        fun uriFor(file: File): Uri = Uri.Builder().scheme("content").authority(AUTHORITY).appendPath(file.name).build()
    }
}

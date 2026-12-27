package com.haradashinya.clipboardsync

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

/** 受け取った画像を、貼り付け先のアプリに渡す。 */
class ImageProvider : ContentProvider() {
    companion object {
        fun uriFor(name: String): Uri =
            Uri.parse("content://com.haradashinya.clipboardsync.images/$name")
    }

    private fun file(uri: Uri): File {
        val name = uri.lastPathSegment.orEmpty()
        if (!name.matches(Regex("[0-9]+\\.png"))) throw FileNotFoundException(uri.toString())
        return File(File(context!!.cacheDir, "images"), name)
    }

    override fun onCreate() = true
    override fun getType(uri: Uri) = TYPE_PNG

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
        ParcelFileDescriptor.open(file(uri), ParcelFileDescriptor.MODE_READ_ONLY)

    override fun query(
        uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, order: String?,
    ): Cursor {
        val f = file(uri)
        val columns = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        return MatrixCursor(columns).apply {
            addRow(columns.map {
                when (it) {
                    OpenableColumns.DISPLAY_NAME -> f.name
                    OpenableColumns.SIZE -> f.length()
                    else -> null
                }
            })
        }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0
}

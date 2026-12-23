package net.ultraremote.app.files

import android.content.ContentResolver
import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.annotation.RequiresApi
import java.io.OutputStream

/** The phone's side of a transfer. Needs no storage permission. */
class PhoneStorage(private val resolver: ContentResolver) {

    /** A file the user chose in Android's own picker, or null when it can't be read any more. */
    fun chosen(uri: Uri): PhoneFile? = runCatching {
        resolver.query(uri, null, null, null, null)?.use { c ->
            if (!c.moveToFirst()) return null
            fun column(name: String) = c.getColumnIndex(name).takeIf { it >= 0 && !c.isNull(it) }
            PhoneFile(
                name = column(OpenableColumns.DISPLAY_NAME)?.let(c::getString) ?: "file",
                size = column(OpenableColumns.SIZE)?.let(c::getLong) ?: 0,
                modified = (column(DocumentsContract.Document.COLUMN_LAST_MODIFIED)?.let(c::getLong)
                    ?: System.currentTimeMillis()) / 1000,
                open = { checkNotNull(resolver.openInputStream(uri)) { "can't read this file" } },
            )
        }
    }.getOrNull()

    /** A new file in Downloads. Android adds a number when the name is taken. */
    @RequiresApi(Build.VERSION_CODES.Q)
    fun inDownloads(name: String): SaveTarget = object : SaveTarget {
        private var uri: Uri? = null

        override fun open(): OutputStream {
            val safe = safeFileName(name)
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, safe)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeOf(safe))
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$FOLDER")
                put(MediaStore.MediaColumns.IS_PENDING, 1) // hidden from other apps until it is complete
            }
            val new = checkNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)) { "can't save on this phone" }
            uri = new
            return try {
                checkNotNull(resolver.openOutputStream(new)) { "can't save on this phone" }
            } catch (e: Exception) {
                discard()
                throw e
            }
        }

        override fun keep() {
            val values = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            check(resolver.update(uri!!, values, null, null) == 1) { "can't save on this phone" }
        }

        override fun discard() { uri?.let { resolver.delete(it, null, null) } }
    }

    /** Android 9 and older: the user chose the place, so no permission is needed. */
    fun at(uri: Uri): SaveTarget = object : SaveTarget {
        override fun open() = checkNotNull(resolver.openOutputStream(uri, "wt")) { "can't save there" }
        override fun keep() = Unit
        override fun discard() { DocumentsContract.deleteDocument(resolver, uri) }
    }

    companion object {
        const val FOLDER = "Ultra Remote"

        fun mimeOf(name: String): String =
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
                ?: "application/octet-stream"
    }
}

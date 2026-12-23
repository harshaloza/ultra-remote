package net.ultraremote.app.files

import android.content.ContentResolver
import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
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

    /** A folder the user chose in Android's own picker, with everything in it. */
    fun chosenFolder(tree: Uri): PhoneFolder? = runCatching {
        val root = DocumentsContract.getTreeDocumentId(tree)
        val name = resolver.query(
            DocumentsContract.buildDocumentUriUsingTree(tree, root), arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null,
        )?.use { if (it.moveToFirst()) it.getString(0) else null }
        PhoneFolder(name ?: "folder") {
            val files = mutableListOf<PhoneFile>()
            val empty = mutableListOf<String>()
            readFolder(tree, root, "", files, empty)
            PhoneTree(files, empty)
        }
    }.getOrNull()

    private fun readFolder(tree: Uri, id: String, path: String, files: MutableList<PhoneFile>, empty: MutableList<String>) {
        val folders = mutableListOf<Pair<String, String>>()
        val before = files.size
        val rows = resolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, id), COLUMNS, null, null, null)
        checkNotNull(rows) { "can't read this folder" }.use { c ->
            while (c.moveToNext()) {
                val child = c.getString(0)
                val name = path + safeFileName(c.getString(1) ?: "file")
                if (c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) {
                    folders += child to name
                } else {
                    val uri = DocumentsContract.buildDocumentUriUsingTree(tree, child)
                    val modified = if (c.isNull(4)) System.currentTimeMillis() else c.getLong(4)
                    files += PhoneFile(name, c.getLong(3), modified / 1000) {
                        checkNotNull(resolver.openInputStream(uri)) { "can't read this file" }
                    }
                }
            }
        }
        if (files.size == before && folders.isEmpty() && path.isNotEmpty()) empty += path.dropLast(1)
        for ((child, name) in folders) readFolder(tree, child, "$name/", files, empty)
    }

    /** A new folder in Downloads for the files of [name], beside an older one with that name. */
    @RequiresApi(Build.VERSION_CODES.Q)
    fun folderInDownloads(name: String): SaveFolder {
        val safe = safeFileName(name)
        val folder by lazy { generateSequence(1) { it + 1 }.map { if (it == 1) safe else "$safe ($it)" }.first { !isUsed(it) } }
        return SaveFolder { path ->
            val parent = path.substringBeforeLast('/', "")
            inDownloads(path.substringAfterLast('/'), if (parent.isEmpty()) folder else "$folder/$parent")
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun isUsed(folder: String): Boolean {
        val pattern = "${Environment.DIRECTORY_DOWNLOADS}/$FOLDER/$folder/".replace(Regex("[\\\\%_]")) { "\\" + it.value } + "%"
        val rows = resolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? ESCAPE '\\'", arrayOf(pattern), null,
        )
        return rows?.use { it.count > 0 } ?: false
    }

    /** Writes into [uri] after the first [from] bytes, and drops whatever was behind them. */
    private fun write(uri: Uri, from: Long): OutputStream {
        val file = checkNotNull(resolver.openFileDescriptor(uri, "rw")) { "can't save on this phone" }
        val out = ParcelFileDescriptor.AutoCloseOutputStream(file)
        try {
            check(file.statSize >= from) { "the part saved earlier is gone" }
            out.channel.truncate(from).position(from)
        } catch (e: Exception) {
            out.close()
            throw e
        }
        return out
    }

    /** A new file in Downloads. Android adds a number when the name is taken. */
    @RequiresApi(Build.VERSION_CODES.Q)
    fun inDownloads(name: String, folder: String = ""): SaveTarget =
        newFile(MediaStore.Downloads.EXTERNAL_CONTENT_URI, name, "${Environment.DIRECTORY_DOWNLOADS}/$FOLDER/$folder".trimEnd('/'))

    /** A new picture or video, where the phone's gallery shows it. */
    @RequiresApi(Build.VERSION_CODES.Q)
    fun inGallery(name: String): SaveTarget =
        if (mimeOf(name).startsWith("video/")) newFile(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, name, "${Environment.DIRECTORY_MOVIES}/$FOLDER")
        else newFile(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, name, "${Environment.DIRECTORY_PICTURES}/$FOLDER")

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun newFile(collection: Uri, name: String, place: String): SaveTarget = object : SaveTarget {
        override var uri: Uri? = null
            private set

        override fun open(from: Long): OutputStream {
            uri?.let { return write(it, from) }
            val safe = safeFileName(name)
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, safe)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeOf(safe))
                put(MediaStore.MediaColumns.RELATIVE_PATH, place)
                put(MediaStore.MediaColumns.IS_PENDING, 1) // hidden from other apps until it is complete
            }
            val new = checkNotNull(resolver.insert(collection, values)) { "can't save on this phone" }
            uri = new
            return try {
                write(new, 0)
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
        override val uri = uri
        override fun open(from: Long) = write(uri, from)
        override fun keep() = Unit
        override fun discard() { DocumentsContract.deleteDocument(resolver, uri) }
    }

    companion object {
        private val COLUMNS = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        const val FOLDER = "Ultra Remote"

        fun mimeOf(name: String): String =
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
                ?: "application/octet-stream"
    }
}

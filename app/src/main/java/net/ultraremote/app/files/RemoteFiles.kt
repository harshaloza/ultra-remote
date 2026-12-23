package net.ultraremote.app.files

import android.net.Uri
import kotlinx.coroutines.flow.StateFlow
import java.io.InputStream
import java.io.OutputStream

/** The PC's files during a session: look through folders, send files there and fetch files from there. */
interface RemoteFiles {
    val state: StateFlow<FilesState>

    /** Starts looking at the PC's files, or goes on where the user left off. */
    fun open()

    /** The user stopped looking. Transfers go on; the connection for files ends after the last one. */
    fun leave()

    fun list(path: String)
    fun send(file: PhoneFile)
    fun send(folder: PhoneFolder)
    fun fetch(file: RemoteFile, to: SaveTarget)
    fun fetch(folder: RemoteFile, to: SaveFolder)

    /** Goes on with a copy that is [TransferState.STOPPED], from where it was. */
    fun resume(id: Int)

    /** Answers a transfer that is [TransferState.ASKING] whether to replace the PC's file, or files. */
    fun answer(id: Int, replace: Boolean)
    fun cancel(id: Int)

    /** Takes ended transfers off the list. */
    fun clearFinished()

    /** Ends everything, including running transfers. */
    fun close()
}

data class RemoteFile(
    val name: String,
    val isFolder: Boolean,
    val size: Long = 0,
    /** Seconds since 1970, or 0 when not known. */
    val modified: Long = 0,
)

enum class TransferState {
    WAITING, RUNNING, ASKING, DONE, FAILED, CANCELLED,

    /** The connection was lost; the copy can go on later. */
    STOPPED,
}

data class Transfer(
    val id: Int,
    val name: String,
    val toPc: Boolean,
    val state: TransferState = TransferState.WAITING,
    val done: Long = 0,
    /** 0 when not known. */
    val total: Long = 0,
    /** How many files a folder has, or 0 for a single file. */
    val files: Int = 0,
    val filesDone: Int = 0,
    val note: String = "",
) {
    val active get() = state == TransferState.WAITING || state == TransferState.RUNNING || state == TransferState.ASKING
    /** Must not leave the list without the user's say. */
    val unfinished get() = active || state == TransferState.STOPPED
}

/** What to tell the user about the change from [before] to [after], or null when it isn't worth a message. */
fun transferNews(before: List<Transfer>, after: List<Transfer>): String? {
    val old = before.associateBy { it.id }
    val changed = after.firstOrNull { t -> old[t.id]?.let { it.state != t.state } ?: (!t.active && t.state != TransferState.STOPPED) }
    val change = when (changed?.state) {
        TransferState.DONE -> if (changed.toPc) "${changed.name} is on the PC" else "${changed.name} is saved on this phone"
        TransferState.FAILED -> "${changed.name} couldn't be copied"
        TransferState.ASKING -> if (changed.files > 0) "Some of ${changed.name} is already on the PC" else "The PC already has ${changed.name}"
        TransferState.STOPPED -> "${changed.name} was interrupted"
        else -> null
    }
    if (change != null) return change
    val new = after.filter { it.id !in old && it.active }
    val verb = if (new.firstOrNull()?.toPc == true) "Sending" else "Saving"
    return when (new.size) {
        0 -> null
        1 -> "$verb ${new[0].name}"
        else -> "$verb ${new.size} files"
    }
}

data class FilesState(
    val connected: Boolean = false,
    /** Waiting for the connection or for a folder's contents. */
    val loading: Boolean = false,
    val error: String = "",
    val path: String = "",
    val files: List<RemoteFile> = emptyList(),
    val paths: PcPaths = PcPaths(windows = true),
    /** Newest first. */
    val transfers: List<Transfer> = emptyList(),
) {
    val busy get() = transfers.any { it.active }
}

/** A file on the phone to send. */
class PhoneFile(
    /** In a folder, the path from there with / between the parts. */
    val name: String,
    /** 0 when not known. */
    val size: Long,
    /** Seconds since 1970. */
    val modified: Long,
    val open: () -> InputStream,
)

class PhoneFolder(val name: String, val read: () -> PhoneTree)

class PhoneTree(val files: List<PhoneFile>, val emptyFolders: List<String> = emptyList())

/** Gives the place for each file of a folder, by its path from there with / between the parts. */
fun interface SaveFolder {
    fun file(path: String): SaveTarget
}

/** Where on the phone to put a fetched file. In the end, exactly one of [keep] and [discard] is called. */
interface SaveTarget {
    /** Writes after the first [from] bytes. More than 0 only when an earlier try wrote those. */
    fun open(from: Long = 0): OutputStream
    fun keep()
    fun discard()
    /** Where Android can open it, once it has been opened. */
    val uri: Uri? get() = null
}

/** The PC's way of writing paths. */
data class PcPaths(val windows: Boolean) {
    private val separator = if (windows) '\\' else '/'

    /** Holds the drives on Windows. */
    val top = "/"

    fun child(path: String, name: String): String = when {
        windows && path == top -> name.trimEnd('\\') + "\\" // "C:" alone would mean something else
        path.endsWith(separator) -> path + name
        else -> path + separator + name
    }

    /** The folder above [path], or null at the top. */
    fun parent(path: String): String? {
        if (path == top || path.isEmpty()) return null
        val trimmed = path.trimEnd(separator)
        val cut = trimmed.lastIndexOf(separator)
        if (cut < 0) return top
        val up = trimmed.substring(0, cut)
        return when {
            windows && up.length == 2 && up[1] == ':' -> up + "\\"
            up.trim(separator).isEmpty() -> top
            else -> up
        }
    }

    /** The last part of [path], to show as a title. */
    fun title(path: String): String = when {
        path == top -> if (windows) "Drives" else "/"
        else -> path.trimEnd(separator).substringAfterLast(separator).ifEmpty { path }
    }
}

/** [name] without anything Windows or Android would refuse, or read as a folder. */
fun safeFileName(name: String): String {
    val clean = name.map { if (it.isISOControl() || it in "<>:\"/\\|?*") '_' else it }.joinToString("")
        .trim().trimEnd('.', ' ')
    val stem = clean.substringBefore('.').trim().uppercase()
    val reserved = stem in setOf("CON", "PRN", "AUX", "NUL") || Regex("(COM|LPT)[1-9]").matches(stem)
    return when {
        clean.isEmpty() -> "file"
        reserved -> "_$clean"
        else -> clean
    }
}

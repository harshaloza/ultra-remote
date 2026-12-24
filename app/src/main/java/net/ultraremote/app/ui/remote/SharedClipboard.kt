package net.ultraremote.app.ui.remote

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import net.ultraremote.app.clipboard.ClipboardSync
import net.ultraremote.app.clipboard.Copied
import net.ultraremote.app.clipboard.PhonePictures

/**
 * Keeps what is copied on the phone and on the PC the same during a session. Android lets an app read the
 * clipboard only while it is in front, so what is copied elsewhere crosses when the user comes back.
 *
 * @param active false while there is no connection. What was already shared is still known afterwards.
 * @param send gives it to the PC, and tells whether it left.
 * @param tell shows a short message.
 */
@Composable
fun SharedClipboard(active: Boolean, copiedOnPc: Flow<Copied>, send: suspend (Copied) -> Boolean, maxPicture: () -> Int, tell: (String) -> Unit) {
    val context = LocalContext.current
    val inFront = LocalWindowInfo.current.isWindowFocused
    val phone = remember { PhoneClipboard(context) }
    DisposableEffect(active, inFront) {
        if (active && inFront) phone.start()
        onDispose { phone.stop() }
    }
    LaunchedEffect(active) {
        // Not only in front: someone who copies on the PC often goes straight to the app to paste in.
        if (active) copiedOnPc.collect(phone::copiedOnPc)
    }
    LaunchedEffect(active) {
        if (active) for (copied in phone.toSend) when (copied) {
            is PhoneClipboard.Found.Text -> send(Copied.Text(copied.text))
            is PhoneClipboard.Found.Picture -> {
                val picture = withContext(Dispatchers.IO) { phone.pictures.forPc(copied.uri, maxPicture()) }
                tell(
                    if (picture == null) "The copied picture can't be read"
                    else if (send(picture)) "Picture sent. Paste it on the PC with Ctrl + V."
                    else "The picture couldn't be sent to the PC"
                )
            }
        }
    }
}

private class PhoneClipboard(context: Context) {
    sealed interface Found {
        class Text(val text: String) : Found
        class Picture(val uri: Uri) : Found
    }

    private val manager = context.getSystemService(ClipboardManager::class.java)
    private val resolver = context.contentResolver
    private val listener = ClipboardManager.OnPrimaryClipChangedListener { check() }
    /** When the clip we last looked at was copied. What was copied long before connecting stays private. */
    private var seen = System.currentTimeMillis() - RECENT_MS

    val pictures = PhonePictures(context)
    /** Only the newest matters when several are waiting. */
    val toSend = Channel<Found>(Channel.CONFLATED)

    private val sync = ClipboardSync(
        toPc = { toSend.trySend(Found.Text(it)) },
        toPhone = { put { ClipData.newPlainText(LABEL, it) } },
    )

    private fun put(clip: () -> ClipData) { runCatching { manager.setPrimaryClip(clip()) } }

    suspend fun copiedOnPc(copied: Copied) {
        if (copied is Copied.Text) return sync.copiedOnPc(copied.text)
        val uri = withContext(Dispatchers.IO) { pictures.save(copied) } ?: return
        sync.pictureCopied()
        put { ClipData.newUri(resolver, LABEL, uri) }
    }

    fun start() {
        manager.addPrimaryClipChangedListener(listener)
        check()
    }

    fun stop() = manager.removePrimaryClipChangedListener(listener)

    private fun check() {
        // Reading the description, unlike the content, doesn't make Android show its "pasted" notice.
        val about = manager.primaryClipDescription ?: return
        if (about.timestamp <= seen) return
        seen = about.timestamp
        val picture = about.hasMimeType("image/*")
        if (!picture && !about.hasMimeType("text/*")) return
        // Set by password managers. The name is only a constant from Android 13, but older ones use it too.
        if (about.extras?.getBoolean(SENSITIVE) == true) return
        val item = manager.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0) ?: return
        val uri = item.uri
        if (!item.text.isNullOrEmpty()) sync.copiedOnPhone(item.text.toString())
        else if (picture && uri != null && !pictures.isOurs(uri)) {
            sync.pictureCopied()
            toSend.trySend(Found.Picture(uri))
        }
    }

    private companion object {
        const val LABEL = "From the PC"
        const val RECENT_MS = 5 * 60_000L
        const val SENSITIVE = "android.content.extra.IS_SENSITIVE"
    }
}

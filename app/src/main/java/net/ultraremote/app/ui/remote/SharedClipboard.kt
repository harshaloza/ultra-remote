package net.ultraremote.app.ui.remote

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import kotlinx.coroutines.flow.Flow
import net.ultraremote.app.clipboard.ClipboardSync

/**
 * Keeps the phone's and the PC's copied text the same during a session. Android lets an app use the
 * clipboard only while it is in front, so text copied elsewhere crosses when the user comes back.
 */
@Composable
fun SharedClipboard(copiedOnPc: Flow<String>, send: (String) -> Unit) {
    val context = LocalContext.current
    val inFront = LocalWindowInfo.current.isWindowFocused
    val phone = remember { PhoneClipboard(context, send) }
    DisposableEffect(inFront) {
        if (inFront) phone.start()
        onDispose { phone.stop() }
    }
    LaunchedEffect(inFront) {
        if (inFront) copiedOnPc.collect(phone.sync::copiedOnPc)
    }
}

private class PhoneClipboard(context: Context, send: (String) -> Unit) {
    private val manager = context.getSystemService(ClipboardManager::class.java)
    private val listener = ClipboardManager.OnPrimaryClipChangedListener { check() }
    /** When the clip we last looked at was copied. Text copied long before connecting stays private. */
    private var seen = System.currentTimeMillis() - RECENT_MS

    val sync = ClipboardSync(toPc = send, toPhone = { text ->
        runCatching { manager.setPrimaryClip(ClipData.newPlainText("From the PC", text)) }
    })

    fun start() {
        manager.addPrimaryClipChangedListener(listener)
        check()
    }

    fun stop() = manager.removePrimaryClipChangedListener(listener)

    private fun check() {
        // Reading the description, unlike the text, doesn't make Android show its "pasted" notice.
        val about = manager.primaryClipDescription ?: return
        if (about.timestamp <= seen) return
        seen = about.timestamp
        if (!about.hasMimeType("text/*")) return
        // Set by password managers. The name is only a constant from Android 13, but older ones use it too.
        if (about.extras?.getBoolean(SENSITIVE) == true) return
        val text = manager.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text ?: return
        sync.copiedOnPhone(text.toString())
    }

    private companion object {
        const val RECENT_MS = 5 * 60_000L
        const val SENSITIVE = "android.content.extra.IS_SENSITIVE"
    }
}

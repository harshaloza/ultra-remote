package net.ultraremote.app.shortcut

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import net.ultraremote.app.MainActivity
import net.ultraremote.app.R
import net.ultraremote.app.domain.model.RecentConnection
import net.ultraremote.app.ui.connect.groupedId

/**
 * Icons on the phone's home screen that open the app at one PC. They hold only its ID and name.
 *
 * Any app can send the same intent, so it never connects by itself: the PC has to be in the user's
 * list, and the user still gives the password or a fingerprint.
 */
class PcShortcuts(private val context: Context) {
    private val manager: ShortcutManager? = context.getSystemService(ShortcutManager::class.java)

    /** Some home screens don't take shortcuts from apps. */
    val supported: Boolean get() = runCatching { manager?.isRequestPinShortcutSupported }.getOrNull() == true

    /** Android then asks the user. @return false when it can't. */
    fun add(pc: RecentConnection): Boolean = runCatching { manager?.requestPinShortcut(shortcut(pc), null) }.getOrNull() == true

    /** Renames the icons of renamed PCs, and switches off those of PCs no longer in the list. */
    fun update(pcs: List<RecentConnection>) {
        runCatching {
            val m = manager ?: return
            val listed = pcs.associateBy { PREFIX + it.partnerId }
            val (known, gone) = m.pinnedShortcuts.partition { it.id in listed }
            val back = known.filter { !it.isEnabled }.map { it.id }
            if (back.isNotEmpty()) m.enableShortcuts(back)
            val renamed = known.mapNotNull { old -> listed[old.id]?.takeIf { label(it) != old.shortLabel?.toString() } }
            if (renamed.isNotEmpty()) m.updateShortcuts(renamed.map(::shortcut))
            val stale = gone.filter { it.isEnabled }.map { it.id }
            if (stale.isNotEmpty()) m.disableShortcuts(stale, "This PC is no longer in your list")
        }
    }

    private fun shortcut(pc: RecentConnection) = ShortcutInfo.Builder(context, PREFIX + pc.partnerId)
        .setShortLabel(label(pc))
        .setIcon(Icon.createWithResource(context, R.mipmap.ic_pc))
        // Goes back to the running app instead of opening it a second time over a session.
        .setIntent(
            Intent(context, MainActivity::class.java).setAction(ACTION).putExtra(PC, pc.partnerId)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        )
        .build()

    private fun label(pc: RecentConnection) = pc.alias.ifBlank { groupedId(pc.partnerId) }

    companion object {
        private const val ACTION = "net.ultraremote.app.OPEN_PC"
        private const val PC = "pc"
        private const val PREFIX = "pc-"

        /** The ID of the PC whose icon was tapped, or null when the app was opened another way. */
        fun tapped(intent: Intent?): String? = intent
            // Opening the app from the recent apps repeats the intent it was started with.
            ?.takeIf { it.action == ACTION && it.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0 }
            ?.runCatching { getStringExtra(PC) }?.getOrNull()?.takeIf(String::isNotBlank)
    }
}

package net.ultraremote.app.protocol.rustdesk

import net.ultraremote.app.proto.BackNotification.PrivacyModeState
import net.ultraremote.app.proto.PeerInfo

/** RustDesk's "privacy mode": a cover over the PC's screens, which also blocks its own keyboard and mouse. */
object PrivacyScreen {

    /**
     * The kinds that only lay a cover over the screens. The third kind switches the real screens off
     * and a pretend one on, which can leave a PC without a picture when it goes wrong, so it isn't used.
     */
    private val COVERS = listOf("privacy_mode_impl_exclude_from_capture", "privacy_mode_impl_mag")

    /** How to ask this PC for it, or null when it can't. */
    fun keyFor(pc: PeerInfo): String? =
        if (!pc.features.privacyMode) null else COVERS.firstOrNull { "\"$it\"" in pc.platformAdditions }

    /** Login answer while someone's cover is on, also our own from before the connection was lost. */
    const val IN_USE = "Someone turns on privacy mode, exit"

    /** @param on null when the answer doesn't change it. */
    data class News(val on: Boolean?, val text: String)

    /** What the PC's answer means, or null for one that says nothing. */
    fun news(state: PrivacyModeState, details: String): News? {
        val why = details.trim().trimEnd('.').let { if (it.isEmpty()) "" else ": $it" }
        return when (state) {
            PrivacyModeState.PrvOnSucceeded -> News(true, "The PC's screen is covered. Someone there can end it with Ctrl + P.")
            PrivacyModeState.PrvOffSucceeded -> News(false, "The PC's screen can be seen again")
            PrivacyModeState.PrvOffByPeer -> News(false, "Someone at the PC ended the privacy screen. The PC's screen can be seen again.")
            PrivacyModeState.PrvOffUnknown -> News(false, "The privacy screen ended. The PC's screen can be seen again.")
            PrivacyModeState.PrvOnFailedDenied -> News(false, "The PC's settings don't allow the privacy screen")
            PrivacyModeState.PrvNotSupported -> News(false, "This PC can't cover its screen")
            PrivacyModeState.PrvOnFailed, PrivacyModeState.PrvOnFailedPlugin -> News(false, "The PC couldn't cover its screen$why")
            PrivacyModeState.PrvOffFailed -> News(null, "The PC couldn't end the privacy screen$why")
            PrivacyModeState.PrvOnByOther -> News(false, "Someone else covered the PC's screen")
            else -> null
        }
    }
}

package net.ultraremote.app.connection

import net.ultraremote.app.transport.WebAddress
import java.net.URLDecoder
import java.util.Base64

/**
 * What the PC program's "Set up a phone" code holds: the user's server, the PC's ID, perhaps a pass that the PC
 * accepts once, for two minutes, and perhaps the server's web address. The PC's password is never in it.
 * Its text is `ultraremote:setup?v=1&id=..&host=..&key=..&pass=..&web=..&gate=..`. No link opens the app with it, so only a code the user scans counts.
 */
class SetupCode(val host: String, val key: String, val partnerId: String, val pass: String = "", val web: WebAddress? = null) {
    companion object {
        private const val START = "ultraremote:setup?"
        private val HOST = Regex("[A-Za-z0-9]([A-Za-z0-9.-]{0,251}[A-Za-z0-9])?")
        private val ID = Regex("[A-Za-z0-9_-]{6,32}")

        /** Null for every code that isn't ours, or isn't complete. */
        fun read(text: String): SetupCode? {
            if (!text.startsWith(START) || text.length > 1000) return null
            val parts = runCatching {
                text.removePrefix(START).split('&').associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('=', ""), "UTF-8") }
            }.getOrNull() ?: return null
            val web = WebAddress.of(parts["web"].orEmpty(), parts["gate"].orEmpty())
            val code = SetupCode(parts["host"].orEmpty(), parts["key"].orEmpty(), parts["id"].orEmpty(), parts["pass"].orEmpty(), web)
            val rightKey = runCatching { Base64.getDecoder().decode(code.key).size == 32 }.getOrDefault(false)
            return code.takeIf { parts["v"] == "1" && rightKey && HOST.matches(it.host) && ID.matches(it.partnerId) }
        }
    }
}

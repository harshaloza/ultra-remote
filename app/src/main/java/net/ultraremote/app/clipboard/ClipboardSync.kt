package net.ultraremote.app.clipboard

/**
 * Decides which copied text crosses between phone and PC. Text that just came from one side is
 * never sent back to it. Use from the main thread only. Copied text is private: never log it.
 */
class ClipboardSync(
    private val toPc: (String) -> Unit,
    private val toPhone: (String) -> Unit,
) {
    private var last: String? = null

    fun copiedOnPhone(text: String) {
        if (text.isEmpty() || text == last) return
        last = text
        toPc(text)
    }

    fun copiedOnPc(text: String) {
        val clean = text.replace("\r\n", "\n") // Windows line ends
        // Android refuses (and can crash on) very large clipboard text.
        if (clean.isEmpty() || clean == last || clean.length > MAX_CHARS) return
        last = clean
        toPhone(clean)
    }

    /** A picture took the place of the last text, so that text may cross again. */
    fun pictureCopied() { last = null }

    companion object {
        const val MAX_CHARS = 200_000
    }
}

package net.ultraremote.app.input

/**
 * How the arrow and scrolling answer to the fingers.
 * @param arrow how far the arrow goes on the trackpad, as a place in [GAINS]. Direct touch doesn't use it.
 * @param scroll how far two fingers scroll, likewise.
 * @param reversed fingers moving up scroll up, instead of moving the page up.
 */
data class PointerFeel(val arrow: Int = NORMAL, val scroll: Int = NORMAL, val reversed: Boolean = false) {
    val arrowGain get() = GAINS[arrow.coerceIn(GAINS.indices)]
    val scrollGain get() = GAINS[scroll.coerceIn(GAINS.indices)]

    companion object {
        const val NORMAL = 3
        val GAINS = listOf(0.4f, 0.6f, 0.8f, 1f, 1.35f, 1.8f, 2.5f)
    }
}

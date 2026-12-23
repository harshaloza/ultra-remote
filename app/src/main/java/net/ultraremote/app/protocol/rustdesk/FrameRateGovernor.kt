package net.ultraremote.app.protocol.rustdesk

/**
 * Picks the frame rate limit to ask the host for on mobile data.
 *
 * The host reports about once a second how long its last probe took to come back. The probe queues
 * behind the video, so a delay well above the usual one means the link is getting more than it can
 * carry. The limit then goes down a step; it goes up again only after a run of good reports during
 * which the picture was really moving, because a still screen says nothing about the link. A rate
 * that fails soon after being tried is retried less and less often, so the picture doesn't bounce.
 *
 * Not thread-safe: use from the session's read loop only.
 */
class FrameRateGovernor {
    private var level = LEVELS.indexOf(START_FPS)
    val fps: Int get() = LEVELS[level]

    private val recent = ArrayDeque<Int>()
    private var bad = 0
    private var good = 0
    private var goodNeeded = MIN_GOOD
    private var settling = 0
    private var sinceRaise = Int.MAX_VALUE

    /**
     * @param delayMs the host's latest probe delay; 0 means it has none yet
     * @param frames  video frames received since the previous report
     * @return the new limit when it changed, otherwise null
     */
    fun onReport(delayMs: Int, frames: Int): Int? {
        if (delayMs <= 0) return null
        recent.addLast(delayMs)
        if (recent.size > BASELINE_WINDOW) recent.removeFirst()
        val excess = delayMs - recent.min()
        if (sinceRaise < Int.MAX_VALUE) sinceRaise++

        if (excess >= BAD_MS) {
            good = 0
            // Right after a step down the queue is still draining; don't punish the new rate for it.
            if (settling > 0 && excess < SEVERE_MS) { settling--; return null }
            bad++
            return if (bad >= 2 || excess >= SEVERE_MS) lower(if (excess >= SEVERE_MS) 2 else 1) else null
        }
        bad = 0
        settling = 0
        if (sinceRaise == PROVEN_AFTER) goodNeeded = MIN_GOOD
        if (excess < GOOD_MS && frames * 2 >= fps) good++
        if (good < goodNeeded || level == LEVELS.lastIndex) return null
        good = 0
        sinceRaise = 0
        level++
        return fps
    }

    private fun lower(steps: Int): Int? {
        bad = 0
        settling = SETTLE_REPORTS
        if (sinceRaise < PROVEN_AFTER) goodNeeded = minOf(goodNeeded * 2, MAX_GOOD)
        sinceRaise = Int.MAX_VALUE
        if (level == 0) return null
        level = maxOf(0, level - steps)
        return fps
    }

    companion object {
        const val START_FPS = 20
        private val LEVELS = listOf(10, 15, 20, 25, 30)
        private const val BASELINE_WINDOW = 20
        private const val GOOD_MS = 100
        private const val BAD_MS = 150
        private const val SEVERE_MS = 1_000
        private const val MIN_GOOD = 5
        private const val MAX_GOOD = 60
        private const val SETTLE_REPORTS = 2
        private const val PROVEN_AFTER = 20
    }
}

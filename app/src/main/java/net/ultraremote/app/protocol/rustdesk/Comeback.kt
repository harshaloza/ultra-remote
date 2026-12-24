package net.ultraremote.app.protocol.rustdesk

/**
 * Decides when to try again after a running session loses its connection.
 *
 * The PC remembers a session for 30 seconds. Coming back within that time needs no new one-time
 * password or two-factor code, so the first tries follow each other quickly.
 */
class Comeback(private val now: () -> Long) {
    private var signedInAt: Long? = null
    private var lostAt: Long? = null
    private var tries = 0

    /** True from the loss of a running session until it is back. */
    val underWay get() = lostAt != null && signedInAt == null
    val running get() = signedInAt != null

    fun signedIn() { signedInAt = now() }

    /** Call when a running session drops, and when a try to come back fails halfway. */
    fun lost() {
        val since = signedInAt
        signedInAt = null
        // One that keeps dropping right after signing in must not go on forever.
        if (lostAt == null || (since != null && now() - since >= STEADY_MS)) {
            lostAt = now()
            tries = 0
        }
    }

    /** How long to wait before the next try, or null when it is time to give up. */
    fun nextPause(): Long? {
        val lost = lostAt ?: return null
        val pause = PAUSES_MS.getOrElse(tries++) { PAUSES_MS.last() }
        return pause.takeIf { now() - lost + it <= LIMIT_MS }
    }

    companion object {
        private val PAUSES_MS = listOf(300L, 1_000L, 2_000L, 3_000L, 5_000L)
        private const val STEADY_MS = 10_000L
        const val LIMIT_MS = 120_000L

        /** The PC sends something every second, so a silence this long means the connection is dead. */
        const val SILENCE_MS = 10_000
    }
}

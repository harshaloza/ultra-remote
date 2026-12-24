package net.ultraremote.app.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically

/** How things move. With animations switched off in Android's settings, Compose skips all of this. */
object Motion {
    /** Milliseconds to appear, to go away, and to answer a touch. */
    const val IN = 200
    const val OUT = 150
    const val PRESS = 120

    /** Fast at first, so that it answers at once. */
    val Out = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)

    /** For a screen over the session: it rises a little and goes back down. */
    val rise = fadeIn(tween(IN, easing = Out)) + slideInVertically(tween(IN, easing = Out)) { it / 16 }
    val sink = fadeOut(tween(OUT, easing = Out)) + slideOutVertically(tween(OUT, easing = Out)) { it / 16 }
}

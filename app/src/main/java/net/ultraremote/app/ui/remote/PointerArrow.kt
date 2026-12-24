package net.ultraremote.app.ui.remote

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.dp

/**
 * The PC's mouse pointer: the arrow of our logo, pointing at [tip]. It has a dark edge and a thin
 * light one around it, so it shows on every background.
 */
fun DrawScope.pointerArrow(tip: Offset) = translate(tip.x, tip.y) {
    val unit = SCALE.dp.toPx()
    val arrow = Path().apply {
        moveTo(0f, 0f)
        for ((x, y) in SHAPE) lineTo(x * unit, y * unit)
        close()
    }
    drawPath(arrow, Color.White, style = Stroke(4.dp.toPx(), join = StrokeJoin.Round))
    drawPath(arrow, EDGE, style = Stroke(2.5.dp.toPx(), join = StrokeJoin.Round))
    drawPath(arrow, GREEN)
}

/** The same outline as in ic_session. */
private val SHAPE = listOf(0f to 29.5f, 6.8f to 23.2f, 11.1f to 33.2f, 16.1f to 31f, 11.8f to 21.2f, 21f to 21.2f)
private const val SCALE = 0.6f
private val GREEN = Color(0xFF6FD8C8)
private val EDGE = Color(0xFF06302A)

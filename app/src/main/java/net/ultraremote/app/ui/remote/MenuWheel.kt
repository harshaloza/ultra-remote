package net.ultraremote.app.ui.remote

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Where the button rests: at the left or right side, and how far down (0 is the highest place, 1 the lowest). */
data class ButtonPlace(val right: Boolean, val down: Float) {
    /** @param room how much the middle of the button keeps free above and below it, for the wheel. */
    fun middle(area: Size, fromSide: Float, room: Float) = Offset(
        if (right) area.width - fromSide else fromSide,
        room + down * (area.height - 2 * room).coerceAtLeast(0f),
    )

    companion object {
        /** The nearest place to rest for a button let go with its middle at [at]. */
        fun near(at: Offset, area: Size, room: Float) = ButtonPlace(
            right = at.x > area.width / 2,
            down = ((at.y - room) / (area.height - 2 * room).coerceAtLeast(1f)).coerceIn(0f, 1f),
        )
    }
}

/** A piece of a ring. Angles are in degrees: -90 is straight up, 0 points into the screen, 90 is straight down. */
data class Slice(val from: Float, val sweep: Float, val inner: Float, val outer: Float) {
    val mid get() = from + sweep / 2
}

/** What the finger is on: a slice of the first ring, or [child] of it in the second. */
data class Target(val item: Int, val child: Int? = null)

/**
 * A half circle of choices around the button, opening into the screen. A choice may have a second ring.
 * Near the top or bottom there is no room for half a circle: it becomes a narrower, larger arc.
 *
 * @param unit pixels per dp, already made smaller when the screen is low.
 */
class MenuWheel(val middle: Offset, private val right: Boolean, private val area: Size, private val unit: Float, private val children: List<Int>) {
    private val edge = radius()
    private val inner = edge - (OUTER - INNER) * unit
    private val outer = edge + (OUTER_SECOND - OUTER) * unit
    private val top = highest(edge)
    private val bottom = lowest(edge)

    val first = children.indices.map { Slice(top + it * (bottom - top) / children.size, (bottom - top) / children.size, inner, edge) }

    /** How far up and down a ring with this radius stays on screen. */
    private fun highest(radius: Float) = -degrees(asin((middle.y / radius).coerceIn(0f, 1f)))
    private fun lowest(radius: Float) = degrees(asin(((area.height - middle.y) / radius).coerceIn(0f, 1f)))

    /** The smallest first ring whose choices are as wide as in a half circle, or else the one with the widest. */
    private fun radius(): Float {
        val half = (OUTER - INNER) / 2 * unit
        fun width(radius: Float) = (radius - half) * (lowest(radius) - highest(radius))
        val sizes = (0..60).map { (OUTER + it * 2) * unit }
        val wanted = width(sizes.first()).coerceAtLeast((sizes.first() - half) * 180) * 0.97f
        return sizes.firstOrNull { width(it) >= wanted } ?: sizes.maxBy(::width)
    }

    /** The second ring of a choice: next to it, and turned as far as needed to stay on screen. */
    fun second(item: Int): List<Slice> {
        val n = children[item]
        if (n == 0) return emptyList()
        val highest = highest(outer)
        val lowest = lowest(outer)
        val sweep = minOf(CHILD_SWEEP * OUTER_SECOND * unit / outer, (lowest - highest) / n)
        val from = (first[item].mid - n * sweep / 2).coerceIn(highest, (lowest - n * sweep).coerceAtLeast(highest))
        return List(n) { Slice(from + it * sweep, sweep, edge, outer) }
    }

    fun point(angle: Float, radius: Float): Offset {
        val a = angle * PI.toFloat() / 180
        return middle + Offset(cos(a) * radius * if (right) -1 else 1, sin(a) * radius)
    }

    fun center(slice: Slice) = point(slice.mid, (slice.inner + slice.outer) / 2)

    /** @param opened the choice whose second ring is showing. */
    fun at(p: Offset, opened: Int?): Target? {
        val x = if (right) middle.x - p.x else p.x - middle.x
        val y = p.y - middle.y
        val radius = hypot(x, y)
        // A little behind the button still counts, because the finger may be at the screen's edge.
        val angle = degrees(atan2(y, x)).takeIf { it > top - 20 && it < bottom + 20 } ?: return null
        if (radius < inner) return null
        if (opened != null && children[opened] > 0 && radius >= edge) {
            if (radius > outer + SPARE * unit) return null
            val within = angle.coerceIn(highest(outer) + 0.1f, lowest(outer) - 0.1f)
            return second(opened).indexOfFirst { within >= it.from && within < it.from + it.sweep }.takeIf { it >= 0 }?.let { Target(opened, it) }
        }
        if (radius > edge + SPARE * unit) return null
        return Target(((angle - top) / (bottom - top) * children.size).toInt().coerceIn(children.indices))
    }

    private fun degrees(a: Float) = a * 180 / PI.toFloat()

    companion object {
        const val INNER = 60f
        const val OUTER = 156f
        const val OUTER_SECOND = 238f
        private const val CHILD_SWEEP = 18f
        private const val SPARE = 40f
        private const val LOW = 340f

        /** What the button's middle keeps free above and below: on a very low screen it stays near the middle. */
        fun room(height: Float, density: Float, fromEdge: Float) =
            if (height >= LOW * density) fromEdge else minOf((OUTER + 4) * scale(height, density) * density, height / 2)

        /** How large the wheel can be: 1 for its full size. */
        fun scale(height: Float, density: Float) = (height / (2 * (OUTER + 4) * density)).coerceIn(0.4f, 1f)
    }
}

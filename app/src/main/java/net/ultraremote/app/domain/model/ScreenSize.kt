package net.ultraremote.app.domain.model

import kotlin.math.abs

/** A size (resolution) that one of the PC's screens can have. */
data class ScreenSize(val width: Int, val height: Int) {
    override fun toString() = "$width × $height"

    private fun hasShapeOf(o: ScreenSize) = abs(width.toFloat() / height - o.width.toFloat() / o.height) < 0.02f

    companion object {
        /** Windows' own windows don't fit on anything smaller. */
        private const val SMALLEST = 600

        /**
         * The sizes worth offering, largest first: those in the shape of the screen, which fill it, and
         * the others, which get black edges or look stretched on the PC.
         */
        fun choices(all: List<ScreenSize>, normal: ScreenSize?): Pair<List<ScreenSize>, List<ScreenSize>> {
            val useful = (all + listOfNotNull(normal)).distinct().filter { minOf(it.width, it.height) >= SMALLEST }
                .sortedWith(compareByDescending<ScreenSize> { it.width.toLong() * it.height }.thenByDescending { it.width })
            val shape = normal ?: useful.firstOrNull() ?: return Pair(emptyList(), emptyList())
            return useful.partition { it.hasShapeOf(shape) }
        }
    }
}

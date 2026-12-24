package net.ultraremote.app.ui.remote

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size

/** Where the remote picture sits inside the touch area, and how big the remote screen is. */
data class PictureFrame(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
    val remoteWidth: Int,
    val remoteHeight: Int,
) {
    /** Remote pixels per phone pixel. */
    val scale get() = remoteWidth / width

    fun toRemote(p: Offset) = Offset(
        ((p.x - left) * scale).coerceIn(0f, remoteWidth - 1f),
        ((p.y - top) * scale).coerceIn(0f, remoteHeight - 1f),
    )

    fun toPhone(x: Float, y: Float) = Offset(left + x / scale, top + y / scale)

    fun contains(p: Offset) = p.x in left..(left + width) && p.y in top..(top + height)
}

/** Which part of the remote screen is shown, and how large. */
class Viewport {
    /** @param visible the area for the picture that isn't hidden by the phone keyboard. */
    private data class Bounds(val visible: Size, val fit: Float, val remoteWidth: Int, val remoteHeight: Int, val atTop: Boolean)

    private var bounds by mutableStateOf(Bounds(Size(1f, 1f), 1f, 1, 1, false))
    private var zoom by mutableStateOf(1f)
    /** The remote point wanted in the middle; null for the middle of the remote screen. */
    private var center by mutableStateOf<Offset?>(null)

    /**
     * @param covered pixels at the bottom hidden by the phone keyboard.
     * @param atTop a picture lower than the area goes to its top, so it stays put when the keyboard opens.
     */
    fun resize(area: Size, covered: Float, remoteWidth: Int, remoteHeight: Int, atTop: Boolean = false) {
        bounds = Bounds(
            visible = Size(area.width, (area.height - covered).coerceAtLeast(1f)),
            fit = minOf(area.width / remoteWidth, area.height / remoteHeight),
            remoteWidth, remoteHeight, atTop,
        )
    }

    val frame: PictureFrame
        get() = bounds.run {
            val s = fit * zoom
            val c = center ?: Offset(remoteWidth / 2f, remoteHeight / 2f)
            PictureFrame(
                left = place(visible.width, remoteWidth * s, c.x * s),
                top = if (atTop && remoteHeight * s <= visible.height) 0f else place(visible.height, remoteHeight * s, c.y * s),
                width = remoteWidth * s,
                height = remoteHeight * s,
                remoteWidth, remoteHeight,
            )
        }

    /** Fingers moved from around [from] to around [to] and spread by [factor]; the picture sticks to them. */
    fun pinch(from: Offset, to: Offset, factor: Float) {
        val old = frame
        val newZoom = (zoom * factor).coerceIn(1f, MAX_ZOOM)
        val grow = newZoom / zoom
        zoom = newZoom
        moveTo(to.x - (from.x - old.left) * grow, to.y - (from.y - old.top) * grow)
    }

    /** Move the picture just enough to keep a remote point comfortably in view. */
    fun reveal(x: Float, y: Float) {
        val f = frame
        val p = f.toPhone(x, y)
        val v = bounds.visible
        val mx = v.width * MARGIN
        val my = v.height * MARGIN
        moveTo(f.left + p.x.coerceIn(mx, v.width - mx) - p.x, f.top + p.y.coerceIn(my, v.height - my) - p.y)
    }

    /** Whether there is more picture beyond the edge that [p] is within [edge] of. */
    fun canPush(p: Offset, edge: Float) = pushed(p, edge, 1f) != Offset.Zero

    /** Moves the picture by [step], to show more of it at the edge where [p] is. */
    fun push(p: Offset, edge: Float, step: Float) {
        val by = pushed(p, edge, step)
        val f = frame
        if (by != Offset.Zero) moveTo(f.left + by.x, f.top + by.y)
    }

    private fun pushed(p: Offset, edge: Float, step: Float): Offset {
        val f = frame
        fun along(at: Float, start: Float, size: Float, room: Float): Float {
            val before = -start
            val after = start + size - room
            // Less than a pixel is only rounding.
            return if (at < edge && before > 1f) minOf(step, before) else if (at > room - edge && after > 1f) -minOf(step, after) else 0f
        }
        return Offset(along(p.x, f.left, f.width, bounds.visible.width), along(p.y, f.top, f.height, bounds.visible.height))
    }

    private fun moveTo(left: Float, top: Float) = bounds.run {
        val s = fit * zoom
        center = Offset((visible.width / 2 - left) / s, (visible.height / 2 - top) / s)
    }

    /** Centre a picture that fits; otherwise put [middle] in the middle without showing empty edges. */
    private fun place(room: Float, size: Float, middle: Float): Float =
        if (size <= room) (room - size) / 2 else (room / 2 - middle).coerceIn(room - size, 0f)

    private companion object {
        const val MAX_ZOOM = 5f
        const val MARGIN = 0.2f
    }
}

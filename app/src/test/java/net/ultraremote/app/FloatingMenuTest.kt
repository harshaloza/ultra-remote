package net.ultraremote.app

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import net.ultraremote.app.ui.remote.ButtonPlace
import net.ultraremote.app.ui.remote.menuRows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FloatingMenuTest {
    private val button = 56f
    private val row = Size(164f, 50f)
    private val screens = listOf(Size(411f, 842f), Size(842f, 387f), Size(411f, 420f), Size(842f, 180f))

    @Test fun every_row_is_on_screen_beside_the_button() {
        for (area in screens) for (right in listOf(true, false)) for (down in listOf(0f, 0.5f, 1f)) {
            val b = Rect(ButtonPlace(right, down).on(area, button, 8f), Size(button, button))
            val rows = menuRows(7, area, b, row)
            val all = Rect(Offset.Zero, area).inflate(0.01f)
            assertTrue("$area", rows.all { all.contains(it.topLeft) && it.right <= all.right && it.bottom <= all.bottom })
            assertFalse("$area", rows.any { it.overlaps(b.deflate(0.01f)) })
            for (i in rows.indices) for (j in 0 until i) assertFalse(rows[i].deflate(0.01f).overlaps(rows[j]))
        }
    }

    @Test fun the_button_rests_at_the_nearest_side() {
        val area = Size(400f, 800f)
        assertEquals(ButtonPlace(false, 0f), ButtonPlace.near(Offset(100f, 0f), area, button, 8f))
        assertEquals(ButtonPlace(true, 1f), ButtonPlace.near(Offset(300f, 790f), area, button, 8f))
        val there = ButtonPlace(true, 0.3f)
        assertEquals(0.3f, ButtonPlace.near(there.on(area, button, 8f), area, button, 8f).down, 0.001f)
    }
}

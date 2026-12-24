package net.ultraremote.app

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import net.ultraremote.app.ui.remote.ButtonPlace
import net.ultraremote.app.ui.remote.MenuWheel
import net.ultraremote.app.ui.remote.Target
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FloatingMenuTest {
    private val children = listOf(7, 4, 0, 0, 0, 6, 0)

    /** Upright, sideways, and both with the phone keyboard open. */
    private fun everywhere(check: (Size, MenuWheel) -> Unit) {
        for (area in listOf(Size(411f, 842f), Size(842f, 387f), Size(411f, 470f), Size(842f, 180f)))
            for (right in listOf(true, false)) for (down in listOf(0f, 0.5f, 1f)) {
                val unit = MenuWheel.scale(area.height, 1f)
                val room = MenuWheel.room(area.height, 1f, 36f)
                check(area, MenuWheel(ButtonPlace(right, down).middle(area, 36f, room), right, area, unit, children))
            }
    }

    @Test fun every_choice_is_on_screen_and_found_where_it_is_drawn() = everywhere { area, wheel ->
        fun Offset.inside() = x > 0 && x < area.width && y > 0 && y < area.height
        children.indices.forEach { i ->
            val c = wheel.center(wheel.first[i])
            assertTrue("$area $i $c", c.inside())
            assertEquals(Target(i), wheel.at(c, null))
            assertEquals(Target(i), wheel.at(c, (i + 1) % 7)) // also while another one's second ring shows
            wheel.second(i).forEachIndexed { j, s ->
                assertTrue("$area $i/$j", wheel.center(s).inside())
                assertEquals(Target(i, j), wheel.at(wheel.center(s), i))
            }
            assertEquals(children[i], wheel.second(i).size)
        }
    }

    @Test fun choices_are_never_too_narrow_for_a_finger() = everywhere { area, wheel ->
        if (area.height > 340) wheel.first.forEach {
            val width = it.sweep * Math.PI / 180 * (it.inner + it.outer) / 2
            assertTrue("$area ${wheel.middle} $width", width > 42)
        }
    }

    @Test fun the_button_itself_and_far_away_choose_nothing() = everywhere { _, wheel ->
        assertNull(wheel.at(wheel.middle, null))
        assertNull(wheel.at(wheel.middle, 0))
        assertNull(wheel.at(wheel.point(0f, 700f), null))
        assertNull(wheel.at(wheel.point(180f, 100f), null))
    }

    @Test fun the_button_rests_at_the_nearest_side() {
        val area = Size(400f, 800f)
        assertEquals(ButtonPlace(false, 0f), ButtonPlace.near(Offset(100f, 0f), area, 160f))
        assertEquals(ButtonPlace(true, 1f), ButtonPlace.near(Offset(300f, 790f), area, 160f))
        assertEquals(0.3f, ButtonPlace.near(ButtonPlace(true, 0.3f).middle(area, 36f, 160f), area, 160f).down, 0.001f)
    }
}

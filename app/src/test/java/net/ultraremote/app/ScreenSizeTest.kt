package net.ultraremote.app

import net.ultraremote.app.domain.model.ScreenSize
import org.junit.Assert.assertEquals
import org.junit.Test

class ScreenSizeTest {
    private fun s(w: Int, h: Int) = ScreenSize(w, h)

    @Test fun sizes_in_the_shape_of_the_screen_come_first_and_largest() {
        val all = listOf(s(640, 480), s(800, 600), s(1024, 768), s(1280, 720), s(1366, 768), s(1920, 1080), s(1280, 720))
        val (fitting, others) = ScreenSize.choices(all, s(1920, 1080))
        assertEquals(listOf(s(1920, 1080), s(1366, 768), s(1280, 720)), fitting)
        assertEquals(listOf(s(1024, 768), s(800, 600)), others)
    }

    @Test fun the_normal_size_is_always_offered() {
        assertEquals(s(2560, 1080), ScreenSize.choices(listOf(s(1280, 720)), s(2560, 1080)).first.first())
    }

    @Test fun upright_and_unknown_screens_work_too() {
        assertEquals(listOf(s(1080, 1920), s(720, 1280)), ScreenSize.choices(listOf(s(720, 1280), s(1080, 1920)), s(1080, 1920)).first)
        assertEquals(emptyList<ScreenSize>(), ScreenSize.choices(emptyList(), null).first)
        assertEquals(listOf(s(1280, 720)), ScreenSize.choices(listOf(s(1280, 720)), null).first)
    }
}

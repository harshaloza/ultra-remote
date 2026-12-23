package net.ultraremote.app

import net.ultraremote.app.domain.model.RemoteDisplay
import net.ultraremote.app.input.InputEvent
import net.ultraremote.app.input.RemoteKey
import net.ultraremote.app.proto.ControlKey
import net.ultraremote.app.proto.DisplayInfo
import net.ultraremote.app.proto.PeerInfo
import net.ultraremote.app.protocol.rustdesk.InputMapper
import net.ultraremote.app.protocol.rustdesk.RustDeskSession
import net.ultraremote.app.ui.connect.groupedId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionMenuTest {

    private fun key(key: RemoteKey, vararg m: InputEvent.Modifier) =
        InputMapper.toMessage(InputEvent.Key(key, m.toSet()), 0, 0).keyEvent

    @Test fun lock_and_ctrl_alt_del_are_sent_once() {
        for ((ours, wire) in listOf(RemoteKey.LOCK_PC to ControlKey.LockScreen, RemoteKey.CTRL_ALT_DEL to ControlKey.CtrlAltDel)) {
            val e = key(ours)
            assertEquals(wire, e.controlKey)
            assertTrue(e.down)
            assertFalse("a press would make the host act twice", e.press)
        }
    }

    @Test fun task_manager_is_ctrl_shift_esc() {
        val e = key(RemoteKey.ESCAPE, InputEvent.Modifier.CTRL, InputEvent.Modifier.SHIFT)
        assertTrue(e.press)
        assertEquals(ControlKey.Escape, e.controlKey)
        assertEquals(setOf(ControlKey.Control, ControlKey.Shift), e.modifiersList.toSet())
    }

    @Test fun all_screens_are_listed_in_order() {
        val info = PeerInfo.newBuilder()
            .addDisplays(DisplayInfo.newBuilder().setWidth(1920).setHeight(1080))
            .addDisplays(DisplayInfo.newBuilder().setWidth(1280).setHeight(1024))
            .build()
        assertEquals(listOf(RemoteDisplay(1920, 1080), RemoteDisplay(1280, 1024)), RustDeskSession.displaysOf(info))
    }

    @Test fun ids_are_grouped_like_on_the_pc() {
        assertEquals("246 813 579", groupedId("246813579"))
        assertEquals("1 273 901 391", groupedId("1273901391"))
        assertEquals("my-pc", groupedId("my-pc"))
        assertEquals("12", groupedId("12"))
    }
}

package net.ultraremote.app

import net.ultraremote.app.ui.withoutMiddle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FileNameTest {
    private fun upTo(n: Int) = { s: String -> s.length <= n }

    @Test fun `a name that fits stays as it is`() = assertEquals("a.txt", withoutMiddle("a.txt", upTo(5)))

    @Test fun `a long name keeps its start and its end`() {
        assertEquals("Annual rep…on 11.pdf", withoutMiddle("Annual report for all lines, version 11.pdf", upTo(20)))
        assertEquals("Annual rep…on 12.pdf", withoutMiddle("Annual report for all lines, version 12.pdf", upTo(20)))
    }

    @Test fun `an emoji is never cut in half`() {
        val name = "\uD83D\uDE00".repeat(20)
        for (n in 1..39) {
            val s = withoutMiddle(name, upTo(n)).replace("…", "")
            assertTrue("$n", s.length % 2 == 0 && s.chunked(2).all { it == "\uD83D\uDE00" })
        }
    }

    @Test fun `no room at all`() = assertEquals("…", withoutMiddle("report.pdf") { false })
}

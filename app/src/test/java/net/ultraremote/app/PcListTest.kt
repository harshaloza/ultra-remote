package net.ultraremote.app

import net.ultraremote.app.data.inOrder
import net.ultraremote.app.data.limited
import net.ultraremote.app.data.matching
import net.ultraremote.app.domain.model.RecentConnection
import org.junit.Assert.assertEquals
import org.junit.Test

class PcListTest {
    private fun pc(id: String, used: Long, favourite: Boolean = false, name: String = "") = RecentConnection(id, name, used, favourite)
    private fun List<RecentConnection>.ids() = map { it.partnerId }

    @Test fun favourites_come_first_and_the_last_used_first() {
        val all = listOf(pc("a", 1, true), pc("b", 4), pc("c", 3, true), pc("d", 9))
        assertEquals(listOf("c", "a", "d", "b"), all.inOrder().ids())
    }

    @Test fun a_full_list_never_drops_a_favourite_or_the_pc_in_use() {
        val old = pc("old", 0, true)
        assertEquals(listOf("old", "9", "8"), (listOf(old) + (1L..9L).map { pc("$it", it) }).limited(3).ids())
        val all = (1L..5L).map { pc("f$it", it, true) }
        assertEquals(6, (all + pc("new", 9) + pc("older", 8)).limited(3).size)
        assertEquals("new", (all + pc("new", 9) + pc("older", 8)).limited(3).last().partnerId)
    }

    @Test fun search_finds_names_and_ids() {
        val all = listOf(pc("246813579", 1, name = "Office Laptop"), pc("123456789", 2, name = "Office"), pc("my-pc", 3))
        fun found(q: String) = all.matching(q).ids()
        assertEquals(all.ids(), found("  "))
        assertEquals(listOf("246813579"), found("laptop offic"))
        assertEquals(listOf("246813579"), found("246 81"))
        assertEquals(listOf("123456789"), found("OFF"))
        assertEquals(listOf("my-pc"), found("My-"))
        assertEquals(emptyList<String>(), found("office laptop"))
    }
}

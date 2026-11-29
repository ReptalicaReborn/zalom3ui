package com.zalom3ui.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class MyStickerIndexTest {
    private fun e(id: String, gif: Boolean = false) = MyStickerEntry(id, "$id.png", gif)
    private fun ids(i: MyStickerIndex) = i.items.map { it.id }

    @Test
    fun add_putsNewestFirstAndIgnoresKnownIds() {
        val i = MyStickerIndex().withAdded(e("a")).withAdded(e("b"))
        assertEquals(listOf("b", "a"), ids(i))
        assertSame(i, i.withAdded(e("a")))
    }

    @Test
    fun add_stopsWhenFull() {
        var i = MyStickerIndex()
        repeat(MyStickerIndex.MAX_ITEMS + 5) { i = i.withAdded(e("s$it")) }
        assertEquals(MyStickerIndex.MAX_ITEMS, i.items.size)
    }

    @Test
    fun remove_dropsOnlyThatOne() {
        val i = MyStickerIndex().withAdded(e("a")).withAdded(e("b")).without("a")
        assertEquals(listOf("b"), ids(i))
    }

    @Test
    fun move_swapsNeighboursAndKeepsEnds() {
        val i = MyStickerIndex().withAdded(e("c")).withAdded(e("b")).withAdded(e("a")) // a b c
        assertEquals(listOf("b", "a", "c"), ids(i.moved("a", 1)))
        assertEquals(listOf("a", "c", "b"), ids(i.moved("c", -1)))
        assertSame(i, i.moved("a", -1))
        assertSame(i, i.moved("c", 1))
        assertSame(i, i.moved("zzz", 1))
    }

    @Test
    fun json_roundTripsAndBadInputIsEmpty() {
        val i = MyStickerIndex().withAdded(e("a", gif = true)).withAdded(e("b"))
        assertEquals(i, MyStickerIndex.fromJson(i.toJson()))
        assertEquals(MyStickerIndex(), MyStickerIndex.fromJson(null))
        assertEquals(MyStickerIndex(), MyStickerIndex.fromJson("{nope"))
    }
}

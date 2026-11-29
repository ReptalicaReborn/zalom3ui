package com.zalom3ui.app.ui

import com.zalom3ui.app.data.StickerInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StickerBookTest {
    private fun s(id: Long) = StickerInfo(id, catId = 7, type = 3, url = "https://x/$id.png")

    @Test
    fun recent_isNewestFirstWithoutDuplicates() {
        val book = StickerBook().withRecent(s(1)).withRecent(s(2)).withRecent(s(1))
        assertEquals(listOf(1L, 2L), book.recent.map { it.id })
    }

    @Test
    fun recent_isCapped() {
        var book = StickerBook()
        for (i in 1L..40L) book = book.withRecent(s(i))
        assertEquals(StickerBook.MAX_RECENT, book.recent.size)
        assertEquals(40L, book.recent.first().id)
        assertEquals(17L, book.recent.last().id)
    }

    @Test
    fun favorite_togglesOnAndOff() {
        val on = StickerBook().withFavoriteToggled(s(1)).withFavoriteToggled(s(2))
        assertEquals(listOf(2L, 1L), on.favorites.map { it.id })
        assertTrue(on.isFavorite(1))
        val off = on.withFavoriteToggled(s(1))
        assertFalse(off.isFavorite(1))
        assertEquals(listOf(2L), off.favorites.map { it.id })
    }

    @Test
    fun clearRecent_keepsFavorites() {
        val book = StickerBook().withRecent(s(1)).withFavoriteToggled(s(2)).withoutRecent()
        assertTrue(book.recent.isEmpty())
        assertEquals(listOf(2L), book.favorites.map { it.id })
    }

    @Test
    fun json_roundTripsEverythingNeededToResend() {
        val book = StickerBook().withRecent(s(1)).withFavoriteToggled(s(2))
        assertEquals(book, StickerBook.fromJson(book.toJson()))
    }

    @Test
    fun json_badInputIsEmpty() {
        assertEquals(StickerBook(), StickerBook.fromJson(null))
        assertEquals(StickerBook(), StickerBook.fromJson(""))
        assertEquals(StickerBook(), StickerBook.fromJson("{oops"))
    }
}

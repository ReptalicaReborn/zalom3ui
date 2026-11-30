package com.zalom3ui.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatNotesTest {
    @Test
    fun blankNoteRemovesEntry() {
        val a = ChatNotesLogic.withNote(emptyMap(), "user:1", "owes 200k")
        assertEquals(mapOf("user:1" to "owes 200k"), a)
        assertEquals(emptyMap<String, String>(), ChatNotesLogic.withNote(a, "user:1", "  \n"))
    }

    @Test
    fun jsonRoundTripAndBadInput() {
        val m = mapOf("user:1" to "line1\nline2 \"quoted\"", "group:2" to "Địa chỉ")
        assertEquals(m, ChatNotesLogic.fromJson(ChatNotesLogic.toJson(m)))
        assertTrue(ChatNotesLogic.fromJson("{oops").isEmpty())
        assertTrue(ChatNotesLogic.fromJson(null).isEmpty())
    }

    @Test
    fun searchIgnoresCaseAndDiacritics() {
        assertTrue(ChatNotesLogic.matches("Giao hàng Đà Nẵng", foldForSearch("da nang")))
        assertFalse(ChatNotesLogic.matches("Giao hàng", foldForSearch("hue")))
        assertFalse(ChatNotesLogic.matches(null, foldForSearch("a")))
        assertFalse(ChatNotesLogic.matches("abc", ""))
    }
}

package com.zalom3ui.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class QuickReplyLogicTest {
    private val replies = listOf(
        QuickReply("bank", "Account 123 at Vietcombank"),
        QuickReply("ship", "Giao hàng trong 2 ngày"),
        QuickReply("baba", "Hello {name}"),
    )

    @Test fun tokenAtStartAndAfterSpace() {
        assertEquals(0 to "ba", QuickReplyLogic.slashTokenAt("/ba", 3))
        assertEquals(6 to "", QuickReplyLogic.slashTokenAt("hello /", 7))
        assertEquals(3 to "x", QuickReplyLogic.slashTokenAt("a\n /x", 5))
    }

    @Test fun tokenIgnoredInUrlsDatesAndAfterSpaceInQuery() {
        assertNull(QuickReplyLogic.slashTokenAt("http://x", 8))
        assertNull(QuickReplyLogic.slashTokenAt("1/2", 3))
        assertNull(QuickReplyLogic.slashTokenAt("/ba nk", 6))
        assertNull(QuickReplyLogic.slashTokenAt("/ba-", 4))
        assertNull(QuickReplyLogic.slashTokenAt("plain", 5))
        assertNull(QuickReplyLogic.slashTokenAt("/", 0))
    }

    @Test fun tokenUsesCursorNotEnd() {
        assertEquals(0 to "ba", QuickReplyLogic.slashTokenAt("/bank later", 3))
    }

    @Test fun filterPrefixFirstThenContainsAndText() {
        assertEquals(listOf("bank", "baba"), QuickReplyLogic.filter(replies, "ba").map { it.shortcut })
        assertEquals(listOf("ship"), QuickReplyLogic.filter(replies, "giao hang").map { it.shortcut })
        assertEquals(listOf("bank"), QuickReplyLogic.filter(replies, "vietcom").map { it.shortcut })
        assertEquals(3, QuickReplyLogic.filter(replies, "").size)
        assertEquals(0, QuickReplyLogic.filter(replies, "zzz").size)
    }

    @Test fun expandFillsKnownAndKeepsUnknown() {
        assertEquals(
            "Hi An, I'm Binh. 30/11 09:05 {x} {}",
            QuickReplyLogic.expand("Hi {name}, I'm {me}. {date} {time} {x} {}", "An", "Binh", "30/11", "09:05"),
        )
        assertEquals("Hi  .", QuickReplyLogic.expand("Hi {name} {ME}.", "", "", "d", "t"))
    }

    @Test fun validateShortcut() {
        assertNotNull(QuickReplyLogic.validateShortcut("", replies))
        assertNotNull(QuickReplyLogic.validateShortcut("a b", replies))
        assertNotNull(QuickReplyLogic.validateShortcut("a-b", replies))
        assertNotNull(QuickReplyLogic.validateShortcut("a".repeat(21), replies))
        assertEquals("Already used", QuickReplyLogic.validateShortcut("BANK", replies))
        assertNull(QuickReplyLogic.validateShortcut("bank", replies, ignoreIndex = 0))
        assertNull(QuickReplyLogic.validateShortcut("gia2", replies))
    }

    @Test fun moveReorders() {
        assertEquals(listOf("ship", "baba", "bank"), QuickReplyLogic.move(replies, 0, 2).map { it.shortcut })
        assertEquals(listOf("baba", "bank", "ship"), QuickReplyLogic.move(replies, 2, 0).map { it.shortcut })
        assertEquals(replies, QuickReplyLogic.move(replies, 0, 5))
        assertEquals(replies, QuickReplyLogic.move(replies, 1, 1))
    }

    @Test fun jsonRoundTripAndBadInput() {
        assertEquals(replies, QuickReplyLogic.fromJson(QuickReplyLogic.toJson(replies)))
        assertEquals(emptyList<QuickReply>(), QuickReplyLogic.fromJson("not json"))
        assertEquals(emptyList<QuickReply>(), QuickReplyLogic.fromJson(null))
    }
}

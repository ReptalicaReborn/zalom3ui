package com.zalom3ui.app

import com.zalom3ui.app.ui.AlertRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AlertRulesTest {
    @Test fun parsesLinesAndCommas() {
        assertEquals(listOf("lunch", "họp", "a b"), AlertRules.parseKeywords(" lunch,\nhọp ;\n\n a b ,LUNCH"))
    }

    @Test fun matchesIgnoringCaseAndDiacritics() {
        assertEquals("Đức", AlertRules.matchKeyword("hi duc, are you there?", listOf("Đức")))
        assertEquals("lunch", AlertRules.matchKeyword("LUNCH at 12", listOf("lunch")))
        assertEquals("họp", AlertRules.matchKeyword("mai hop nhe", listOf("họp")))
    }

    @Test fun wholeWordsOnly() {
        assertNull(AlertRules.matchKeyword("xin chào các bạn", listOf("an")))
        assertEquals("an", AlertRules.matchKeyword("an, com", listOf("an")))
        assertEquals("an", AlertRules.matchKeyword("ban an com", listOf("an")))
    }

    @Test fun phraseAndEmpty() {
        assertEquals("họp nhóm", AlertRules.matchKeyword("Mai họp nhóm nhé", listOf("họp nhóm")))
        assertNull(AlertRules.matchKeyword("", listOf("a")))
        assertNull(AlertRules.matchKeyword("text", emptyList()))
    }

    @Test fun reasonPrefersMentionAndRespectsSwitches() {
        val kw = listOf("lunch")
        assertEquals("Mentioned you", AlertRules.reason("lunch?", true, true, kw, true))
        assertEquals("Keyword: lunch", AlertRules.reason("lunch?", true, true, kw, false))
        assertEquals("Mentioned you", AlertRules.reason("hello", true, true, kw, true))
        assertNull(AlertRules.reason("hello", true, true, kw, false))
        assertNull(AlertRules.reason("lunch?", false, false, kw, true))
    }
}

package com.zalom3ui.app.ui

import com.zalom3ui.app.data.ChatMessage
import com.zalom3ui.app.data.ReactionSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomReactionsTest {
    private fun msg(vararg reactions: ReactionSummary) =
        ChatMessage(id = "1", threadId = "t", threadKind = "user", ts = 1L, text = "hi", reactions = reactions.toList())

    @Test
    fun picksFromTheCustomPickerAreCustomAndTrimmed() {
        assertEquals(ReactionRequest("🥳", custom = true), reactionRequest(msg(), "$CUSTOM_REACTION_PREFIX 🥳 "))
        assertEquals(ReactionRequest("lol", custom = true), reactionRequest(msg(), "${CUSTOM_REACTION_PREFIX}lol"))
    }

    @Test
    fun aReactionAlreadyOnTheMessageKeepsItsKind() {
        val m = msg(
            ReactionSummary(key = "heart", emoji = "❤️", count = 2),
            ReactionSummary(key = "lol", emoji = "lol", count = 1, mine = true),
        )
        // Zalo's own reactions have a word key; a custom one's key is its text.
        assertEquals(ReactionRequest("heart", custom = false), reactionRequest(m, "heart"))
        assertEquals(ReactionRequest("lol", custom = true), reactionRequest(m, "lol"))
        // A quick reaction nobody gave yet is one of Zalo's keys.
        assertEquals(ReactionRequest("wow", custom = false), reactionRequest(m, "wow"))
        assertTrue(isMyReaction(m, ReactionRequest("lol", custom = true)))
        assertFalse(isMyReaction(m, ReactionRequest("heart", custom = false)))
    }

    @Test
    fun typedReactionsAreTrimmedAndLimited() {
        assertEquals("🥳", cleanCustomReaction("  🥳 "))
        assertNull(cleanCustomReaction("   "))
        assertNull(cleanCustomReaction("a\nb"))
        assertEquals("x".repeat(MAX_CUSTOM_REACTION_CHARS), cleanCustomReaction("x".repeat(MAX_CUSTOM_REACTION_CHARS)))
        assertNull(cleanCustomReaction("x".repeat(MAX_CUSTOM_REACTION_CHARS + 1)))
        // Counted in characters, not UTF-16 units: 30 emoji fit.
        assertEquals(MAX_CUSTOM_REACTION_CHARS, cleanCustomReaction("😀".repeat(MAX_CUSTOM_REACTION_CHARS))!!.codePointCount(0, 60))
    }

    @Test
    fun recentCustomReactionsAreNewestFirstWithoutDuplicates() {
        var recent = emptyList<String>()
        for (icon in listOf("a", "b", "a")) recent = withRecentCustomReaction(recent, icon)
        assertEquals(listOf("a", "b"), recent)
        for (i in 0 until 20) recent = withRecentCustomReaction(recent, "r$i")
        assertEquals(MAX_RECENT_CUSTOM_REACTIONS, recent.size)
        assertEquals("r19", recent.first())
    }
}

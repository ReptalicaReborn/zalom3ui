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
        assertTrue(hasMyReactions(m))
        assertFalse(hasMyReactions(msg(ReactionSummary(key = "heart", emoji = "❤️", count = 2))))
        assertFalse(hasMyReactions(msg()))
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

    private fun r(key: String, count: Int, mine: Boolean = false, people: Int = 0, mineCount: Int = 0) =
        ReactionSummary(key = key, emoji = key, count = count, mine = mine, people = people, mineCount = mineCount)

    @Test
    fun fewReactionsAllGetAChip() {
        val list = listOf(r("a", 9), r("b", 3), r("c", 1))
        assertEquals(ReactionChips(list, 0), reactionChips(list))
        assertEquals(ReactionChips(emptyList(), 0), reactionChips(emptyList()))
    }

    @Test
    fun manyReactionsFoldIntoPlusN() {
        val list = (1..7).map { r("k$it", 10 - it) }
        val chips = reactionChips(list)
        assertEquals(list.take(MAX_REACTION_CHIPS), chips.shown)
        assertEquals(3, chips.more)
    }

    @Test
    fun oneOfMineIsNeverFoldedAway() {
        val list = (1..7).map { r("k$it", 10 - it, mine = it == 6) }
        val chips = reactionChips(list)
        assertEquals(MAX_REACTION_CHIPS, chips.shown.size)
        assertTrue(chips.shown.any { it.key == "k6" })
        // Still most given first.
        assertEquals(listOf("k1", "k2", "k3", "k6"), chips.shown.map { it.key })
        assertEquals(3, chips.more)
    }

    @Test
    fun chipAndSheetTexts() {
        assertEquals("❤️", reactionChipText(ReactionSummary("heart", "❤️", 1)))
        assertEquals("❤️ 4", reactionChipText(ReactionSummary("heart", "❤️", 4)))

        assertEquals("1 reaction", reactionDetailText(r("a", 1, people = 1)))
        // One person tapping three times is not "3 people".
        assertEquals("3 reactions", reactionDetailText(r("a", 3, people = 1)))
        assertEquals("4 reactions from 2 people", reactionDetailText(r("a", 4, people = 2)))
        // An older core sends no people count.
        assertEquals("2 reactions", reactionDetailText(r("a", 2)))
        assertEquals("2 reactions", reactionDetailText(r("a", 2, people = 2)))

        assertNull(reactionMineText(r("a", 2)))
        assertEquals("Includes yours", reactionMineText(r("a", 2, mine = true, mineCount = 1)))
        assertEquals("Includes yours", reactionMineText(r("a", 2, mine = true)))
        assertEquals("You gave it 3 times", reactionMineText(r("a", 5, mine = true, mineCount = 3)))
    }
}

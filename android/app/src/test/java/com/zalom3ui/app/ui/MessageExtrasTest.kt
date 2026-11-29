package com.zalom3ui.app.ui

import com.zalom3ui.app.data.Attachment
import com.zalom3ui.app.data.ChatMessage
import com.zalom3ui.app.data.ReactionSummary
import com.zalom3ui.app.data.SavedMessage
import com.zalom3ui.app.data.SavedStore
import com.zalom3ui.app.data.canDoubleTapReact
import com.zalom3ui.app.data.groupSavedByChat
import com.zalom3ui.app.data.hasMyHeart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageExtrasTest {
    private fun msg(id: String, text: String = "hi", thread: String = "1", kind: String = "user") =
        ChatMessage(id = id, threadId = thread, threadKind = kind, ts = 10, text = text, fromName = "An")

    @Test
    fun snapshotCopiesTheMessageAndItsAttachment() {
        val m = msg("m1").copy(
            attachment = Attachment(kind = "photo", title = "pic", thumb = "http://t", href = "http://full"),
        )
        val s = SavedMessage.from(m, "Family", now = 99)
        assertEquals("Family", s.chatName)
        assertEquals("photo", s.attachKind)
        assertEquals("http://t", s.attachThumb)
        assertEquals("http://full", s.attachUrl)
        assertEquals(99, s.savedAt)
    }

    @Test
    fun toggleSavesThenUnsaves() {
        val store = SavedStore()
        val s = SavedMessage.from(msg("m1"), "A", 1)
        assertTrue(store.toggle(s))
        assertTrue(store.isSaved("user", "1", "m1"))
        assertFalse(store.toggle(s))
        assertFalse(store.isSaved("user", "1", "m1"))
    }

    @Test
    fun sameIdInAnotherChatIsADifferentMessage() {
        val store = SavedStore()
        store.toggle(SavedMessage.from(msg("m1", thread = "1"), "A", 1))
        assertFalse(store.isSaved("user", "2", "m1"))
        assertFalse(store.isSaved("group", "1", "m1"))
    }

    @Test
    fun newestSavedFirstAndSurvivesJson() {
        val store = SavedStore()
        store.toggle(SavedMessage.from(msg("a", "first"), "A", 1))
        store.toggle(SavedMessage.from(msg("b", "second"), "A", 2))
        assertEquals(listOf("b", "a"), store.items.map { it.id })
        assertEquals(store.items, SavedStore.fromJson(store.toJson()).items)
    }

    @Test
    fun badJsonGivesAnEmptyStore() {
        assertTrue(SavedStore.fromJson("not json").items.isEmpty())
        assertTrue(SavedStore.fromJson(null).items.isEmpty())
    }

    @Test
    fun removeByKey() {
        val store = SavedStore()
        val s = SavedMessage.from(msg("a"), "A", 1)
        store.toggle(s)
        assertTrue(store.remove(s.key))
        assertFalse(store.remove(s.key))
        assertTrue(store.items.isEmpty())
    }

    @Test
    fun searchMatchesTextChatAndSenderIgnoringCase() {
        val store = SavedStore()
        store.toggle(SavedMessage.from(msg("a", "Meeting at NOON"), "Work", 1))
        store.toggle(SavedMessage.from(msg("b", "lunch", thread = "2"), "Family", 2))
        assertEquals(listOf("a"), store.search("noon").map { it.id })
        assertEquals(listOf("b"), store.search("family").map { it.id })
        assertEquals(2, store.search("an").size)
        assertEquals(2, store.search("  ").size)
        assertTrue(store.search("zzz").isEmpty())
    }

    @Test
    fun groupsByChatOrderedByNewestEntry() {
        val store = SavedStore()
        store.toggle(SavedMessage.from(msg("a", thread = "1"), "A", 1))
        store.toggle(SavedMessage.from(msg("b", thread = "2"), "B", 2))
        store.toggle(SavedMessage.from(msg("c", thread = "1"), "A", 3))
        val groups = groupSavedByChat(store.items)
        assertEquals(listOf("A", "B"), groups.map { it.first })
        assertEquals(listOf("c", "a"), groups[0].second.map { it.id })
    }

    @Test
    fun heartToggleDecision() {
        val plain = msg("a")
        val hearted = plain.copy(reactions = listOf(ReactionSummary("heart", "❤️", 1, mine = true)))
        val othersHeart = plain.copy(reactions = listOf(ReactionSummary("heart", "❤️", 1, mine = false)))
        val myLike = plain.copy(reactions = listOf(ReactionSummary("like", "👍", 1, mine = true)))
        assertFalse(hasMyHeart(plain))
        assertTrue(hasMyHeart(hearted))
        assertFalse(hasMyHeart(othersHeart))
        assertFalse(hasMyHeart(myLike))
    }

    @Test
    fun doubleTapSkipsRecalledAndCallMessages() {
        assertTrue(canDoubleTapReact(msg("a")))
        assertFalse(canDoubleTapReact(msg("a").copy(recalled = true)))
        assertFalse(canDoubleTapReact(msg("a").copy(attachment = Attachment(kind = "call"))))
    }
}

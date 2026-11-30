package com.zalom3ui.app.widget

import com.zalom3ui.app.data.ChatMessage
import com.zalom3ui.app.data.ThreadSummary
import com.zalom3ui.app.ui.HIDDEN_PREVIEW
import com.zalom3ui.app.ui.ScreenPrivacy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetLogicTest {
    private fun msg(id: String, ts: Long, text: String, kind: String = "user", self: Boolean = false, from: String = "") =
        ChatMessage(id = "m$ts", threadId = id, threadKind = kind, ts = ts, text = text, isSelf = self, fromName = from)

    private fun thread(id: String, ts: Long?, unread: Int = 0, kind: String = "user", pinned: Boolean = false, text: String = "hi $id") =
        ThreadSummary(
            id = id, kind = kind, name = "Name $id", avatar = "https://x/$id.jpg",
            lastMessage = ts?.let { msg(id, it, text, kind) }, unread = unread, pinned = pinned,
        )

    @Test fun newestFirstIgnoringPinned() {
        val snap = WidgetLogic.buildSnapshot(listOf(thread("a", 10, pinned = true), thread("b", 30), thread("c", 20)))
        assertEquals(listOf("b", "c", "a"), snap.chats.map { it.id })
    }

    @Test fun limitsAndSkipsHiddenChats() {
        val threads = (1..40).map { thread("t$it", it.toLong()) }
        val snap = WidgetLogic.buildSnapshot(threads, hiddenKeys = setOf("user:t40"))
        assertEquals(30, snap.chats.size)
        assertEquals("t39", snap.chats.first().id)
    }

    @Test fun carriesWhatTheRowNeeds() {
        val c = WidgetLogic.buildSnapshot(listOf(thread("a", 5, unread = 3, kind = "group", text = "yo"))).chats.single()
        assertEquals("group:a", c.key)
        assertEquals(3, c.unread)
        assertEquals(5L, c.ts)
        assertEquals("https://x/a.jpg", c.avatar)
        assertTrue(c.preview.endsWith("yo"))
    }

    @Test fun unreadOnlyKeepsOrder() {
        val snap = WidgetSnapshot(listOf(WidgetChat("user", "a", "A", unread = 0, ts = 3), WidgetChat("user", "b", "B", unread = 2, ts = 2), WidgetChat("user", "c", "C", unread = 1, ts = 1)))
        val rows = WidgetLogic.rows(snap, WidgetOptions(unreadOnly = true), ScreenPrivacy())
        assertEquals(listOf("b", "c"), rows.map { it.id })
    }

    @Test fun previewsCanBeTurnedOff() {
        val snap = WidgetSnapshot(listOf(WidgetChat("user", "a", "A", preview = "secret")))
        assertEquals("", WidgetLogic.rows(snap, WidgetOptions(showPreviews = false), ScreenPrivacy()).single().preview)
        assertEquals("secret", WidgetLogic.rows(snap, WidgetOptions(), ScreenPrivacy()).single().preview)
    }

    @Test fun privacyHidesNamesPreviewsAndAvatars() {
        val snap = WidgetSnapshot(
            listOf(WidgetChat("user", "a", "Mai", preview = "secret", avatar = "https://x/a"), WidgetChat("group", "g", "Team", preview = "x", avatar = "https://x/g")),
        )
        val rows = WidgetLogic.rows(snap, WidgetOptions(), ScreenPrivacy(hideLatest = true, hideAvatars = true, hideNames = true))
        assertEquals(listOf("Chat", "Group"), rows.map { it.name })
        assertEquals(listOf(HIDDEN_PREVIEW, HIDDEN_PREVIEW), rows.map { it.preview })
        assertEquals(listOf("", ""), rows.map { it.avatar })
        assertTrue(rows.all { it.hideAvatar })
        // Opening still targets the real chat.
        assertEquals("a", rows.first().id)
    }

    @Test fun privacyOffChangesNothing() {
        val snap = WidgetSnapshot(listOf(WidgetChat("user", "a", "Mai", preview = "hi", avatar = "u")))
        val row = WidgetLogic.rows(snap, WidgetOptions(), ScreenPrivacy()).single()
        assertEquals("Mai", row.name)
        assertEquals("u", row.avatar)
        assertEquals(false, row.hideAvatar)
    }

    @Test fun jsonRoundTrip() {
        val snap = WidgetLogic.buildSnapshot(listOf(thread("a", 5, unread = 2), thread("b", 9)), now = 123)
        assertEquals(snap, WidgetLogic.decode(WidgetLogic.encode(snap)))
    }

    @Test fun damagedOrMissingFileDecodesToNull() {
        assertNull(WidgetLogic.decode(null))
        assertNull(WidgetLogic.decode("{not json"))
    }

    @Test fun unknownFieldsAreIgnored() {
        val s = WidgetLogic.decode("""{"chats":[{"kind":"user","id":"1","name":"A","future":1}],"updatedAt":1,"extra":true}""")
        assertEquals("A", s?.chats?.single()?.name)
    }

    @Test fun debounceWritesNowThenWaitsOutTheGap() {
        assertEquals(0L, WidgetLogic.writeDelayMs(null, 1_000))
        assertEquals(1_500L, WidgetLogic.writeDelayMs(1_000, 1_500))
        assertEquals(0L, WidgetLogic.writeDelayMs(1_000, 3_000))
        assertEquals(0L, WidgetLogic.writeDelayMs(1_000, 9_000))
        // A clock that went backwards never waits longer than the gap.
        assertEquals(2_000L, WidgetLogic.writeDelayMs(5_000, 100))
    }

    @Test fun incomingMessageMovesChatToTopAndCountsUnread() {
        val snap = WidgetSnapshot(listOf(WidgetChat("user", "a", "A", ts = 10, unread = 1, avatar = "u"), WidgetChat("user", "b", "B", ts = 5)))
        val next = WidgetLogic.withIncoming(snap, msg("b", 20, "new"), "B")
        assertEquals(listOf("b", "a"), next.chats.map { it.id })
        assertEquals(1, next.chats.first().unread)
        assertEquals("new", next.chats.first().preview)
    }

    @Test fun incomingMessageInUnknownChatIsAddedAndOwnMessagesAreNotUnread() {
        val next = WidgetLogic.withIncoming(WidgetSnapshot(), msg("z", 5, "hey", self = true), "Zed")
        assertEquals("Zed", next.chats.single().name)
        assertEquals(0, next.chats.single().unread)
    }

    @Test fun lateOldMessageDoesNotReplaceNewerPreview() {
        val snap = WidgetSnapshot(listOf(WidgetChat("user", "a", "A", ts = 50, preview = "newer")))
        assertEquals(snap, WidgetLogic.withIncoming(snap, msg("a", 10, "old"), "A"))
    }

    @Test fun emptyTexts() {
        assertEquals("Open Zalỏ to load your chats", WidgetLogic.emptyText(null, WidgetOptions()))
        assertEquals("No chats yet", WidgetLogic.emptyText(WidgetSnapshot(), WidgetOptions()))
        assertEquals("No unread chats", WidgetLogic.emptyText(WidgetSnapshot(listOf(WidgetChat("user", "a", "A"))), WidgetOptions(unreadOnly = true)))
    }
}

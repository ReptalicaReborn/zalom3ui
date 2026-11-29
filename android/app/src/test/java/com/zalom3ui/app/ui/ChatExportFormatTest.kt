package com.zalom3ui.app.ui

import com.zalom3ui.app.data.Attachment
import com.zalom3ui.app.data.CallInfo
import com.zalom3ui.app.data.ChatMessage
import com.zalom3ui.app.data.PollRef
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatExportFormatTest {
    private val zone = TimeZone.getTimeZone("UTC")

    // 2026-11-29 10:18:00 UTC
    private val t0 = 1_795_947_480_000L

    private fun msg(
        id: String,
        ts: Long = t0,
        text: String = "",
        self: Boolean = false,
        from: String = "",
        kind: String = "user",
        attachment: Attachment? = null,
        recalled: Boolean = false,
        msgType: String = "webchat",
    ) = ChatMessage(
        id = id, threadId = "t", threadKind = kind, fromName = from, isSelf = self, ts = ts, text = text,
        attachment = attachment, recalled = recalled, msgType = msgType,
    )

    private fun fmt(messages: List<ChatMessage>, photos: Map<String, String> = emptyMap()) =
        ChatExportFormat.format("Lan", messages, t0, photos, zone).lines().drop(5).dropLast(1)

    @Test
    fun headerHasNameDateCountAndNote() {
        val head = ChatExportFormat.format("Lan", listOf(msg("1")), t0, zone = zone).lines()
        assertEquals("Chat: Lan", head[0])
        assertEquals("Exported: 2026-11-29 10:18", head[1])
        assertEquals("Messages: 1", head[2])
        assertTrue(head[3].startsWith("Note: only the history saved by Zal"))
    }

    @Test
    fun oldestFirstAndOwnVersusOthers() {
        val lines = fmt(
            listOf(
                msg("2", t0 + 60_000, "hi back", self = true),
                msg("1", t0, "hi", from = "Lan"),
            ),
        )
        assertEquals(listOf("[2026-11-29 10:18] Lan: hi", "[2026-11-29 10:19] You: hi back"), lines)
    }

    @Test
    fun groupUsesSenderName() {
        val lines = fmt(listOf(msg("1", text = "a", from = "Minh", kind = "group"), msg("2", text = "b", from = "Hoa", kind = "group")))
        assertEquals("[2026-11-29 10:18] Minh: a", lines[0])
        assertEquals("[2026-11-29 10:18] Hoa: b", lines[1])
    }

    @Test
    fun multiLineTextIsIndented() {
        val lines = fmt(listOf(msg("1", text = "one\r\ntwo\n\nfour", self = true)))
        assertEquals(listOf("[2026-11-29 10:18] You: one", "    two", "    ", "    four"), lines)
    }

    @Test
    fun photoNamedWhenDownloadedElseUrl() {
        val photo = Attachment(kind = "photo", href = "https://cdn.example/a/pic.png?x=1", title = "sunset")
        val m = msg("1", self = true, attachment = photo)
        assertEquals(listOf("[2026-11-29 10:18] You: [Photo] photos/x.png", "    sunset"), fmt(listOf(m), mapOf("1" to "x.png")))
        assertEquals("[2026-11-29 10:18] You: [Photo] https://cdn.example/a/pic.png?x=1", fmt(listOf(m))[0])
    }

    @Test
    fun planPhotosNamesAreUniqueAndKeepExtension() {
        val a = Attachment(kind = "photo", href = "https://cdn.example/p.webp")
        val b = Attachment(kind = "photo", thumb = "https://cdn.example/noext")
        val plan = ChatExportFormat.planPhotos(
            listOf(
                msg("1", attachment = a),
                msg("2", attachment = b),
                msg("3", attachment = a, recalled = true),
                msg("4", attachment = Attachment(kind = "video", href = "https://v")),
            ),
            zone,
        )
        assertEquals(listOf("20261129-101800-1.webp", "20261129-101800-2.jpg"), plan.map { it.fileName })
        assertEquals(listOf("1", "2"), plan.map { it.msgId })
    }

    @Test
    fun otherAttachmentsAreDescribed() {
        val lines = fmt(
            listOf(
                msg("1", attachment = Attachment(kind = "sticker")),
                msg("2", attachment = Attachment(kind = "voice", duration = 12_000, href = "https://v/1.m4a")),
                msg("3", attachment = Attachment(kind = "file", title = "doc.pdf", size = 2048, href = "https://f/doc.pdf")),
                msg("4", attachment = Attachment(kind = "video", duration = 65_000, href = "https://v/2.mp4")),
                msg("5", attachment = Attachment(kind = "location", title = "Cafe")),
                msg("6", attachment = Attachment(kind = "call", call = CallInfo(video = false, missed = true))),
                msg("7", attachment = Attachment(kind = "poll", poll = PollRef(1, "Lunch?"))),
            ),
        )
        assertEquals("[2026-11-29 10:18] Lan: [Sticker]", lines[0])
        assertTrue(lines[1].endsWith("Lan: [Voice message 0:12] https://v/1.m4a"))
        assertTrue(lines[2].endsWith("Lan: [File] doc.pdf (2 KB) https://f/doc.pdf"))
        assertTrue(lines[3].endsWith("Lan: [Video 1:05] https://v/2.mp4"))
        assertTrue(lines[4].endsWith("Lan: [Location] Cafe"))
        assertTrue(lines[5].endsWith("Lan: [Call] Missed voice call"))
        assertTrue(lines[6].endsWith("Lan: [Poll] Lunch?"))
    }

    @Test
    fun recalledAndSystemLines() {
        val lines = fmt(
            listOf(
                msg("1", text = "secret", self = true, recalled = true),
                msg("2", text = "Minh đã rời khỏi nhóm", msgType = "chat.event"),
            ),
        )
        assertEquals("[2026-11-29 10:18] You: Message recalled", lines[0])
        assertTrue(lines[1].startsWith("[2026-11-29 10:18] * "))
        assertTrue(lines[1].contains("left the group"))
    }

    @Test
    fun textAndAttachmentTogether() {
        val lines = fmt(listOf(msg("1", text = "look", self = true, attachment = Attachment(kind = "gif", href = "https://g/1.gif"))))
        assertEquals(listOf("[2026-11-29 10:18] You: look", "    [GIF] https://g/1.gif"), lines)
    }
}

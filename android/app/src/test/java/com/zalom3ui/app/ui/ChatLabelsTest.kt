package com.zalom3ui.app.ui

import com.zalom3ui.app.data.AppJson
import com.zalom3ui.app.data.ChatLabel
import com.zalom3ui.app.data.LabelThread
import com.zalom3ui.app.data.LabelsResponse
import com.zalom3ui.app.data.PutLabelsBody
import com.zalom3ui.app.data.ThreadRef
import com.zalom3ui.app.data.ThreadSummary
import com.zalom3ui.app.data.filterByLabel
import com.zalom3ui.app.data.labelColorArgb
import com.zalom3ui.app.data.labelsByThread
import com.zalom3ui.app.data.withLabelDeleted
import com.zalom3ui.app.data.withLabelSaved
import com.zalom3ui.app.data.withThreadLabels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatLabelsTest {
    private val mai = LabelThread("user", "1")
    private val team = LabelThread("group", "2")
    private val work = ChatLabel(id = 1, text = "Work", color = "#1890FF", threads = listOf(mai, team))
    private val family = ChatLabel(id = 2, text = "Family", color = "#52C41A", threads = listOf(mai))
    private val labels = listOf(work, family)

    private fun chat(kind: String, id: String) = ThreadSummary(id = id, kind = kind, name = "$kind $id")

    @Test fun labelsAreGroupedByChatInLabelOrder() {
        val by = labelsByThread(labels)
        assertEquals(listOf(work, family), by["user:1"])
        assertEquals(listOf(work), by["group:2"])
        assertNull(by["user:9"])
    }

    @Test fun filteringKeepsOnlyChatsOfTheLabelAndKeepsOrder() {
        val chats = listOf(chat("user", "1"), chat("user", "9"), chat("group", "2"))
        assertEquals(listOf("user:1", "group:2"), filterByLabel(chats, labels, 1).map { it.key })
        assertEquals(listOf("user:1"), filterByLabel(chats, labels, 2).map { it.key })
    }

    @Test fun noLabelOrAMissingOneShowsEverything() {
        val chats = listOf(chat("user", "1"), chat("user", "9"))
        assertEquals(chats, filterByLabel(chats, labels, null))
        assertEquals(chats, filterByLabel(chats, labels, 77))
    }

    @Test fun userAndGroupWithTheSameIdAreDifferentChats() {
        val l = ChatLabel(id = 3, text = "X", threads = listOf(LabelThread("group", "1")))
        assertEquals(listOf("group:1"), filterByLabel(listOf(chat("user", "1"), chat("group", "1")), listOf(l), 3).map { it.key })
    }

    @Test fun assigningSetsExactlyTheChosenLabels() {
        val out = withThreadLabels(labels, ThreadRef("user", "1"), setOf(2))
        assertEquals(listOf(team), out[0].threads)
        assertEquals(listOf(mai), out[1].threads)
        val added = withThreadLabels(labels, ThreadRef("user", "5"), setOf(1, 2))
        assertEquals(listOf(mai, team, LabelThread("user", "5")), added[0].threads)
        assertEquals(listOf(mai, LabelThread("user", "5")), added[1].threads)
    }

    @Test fun aNewLabelGoesLastWithIdZeroAndOptionallyOnAChat() {
        val out = withLabelSaved(labels, ChatLabel(text = "  Friends ", color = "#F5222D", emoji = " 🎉 "), ThreadRef("user", "7"))
        val added = out.last()
        assertEquals(0L, added.id)
        assertEquals("Friends", added.text)
        assertEquals("🎉", added.emoji)
        assertEquals(listOf(LabelThread("user", "7")), added.threads)
        assertEquals(labels, out.dropLast(1))
    }

    @Test fun editingKeepsTheChatsAndOtherLabels() {
        val out = withLabelSaved(labels, work.copy(text = "Office", color = "#722ED1", threads = emptyList()))
        assertEquals("Office", out[0].text)
        assertEquals("#722ED1", out[0].color)
        assertEquals(work.threads, out[0].threads)
        assertEquals(family, out[1])
    }

    @Test fun deletingRemovesOnlyThatLabel() {
        assertEquals(listOf(family), withLabelDeleted(labels, 1))
    }

    @Test fun colorsParseWithOrWithoutHash() {
        assertEquals(0xFF1890FFL, labelColorArgb("#1890FF"))
        assertEquals(0xFF1890FFL, labelColorArgb("1890ff"))
        assertNull(labelColorArgb("blue"))
        assertNull(labelColorArgb(""))
    }

    @Test fun theCoreReplyAndRequestRoundTrip() {
        val reply = AppJson.decodeFromString(
            LabelsResponse.serializer(),
            """{"version":7,"lastUpdateTime":5,"labels":[{"id":1,"text":"Work","color":"#f00","emoji":"","textKey":"","offset":0,"createTime":1,"threads":[{"kind":"group","id":"2"}],"extra":1}]}""",
        )
        assertEquals(7L, reply.version)
        assertEquals(listOf(LabelThread("group", "2")), reply.labels[0].threads)
        val body = AppJson.encodeToString(PutLabelsBody.serializer(), PutLabelsBody(reply.labels))
        assertTrue(body.contains("\"threads\":[{\"kind\":\"group\",\"id\":\"2\"}]"))
    }
}

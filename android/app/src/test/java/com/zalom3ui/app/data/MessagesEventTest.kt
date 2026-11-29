package com.zalom3ui.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MessagesEventTest {
    private val api = ApiClient("127.0.0.1:3000", null)

    private fun msg(id: String, ts: Long) =
        """{"id":"$id","threadId":"g1","threadKind":"group","ts":$ts,"text":"text $id"}"""

    @Test
    fun messages_isParsedInOrderWithEachNotifyFlag() {
        val event = api.parseEvent(
            """{"type":"messages","events":[""" +
                """{"type":"message","message":${msg("1", 1000)},"notify":true,"threadName":"Team"},""" +
                """{"type":"message","message":${msg("2", 2000)},"notify":false}""" +
                """]}""",
        ) as ServerEvent.Messages
        assertEquals(listOf("1", "2"), event.messages.map { it.message.id })
        assertEquals(listOf(true, false), event.messages.map { it.notify })
        assertEquals("Team", event.messages[0].threadName)
    }

    @Test
    fun messages_skipsAnythingThatIsNotAReadableMessage() {
        val event = api.parseEvent(
            """{"type":"messages","events":[{"type":"typing"},{"type":"message","message":{"id":"x"}},""" +
                """{"type":"message","message":${msg("3", 3000)}}]}""",
        ) as ServerEvent.Messages
        assertEquals(listOf("3"), event.messages.map { it.message.id })
        assertTrue((api.parseEvent("""{"type":"messages"}""") as ServerEvent.Messages).messages.isEmpty())
    }

    @Test
    fun aSingleMessageIsStillAMessageEvent() {
        val event = api.parseEvent("""{"type":"message","message":${msg("4", 4000)},"notify":true,"threadName":"Team"}""")
            as ServerEvent.Message
        assertEquals("4", event.message.id)
        assertTrue(event.notify)
        assertEquals("Team", event.threadName)
    }

    @Test
    fun messagesUpdated_isParsedAndSkipsUnreadableMessages() {
        val event = api.parseEvent(
            """{"messages":[${msg("5", 5000)},{"id":"broken"},${msg("6", 6000)}],"type":"messages_updated"}""",
        ) as ServerEvent.MessagesUpdated
        assertEquals(listOf("5", "6"), event.messages.map { it.id })
    }
}

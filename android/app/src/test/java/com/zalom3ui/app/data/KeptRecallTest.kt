package com.zalom3ui.app.data

import com.zalom3ui.app.ui.preview
import com.zalom3ui.app.ui.systemMessageLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KeptRecallTest {
    @Test
    fun keptFieldsDecodeAndOldPayloadsStillWork() {
        val kept = AppJson.decodeFromString<ChatMessage>(
            """{"id":"1","threadId":"t","threadKind":"user","ts":1,"text":"Message recalled","recalled":true,"recalledText":"secret"}""",
        )
        assertTrue(kept.hasKeptOriginal)
        assertEquals("secret", kept.recalledText)
        val old = AppJson.decodeFromString<ChatMessage>(
            """{"id":"1","threadId":"t","threadKind":"user","ts":1,"text":"Message recalled","recalled":true}""",
        )
        assertFalse(old.hasKeptOriginal)
    }

    @Test
    fun chatListStillSaysMessageRecalledForKeptMessages() {
        val kept = ChatMessage(id = "1", threadId = "t", threadKind = "user", ts = 1, text = "Message recalled", recalled = true, recalledText = "secret")
        assertEquals("Message recalled", preview(kept))
        assertNull(systemMessageLabel(kept))
    }

    @Test
    fun corePrefsDefaultsMatchTodaysBehaviour() {
        val p = AppJson.decodeFromString<CorePrefs>("{}")
        assertEquals(CorePrefs(keepRecalled = false, readReceipts = true, sendTyping = true), p)
    }
}

package com.zalom3ui.app.ui

import com.zalom3ui.app.data.ChatMessage
import com.zalom3ui.app.data.ThreadSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuietRulesTest {
    private fun hm(h: Int, m: Int = 0) = h * 60 + m
    private val night = QuietWindow(hm(22), hm(7))

    @Test fun sameDayWindow() {
        val w = QuietWindow(hm(13), hm(14))
        assertFalse(QuietRules.inWindow(w, 1, hm(12, 59)))
        assertTrue(QuietRules.inWindow(w, 1, hm(13)))
        assertTrue(QuietRules.inWindow(w, 1, hm(13, 59)))
        assertFalse(QuietRules.inWindow(w, 1, hm(14)))
    }

    @Test fun crossesMidnight() {
        assertTrue(QuietRules.inWindow(night, 3, hm(22)))
        assertTrue(QuietRules.inWindow(night, 3, hm(23, 59)))
        assertTrue(QuietRules.inWindow(night, 3, hm(0)))
        assertTrue(QuietRules.inWindow(night, 3, hm(6, 59)))
        assertFalse(QuietRules.inWindow(night, 3, hm(7)))
        assertFalse(QuietRules.inWindow(night, 3, hm(12)))
        assertFalse(QuietRules.inWindow(night, 3, hm(21, 59)))
    }

    @Test fun emptyWindowNeverMatches() {
        assertFalse(QuietRules.inWindow(QuietWindow(hm(8), hm(8)), 1, hm(8)))
    }

    @Test fun daysCountOnTheDayTheWindowStarts() {
        // Friday night only (5): Friday 23:00 and Saturday 02:00 are quiet, Saturday 23:00 and Friday 02:00 are not.
        val w = QuietWindow(hm(22), hm(7), setOf(5))
        assertTrue(QuietRules.inWindow(w, 5, hm(23)))
        assertTrue(QuietRules.inWindow(w, 6, hm(2)))
        assertFalse(QuietRules.inWindow(w, 6, hm(23)))
        assertFalse(QuietRules.inWindow(w, 5, hm(2)))
    }

    @Test fun mondayEarlyMorningBelongsToSunday() {
        val sundayNight = QuietWindow(hm(22), hm(7), setOf(7))
        assertTrue(QuietRules.inWindow(sundayNight, 1, hm(3)))
        assertFalse(QuietRules.inWindow(sundayNight, 2, hm(3)))
    }

    @Test fun sameDayWindowUsesItsOwnDay() {
        val w = QuietWindow(hm(9), hm(17), setOf(1))
        assertTrue(QuietRules.inWindow(w, 1, hm(10)))
        assertFalse(QuietRules.inWindow(w, 2, hm(10)))
    }

    @Test fun vipAlwaysNotifies() {
        assertEquals(NotifyMode.NORMAL, QuietRules.delivery(true, true, QuietMode.SKIP, true, true))
    }

    @Test fun quietModes() {
        assertEquals(NotifyMode.SILENT, QuietRules.delivery(false, true, QuietMode.SILENT, false, false))
        assertEquals(NotifyMode.SKIP, QuietRules.delivery(false, true, QuietMode.SKIP, false, false))
        assertEquals(NotifyMode.NORMAL, QuietRules.delivery(false, false, QuietMode.SKIP, false, false))
    }

    @Test fun requestsSkippedOnlyWhenAsked() {
        assertEquals(NotifyMode.SKIP, QuietRules.delivery(false, false, QuietMode.SILENT, true, true))
        assertEquals(NotifyMode.NORMAL, QuietRules.delivery(false, false, QuietMode.SILENT, true, false))
    }

    private val friends = setOf("f1")

    private fun request(
        id: String,
        kind: String = "user",
        oa: Boolean = false,
        pinned: Boolean = false,
        mine: Boolean = false,
        friendIds: Set<String> = friends,
        written: Set<String> = emptySet(),
        moved: Set<String> = emptySet(),
    ) = QuietRules.isRequest(kind, id, oa, pinned, mine, friendIds, written, moved)

    @Test fun strangerIsRequest() {
        assertTrue(request("s1"))
        assertFalse(request("f1"))
    }

    @Test fun exceptionsStayInMainList() {
        assertFalse(request("s1", kind = "group"))
        assertFalse(request("s1", oa = true))
        assertFalse(request("s1", pinned = true))
        assertFalse(request("s1", mine = true))
        assertFalse(request("s1", written = setOf("user:s1")))
        assertFalse(request("s1", moved = setOf("user:s1")))
    }

    @Test fun unknownFriendsMeansNoRequests() {
        assertFalse(request("s1", friendIds = emptySet()))
    }

    @Test fun requestKeysFromThreads() {
        fun t(id: String, kind: String = "user", mineLast: Boolean = false) = ThreadSummary(
            id = id,
            kind = kind,
            name = id,
            lastMessage = ChatMessage(id = "m", threadId = id, threadKind = kind, text = "hi", ts = 1, isSelf = mineLast),
        )
        val threads = listOf(t("f1"), t("s1"), t("s2", mineLast = true), t("g1", kind = "group"), t("s3"))
        val keys = QuietRules.requestKeys(threads, friends, emptySet(), setOf("user:s3"))
        assertEquals(setOf("user:s1"), keys)
        assertTrue(QuietRules.requestKeys(threads, emptySet(), emptySet(), emptySet()).isEmpty())
    }
}

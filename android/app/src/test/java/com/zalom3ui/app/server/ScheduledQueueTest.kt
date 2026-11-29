package com.zalom3ui.app.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScheduledQueueTest {
    @Test
    fun addKeepsEarliestFirstAndFiltersByThread() {
        val q = ScheduledQueue()
        q.add("user", "1", "later", dueAt = 300, now = 0)
        q.add("group", "2", "sooner", dueAt = 100, now = 0)
        assertEquals(listOf("sooner", "later"), q.items.map { it.text })
        assertEquals(listOf("later"), q.forThread("user:1").map { it.text })
    }

    @Test
    fun dueOnlyReturnsReachedTimes() {
        val q = ScheduledQueue()
        q.add("user", "1", "a", dueAt = 100, now = 0)
        q.add("user", "1", "b", dueAt = 200, now = 0)
        assertEquals(emptyList<String>(), q.due(99).map { it.text })
        assertEquals(listOf("a"), q.due(100).map { it.text })
        assertEquals(listOf("a", "b"), q.due(500).map { it.text })
    }

    @Test
    fun cancelRemovesOnlyThatMessage() {
        val q = ScheduledQueue()
        val a = q.add("user", "1", "a", 100, 0)
        q.add("user", "1", "b", 200, 0)
        assertTrue(q.cancel(a.id))
        assertFalse(q.cancel(a.id))
        assertEquals(listOf("b"), q.items.map { it.text })
    }

    @Test
    fun offlineFailuresDoNotCountButRealOnesStopRetries() {
        val q = ScheduledQueue()
        val a = q.add("user", "1", "a", 100, 0)
        repeat(5) { q.markFailed(a.id, "offline", countAttempt = false) }
        assertEquals(1, q.due(200).size)
        repeat(ScheduledQueue.MAX_ATTEMPTS) { q.markFailed(a.id, "bad", countAttempt = true) }
        assertTrue(q.due(200).isEmpty())
        assertEquals(1, q.failed().size)
    }

    @Test
    fun jsonRoundTripAndBadInput() {
        val q = ScheduledQueue()
        q.add("group", "9", "héllo \"quoted\"\nline", 500, 10)
        val back = ScheduledQueue.fromJson(q.toJson())
        assertEquals(q.items, back.items)
        assertTrue(ScheduledQueue.fromJson("not json").items.isEmpty())
        assertTrue(ScheduledQueue.fromJson(null).items.isEmpty())
    }
}

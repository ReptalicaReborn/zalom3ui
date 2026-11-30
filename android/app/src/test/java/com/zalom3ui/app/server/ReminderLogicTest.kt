package com.zalom3ui.app.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class ReminderLogicTest {
    private val zone = ZoneId.of("Asia/Ho_Chi_Minh")
    private fun at(s: String) = LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli()
    private fun r(id: String, due: Long) = Reminder(id, "user", "1", "m$id", "Chat", "text", due)

    @Test
    fun hourPresetsAddToNow() {
        val now = at("2026-03-10T10:30:00")
        assertEquals(now + 3_600_000, ReminderLogic.dueFor(ReminderPreset.IN_ONE_HOUR, now, zone))
        assertEquals(now + 3 * 3_600_000, ReminderLogic.dueFor(ReminderPreset.IN_THREE_HOURS, now, zone))
    }

    @Test
    fun eveningIsTodayUntilSevenThenTomorrow() {
        assertEquals(at("2026-03-10T19:00:00"), ReminderLogic.dueFor(ReminderPreset.THIS_EVENING, at("2026-03-10T10:30:00"), zone))
        assertEquals(at("2026-03-11T19:00:00"), ReminderLogic.dueFor(ReminderPreset.THIS_EVENING, at("2026-03-10T19:00:00"), zone))
        assertEquals(at("2026-03-11T19:00:00"), ReminderLogic.dueFor(ReminderPreset.THIS_EVENING, at("2026-03-10T23:50:00"), zone))
    }

    @Test
    fun tomorrowMorningIsNextDayNineEvenAfterMidnight() {
        assertEquals(at("2026-03-11T09:00:00"), ReminderLogic.dueFor(ReminderPreset.TOMORROW_MORNING, at("2026-03-10T10:30:00"), zone))
        assertEquals(at("2026-03-11T09:00:00"), ReminderLogic.dueFor(ReminderPreset.TOMORROW_MORNING, at("2026-03-10T00:10:00"), zone))
    }

    @Test
    fun presetsFollowTheTimeZone() {
        val now = at("2026-03-10T10:30:00") // 03:30 UTC
        val utc = ZoneId.of("UTC")
        assertEquals(
            LocalDateTime.parse("2026-03-10T19:00:00").atZone(utc).toInstant().toEpochMilli(),
            ReminderLogic.dueFor(ReminderPreset.THIS_EVENING, now, utc),
        )
    }

    @Test
    fun snoozeMovesOneHourFromNowKeepingTheRest() {
        val s = ReminderLogic.snooze(r("a", 5), now = 1_000)
        assertEquals(1_000 + 3_600_000, s.dueAt)
        assertEquals("ma", s.msgId)
    }

    @Test
    fun nextAndDueAndAlarmTime() {
        val list = listOf(r("b", 200), r("a", 100), r("c", 300))
        assertEquals("a", ReminderLogic.next(list)?.id)
        assertNull(ReminderLogic.next(emptyList()))
        assertEquals(listOf("a", "b"), ReminderLogic.due(list, 250).map { it.id })
        assertEquals(100_000L, ReminderLogic.alarmTime(listOf(r("a", 100_000)), now = 0))
        // Already overdue: fire in a few seconds, not in the past.
        assertEquals(10_000L + 5_000, ReminderLogic.alarmTime(list, now = 10_000))
        assertNull(ReminderLogic.alarmTime(emptyList(), 0))
    }

    @Test
    fun jsonRoundTripAndBadInput() {
        val list = listOf(r("a", 1), r("b", 2))
        assertEquals(list, ReminderLogic.fromJson(ReminderLogic.toJson(list)))
        assertTrue(ReminderLogic.fromJson(null).isEmpty())
        assertTrue(ReminderLogic.fromJson("not json").isEmpty())
    }

    @Test
    fun snippetTrimsAndCapsLength() {
        assertEquals("hi\nthere", ReminderLogic.snippet("  hi\n\n\nthere \n"))
        val long = ReminderLogic.snippet("x".repeat(500))
        assertEquals(ReminderLogic.SNIPPET_MAX + 1, long.length)
        assertTrue(long.endsWith("…"))
    }
}

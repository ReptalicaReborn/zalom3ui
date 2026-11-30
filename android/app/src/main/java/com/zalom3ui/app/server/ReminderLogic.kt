package com.zalom3ui.app.server

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/** A message the user asked to be reminded about. [kind] and [threadId] are the chat's `ThreadRef` parts. */
@Serializable
data class Reminder(
    val id: String,
    val kind: String,
    val threadId: String,
    val msgId: String,
    val chatName: String,
    val snippet: String,
    val dueAt: Long,
)

/** The quick choices in the "Remind me" menu. */
enum class ReminderPreset(val label: String) {
    IN_ONE_HOUR("In 1 hour"),
    IN_THREE_HOURS("In 3 hours"),
    THIS_EVENING("This evening"),
    TOMORROW_MORNING("Tomorrow morning"),
}

/** Reminder rules with no Android or clock in them, so they can be unit tested. */
object ReminderLogic {
    const val HOUR_MS = 3_600_000L
    const val SNIPPET_MAX = 200
    private val EVENING = LocalTime.of(19, 0)
    private val MORNING = LocalTime.of(9, 0)
    private val json = Json { ignoreUnknownKeys = true }

    /** When a preset fires, given "now" and the time zone. Evening is today 19:00, or tomorrow's once it has passed. */
    fun dueFor(preset: ReminderPreset, now: Long, zone: ZoneId): Long {
        val local = Instant.ofEpochMilli(now).atZone(zone)
        return when (preset) {
            ReminderPreset.IN_ONE_HOUR -> now + HOUR_MS
            ReminderPreset.IN_THREE_HOURS -> now + 3 * HOUR_MS
            ReminderPreset.THIS_EVENING -> {
                val today = local.toLocalDate().atTime(EVENING).atZone(zone)
                (if (today.toInstant().toEpochMilli() > now) today else today.plusDays(1)).toInstant().toEpochMilli()
            }
            ReminderPreset.TOMORROW_MORNING ->
                local.toLocalDate().plusDays(1).atTime(MORNING).atZone(zone).toInstant().toEpochMilli()
        }
    }

    /** The same reminder pushed to one hour from [now] (the notification's "Snooze 1 hour"). */
    fun snooze(r: Reminder, now: Long): Reminder = r.copy(dueAt = now + HOUR_MS)

    /** Earliest first. */
    fun sorted(list: List<Reminder>): List<Reminder> = list.sortedBy { it.dueAt }

    /** The reminder the next alarm should be set for, or null when none are pending. */
    fun next(list: List<Reminder>): Reminder? = list.minByOrNull { it.dueAt }

    /** Reminders whose time has come. */
    fun due(list: List<Reminder>, now: Long): List<Reminder> = sorted(list.filter { it.dueAt <= now })

    /** When to set the alarm: the earliest due time, or a few seconds from now if that is already past. */
    fun alarmTime(list: List<Reminder>, now: Long): Long? =
        next(list)?.let { maxOf(it.dueAt, now + 5_000L) }

    /** The first lines of a message, short enough for a notification. */
    fun snippet(text: String): String {
        val t = text.trim().replace(Regex("\n{2,}"), "\n")
        return if (t.length <= SNIPPET_MAX) t else t.take(SNIPPET_MAX).trimEnd() + "…"
    }

    fun toJson(list: List<Reminder>): String = json.encodeToString(ListSerializer(Reminder.serializer()), list)

    /** Empty on a missing or damaged string, so bad data never crashes startup. */
    fun fromJson(s: String?): List<Reminder> =
        if (s.isNullOrBlank()) emptyList()
        else runCatching { json.decodeFromString(ListSerializer(Reminder.serializer()), s) }.getOrDefault(emptyList())
}

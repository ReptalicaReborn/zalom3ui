package com.zalom3ui.app.server

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** A text message the user chose to send later. [kind] and [threadId] are the chat's `ThreadRef` parts. */
@Serializable
data class ScheduledMessage(
    val id: String,
    val kind: String,
    val threadId: String,
    val text: String,
    val dueAt: Long,
    val createdAt: Long,
    val attempts: Int = 0,
    val lastError: String? = null,
) {
    val threadKey: String get() = "$kind:$threadId"
}

/**
 * The list of scheduled messages, with no Android or clock in it so it can be unit tested. Not thread-safe: the
 * owner ([ScheduledMessages]) holds a lock around every call.
 */
class ScheduledQueue(initial: List<ScheduledMessage> = emptyList()) {
    private var list: List<ScheduledMessage> = initial.sortedBy { it.dueAt }

    /** Every message, earliest first. */
    val items: List<ScheduledMessage> get() = list

    fun forThread(threadKey: String): List<ScheduledMessage> = list.filter { it.threadKey == threadKey }

    fun add(
        kind: String,
        threadId: String,
        text: String,
        dueAt: Long,
        now: Long,
        id: String = java.util.UUID.randomUUID().toString(),
    ): ScheduledMessage {
        val item = ScheduledMessage(id, kind, threadId, text, dueAt, createdAt = now)
        // A stable sort keeps messages due at the same time in the order they were added.
        list = (list + item).sortedBy { it.dueAt }
        return item
    }

    fun cancel(id: String): Boolean {
        val next = list.filterNot { it.id == id }
        val removed = next.size != list.size
        list = next
        return removed
    }

    fun clear() {
        list = emptyList()
    }

    /** Messages whose time has come and that have not used up their retries, earliest first. */
    fun due(now: Long): List<ScheduledMessage> = list.filter { it.dueAt <= now && it.attempts < MAX_ATTEMPTS }

    /** Messages that gave up after [MAX_ATTEMPTS] real (not just offline) failures; they stay listed until cancelled. */
    fun failed(): List<ScheduledMessage> = list.filter { it.attempts >= MAX_ATTEMPTS }

    /** Notes a failed send. Offline failures pass [countAttempt] = false: they just wait for the next tick. */
    fun markFailed(id: String, error: String?, countAttempt: Boolean) {
        list = list.map {
            if (it.id == id) it.copy(attempts = it.attempts + if (countAttempt) 1 else 0, lastError = error) else it
        }
    }

    fun toJson(): String = json.encodeToString(list)

    companion object {
        const val MAX_ATTEMPTS = 3
        private val json = Json { ignoreUnknownKeys = true }

        /** Reads what [toJson] wrote; anything unreadable gives an empty queue rather than a crash. */
        fun fromJson(raw: String?): ScheduledQueue {
            if (raw.isNullOrBlank()) return ScheduledQueue()
            val items = runCatching { json.decodeFromString<List<ScheduledMessage>>(raw) }.getOrDefault(emptyList())
            return ScheduledQueue(items)
        }
    }
}

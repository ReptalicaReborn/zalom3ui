package com.zalom3ui.app.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * A message the user saved (Settings → Extras → Messages). It is a copy, not a pointer, so it can still be shown
 * after the chat's history is trimmed or the chat is deleted.
 */
@Serializable
data class SavedMessage(
    val id: String,
    /** The chat's `ThreadRef` parts. */
    val kind: String,
    val threadId: String,
    val chatName: String,
    val fromId: String = "",
    val fromName: String = "",
    val isSelf: Boolean = false,
    val ts: Long,
    val text: String = "",
    val attachKind: String? = null,
    val attachTitle: String? = null,
    val attachThumb: String? = null,
    val attachUrl: String? = null,
    val savedAt: Long,
) {
    val key: String get() = savedKey(kind, threadId, id)
    val threadRef: ThreadRef get() = ThreadRef(kind, threadId)

    companion object {
        fun from(msg: ChatMessage, chatName: String, now: Long): SavedMessage = SavedMessage(
            id = msg.id,
            kind = msg.threadKind,
            threadId = msg.threadId,
            chatName = chatName,
            fromId = msg.fromId,
            fromName = msg.fromName,
            isSelf = msg.isSelf,
            ts = msg.ts,
            text = msg.text,
            attachKind = msg.attachment?.kind,
            attachTitle = msg.attachment?.title,
            attachThumb = msg.attachment?.thumb ?: msg.attachment?.image,
            attachUrl = msg.attachment?.href,
            savedAt = now,
        )
    }
}

fun savedKey(kind: String, threadId: String, id: String) = "$kind:$threadId:$id"

/**
 * The saved messages, newest saved first. No Android or clock in it so it can be unit tested; the owner
 * (`MessageExtras`) holds a lock around every call.
 */
class SavedStore(initial: List<SavedMessage> = emptyList()) {
    private var list: List<SavedMessage> = initial.distinctBy { it.key }.sortedByDescending { it.savedAt }

    val items: List<SavedMessage> get() = list

    fun isSaved(kind: String, threadId: String, id: String): Boolean = list.any { it.key == savedKey(kind, threadId, id) }

    /** Saves the message, or removes it when it was already saved. Returns true when it is saved afterwards. */
    fun toggle(snapshot: SavedMessage): Boolean {
        if (list.any { it.key == snapshot.key }) {
            list = list.filterNot { it.key == snapshot.key }
            return false
        }
        list = listOf(snapshot) + list
        return true
    }

    fun remove(key: String): Boolean {
        val next = list.filterNot { it.key == key }
        val removed = next.size != list.size
        list = next
        return removed
    }

    /** Case-insensitive match over the text, the attachment title, the sender and the chat name. */
    fun search(query: String): List<SavedMessage> {
        val q = query.trim()
        if (q.isEmpty()) return list
        return list.filter {
            it.text.contains(q, ignoreCase = true) ||
                it.attachTitle.orEmpty().contains(q, ignoreCase = true) ||
                it.fromName.contains(q, ignoreCase = true) ||
                it.chatName.contains(q, ignoreCase = true)
        }
    }

    fun toJson(): String = json.encodeToString(list)

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** Reads what [toJson] wrote; anything unreadable gives an empty store rather than a crash. */
        fun fromJson(raw: String?): SavedStore {
            if (raw.isNullOrBlank()) return SavedStore()
            return SavedStore(runCatching { json.decodeFromString<List<SavedMessage>>(raw) }.getOrDefault(emptyList()))
        }
    }
}

/** Groups already-ordered saved messages by chat; groups are ordered by their newest entry. */
fun groupSavedByChat(items: List<SavedMessage>): List<Pair<String, List<SavedMessage>>> =
    items.groupBy { "${it.kind}:${it.threadId}" }.values.map { it.first().chatName to it }

const val HEART_KEY = "heart"

/** Double-tap react: only real, live messages count. System rows, call logs and pending bubbles never reach here. */
fun canDoubleTapReact(msg: ChatMessage): Boolean = !msg.recalled && msg.attachment?.kind != "call"

/** Whether I already reacted with ❤️; the double-tap then removes it instead of adding it. */
fun hasMyHeart(msg: ChatMessage): Boolean = msg.reactions.any { it.mine && it.key == HEART_KEY }

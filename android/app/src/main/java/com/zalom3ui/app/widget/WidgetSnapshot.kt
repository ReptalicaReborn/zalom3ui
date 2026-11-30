package com.zalom3ui.app.widget

import com.zalom3ui.app.data.ChatMessage
import com.zalom3ui.app.data.ThreadSummary
import com.zalom3ui.app.ui.HIDDEN_PREVIEW
import com.zalom3ui.app.ui.ScreenPrivacy
import com.zalom3ui.app.ui.chatNamePlaceholder
import com.zalom3ui.app.ui.preview
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * What the home-screen widget shows, kept as a small JSON file so the widget never needs the app's core or view model.
 * Everything here is plain Kotlin (no Android types) so it can be unit tested on the JVM.
 */
@Serializable
data class WidgetChat(
    val kind: String,
    val id: String,
    val name: String,
    val preview: String = "",
    val ts: Long = 0L,
    val unread: Int = 0,
    val avatar: String = "",
) {
    val key: String get() = "$kind:$id"
    val isGroup: Boolean get() = kind == "group"
}

@Serializable
data class WidgetSnapshot(val chats: List<WidgetChat> = emptyList(), val updatedAt: Long = 0L)

/** What the user picked for the widget (Settings → Extras → Widget). */
data class WidgetOptions(val unreadOnly: Boolean = false, val showPreviews: Boolean = true)

/** One row as drawn, with the "Hide on screen" switches already applied. */
data class WidgetRow(
    val key: String,
    val kind: String,
    val id: String,
    val name: String,
    val preview: String,
    val time: Long,
    val unread: Int,
    /** Empty when there is no avatar to load or avatars are hidden. */
    val avatar: String,
    val hideAvatar: Boolean,
    val isGroup: Boolean,
)

object WidgetLogic {
    const val MAX_CHATS = 30
    const val MIN_WRITE_GAP_MS = 2_000L

    private val json = Json { ignoreUnknownKeys = true }

    /** Newest first (pinned chats get no priority: a widget is a "what is new" list), hidden chats left out. */
    fun buildSnapshot(
        threads: List<ThreadSummary>,
        hiddenKeys: Set<String> = emptySet(),
        now: Long = 0L,
        limit: Int = MAX_CHATS,
    ): WidgetSnapshot {
        val chats = threads.asSequence()
            .filter { it.key !in hiddenKeys }
            .map { it.toWidgetChat() }
            .sortedByDescending { it.ts }
            .take(limit)
            .toList()
        return WidgetSnapshot(chats, now)
    }

    private fun ThreadSummary.toWidgetChat() = WidgetChat(
        kind = kind,
        id = id,
        name = name,
        preview = preview(lastMessage),
        ts = lastMessage?.ts ?: 0L,
        unread = unread,
        avatar = avatar,
    )

    /**
     * A message that arrived while the chat list in memory is not being updated (the app's screens are closed): moves its
     * chat to the top with the new preview and one more unread. An unknown chat is added without an avatar.
     */
    fun withIncoming(snapshot: WidgetSnapshot, msg: ChatMessage, threadName: String, limit: Int = MAX_CHATS): WidgetSnapshot {
        val key = "${msg.threadKind}:${msg.threadId}"
        val old = snapshot.chats.firstOrNull { it.key == key }
        // An older message (a late history sync) must not push a newer preview out.
        if (old != null && old.ts > msg.ts) return snapshot
        val updated = WidgetChat(
            kind = msg.threadKind,
            id = msg.threadId,
            name = old?.name ?: threadName.ifBlank { msg.fromName.ifBlank { "Chat" } },
            preview = preview(msg),
            ts = msg.ts,
            unread = (old?.unread ?: 0) + if (msg.isSelf) 0 else 1,
            avatar = old?.avatar.orEmpty(),
        )
        val chats = (snapshot.chats.filter { it.key != key } + updated).sortedByDescending { it.ts }
        return snapshot.copy(chats = chats.take(limit))
    }

    /** The rows to draw, after the "Unread only" filter and the "Hide on screen" switches. */
    fun rows(snapshot: WidgetSnapshot, options: WidgetOptions, privacy: ScreenPrivacy, limit: Int = MAX_CHATS): List<WidgetRow> =
        snapshot.chats.asSequence()
            .filter { !options.unreadOnly || it.unread > 0 }
            .take(limit)
            .map { c ->
                WidgetRow(
                    key = c.key,
                    kind = c.kind,
                    id = c.id,
                    name = if (privacy.hideNames) chatNamePlaceholder(c.isGroup) else c.name,
                    preview = when {
                        !options.showPreviews -> ""
                        privacy.hideLatest -> HIDDEN_PREVIEW
                        else -> c.preview
                    },
                    time = c.ts,
                    unread = c.unread,
                    avatar = if (privacy.hideAvatars) "" else c.avatar,
                    hideAvatar = privacy.hideAvatars,
                    isGroup = c.isGroup,
                )
            }
            .toList()

    fun encode(snapshot: WidgetSnapshot): String = json.encodeToString(WidgetSnapshot.serializer(), snapshot)

    /** Null for a missing or damaged file: the widget then shows its sign-in hint instead of crashing. */
    fun decode(text: String?): WidgetSnapshot? =
        text?.let { runCatching { json.decodeFromString(WidgetSnapshot.serializer(), it) }.getOrNull() }

    /** How long to wait before the next write so there is at most one per [gap]: 0 means write now. */
    fun writeDelayMs(lastWriteMs: Long?, now: Long, gap: Long = MIN_WRITE_GAP_MS): Long {
        if (lastWriteMs == null) return 0L
        return (lastWriteMs + gap - now).coerceIn(0L, gap)
    }

    /** Shown when there is nothing to list; no file at all means the app was never opened or is signed out. */
    fun emptyText(snapshot: WidgetSnapshot?, options: WidgetOptions): String = when {
        // Not written yet: signed out, or the app has not run since the widget was added.
        snapshot == null -> "Open Zalỏ to load your chats"
        snapshot.chats.isEmpty() -> "No chats yet"
        options.unreadOnly -> "No unread chats"
        else -> "No chats yet"
    }
}

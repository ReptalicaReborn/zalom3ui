package com.zalom3ui.app.data

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

/** A chat in a label. The core maps Zalo's `u123` / `g456` ids to these, so [key] equals [ThreadRef.key]. */
@Immutable
@Serializable
data class LabelThread(val kind: String, val id: String) {
    val key: String get() = "$kind:$id"
}

/**
 * One Zalo chat label ("phân loại"), as `GET /api/labels` returns it. [id] 0 means a label that does not exist on Zalo
 * yet; the core gives it a real id. [textKey], [offset] and [createTime] are Zalo's own bookkeeping, sent back as is.
 */
@Immutable
@Serializable
data class ChatLabel(
    val id: Long = 0,
    val text: String = "",
    val color: String = "",
    val emoji: String = "",
    val textKey: String = "",
    val offset: Long? = null,
    val createTime: Long? = null,
    val threads: List<LabelThread> = emptyList(),
)

@Serializable
data class LabelsResponse(val version: Long = 0, val lastUpdateTime: Long = 0, val labels: List<ChatLabel> = emptyList())

@Serializable
data class PutLabelsBody(val labels: List<ChatLabel>, val version: Long? = null)

/** Colors offered for a new label (hex, like Zalo's `color` field). */
val LABEL_PALETTE: List<String> = listOf(
    "#F5222D", "#FA8C16", "#FADB14", "#52C41A", "#13C2C2",
    "#1890FF", "#2F54EB", "#722ED1", "#EB2F96", "#8C8C8C",
)

/** ARGB for a label color like `#1890FF` (or `1890FF`); null when it is not a hex color. */
fun labelColorArgb(hex: String): Long? {
    val digits = hex.trim().removePrefix("#")
    if (digits.length != 6 && digits.length != 8) return null
    val value = digits.toLongOrNull(16) ?: return null
    return if (digits.length == 6) 0xFF000000L or value else value
}

/** The labels each chat has, by thread key, in label order. */
fun labelsByThread(labels: List<ChatLabel>): Map<String, List<ChatLabel>> {
    val out = LinkedHashMap<String, MutableList<ChatLabel>>()
    for (label in labels) for (t in label.threads) out.getOrPut(t.key) { mutableListOf() }.add(label)
    return out
}

/** The chats in label [labelId]; all of them when [labelId] is null or no longer exists. */
fun filterByLabel(chats: List<ThreadSummary>, labels: List<ChatLabel>, labelId: Long?): List<ThreadSummary> {
    val label = labels.firstOrNull { it.id == labelId } ?: return chats
    val keys = label.threads.mapTo(HashSet()) { it.key }
    return chats.filter { it.key in keys }
}

/** [labels] with chat [thread] in exactly the labels of [selectedIds]. */
fun withThreadLabels(labels: List<ChatLabel>, thread: ThreadRef, selectedIds: Set<Long>): List<ChatLabel> =
    labels.map { label ->
        val has = label.threads.any { it.key == thread.key }
        val wants = label.id in selectedIds
        when {
            wants && !has -> label.copy(threads = label.threads + LabelThread(thread.kind, thread.id))
            !wants && has -> label.copy(threads = label.threads.filterNot { it.key == thread.key })
            else -> label
        }
    }

/**
 * A new label ([edited] with id 0) goes last, on [thread] when one is given; an existing one is replaced but keeps its
 * chats.
 */
fun withLabelSaved(labels: List<ChatLabel>, edited: ChatLabel, thread: ThreadRef? = null): List<ChatLabel> {
    if (edited.id == 0L || labels.none { it.id == edited.id }) {
        val chats = listOfNotNull(thread?.let { LabelThread(it.kind, it.id) })
        return labels + edited.copy(id = 0, text = edited.text.trim(), emoji = edited.emoji.trim(), threads = chats)
    }
    return labels.map {
        if (it.id == edited.id) it.copy(text = edited.text.trim(), color = edited.color, emoji = edited.emoji.trim()) else it
    }
}

fun withLabelDeleted(labels: List<ChatLabel>, id: Long): List<ChatLabel> = labels.filterNot { it.id == id }

/** A label needs a name. */
fun isValidLabelName(text: String): Boolean = text.trim().isNotEmpty()

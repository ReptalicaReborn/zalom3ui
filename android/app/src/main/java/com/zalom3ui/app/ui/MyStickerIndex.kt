package com.zalom3ui.app.ui

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One saved image or GIF in "My stickers": [file] is its name inside the app's private mystickers folder. */
@Serializable
data class MyStickerEntry(val id: String, val file: String, val gif: Boolean = false)

/**
 * The order of the user's own stickers (Settings → Extras → Stickers → My stickers). Pure logic, no Android, so it is
 * unit-tested on the JVM; the picture files themselves are handled by [MyStickerStore].
 */
@Serializable
data class MyStickerIndex(val items: List<MyStickerEntry> = emptyList()) {
    /** Adds [entry] at the front; returns this unchanged when the id is known or the shelf is full. */
    fun withAdded(entry: MyStickerEntry): MyStickerIndex =
        if (items.size >= MAX_ITEMS || items.any { it.id == entry.id }) this else copy(items = listOf(entry) + items)

    fun without(id: String): MyStickerIndex = copy(items = items.filter { it.id != id })

    /** Moves a sticker one place toward the front (-1) or the back (+1); the ends stay put. */
    fun moved(id: String, by: Int): MyStickerIndex {
        val from = items.indexOfFirst { it.id == id }
        val to = from + by
        if (from < 0 || to !in items.indices) return this
        val list = items.toMutableList()
        list.add(to, list.removeAt(from))
        return copy(items = list)
    }

    fun toJson(): String = JSON.encodeToString(serializer(), this)

    companion object {
        const val MAX_ITEMS = 60
        private val JSON = Json { ignoreUnknownKeys = true }

        /** Unreadable input is an empty list, not a crash. */
        fun fromJson(text: String?): MyStickerIndex {
            if (text.isNullOrBlank()) return MyStickerIndex()
            val parsed = runCatching { JSON.decodeFromString(serializer(), text) }.getOrNull() ?: return MyStickerIndex()
            return MyStickerIndex(parsed.items.distinctBy { it.id }.take(MAX_ITEMS))
        }
    }
}

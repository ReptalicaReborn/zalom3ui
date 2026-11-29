package com.zalom3ui.app.ui

import com.zalom3ui.app.data.StickerInfo
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Recent and favorite stickers (Settings → Extras → Stickers). Pure logic, no Android, so it is unit-tested on the JVM.
 * Each sticker keeps everything needed to show and re-send it (id, category, type, thumbnail URL), so no lookup is needed.
 */
@Serializable
data class StickerBook(
    /** Newest first, no duplicates. */
    val recent: List<StickerInfo> = emptyList(),
    /** Newest star first. */
    val favorites: List<StickerInfo> = emptyList(),
) {
    /** Moves [sticker] to the front of the recent list (dropping an older copy) and keeps at most [MAX_RECENT]. */
    fun withRecent(sticker: StickerInfo): StickerBook =
        copy(recent = (listOf(sticker) + recent.filter { it.id != sticker.id }).take(MAX_RECENT))

    fun isFavorite(id: Long): Boolean = favorites.any { it.id == id }

    /** Stars the sticker, or unstars it if it already is. */
    fun withFavoriteToggled(sticker: StickerInfo): StickerBook =
        if (isFavorite(sticker.id)) copy(favorites = favorites.filter { it.id != sticker.id })
        else copy(favorites = listOf(sticker) + favorites)

    fun withoutRecent(): StickerBook = copy(recent = emptyList())

    fun toJson(): String = JSON.encodeToString(serializer(), this)

    companion object {
        const val MAX_RECENT = 24
        private val JSON = Json { ignoreUnknownKeys = true }

        /** Anything unreadable (first run, a damaged file) is an empty book rather than a crash. */
        fun fromJson(text: String?): StickerBook {
            if (text.isNullOrBlank()) return StickerBook()
            val book = runCatching { JSON.decodeFromString(serializer(), text) }.getOrNull() ?: return StickerBook()
            return StickerBook(book.recent.distinctBy { it.id }.take(MAX_RECENT), book.favorites.distinctBy { it.id })
        }
    }
}

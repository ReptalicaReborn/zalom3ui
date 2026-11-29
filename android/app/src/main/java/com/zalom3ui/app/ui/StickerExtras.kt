package com.zalom3ui.app.ui

import android.content.Context
import android.content.SharedPreferences
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Mood
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.zalom3ui.app.data.StickerInfo

/** Thin SharedPreferences wrapper over [StickerBook]; the switch and the lists live in their own prefs file. */
class StickerExtrasStore private constructor(private val prefs: SharedPreferences) {
    var enabled by mutableStateOf(prefs.getBoolean(KEY_ENABLED, false))
        private set
    var book by mutableStateOf(StickerBook.fromJson(prefs.getString(KEY_BOOK, null)))
        private set

    fun switchTo(on: Boolean) {
        enabled = on
        prefs.edit().putBoolean(KEY_ENABLED, on).apply()
    }

    /** Called when a sticker is sent from the panel; does nothing while the feature is off. */
    fun recordSent(sticker: StickerInfo) {
        if (enabled) save(book.withRecent(sticker))
    }

    fun toggleFavorite(sticker: StickerInfo) {
        if (enabled) save(book.withFavoriteToggled(sticker))
    }

    fun clearRecent() = save(book.withoutRecent())

    private fun save(next: StickerBook) {
        book = next
        prefs.edit().putString(KEY_BOOK, next.toJson()).apply()
    }

    companion object {
        private const val KEY_ENABLED = "enabled"
        private const val KEY_BOOK = "book"
        @Volatile private var instance: StickerExtrasStore? = null

        fun get(context: Context): StickerExtrasStore = instance ?: synchronized(this) {
            instance ?: StickerExtrasStore(
                context.applicationContext.getSharedPreferences("extras_stickers", Context.MODE_PRIVATE),
            ).also { instance = it }
        }
    }
}

/** Settings → Extras → Stickers rows. */
fun stickerExtrasItems(): List<@Composable () -> Unit> = listOf<@Composable () -> Unit>(
    { StickerSwitchRow() },
    { ClearRecentStickersRow() },
) + myStickerExtrasItems()

@Composable
private fun StickerSwitchRow() {
    val store = StickerExtrasStore.get(LocalContext.current)
    ListItem(
        modifier = Modifier.clickable { store.switchTo(!store.enabled) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(Icons.Outlined.Mood, null) },
        headlineContent = { Text("Recent & favorite stickers") },
        supportingContent = { Text("Show them in the sticker panel; long-press a sticker to star it") },
        trailingContent = { Switch(checked = store.enabled, onCheckedChange = store::switchTo) },
    )
}

@Composable
private fun ClearRecentStickersRow() {
    val context = LocalContext.current
    val store = StickerExtrasStore.get(context)
    ListItem(
        modifier = Modifier.clickable {
            store.clearRecent()
            Toast.makeText(context, "Recent stickers cleared", Toast.LENGTH_SHORT).show()
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(Icons.Outlined.DeleteSweep, null) },
        headlineContent = { Text("Clear recent stickers") },
        supportingContent = { Text("Favorites are kept") },
    )
}

/** My stickers, favorites and recent stickers above the search results. Draws nothing for a part that is off or empty. */
@Composable
fun StickerShelves(
    store: StickerExtrasStore,
    mine: MyStickerStore,
    onPick: (StickerInfo) -> Unit,
    onSendFile: (android.net.Uri) -> Unit,
) {
    val book = store.book
    Column {
        if (mine.enabled) MyStickerShelf(mine, onSendFile)
        if (!store.enabled) return@Column
        if (book.favorites.isNotEmpty()) StickerShelf("Favorites", book.favorites, store, onPick)
        if (book.recent.isNotEmpty()) StickerShelf("Recent", book.recent, store, onPick)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun StickerShelf(title: String, stickers: List<StickerInfo>, store: StickerExtrasStore, onPick: (StickerInfo) -> Unit) {
    Text(
        title,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 16.dp, top = 4.dp),
    )
    LazyRow(contentPadding = PaddingValues(horizontal = 8.dp)) {
        items(stickers, key = { it.id }) { sticker ->
            var menu by remember { mutableStateOf(false) }
            StickerImage(
                sticker.url,
                Modifier
                    .padding(4.dp)
                    .size(72.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .combinedClickable(onClick = { onPick(sticker) }, onLongClick = { menu = true }),
            )
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text(if (store.book.isFavorite(sticker.id)) "Remove from favorites" else "Add to favorites") },
                    onClick = {
                        menu = false
                        store.toggleFavorite(sticker)
                    },
                )
            }
        }
    }
}

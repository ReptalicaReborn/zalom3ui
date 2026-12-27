package com.zalom3ui.app.ui

import android.net.Uri
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.zalom3ui.app.data.StickerInfo
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

/** Words Zalo's sticker search knows well, offered before anything is typed. */
val STICKER_SUGGESTIONS = listOf("hi", "ok", "haha", "love", "cảm ơn", "buồn", "chúc ngủ ngon", "yêu", "giận", "wow")

/** Shared sticker search bar, suggestion chips, and adaptive grid used by both [StickerSheet] and [EmojiStickerDrawer]. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalFoundationApi::class)
@Composable
fun StickerPickerContent(
    search: StickerSearch,
    onSearch: (String) -> Unit,
    onPick: (StickerInfo) -> Unit,
    modifier: Modifier = Modifier,
    onSendFile: (Uri) -> Unit = {},
) {
    var query by rememberSaveable { mutableStateOf(search.query.ifEmpty { STICKER_SUGGESTIONS.first() }) }
    // Recent and favorites are optional (Settings → Extras); with the switch off nothing here changes.
    val extras = StickerExtrasStore.get(LocalContext.current)
    val mine = MyStickerStore.get(LocalContext.current)
    val pick: (StickerInfo) -> Unit = { sticker ->
        extras.recordSent(sticker)
        onPick(sticker)
    }
    // Debounced, so typing a word doesn't search every letter.
    LaunchedEffect(query) {
        if (query.isNotBlank()) {
            delay(350)
            if (query.trim() != search.query) onSearch(query)
        }
    }
    Column(modifier) {
        SearchPill(
            query = query,
            onQuery = { query = it },
            placeholder = "Search stickers",
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(vertical = 6.dp),
            contentPadding = PaddingValues(horizontal = 12.dp),
        ) {
            items(STICKER_SUGGESTIONS) { word ->
                FilterChip(selected = query.trim() == word, onClick = { query = word }, label = { Text(word) })
            }
        }
        Box(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(min = 160.dp)) {
            when {
                search.loading && search.results.isEmpty() -> LoadingIndicator(Modifier.align(Alignment.Center))
                search.results.isEmpty() && search.query.isNotEmpty() && !search.loading -> Text(
                    "No stickers for \"${search.query}\"",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.Center),
                )
                else -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(88.dp),
                    modifier = Modifier.padding(horizontal = 8.dp),
                ) {
                    if (extras.enabled || mine.enabled) {
                        item(span = { GridItemSpan(maxLineSpan) }) { StickerShelves(extras, mine, pick, onSendFile) }
                    }
                    items(search.results, key = { it.id }) { sticker ->
                        var menu by remember { mutableStateOf(false) }
                        StickerImage(
                            sticker.url,
                            Modifier
                                .padding(4.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .combinedClickable(onClick = { pick(sticker) }, onLongClick = { if (extras.enabled) menu = true }),
                        )
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(
                                text = { Text(if (extras.book.isFavorite(sticker.id)) "Remove from favorites" else "Add to favorites") },
                                onClick = {
                                    menu = false
                                    extras.toggleFavorite(sticker)
                                },
                            )
                        }
                    }
                }
            }
            if (search.loading && search.results.isNotEmpty()) {
                val barModifier = Modifier.fillMaxWidth().align(Alignment.TopCenter)
                if (LocalReducedMotion.current) {
                    LinearProgressIndicator(barModifier)
                } else {
                    LinearWavyProgressIndicator(barModifier)
                }
            }
        }
    }
}

/** Zalo's sticker search: type a word (or pick one), tap a sticker to send it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StickerSheet(
    search: StickerSearch,
    onSearch: (String) -> Unit,
    onPick: (StickerInfo) -> Unit,
    onDismiss: () -> Unit,
    onSendFile: (Uri) -> Unit = {},
) {
    val layout = LocalFoldableLayout.current
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        StickerPickerContent(
            search = search,
            onSearch = onSearch,
            onPick = onPick,
            onSendFile = onSendFile,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(
                    min = if (layout.isCompactHeight) 160.dp else 320.dp,
                    max = adaptiveSheetMaxHeightDp(layout.heightDp),
                )
                .padding(bottom = 16.dp),
        )
    }
}

@Composable
fun RenameGroupDialog(current: String, onDismiss: () -> Unit, onRename: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename group") },
        text = {
            OutlinedTextField(value = name, onValueChange = { name = it.take(100) }, singleLine = true, label = { Text("Group name") })
        },
        confirmButton = {
            TextButton(onClick = { onRename(name) }, enabled = name.isNotBlank() && name.trim() != current) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Official wording: leaving deletes the chat here; "silently" only tells the group's admins. */
@Composable
fun LeaveGroupDialog(name: String, onDismiss: () -> Unit, onLeave: (silent: Boolean) -> Unit) {
    var silent by rememberSaveable { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Leave $name?") },
        text = {
            Column {
                Text("You won't see this group's messages any more, and the chat is removed from this phone.")
                Spacer(Modifier.height(12.dp))
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { silent = !silent },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = silent, onCheckedChange = { silent = it })
                    Spacer(Modifier.width(4.dp))
                    Column {
                        Text("Leave silently", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "Only the group's owner and deputies are told",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onLeave(silent) }) { Text("Leave", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Overall upload progress by chat key (see [AppViewModel.uploadProgress]); provided at the app root. */
val LocalUploadProgress = staticCompositionLocalOf<StateFlow<Map<String, Float>>?> { null }

/**
 * [UploadingNote] for one chat. The progress flow is collected here, not in the chat screen, so the ~10 progress ticks
 * a second recompose only this note.
 */
@Composable
fun UploadingNoteHost(threadKey: String, count: Int) {
    val flow = LocalUploadProgress.current
    val progress = flow?.collectAsState()?.value?.get(threadKey)
    UploadingNote(count, progress)
}

/**
 * "Sending N files… 45%" with a determinate wavy bar. [progress] is 0..1, or null while no byte count is known (the bar
 * then sits flat at 0). The wave never travels (waveSpeed 0), so nothing animates between progress changes: the bar only
 * redraws while [animateFloatAsState] eases to a new value, then goes idle again.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun UploadingNote(count: Int, progress: Float? = null) {
    val reducedMotion = LocalReducedMotion.current
    val rawProgress = progress?.coerceIn(0f, 1f) ?: 0f
    val displayedProgress = if (reducedMotion) {
        rawProgress
    } else {
        animateFloatAsState(
            targetValue = rawProgress,
            animationSpec = tween(durationMillis = 150, easing = LinearEasing),
            label = "UploadProgress",
        ).value
    }
    val hasProgress = progress != null
    val label = (if (count == 1) "Sending 1 file…" else "Sending $count files…") +
        (if (progress != null) " ${(progress.coerceIn(0f, 1f) * 100).toInt()}%" else "")
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.CloudUpload,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Text(
                    label,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (reducedMotion) {
                LinearProgressIndicator(
                    progress = { displayedProgress },
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                )
            } else {
                LinearWavyProgressIndicator(
                    progress = { displayedProgress },
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                    amplitude = { if (hasProgress) 1f else 0f },
                    waveSpeed = 0.dp,
                )
            }
        }
    }
}

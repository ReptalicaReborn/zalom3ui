package com.zalom3ui.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zalom3ui.app.data.ChatLabel
import com.zalom3ui.app.data.LABEL_PALETTE
import com.zalom3ui.app.data.ThreadRef
import com.zalom3ui.app.data.isValidLabelName
import com.zalom3ui.app.data.labelColorArgb
import com.zalom3ui.app.data.labelsByThread
import com.zalom3ui.app.data.withLabelDeleted
import com.zalom3ui.app.data.withLabelSaved
import com.zalom3ui.app.data.withThreadLabels

/** The view model's label state. [enabled] follows Settings → Extras → Labels; while off, [labels] stays empty. */
@Immutable
data class LabelsState(val enabled: Boolean = false, val labels: List<ChatLabel> = emptyList())

/** What the chat list and settings need: the labels, who has which, and how to save a new list. */
@Immutable
class ChatLabelsUi(
    val enabled: Boolean = false,
    val labels: List<ChatLabel> = emptyList(),
    val byThread: Map<String, List<ChatLabel>> = emptyMap(),
    val save: (List<ChatLabel>) -> Unit = {},
)

val LocalChatLabels = staticCompositionLocalOf { ChatLabelsUi() }

/** Provides [LocalChatLabels] and tells the view model when the settings switch changes. */
@Composable
fun ProvideChatLabels(vm: AppViewModel, content: @Composable () -> Unit) {
    val show = rememberShowLabels()
    LaunchedEffect(show) { vm.setLabelsEnabled(show) }
    val state by vm.labels.collectAsStateWithLifecycle()
    val ui = remember(state, vm) {
        ChatLabelsUi(state.enabled, state.labels, labelsByThread(state.labels), vm::saveLabels)
    }
    CompositionLocalProvider(LocalChatLabels provides ui, content = content)
}

private fun labelColor(label: ChatLabel): Color =
    labelColorArgb(label.color)?.let { Color(it) } ?: Color(0xFF8C8C8C)

@Composable
private fun LabelDot(label: ChatLabel, size: androidx.compose.ui.unit.Dp = 8.dp) {
    Box(Modifier.size(size).clip(CircleShape).background(labelColor(label)))
}

/** The label filter row above the chat list: "All", then each label. */
@Composable
fun LabelChipsRow(labels: List<ChatLabel>, selected: Long?, onSelect: (Long?) -> Unit) {
    LazyRow(
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(bottom = 4.dp),
    ) {
        item(key = "all") {
            FilterChip(selected = selected == null, onClick = { onSelect(null) }, label = { Text("All") })
        }
        items(labels, key = { it.id }) { label ->
            FilterChip(
                selected = selected == label.id,
                onClick = { onSelect(if (selected == label.id) null else label.id) },
                leadingIcon = {
                    if (label.emoji.isNotBlank()) Text(label.emoji) else LabelDot(label, 10.dp)
                },
                label = { Text(label.text, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            )
        }
    }
}

/** A chat row's labels as small colored dots (at most three, then "+n"). */
@Composable
fun LabelDots(tags: List<ChatLabel>) {
    if (tags.isEmpty()) return
    Row(
        Modifier.padding(start = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        tags.take(3).forEach { LabelDot(it) }
        if (tags.size > 3) {
            Text("+${tags.size - 3}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Long-press → Labels: tick the labels this chat should have; also create, edit and delete labels. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LabelAssignSheet(thread: ThreadRef, ui: ChatLabelsUi, onDismiss: () -> Unit) {
    var editing by remember { mutableStateOf<ChatLabel?>(null) }
    val mine = ui.byThread[thread.key].orEmpty().mapTo(HashSet()) { it.id }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(bottom = 20.dp),
        ) {
            Text(
                "Labels",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            )
            ui.labels.forEach { label ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable {
                            val next = if (label.id in mine) mine - label.id else mine + label.id
                            ui.save(withThreadLabels(ui.labels, thread, next))
                        }
                        .padding(start = 16.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = label.id in mine, onCheckedChange = null)
                    Spacer(Modifier.width(12.dp))
                    if (label.emoji.isNotBlank()) Text(label.emoji) else LabelDot(label, 12.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(label.text, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    IconButton(onClick = { editing = label }) { Icon(Icons.Outlined.Edit, "Edit ${label.text}") }
                }
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { editing = ChatLabel(color = LABEL_PALETTE.first()) }
                    .padding(horizontal = 24.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.Add, null)
                Spacer(Modifier.width(16.dp))
                Text("New label")
            }
        }
    }
    editing?.let { label ->
        LabelEditDialog(
            label = label,
            onDismiss = { editing = null },
            onSave = { edited ->
                editing = null
                // A label made from a chat's menu is put on that chat straight away.
                ui.save(withLabelSaved(ui.labels, edited, thread))
            },
            onDelete = { id ->
                editing = null
                ui.save(withLabelDeleted(ui.labels, id))
            },
        )
    }
}

/** Create ([label] id 0) or edit a label: name, color from [LABEL_PALETTE], optional emoji; existing ones can be deleted. */
@Composable
fun LabelEditDialog(label: ChatLabel, onDismiss: () -> Unit, onSave: (ChatLabel) -> Unit, onDelete: (Long) -> Unit) {
    var text by remember { mutableStateOf(label.text) }
    var color by remember { mutableStateOf(label.color.ifBlank { LABEL_PALETTE.first() }) }
    var emoji by remember { mutableStateOf(label.emoji) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (label.id == 0L) "New label" else "Edit label") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(MAX_LABEL_NAME) },
                    label = { Text("Name") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = emoji,
                    onValueChange = { emoji = it.take(MAX_LABEL_EMOJI) },
                    label = { Text("Emoji (optional)") },
                    singleLine = true,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    LABEL_PALETTE.forEach { hex ->
                        val c = Color(labelColorArgb(hex) ?: 0xFF8C8C8C)
                        Box(
                            Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(c)
                                .then(if (hex == color) Modifier.border(BorderStroke(3.dp, MaterialTheme.colorScheme.onSurface), CircleShape) else Modifier)
                                .clickable { color = hex },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (hex == color) Icon(Icons.Filled.Check, "Selected", tint = Color.White, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = isValidLabelName(text),
                onClick = { onSave(label.copy(text = text, color = color, emoji = emoji)) },
            ) { Text("Save") }
        },
        dismissButton = {
            Row {
                if (label.id != 0L) {
                    TextButton(onClick = { onDelete(label.id) }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

private const val MAX_LABEL_NAME = 30
private const val MAX_LABEL_EMOJI = 8

/** Settings → Extras → Labels → Manage labels: every label with edit, plus "New label". */
@Composable
fun ManageLabelsDialog(ui: ChatLabelsUi, onDismiss: () -> Unit) {
    var editing by remember { mutableStateOf<ChatLabel?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Labels") },
        text = {
            Column {
                if (ui.labels.isEmpty()) {
                    Text("No labels yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                ui.labels.forEach { label ->
                    Row(
                        Modifier.fillMaxWidth().clickable { editing = label }.padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (label.emoji.isNotBlank()) Text(label.emoji) else LabelDot(label, 12.dp)
                        Spacer(Modifier.width(12.dp))
                        Text(label.text, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${label.threads.size}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                TextButton(onClick = { editing = ChatLabel(color = LABEL_PALETTE.first()) }) { Text("New label") }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
    editing?.let { label ->
        LabelEditDialog(
            label = label,
            onDismiss = { editing = null },
            onSave = { edited ->
                editing = null
                ui.save(withLabelSaved(ui.labels, edited))
            },
            onDelete = { id ->
                editing = null
                ui.save(withLabelDeleted(ui.labels, id))
            },
        )
    }
}

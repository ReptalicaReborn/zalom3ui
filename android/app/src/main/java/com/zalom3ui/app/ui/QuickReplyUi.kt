package com.zalom3ui.app.ui

import android.content.Context
import android.text.format.DateFormat
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.util.Date

/** The user's own Zalo name, for {me}; provided once by the app root. */
val LocalOwnName = staticCompositionLocalOf<String?> { null }

/** The "Quick replies" section of Settings → Extras: the switch and the list manager. */
fun quickReplyExtrasItems(): List<@Composable () -> Unit> = listOf(
    { QuickReplySwitchRow() },
    { QuickReplyManageRow() },
)

@Composable
private fun QuickReplySwitchRow() {
    QuickReplies.init(LocalContext.current)
    val enabled by QuickReplies.enabled.collectAsState()
    ListItem(
        modifier = Modifier.clickable { QuickReplies.setEnabled(!enabled) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(Icons.Outlined.Bolt, null) },
        headlineContent = { Text("Quick replies") },
        supportingContent = {
            Text("Type / in a chat to pick a saved answer, or use the button in the message box. {name}, {me}, {date} and {time} are filled in when you insert one.")
        },
        trailingContent = { Switch(checked = enabled, onCheckedChange = { QuickReplies.setEnabled(it) }) },
    )
}

@Composable
private fun QuickReplyManageRow() {
    QuickReplies.init(LocalContext.current)
    val replies by QuickReplies.replies.collectAsState()
    var open by remember { mutableStateOf(false) }
    ListItem(
        modifier = Modifier.clickable { open = true },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(Icons.Outlined.Edit, null) },
        headlineContent = { Text("Manage quick replies (${replies.size})") },
    )
    if (open) QuickReplyManager(onClose = { open = false })
}

/** Full-screen list to add, edit, delete and reorder replies. Changes are saved straight away. */
@Composable
private fun QuickReplyManager(onClose: () -> Unit) {
    val replies by QuickReplies.replies.collectAsState()
    // -1 = adding a new one, null = no editor open.
    var editing by remember { mutableStateOf<Int?>(null) }
    var deleting by remember { mutableStateOf<Int?>(null) }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Quick replies", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    IconButton(onClick = { editing = -1 }) { Icon(Icons.Outlined.Add, "Add quick reply") }
                    IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, "Close") }
                }
                if (replies.isEmpty()) {
                    Text(
                        "No quick replies yet. Tap + to add one.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
                LazyColumn(Modifier.weight(1f)) {
                    itemsIndexed(replies, key = { _, r -> r.shortcut }) { i, r ->
                        ListItem(
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            headlineContent = { Text("/${r.shortcut}") },
                            supportingContent = { Text(r.text, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                            trailingContent = {
                                Row {
                                    IconButton(onClick = { QuickReplies.setReplies(QuickReplyLogic.move(replies, i, i - 1)) }, enabled = i > 0) {
                                        Icon(Icons.Outlined.KeyboardArrowUp, "Move up")
                                    }
                                    IconButton(onClick = { QuickReplies.setReplies(QuickReplyLogic.move(replies, i, i + 1)) }, enabled = i < replies.lastIndex) {
                                        Icon(Icons.Outlined.KeyboardArrowDown, "Move down")
                                    }
                                    IconButton(onClick = { editing = i }) { Icon(Icons.Outlined.Edit, "Edit") }
                                    IconButton(onClick = { deleting = i }) { Icon(Icons.Outlined.DeleteOutline, "Delete") }
                                }
                            },
                        )
                    }
                }
            }
        }
    }
    editing?.let { index ->
        QuickReplyEditor(
            initial = replies.getOrNull(index),
            existing = replies,
            index = index,
            onDismiss = { editing = null },
            onSave = { r ->
                QuickReplies.setReplies(if (index in replies.indices) replies.toMutableList().also { it[index] = r } else replies + r)
                editing = null
            },
        )
    }
    deleting?.let { index ->
        val r = replies.getOrNull(index)
        if (r == null) deleting = null else AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete /${r.shortcut}?") },
            confirmButton = {
                TextButton(onClick = { QuickReplies.setReplies(replies.filterIndexed { i, _ -> i != index }); deleting = null }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun QuickReplyEditor(initial: QuickReply?, existing: List<QuickReply>, index: Int, onDismiss: () -> Unit, onSave: (QuickReply) -> Unit) {
    var shortcut by remember { mutableStateOf(initial?.shortcut.orEmpty()) }
    var text by remember { mutableStateOf(initial?.text.orEmpty()) }
    val shortcutError = QuickReplyLogic.validateShortcut(shortcut.trim(), existing, index)
    val canSave = shortcutError == null && text.isNotBlank()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "New quick reply" else "Edit quick reply") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = shortcut,
                    onValueChange = { shortcut = it },
                    label = { Text("Shortcut") },
                    prefix = { Text("/") },
                    singleLine = true,
                    // Stay quiet until something is typed, so a new form does not open full of red.
                    isError = shortcut.isNotEmpty() && shortcutError != null,
                    supportingText = { Text(if (shortcut.isNotEmpty() && shortcutError != null) shortcutError else "Letters and digits, e.g. bank") },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("Text") },
                    supportingText = { Text("Placeholders: {name} {me} {date} {time}") },
                    minLines = 3,
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = { TextButton(enabled = canSave, onClick = { onSave(QuickReply(shortcut.trim(), text)) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Small suggestion card shown above the composer while typing "/query". */
@Composable
internal fun QuickReplySuggestions(replies: List<QuickReply>, onPick: (QuickReply) -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        Column(Modifier.padding(vertical = 4.dp)) {
            replies.take(5).forEach { r ->
                Row(
                    Modifier.fillMaxWidth().clickable { onPick(r) }.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("/${r.shortcut}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(12.dp))
                    Text(r.text.replace('\n', ' '), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

/** The full list, opened from the composer button for people who do not remember shortcuts. */
@Composable
internal fun QuickReplyPickerDialog(replies: List<QuickReply>, onPick: (QuickReply) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Quick replies") },
        text = {
            if (replies.isEmpty()) {
                Text("Nothing saved yet. Add some in Settings → Extras → Quick replies.")
            } else {
                LazyColumn(Modifier.heightIn(max = 400.dp)) {
                    itemsIndexed(replies) { _, r ->
                        ListItem(
                            modifier = Modifier.clickable { onPick(r) },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            headlineContent = { Text("/${r.shortcut}") },
                            supportingContent = { Text(r.text, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

/**
 * Reply text with placeholders filled in. [chatName] is the other person's name, or the group's name in a group
 * (there is no single person to greet); [ownName] is the user's own Zalo name, empty when not known.
 */
internal fun expandQuickReply(context: Context, reply: QuickReply, chatName: String, ownName: String?): String {
    val now = Date()
    return QuickReplyLogic.expand(
        reply.text,
        name = chatName,
        me = ownName.orEmpty(),
        date = DateFormat.getDateFormat(context).format(now),
        time = DateFormat.getTimeFormat(context).format(now),
    )
}

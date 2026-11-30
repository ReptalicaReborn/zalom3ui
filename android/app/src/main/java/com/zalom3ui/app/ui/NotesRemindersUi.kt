package com.zalom3ui.app.ui

import android.text.format.DateFormat
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddAlert
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.StickyNote2
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.zalom3ui.app.data.ChatMessage
import com.zalom3ui.app.data.ThreadRef
import com.zalom3ui.app.server.MessageNotifier
import com.zalom3ui.app.server.Reminder
import com.zalom3ui.app.server.ReminderLogic
import com.zalom3ui.app.server.ReminderPreset
import com.zalom3ui.app.server.Reminders
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

/** The "Notes & reminders" section of Settings → Extras. Both switches start off. */
fun notesRemindersExtrasItems(): List<@Composable () -> Unit> = listOf(
    { NotesSwitchRow() },
    { RemindersSwitchRow() },
    { PendingRemindersRow() },
)

@Composable
private fun NotesSwitchRow() {
    ChatNotes.init(LocalContext.current)
    val on by ChatNotes.enabled.collectAsState()
    ListItem(
        modifier = Modifier.clickable { ChatNotes.setEnabled(!on) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(Icons.Outlined.StickyNote2, null) },
        headlineContent = { Text("Notes on chats") },
        supportingContent = { Text("Write a private note on a chat (an address, an order…) in its info screen. Kept on this phone only; never sent to Zalo.") },
        trailingContent = { Switch(checked = on, onCheckedChange = { ChatNotes.setEnabled(it) }) },
    )
}

@Composable
private fun RemindersSwitchRow() {
    val context = LocalContext.current
    Reminders.init(context)
    val on by Reminders.enabled.collectAsState()
    ListItem(
        modifier = Modifier.clickable { Reminders.setEnabled(context, !on) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(Icons.Outlined.AddAlert, null) },
        headlineContent = { Text("Message reminders") },
        supportingContent = { Text("Adds \"Remind me\" to a message's long-press menu. The reminder can arrive a few minutes late.") },
        trailingContent = { Switch(checked = on, onCheckedChange = { Reminders.setEnabled(context, it) }) },
    )
}

@Composable
private fun PendingRemindersRow() {
    val context = LocalContext.current
    val on by Reminders.enabled.collectAsState()
    val items by Reminders.items.collectAsState()
    var open by remember { mutableStateOf(false) }
    ListItem(
        modifier = Modifier.clickable { open = true },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(Icons.Outlined.Notifications, null) },
        headlineContent = { Text("Pending reminders (${items.size})") },
        supportingContent = if (!on && items.isNotEmpty()) ({ Text("Paused while the switch is off") }) else null,
    )
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text("Pending reminders") },
            text = {
                if (items.isEmpty()) {
                    Text("No reminders. Long-press a message and choose Remind me.")
                } else {
                    Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
                        items.forEach { r -> PendingReminderRow(r) { Reminders.remove(context, r.id) } }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { open = false }) { Text("Close") } },
        )
    }
}

@Composable
private fun PendingReminderRow(r: Reminder, onDelete: () -> Unit) {
    val context = LocalContext.current
    ListItem(
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        headlineContent = { Text(r.chatName.ifBlank { "Chat" }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Column {
                Text(formatReminderTime(context, r.dueAt), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Text(r.snippet, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        },
        trailingContent = { IconButton(onClick = onDelete) { Icon(Icons.Outlined.Close, contentDescription = "Delete reminder") } },
    )
}

private fun formatReminderTime(context: android.content.Context, millis: Long): String =
    "${DateFormat.getMediumDateFormat(context).format(millis)}, ${DateFormat.getTimeFormat(context).format(millis)}"

/** The chat info "Note" card. Draws nothing while the feature is off. */
@Composable
fun ChatNoteCard(ref: ThreadRef) {
    ChatNotes.init(LocalContext.current)
    val on by ChatNotes.enabled.collectAsState()
    if (!on) return
    val notes by ChatNotes.notes.collectAsState()
    val note = notes[ref.key].orEmpty()
    var editing by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp).clickable { editing = true }) {
        ListItem(
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            leadingContent = { Icon(Icons.Outlined.EditNote, null) },
            overlineContent = { Text("Note") },
            headlineContent = {
                if (note.isBlank()) Text("Add a note", color = MaterialTheme.colorScheme.onSurfaceVariant)
                else Text(note, maxLines = 6, overflow = TextOverflow.Ellipsis)
            },
            supportingContent = { Text("Only on this phone", style = MaterialTheme.typography.labelSmall) },
        )
    }
    if (editing) ChatNoteDialog(ref) { editing = false }
}

/** A note icon for the chat's top bar, shown only when the chat has a note. Opens the note. */
@Composable
fun ChatNoteButton(ref: ThreadRef) {
    ChatNotes.init(LocalContext.current)
    val on by ChatNotes.enabled.collectAsState()
    val notes by ChatNotes.notes.collectAsState()
    var open by remember { mutableStateOf(false) }
    if (!on || notes[ref.key].isNullOrBlank()) return
    IconButton(onClick = { open = true }) { Icon(Icons.Outlined.StickyNote2, contentDescription = "Chat note") }
    if (open) ChatNoteDialog(ref) { open = false }
}

/** Edits the note as you type; "Done" just closes. */
@Composable
fun ChatNoteDialog(ref: ThreadRef, onDismiss: () -> Unit) {
    var text by remember(ref.key) { mutableStateOf(ChatNotes.notes.value[ref.key].orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Note") },
        text = {
            Column {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it; ChatNotes.setNote(ref.key, it) },
                    placeholder = { Text("Address, order, what they owe…") },
                    minLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    "Saved as you type. Only on this phone; never sent to Zalo.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}

/** Whether "Remind me" should be offered in a message's long-press toolbar. */
@Composable
fun remindersEnabled(): Boolean {
    Reminders.init(LocalContext.current)
    val on by Reminders.enabled.collectAsState()
    return on
}

/** The "Remind me" choices for [msg]; saves the reminder and closes. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemindMeDialog(ref: ThreadRef, chatName: String, msg: ChatMessage, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var step by remember { mutableStateOf(0) } // 0 presets, 1 date, 2 time
    var pickedDate by remember { mutableStateOf<java.time.LocalDate?>(null) }
    val zone = ZoneId.systemDefault()
    val text = msg.text.ifBlank { MessageNotifier.notificationText(msg) }
    val save = { at: Long ->
        Reminders.add(context, ref, msg.id, chatName, text, at)
        val note = if (MessageNotifier.canNotify(context)) "" else " Allow notifications for Zalỏ to see it."
        Toast.makeText(context, "Reminder set for ${formatReminderTime(context, at)}.$note", Toast.LENGTH_LONG).show()
        onDismiss()
    }
    when (step) {
        0 -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Remind me") },
            text = {
                Column {
                    ReminderPreset.entries.forEach { p ->
                        val at = ReminderLogic.dueFor(p, System.currentTimeMillis(), zone)
                        ListItem(
                            modifier = Modifier.clickable { save(at) },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            headlineContent = { Text(p.label) },
                            supportingContent = { Text(formatReminderTime(context, at)) },
                        )
                    }
                    ListItem(
                        modifier = Modifier.clickable { step = 1 },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        headlineContent = { Text("Pick a date and time…") },
                    )
                    Text(
                        "Reminders can arrive a few minutes late.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 16.dp, top = 8.dp),
                    )
                }
            },
            confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        )
        1 -> {
            val state = rememberDatePickerState(initialSelectedDateMillis = System.currentTimeMillis())
            DatePickerDialog(
                onDismissRequest = onDismiss,
                confirmButton = {
                    TextButton(
                        enabled = state.selectedDateMillis != null,
                        onClick = {
                            // The picker reports midnight UTC of the chosen day.
                            pickedDate = Instant.ofEpochMilli(state.selectedDateMillis ?: return@TextButton)
                                .atZone(ZoneOffset.UTC).toLocalDate()
                            step = 2
                        },
                    ) { Text("Next") }
                },
                dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
            ) { DatePicker(state = state) }
        }
        else -> {
            val start = LocalTime.now().plusHours(1)
            val state = rememberTimePickerState(initialHour = start.hour, initialMinute = 0, is24Hour = DateFormat.is24HourFormat(context))
            AlertDialog(
                onDismissRequest = onDismiss,
                text = { TimePicker(state = state) },
                confirmButton = {
                    TextButton(onClick = {
                        val date = pickedDate ?: return@TextButton
                        val at = LocalDateTime.of(date, LocalTime.of(state.hour, state.minute))
                            .atZone(zone).toInstant().toEpochMilli()
                        if (at <= System.currentTimeMillis()) {
                            Toast.makeText(context, "Pick a time in the future", Toast.LENGTH_SHORT).show()
                        } else {
                            save(at)
                        }
                    }) { Text("Remind me") }
                },
                dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
            )
        }
    }
}

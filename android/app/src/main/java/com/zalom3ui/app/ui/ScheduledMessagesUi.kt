package com.zalom3ui.app.ui

import android.text.format.DateFormat
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.zalom3ui.app.server.ScheduledMessage
import com.zalom3ui.app.server.ScheduledMessages
import com.zalom3ui.app.server.ScheduledQueue
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * The "Scheduled messages" section of Settings → Extras: a switch and how many messages are waiting. Turning the
 * switch off while some are waiting asks what to do with them instead of dropping them.
 */
fun scheduledExtrasItems(): List<@Composable () -> Unit> = listOf(
    { ScheduledSwitchRow() },
    { ScheduledPendingRow() },
)

@Composable
private fun ScheduledSwitchRow() {
    val enabled by ScheduledMessages.enabled.collectAsState()
    val items by ScheduledMessages.items.collectAsState()
    var confirmOff by remember { mutableStateOf(false) }
    val change = { on: Boolean -> if (!on && items.isNotEmpty()) confirmOff = true else ScheduledMessages.setEnabled(on) }
    ListItem(
        modifier = Modifier.clickable { change(!enabled) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(Icons.Outlined.Schedule, null) },
        headlineContent = { Text("Schedule messages") },
        supportingContent = {
            Text("Adds a clock button next to Send. Zalỏ sends the message at the chosen time, but only while it is running (Stay connected keeps it running). It can be up to a minute late.")
        },
        trailingContent = { Switch(checked = enabled, onCheckedChange = change) },
    )
    if (confirmOff) {
        AlertDialog(
            onDismissRequest = { confirmOff = false },
            title = { Text("Turn off scheduled messages?") },
            text = {
                Text("${items.size} scheduled ${if (items.size == 1) "message is" else "messages are"} waiting. Keep them and they send when you turn this back on (overdue ones go out right away), or cancel them now.")
            },
            confirmButton = {
                TextButton(onClick = { ScheduledMessages.setEnabled(false); confirmOff = false }) { Text("Keep paused") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { confirmOff = false }) { Text("Back") }
                    TextButton(onClick = {
                        ScheduledMessages.cancelAll()
                        ScheduledMessages.setEnabled(false)
                        confirmOff = false
                    }) { Text("Cancel them") }
                }
            },
        )
    }
}

@Composable
private fun ScheduledPendingRow() {
    val enabled by ScheduledMessages.enabled.collectAsState()
    val items by ScheduledMessages.items.collectAsState()
    val text = when {
        items.isEmpty() -> "Nothing scheduled"
        enabled -> "${items.size} pending"
        else -> "${items.size} pending, paused while the switch is off"
    }
    ListItem(
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(Icons.Outlined.Info, null) },
        headlineContent = { Text("Pending") },
        supportingContent = { Text(text) },
    )
}

private fun formatWhen(context: android.content.Context, millis: Long): String {
    val date = DateFormat.getMediumDateFormat(context).format(millis)
    val time = DateFormat.getTimeFormat(context).format(millis)
    return "$date, $time"
}

/**
 * A clock button for the composer: picks a date and time for [text] and saves it instead of sending. Draws nothing
 * when the feature is off or there is no text. [onScheduled] lets the composer clear its field.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScheduleSendButton(threadKey: String, text: String, onScheduled: () -> Unit) {
    val enabled by ScheduledMessages.enabled.collectAsState()
    if (!enabled || text.isBlank()) return
    val context = LocalContext.current
    var step by remember { mutableStateOf(0) } // 0 closed, 1 date, 2 time
    var pickedDate by remember { mutableStateOf<java.time.LocalDate?>(null) }
    IconButton(onClick = { step = 1 }) { Icon(Icons.Outlined.Schedule, contentDescription = "Schedule message") }
    if (step == 1) {
        val state = rememberDatePickerState(initialSelectedDateMillis = System.currentTimeMillis())
        DatePickerDialog(
            onDismissRequest = { step = 0 },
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
            dismissButton = { TextButton(onClick = { step = 0 }) { Text("Cancel") } },
        ) { DatePicker(state = state) }
    }
    if (step == 2) {
        val now = LocalTime.now().plusHours(1)
        val state = rememberTimePickerState(initialHour = now.hour, initialMinute = 0, is24Hour = DateFormat.is24HourFormat(context))
        AlertDialog(
            onDismissRequest = { step = 0 },
            text = { TimePicker(state = state) },
            confirmButton = {
                TextButton(onClick = {
                    val date = pickedDate ?: return@TextButton
                    val at = LocalDateTime.of(date, LocalTime.of(state.hour, state.minute))
                        .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                    if (at <= System.currentTimeMillis()) {
                        Toast.makeText(context, "Pick a time in the future", Toast.LENGTH_SHORT).show()
                    } else {
                        ScheduledMessages.schedule(threadKey, text, at)
                        Toast.makeText(context, "Scheduled for ${formatWhen(context, at)}", Toast.LENGTH_SHORT).show()
                        step = 0
                        onScheduled()
                    }
                }) { Text("Schedule") }
            },
            dismissButton = { TextButton(onClick = { step = 0 }) { Text("Cancel") } },
        )
    }
}

/** "N scheduled" chip above the composer; opens the list of this chat's scheduled messages, each with a cancel button. */
@Composable
fun ScheduledBanner(threadKey: String) {
    val enabled by ScheduledMessages.enabled.collectAsState()
    val all by ScheduledMessages.items.collectAsState()
    val mine = remember(all, threadKey) { all.filter { it.threadKey == threadKey } }
    var open by remember { mutableStateOf(false) }
    if (!enabled || mine.isEmpty()) {
        open = false
        return
    }
    val context = LocalContext.current
    AssistChip(
        onClick = { open = true },
        label = { Text("${mine.size} scheduled") },
        leadingIcon = { Icon(Icons.Outlined.Schedule, null) },
        modifier = Modifier.padding(start = 8.dp, top = 4.dp),
    )
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text("Scheduled messages") },
            text = {
                Column {
                    mine.forEach { m -> ScheduledRow(context, m) }
                    Text(
                        "Sent only while Zalỏ is running, up to a minute late.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
            },
            confirmButton = { TextButton(onClick = { open = false }) { Text("Close") } },
        )
    }
}

@Composable
private fun ScheduledRow(context: android.content.Context, m: ScheduledMessage) {
    val failed = m.attempts >= ScheduledQueue.MAX_ATTEMPTS
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(m.text, maxLines = 2, style = MaterialTheme.typography.bodyMedium)
            Text(
                if (failed) "Couldn't send: ${m.lastError ?: "error"}" else formatWhen(context, m.dueAt),
                style = MaterialTheme.typography.bodySmall,
                color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        IconButton(onClick = { ScheduledMessages.cancel(m.id) }) { Icon(Icons.Outlined.Close, contentDescription = "Cancel scheduled message") }
    }
}

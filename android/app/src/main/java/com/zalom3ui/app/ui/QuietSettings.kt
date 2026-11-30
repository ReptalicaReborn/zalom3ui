package com.zalom3ui.app.ui

import android.app.TimePickerDialog
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.MarkChatUnread
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.PersonOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/** Rows of Settings → Extras → Notifications: quiet hours with VIPs, and message requests. */
fun notificationExtrasItems(): List<@Composable () -> Unit> = listOf(
    { QuietSwitchRow() },
    { QuietTimeRow(start = true) },
    { QuietTimeRow(start = false) },
    { QuietDaysRow() },
    { QuietModeRow() },
    { VipRow() },
    { RequestsSwitchRow() },
    { SkipRequestsRow() },
)

private fun formatMinutes(min: Int): String = "%02d:%02d".format(min / 60, min % 60)

@Composable
private fun QuietSwitchRow() {
    val prefs = QuietPrefs(LocalContext.current)
    val on = QuietPrefs.snapshot.collectAsState().value.quietOn
    val change = { v: Boolean -> prefs.quietOn = v }
    ListItem(
        modifier = Modifier.clickable { change(!on) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(Icons.Outlined.Bedtime, null) },
        headlineContent = { Text("Quiet hours") },
        supportingContent = { Text("Message notifications stay quiet at set times, except for VIP chats. Calls are not affected") },
        trailingContent = { Switch(checked = on, onCheckedChange = change) },
    )
}

@Composable
private fun QuietTimeRow(start: Boolean) {
    val context = LocalContext.current
    val prefs = QuietPrefs(context)
    val on = QuietPrefs.snapshot.collectAsState().value.quietOn
    var minutes by remember { mutableStateOf(if (start) prefs.startMin else prefs.endMin) }
    ListItem(
        modifier = Modifier
            .alpha(if (on) 1f else 0.5f)
            .clickable(enabled = on) {
                TimePickerDialog(
                    context,
                    { _, h, m ->
                        minutes = h * 60 + m
                        if (start) prefs.startMin = minutes else prefs.endMin = minutes
                    },
                    minutes / 60,
                    minutes % 60,
                    true,
                ).show()
            },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(Icons.Outlined.Schedule, null) },
        headlineContent = { Text(if (start) "From" else "Until") },
        supportingContent = { Text(if (start) "Quiet hours begin" else "Quiet hours end (can be the next morning)") },
        trailingContent = { Text(formatMinutes(minutes)) },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuietDaysRow() {
    val prefs = QuietPrefs(LocalContext.current)
    val on = QuietPrefs.snapshot.collectAsState().value.quietOn
    var days by remember { mutableStateOf(prefs.days) }
    val labels = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
    ListItem(
        modifier = Modifier.alpha(if (on) 1f else 0.5f),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        headlineContent = { Text("Days") },
        supportingContent = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                labels.forEachIndexed { i, label ->
                    val day = i + 1
                    FilterChip(
                        selected = day in days,
                        enabled = on,
                        onClick = {
                            days = if (day in days) days - day else days + day
                            prefs.days = days
                        },
                        label = { Text(label) },
                    )
                }
            }
        },
    )
}

@Composable
private fun QuietModeRow() {
    val prefs = QuietPrefs(LocalContext.current)
    val on = QuietPrefs.snapshot.collectAsState().value.quietOn
    var mode by remember { mutableStateOf(prefs.mode) }
    val pick = { m: QuietMode -> mode = m; prefs.mode = m }
    ListItem(
        modifier = Modifier.alpha(if (on) 1f else 0.5f),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(Icons.Outlined.NotificationsOff, null) },
        headlineContent = { Text("During quiet hours") },
        supportingContent = {
            Column {
                ModeOption("Silent: still listed, no sound or vibration", mode == QuietMode.SILENT, on) { pick(QuietMode.SILENT) }
                ModeOption("Don't notify", mode == QuietMode.SKIP, on) { pick(QuietMode.SKIP) }
            }
        },
    )
}

@Composable
private fun ModeOption(label: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    androidx.compose.foundation.layout.Row(
        modifier = Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onClick, enabled = enabled)
        Text(label)
    }
}

@Composable
private fun VipRow() {
    val prefs = QuietPrefs(LocalContext.current)
    val vips = QuietPrefs.snapshot.collectAsState().value.vips
    var picking by remember { mutableStateOf(false) }
    ListItem(
        modifier = Modifier.clickable { picking = true },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(Icons.Outlined.Star, null) },
        headlineContent = { Text("VIP chats (${vips.size})") },
        supportingContent = { Text("These chats always notify normally, also during quiet hours") },
    )
    if (picking) VipPickerDialog(prefs = prefs, onDismiss = { picking = false })
}

@Composable
private fun VipPickerDialog(prefs: QuietPrefs, onDismiss: () -> Unit) {
    var chosen by remember { mutableStateOf(prefs.vips) }
    var query by remember { mutableStateOf("") }
    val chats = remember {
        // Chats not in the list right now (still VIP) keep showing by their key.
        val known = QuietPrefs.knownChats
        val knownKeys = known.mapTo(HashSet()) { it.first }
        known + prefs.vips.filter { it !in knownKeys }.map { it to it }
    }
    val folded = foldForSearch(query.trim())
    val shown = remember(chats, folded) {
        if (folded.isEmpty()) chats else chats.filter { foldForSearch(it.second).contains(folded) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("VIP chats") },
        text = {
            Column {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Search") },
                )
                if (chats.isEmpty()) {
                    Text("Open the chat list once, then come back to pick chats.", modifier = Modifier.padding(top = 12.dp))
                }
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(shown, key = { it.first }) { (key, name) ->
                        val checked = key in chosen
                        androidx.compose.foundation.layout.Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { chosen = if (checked) chosen - key else chosen + key },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = checked, onCheckedChange = { chosen = if (it) chosen + key else chosen - key })
                            Text(name, maxLines = 1)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                prefs.vips = chosen
                onDismiss()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun RequestsSwitchRow() {
    val prefs = QuietPrefs(LocalContext.current)
    val on = QuietPrefs.snapshot.collectAsState().value.requestsOn
    val change = { v: Boolean -> prefs.requestsOn = v }
    ListItem(
        modifier = Modifier.clickable { change(!on) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(Icons.Outlined.MarkChatUnread, null) },
        headlineContent = { Text("Message requests") },
        supportingContent = { Text("Chats with people who are not your Zalo friends move into one \"Message requests\" row") },
        trailingContent = { Switch(checked = on, onCheckedChange = change) },
    )
}

@Composable
private fun SkipRequestsRow() {
    val prefs = QuietPrefs(LocalContext.current)
    val requestsOn = QuietPrefs.snapshot.collectAsState().value.requestsOn
    var on by remember { mutableStateOf(prefs.skipRequests) }
    val change = { v: Boolean -> on = v; prefs.skipRequests = v }
    ListItem(
        modifier = Modifier
            .alpha(if (requestsOn) 1f else 0.5f)
            .clickable(enabled = requestsOn) { change(!on) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(Icons.Outlined.PersonOff, null) },
        headlineContent = { Text("Don't notify for requests") },
        supportingContent = { Text("No notification for messages from people who are not friends") },
        trailingContent = { Switch(checked = on, onCheckedChange = change, enabled = requestsOn) },
    )
}

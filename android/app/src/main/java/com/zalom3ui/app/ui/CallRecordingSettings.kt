package com.zalom3ui.app.ui

import android.content.Context
import android.content.Intent
import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FiberManualRecord
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.zalom3ui.app.call.CallRecordingPrefs
import com.zalom3ui.app.call.CallRecordings
import com.zalom3ui.app.ui.call.formatElapsed
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Settings → Extras → Call recording. Everything starts off; see the consent dialog below. */
fun callRecordingExtrasItems(): List<@Composable () -> Unit> = listOf(
    { RecordingMainRow() },
    { RecordingOptionRow(Icons.Outlined.Timer, "Start recording automatically", "Record every call as soon as it connects", auto = true) },
    { RecordingOptionRow(Icons.Outlined.NotificationsActive, "Beep while recording", "A quiet beep about every 15 seconds, so the other person can tell", auto = false) },
    { RecordingsRow() },
)

// The rows are separate composables in one list, so the on/off state they share lives here.
private object RecordingUiState {
    var enabled by mutableStateOf(false)
    var auto by mutableStateOf(false)
    var beep by mutableStateOf(true)
    var recordings by mutableIntStateOf(0)
    private var loaded = false

    fun load(context: Context) {
        if (loaded) return
        loaded = true
        val p = CallRecordingPrefs(context)
        enabled = p.enabled
        auto = p.autoStart
        beep = p.beep
    }
}

@Composable
private fun RecordingMainRow() {
    val context = LocalContext.current
    RecordingUiState.load(context)
    var askConsent by remember { mutableStateOf(false) }
    val set = { on: Boolean ->
        if (on && !RecordingUiState.enabled) {
            askConsent = true
        } else {
            RecordingUiState.enabled = on
            CallRecordingPrefs(context).enabled = on
        }
    }
    SwitchRow(Icons.Outlined.FiberManualRecord, "Record calls", "Adds a Record button to the call screen", RecordingUiState.enabled, enabled = true, onChange = set)
    if (askConsent) {
        AlertDialog(
            onDismissRequest = { askConsent = false },
            title = { Text("Recording calls") },
            text = {
                Text(
                    "Recording someone without telling them is illegal in many places. Always tell the other person " +
                        "that the call is recorded, and get their agreement where the law asks for it.\n\n" +
                        "Recordings stay on this phone, in Zalỏ's private storage, until you share or delete them.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    askConsent = false
                    RecordingUiState.enabled = true
                    CallRecordingPrefs(context).enabled = true
                }) { Text("I understand, turn on") }
            },
            dismissButton = { TextButton(onClick = { askConsent = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun RecordingOptionRow(icon: ImageVector, title: String, summary: String, auto: Boolean) {
    val context = LocalContext.current
    RecordingUiState.load(context)
    val checked = if (auto) RecordingUiState.auto else RecordingUiState.beep
    SwitchRow(icon, title, summary, checked, enabled = RecordingUiState.enabled) { on ->
        if (auto) {
            RecordingUiState.auto = on
            CallRecordingPrefs(context).autoStart = on
        } else {
            RecordingUiState.beep = on
            CallRecordingPrefs(context).beep = on
        }
    }
}

@Composable
private fun SwitchRow(icon: ImageVector, title: String, summary: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    ListItem(
        modifier = Modifier.clickable(enabled = enabled) { onChange(!checked) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(icon, null) },
        headlineContent = { Text(title) },
        supportingContent = { Text(summary) },
        trailingContent = { Switch(checked = checked, onCheckedChange = onChange, enabled = enabled) },
    )
}

@Composable
private fun RecordingsRow() {
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    val count by produceState(RecordingUiState.recordings, open) {
        value = withContext(Dispatchers.IO) { CallRecordings.count(context) }
        RecordingUiState.recordings = value
    }
    ListItem(
        modifier = Modifier.clickable { open = true },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(Icons.Outlined.FolderOpen, null) },
        headlineContent = { Text("Recordings ($count)") },
        supportingContent = { Text("Play, share or delete saved call recordings") },
    )
    if (open) RecordingsDialog(onClose = { open = false })
}

@Composable
private fun RecordingsDialog(onClose: () -> Unit) {
    val context = LocalContext.current
    var reload by remember { mutableIntStateOf(0) }
    var confirmDelete by remember { mutableStateOf<CallRecordings.Item?>(null) }
    val items by produceState<List<CallRecordings.Item>?>(null, reload) {
        value = withContext(Dispatchers.IO) { CallRecordings.list(context) }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Recordings") },
        text = {
            val list = items
            when {
                list == null -> Text("Loading…")
                list.isEmpty() -> Text("No recordings yet.")
                else -> LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(list, key = { it.file.name }) { item ->
                        ListItem(
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            headlineContent = { Text(item.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                            supportingContent = {
                                Text("${formatElapsed(item.durationMs)} · ${Formatter.formatShortFileSize(context, item.sizeBytes)}")
                            },
                            trailingContent = {
                                Row {
                                    IconButton(onClick = { play(context, item.file) }) { Icon(Icons.Outlined.PlayArrow, "Play") }
                                    IconButton(onClick = { share(context, item.file) }) { Icon(Icons.Outlined.Share, "Share") }
                                    IconButton(onClick = { confirmDelete = item }) { Icon(Icons.Outlined.Delete, "Delete") }
                                }
                            },
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
    )
    confirmDelete?.let { item ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Delete recording?") },
            text = { Text(item.name, modifier = Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium) },
            confirmButton = {
                TextButton(onClick = {
                    item.file.delete()
                    confirmDelete = null
                    reload++
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } },
        )
    }
}

private fun uriOf(context: Context, file: File) = FileProvider.getUriForFile(context, "${context.packageName}.files", file)

private fun play(context: Context, file: File) {
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uriOf(context, file), "audio/mp4")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }
        .onFailure { Toast.makeText(context, "No app to play this recording", Toast.LENGTH_SHORT).show() }
}

private fun share(context: Context, file: File) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "audio/mp4"
        putExtra(Intent.EXTRA_STREAM, uriOf(context, file))
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching { context.startActivity(Intent.createChooser(send, "Share recording").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

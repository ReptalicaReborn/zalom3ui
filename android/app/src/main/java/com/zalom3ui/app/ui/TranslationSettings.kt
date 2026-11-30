package com.zalom3ui.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

private const val GMS_NOTE =
    "Translates on your phone with Google's on-device translation; it may not work without Google Play services"

/** Settings → Extras → Translation: the switches, the target language and the language models on the phone. */
fun translationExtrasItems(): List<@Composable () -> Unit> = listOf(
    { TranslateSwitchRow() },
    { TargetLanguageRow() },
    { AutoSwitchRow() },
    { WifiOnlySwitchRow() },
    { TargetModelRow() },
    { ManageModelsRow() },
    { ClearSavedRow() },
)

@Composable
private fun TranslateSwitchRow() {
    val context = LocalContext.current
    MessageTranslation.init(context)
    val on by MessageTranslation.enabled.collectAsState()
    val change = { v: Boolean ->
        MessageTranslation.setEnabled(v)
        if (v) MessageTranslation.refreshModels()
    }
    ListItem(
        modifier = Modifier.clickable { change(!on) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(Icons.Outlined.Translate, null) },
        headlineContent = { Text("Translate messages") },
        supportingContent = {
            Text(
                MessageTranslation.unavailable?.takeIf { on }
                    ?: "Adds \"Translate\" to a message's menu. $GMS_NOTE. Messages never leave the phone",
            )
        },
        trailingContent = { Switch(checked = on, onCheckedChange = change) },
    )
}

@Composable
private fun TargetLanguageRow() {
    MessageTranslation.init(LocalContext.current)
    val on by MessageTranslation.enabled.collectAsState()
    val target by MessageTranslation.target.collectAsState()
    var picking by remember { mutableStateOf(false) }
    ListItem(
        modifier = Modifier.clickable(enabled = on) { picking = true },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(Icons.Outlined.Language, null) },
        headlineContent = { Text("Translate into") },
        supportingContent = { Text(TranslationLanguages.name(target)) },
    )
    if (picking) {
        AlertDialog(
            onDismissRequest = { picking = false },
            title = { Text("Translate into") },
            text = {
                LazyColumn {
                    items(TranslationLanguages.picker) { tag ->
                        ListItem(
                            modifier = Modifier.clickable {
                                MessageTranslation.setTarget(tag)
                                picking = false
                            },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            leadingContent = { RadioButton(selected = tag == target, onClick = null) },
                            headlineContent = { Text(TranslationLanguages.name(tag)) },
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { picking = false }) { Text("Close") } },
        )
    }
}

@Composable
private fun AutoSwitchRow() {
    MessageTranslation.init(LocalContext.current)
    val enabled by MessageTranslation.enabled.collectAsState()
    val on by MessageTranslation.auto.collectAsState()
    val change = { v: Boolean -> MessageTranslation.setAuto(v) }
    ListItem(
        modifier = Modifier.clickable(enabled = enabled) { change(!on) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(Icons.Outlined.AutoAwesome, null) },
        headlineContent = { Text("Translate incoming messages automatically") },
        supportingContent = { Text("Received texts in another language are translated as they appear, once the language models are downloaded") },
        trailingContent = { Switch(checked = on, onCheckedChange = change, enabled = enabled) },
    )
}

@Composable
private fun WifiOnlySwitchRow() {
    MessageTranslation.init(LocalContext.current)
    val enabled by MessageTranslation.enabled.collectAsState()
    val on by MessageTranslation.wifiOnly.collectAsState()
    ListItem(
        modifier = Modifier.clickable(enabled = enabled) { MessageTranslation.setWifiOnly(!on) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(Icons.Outlined.Wifi, null) },
        headlineContent = { Text("Download models on Wi-Fi only") },
        supportingContent = { Text("Each language is about 30 MB. Nothing is downloaded until you agree to it") },
        trailingContent = { Switch(checked = on, onCheckedChange = { MessageTranslation.setWifiOnly(it) }, enabled = enabled) },
    )
}

private fun modelLabel(tag: String): String {
    val state = when (MessageTranslation.modelState(tag)) {
        ModelState.Downloaded -> "downloaded"
        ModelState.Downloading -> "downloading"
        ModelState.NotDownloaded -> "not downloaded"
    }
    return "${TranslationLanguages.name(tag)} model: $state"
}

@Composable
private fun TargetModelRow() {
    MessageTranslation.init(LocalContext.current)
    val enabled by MessageTranslation.enabled.collectAsState()
    val target by MessageTranslation.target.collectAsState()
    // Looks at the phone's models when the section shows, so the state is current.
    LaunchedEffect(enabled) { if (enabled) MessageTranslation.refreshModels() }
    val state = MessageTranslation.modelState(target)
    ListItem(
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(Icons.Outlined.CloudDownload, null) },
        headlineContent = { Text(modelLabel(target)) },
        supportingContent = {
            if (state == ModelState.Downloading) {
                ModelDownloadBar(MessageTranslation.downloadProgress)
            } else {
                Text("The language you translate into")
            }
        },
        trailingContent = {
            if (state == ModelState.NotDownloaded) {
                TextButton(enabled = enabled, onClick = { MessageTranslation.downloadModel(target) }) { Text("Download") }
            } else if (state == ModelState.Downloaded) {
                IconButton(onClick = { MessageTranslation.deleteModel(target) }) {
                    Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete ${TranslationLanguages.name(target)} model")
                }
            }
        },
    )
}

@Composable
private fun ManageModelsRow() {
    MessageTranslation.init(LocalContext.current)
    val have = MessageTranslation.downloaded.orEmpty().sortedBy { TranslationLanguages.name(it) }
    var open by remember { mutableStateOf(false) }
    ListItem(
        modifier = Modifier.clickable { open = true },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(Icons.Outlined.DeleteOutline, null) },
        headlineContent = { Text("Downloaded language models") },
        supportingContent = {
            Text(if (have.isEmpty()) "None on this phone" else "${have.size} on this phone. Tap to delete any of them")
        },
    )
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text("Downloaded models") },
            text = {
                if (have.isEmpty()) {
                    Text("None on this phone.")
                } else {
                    LazyColumn {
                        items(have) { tag ->
                            ListItem(
                                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                headlineContent = { Text(TranslationLanguages.name(tag)) },
                                trailingContent = {
                                    IconButton(onClick = { MessageTranslation.deleteModel(tag) }) {
                                        Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete ${TranslationLanguages.name(tag)} model")
                                    }
                                },
                            )
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { open = false }) { Text("Close") } },
        )
    }
}

@Composable
private fun ClearSavedRow() {
    var confirm by remember { mutableStateOf(false) }
    ListItem(
        modifier = Modifier.clickable { confirm = true },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(Icons.Outlined.DeleteOutline, null) },
        headlineContent = { Text("Clear saved translations") },
        supportingContent = { Text("Translations are kept on this phone so scrolling back is instant") },
    )
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Clear saved translations?") },
            text = { Text("Translated text kept on this phone is deleted. Messages themselves are not changed.") },
            confirmButton = {
                TextButton(onClick = {
                    MessageTranslation.clearSavedTranslations()
                    confirm = false
                }) { Text("Clear") }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } },
        )
    }
}

package com.zalom3ui.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.zalom3ui.app.data.ChatMessage

/**
 * The translation under a message's text: smaller and dimmer than the original, a "Translated from" line and a way to
 * hide it. Draws nothing while the feature is off or the message has no translation on show. In auto mode it also
 * starts the translation of an incoming message as the bubble comes on screen.
 */
@Composable
fun TranslatedBlock(msg: ChatMessage, content: Color) {
    val context = LocalContext.current
    MessageTranslation.init(context)
    val enabled by MessageTranslation.enabled.collectAsState()
    if (!enabled || !msg.isText) return
    val target by MessageTranslation.target.collectAsState()
    val auto by MessageTranslation.auto.collectAsState()
    val key = translationCacheKey(msg.threadId, msg.id, target)
    if (auto && !msg.isSelf) {
        // Only bubbles that are composed (visible) get here, and leaving the screen cancels it.
        LaunchedEffect(key, msg.text) { MessageTranslation.auto(msg, target) }
    }
    val state = MessageTranslation.states[key] ?: return
    val dim = content.copy(alpha = 0.7f)
    Column(Modifier.padding(top = 6.dp)) {
        HorizontalDivider(color = content.copy(alpha = 0.18f))
        Spacer(Modifier.height(4.dp))
        when (state) {
            is TranslationState.Busy -> Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 2.dp, color = dim)
                    Spacer(Modifier.width(8.dp))
                    Text(state.label, style = MaterialTheme.typography.labelSmall, color = dim)
                }
                // While language models download, how far they are.
                val progress = MessageTranslation.downloadProgress
                if (progress != null) {
                    Spacer(Modifier.height(4.dp))
                    ModelDownloadBar(progress, color = dim)
                }
            }
            is TranslationState.Shown -> {
                Text(state.text, style = MaterialTheme.typography.bodyMedium, color = dim)
                Spacer(Modifier.height(2.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Translated from ${state.fromName}", style = MaterialTheme.typography.labelSmall, color = dim.copy(alpha = 0.7f))
                    HideLink(dim) { MessageTranslation.hide(key) }
                }
            }
            is TranslationState.Same -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Already in ${state.languageName}", style = MaterialTheme.typography.labelSmall, color = dim)
                HideLink(dim) { MessageTranslation.hide(key) }
            }
            is TranslationState.Failed -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(state.reason, style = MaterialTheme.typography.labelSmall, color = dim)
                HideLink(dim) { MessageTranslation.hide(key) }
            }
        }
    }
}

@Composable
private fun HideLink(color: Color, onClick: () -> Unit) {
    Text(
        "Hide",
        style = MaterialTheme.typography.labelSmall,
        color = color,
        modifier = Modifier
            .clickable(onClick = onClick)
            .padding(vertical = 2.dp),
    )
}

/** Asks before a language model is downloaded for a message the user chose to translate. One per chat screen. */
@Composable
fun TranslationDownloadPrompt() {
    val pending = MessageTranslation.pendingDownload ?: return
    val wifiDefault by MessageTranslation.wifiOnly.collectAsState()
    var wifiOnly by remember(pending) { mutableStateOf(wifiDefault) }
    val names = pending.missing.joinToString(" and ") { TranslationLanguages.name(it) }
    AlertDialog(
        onDismissRequest = { MessageTranslation.cancelDownloadPrompt() },
        title = { Text("Download language data?") },
        text = {
            Column {
                Text(
                    "To translate from ${TranslationLanguages.name(pending.from)} to ${TranslationLanguages.name(pending.to)}, " +
                        "Zalỏ needs to download the $names model (about 30 MB each) from Google. " +
                        "After that, translating happens on your phone and no message text is sent anywhere.",
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.toggleable(value = wifiOnly, role = Role.Checkbox, onValueChange = { wifiOnly = it }),
                ) {
                    Checkbox(checked = wifiOnly, onCheckedChange = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Wait for Wi-Fi")
                }
            }
        },
        confirmButton = { TextButton(onClick = { MessageTranslation.confirmDownload(wifiOnly) }) { Text("Download") } },
        dismissButton = { TextButton(onClick = { MessageTranslation.cancelDownloadPrompt() }) { Text("Cancel") } },
    )
}

/**
 * A language-model download: a bar (filled by bytes when Android knows the size, moving while it doesn't) and
 * "12.3 of 29.8 MB", or "Waiting for Wi-Fi…" while the download hasn't started.
 */
@Composable
fun ModelDownloadBar(progress: ModelDownloadProgress?, color: Color = MaterialTheme.colorScheme.primary) {
    Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        val fraction = progress?.fraction
        if (fraction != null && progress.waiting.not()) {
            LinearProgressIndicator(progress = { fraction }, color = color, modifier = Modifier.fillMaxWidth())
        } else {
            LinearProgressIndicator(color = color, modifier = Modifier.fillMaxWidth())
        }
        Spacer(Modifier.height(4.dp))
        Text(
            when {
                progress == null -> "Downloading…"
                progress.waiting -> "Waiting for Wi-Fi… (${progress.label()})"
                else -> progress.label()
            },
            style = MaterialTheme.typography.labelSmall,
            color = color,
        )
    }
}

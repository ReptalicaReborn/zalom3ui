package com.zalom3ui.app.ui

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AlternateEmail
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Tag
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.zalom3ui.app.data.ChatMessage

/**
 * Settings for alerts in muted chats, in their own prefs file. The notifier builds a new [AlertPrefs] per message, so
 * changes apply without restarting the background service.
 */
class AlertPrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("extras_alerts", Context.MODE_PRIVATE)

    var keywordsOn: Boolean
        get() = prefs.getBoolean(KEY_ON, false)
        set(v) = prefs.edit().putBoolean(KEY_ON, v).apply()

    /** Also alert when someone @mentions me in a muted chat (only with [keywordsOn]). */
    var mentionsOn: Boolean
        get() = prefs.getBoolean(KEY_MENTIONS, false)
        set(v) = prefs.edit().putBoolean(KEY_MENTIONS, v).apply()

    /** The keywords as typed, one per line. */
    var keywordsText: String
        get() = prefs.getString(KEY_WORDS, "").orEmpty()
        set(v) = prefs.edit().putString(KEY_WORDS, v).apply()

    /** Why [msg] (from a muted chat) should notify anyway, or null. Off unless the main switch is on. */
    fun reasonFor(msg: ChatMessage): String? {
        if (!keywordsOn) return null
        return AlertRules.reason(
            text = msg.text,
            mentionsMe = msg.mentionsMe,
            keywordsOn = true,
            keywords = AlertRules.parseKeywords(keywordsText),
            mentionsOn = mentionsOn,
        )
    }

    private companion object {
        const val KEY_ON = "keywords_on"
        const val KEY_MENTIONS = "mentions_on"
        const val KEY_WORDS = "keywords"
    }
}

/** Rows of Settings → Extras → Alerts. */
fun alertExtrasItems(): List<@Composable () -> Unit> = listOf(
    { KeywordAlertsSwitchRow() },
    { MentionAlertsSwitchRow() },
    { KeywordListRow() },
)

@Composable
private fun KeywordAlertsSwitchRow() {
    val prefs = AlertPrefs(LocalContext.current)
    var on by remember { mutableStateOf(prefs.keywordsOn) }
    val change = { v: Boolean -> on = v; prefs.keywordsOn = v }
    ListItem(
        modifier = Modifier.clickable { change(!on) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(Icons.Outlined.NotificationsActive, null) },
        headlineContent = { Text("Keyword alerts in muted chats") },
        supportingContent = { Text("A muted chat still notifies when a message has one of your keywords") },
        trailingContent = { Switch(checked = on, onCheckedChange = change) },
    )
}

@Composable
private fun MentionAlertsSwitchRow() {
    val prefs = AlertPrefs(LocalContext.current)
    var on by remember { mutableStateOf(prefs.mentionsOn) }
    val change = { v: Boolean -> on = v; prefs.mentionsOn = v }
    ListItem(
        modifier = Modifier.clickable { change(!on) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(Icons.Outlined.AlternateEmail, null) },
        headlineContent = { Text("Also when someone mentions me") },
        supportingContent = { Text("Needs the switch above. Muted chats are silent about @mentions otherwise") },
        trailingContent = { Switch(checked = on, onCheckedChange = change) },
    )
}

@Composable
private fun KeywordListRow() {
    val prefs = AlertPrefs(LocalContext.current)
    var text by remember { mutableStateOf(prefs.keywordsText) }
    var editing by remember { mutableStateOf(false) }
    val words = AlertRules.parseKeywords(text)
    ListItem(
        modifier = Modifier.clickable { editing = true },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(Icons.Outlined.Tag, null) },
        headlineContent = { Text("Keywords") },
        supportingContent = { Text(if (words.isEmpty()) "None yet" else words.joinToString(", ")) },
    )
    if (editing) {
        var draft by remember { mutableStateOf(text) }
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text("Keywords") },
            text = {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3,
                    label = { Text("One per line, or separated by commas") },
                    supportingText = { Text("Whole words; case and accents are ignored") },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    text = AlertRules.parseKeywords(draft).joinToString("\n")
                    prefs.keywordsText = text
                    editing = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { editing = false }) { Text("Cancel") } },
        )
    }
}

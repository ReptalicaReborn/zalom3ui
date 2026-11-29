package com.zalom3ui.app.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import com.zalom3ui.app.data.ApiClient
import com.zalom3ui.app.data.CorePrefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Settings → Extras → Privacy: keep recalled messages, read without sending "seen", and don't send "typing…". The core
 * applies them itself and keeps them in its data folder (`/api/prefs`), so they also hold while the background service
 * runs without a screen. A copy in SharedPreferences only lets the switches show at once while the core answers.
 */
fun privacyExtrasItems(): List<@Composable () -> Unit> = listOf(
    { PrivacyRow(Icons.AutoMirrored.Outlined.Undo, "Keep recalled messages", "When someone unsends a message, you can still read it. They won't know.", { it.keepRecalled }) { c, v -> c.setPrefs(keepRecalled = v) } },
    { PrivacyRow(Icons.Outlined.DoneAll, "Read without sending “seen”", "Open chats without telling people you read them", { !it.readReceipts }) { c, v -> c.setPrefs(readReceipts = !v) } },
    { DeliveredRow() },
    { PrivacyRow(Icons.Outlined.Edit, "Don't send “typing…”", "People won't see when you are writing", { !it.sendTyping }) { c, v -> c.setPrefs(sendTyping = !v) } },
)

/** Zalỏ never sends "delivered" receipts (the core only parses incoming ones), so this is shown on and can't change. */
@Composable
private fun DeliveredRow() {
    ListItem(
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(Icons.Outlined.DoneAll, null) },
        headlineContent = { Text("Hide “delivered”") },
        supportingContent = { Text("Zalỏ never sends it. The official Zalo app, if signed in on this phone, may.") },
        trailingContent = { Switch(checked = true, onCheckedChange = null, enabled = false) },
    )
}

/** The last values the core reported, for showing the switches before it answers. */
private class PrivacyCache(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("extras", Context.MODE_PRIVATE)

    fun load() = CorePrefs(
        keepRecalled = prefs.getBoolean("keepRecalled", false),
        readReceipts = prefs.getBoolean("readReceipts", true),
        sendTyping = prefs.getBoolean("sendTyping", true),
    )

    fun save(p: CorePrefs) {
        prefs.edit()
            .putBoolean("keepRecalled", p.keepRecalled)
            .putBoolean("readReceipts", p.readReceipts)
            .putBoolean("sendTyping", p.sendTyping)
            .apply()
    }
}

/** [isOn] reads the switch from the stored values; [save] sends only this switch, so rows never overwrite each other. */
@Composable
private fun PrivacyRow(
    icon: ImageVector,
    title: String,
    summary: String,
    isOn: (CorePrefs) -> Boolean,
    save: suspend (ApiClient, Boolean) -> CorePrefs,
) {
    val context = LocalContext.current
    val cache = remember { PrivacyCache(context) }
    var prefs by remember { mutableStateOf(cache.load()) }
    val scope = rememberCoroutineScope()
    val client = remember { ApiClient.forSettings(context) }

    LaunchedEffect(Unit) {
        try {
            client?.prefs()?.let { prefs = it; cache.save(it) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Keep what was shown; changing a switch will say if the core can't be reached.
        }
    }

    val checked = isOn(prefs)
    val change = { on: Boolean ->
        scope.launch {
            try {
                val saved = save(client ?: error("No server set"), on)
                prefs = saved
                cache.save(saved)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(context, "Couldn't save: ${e.message ?: "no connection"}", Toast.LENGTH_SHORT).show()
            }
        }
        Unit
    }
    ListItem(
        modifier = Modifier.clickable { change(!checked) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(icon, null) },
        headlineContent = { Text(title) },
        supportingContent = { Text(summary) },
        trailingContent = { Switch(checked = checked, onCheckedChange = change) },
    )
}

package com.zalom3ui.app.ui

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

/** The one switch of the chat export feature, kept in its own prefs file (off by default). */
object ExportPrefs {
    private const val FILE = "extras_export"
    private const val KEY_ENABLED = "enabled"

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, value: Boolean) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, value).apply()
    }
}

/** Settings → Extras → Export: the switch that adds "Export chat" to a chat's menu. */
fun exportExtrasItems(): List<@Composable () -> Unit> = listOf({ ExportSwitchRow() })

@Composable
private fun ExportSwitchRow() {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(ExportPrefs.isEnabled(context)) }
    val change = { value: Boolean ->
        enabled = value
        ExportPrefs.setEnabled(context, value)
    }
    ListItem(
        modifier = Modifier.clickable { change(!enabled) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(Icons.Outlined.Share, null) },
        headlineContent = { Text("Export chats") },
        supportingContent = { Text("Adds \"Export chat\" to a chat's menu: save its history as text, or text with photos") },
        trailingContent = { Switch(checked = enabled, onCheckedChange = change) },
    )
}

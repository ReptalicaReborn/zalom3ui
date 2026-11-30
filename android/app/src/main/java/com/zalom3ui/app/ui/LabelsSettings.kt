package com.zalom3ui.app.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Sell
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

/** Settings → Extras → Labels. Off by default: while off, no label call is made and the chat list is unchanged. */
private const val PREFS = "extras_labels"
private const val KEY_SHOW = "show_labels"

private fun prefs(context: Context): SharedPreferences =
    context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

fun setShowLabels(context: Context, on: Boolean) {
    prefs(context).edit().putBoolean(KEY_SHOW, on).apply()
}

/** The "Show Zalo labels" switch as Compose state; a change applies at once. */
@Composable
fun rememberShowLabels(): Boolean {
    val context = LocalContext.current
    val state = remember { mutableStateOf(prefs(context).getBoolean(KEY_SHOW, false)) }
    DisposableEffect(context) {
        val store = prefs(context)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { p, _ -> state.value = p.getBoolean(KEY_SHOW, false) }
        store.registerOnSharedPreferenceChangeListener(listener)
        onDispose { store.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return state.value
}

fun labelExtrasItems(): List<@Composable () -> Unit> = listOf(
    { ShowLabelsRow() },
    { ManageLabelsRow() },
)

@Composable
private fun ShowLabelsRow() {
    val context = LocalContext.current
    val on = rememberShowLabels()
    val change = { value: Boolean -> setShowLabels(context, value) }
    ListItem(
        modifier = Modifier.clickable { change(!on) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(Icons.Outlined.Sell, null) },
        headlineContent = { Text("Show Zalo labels") },
        supportingContent = { Text("Filter the chat list by your Zalo labels and tag chats with them. Changes also show in Zalo on your phone.") },
        trailingContent = { Switch(checked = on, onCheckedChange = change) },
    )
}

@Composable
private fun ManageLabelsRow() {
    val labels = LocalChatLabels.current
    var open by remember { mutableStateOf(false) }
    ListItem(
        modifier = if (labels.enabled) Modifier.clickable { open = true } else Modifier,
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(Icons.Outlined.Tune, null) },
        headlineContent = { Text("Manage labels") },
        supportingContent = {
            Text(if (labels.enabled) "${labels.labels.size} labels" else "Turn on “Show Zalo labels” first")
        },
    )
    if (open) ManageLabelsDialog(labels, onDismiss = { open = false })
}

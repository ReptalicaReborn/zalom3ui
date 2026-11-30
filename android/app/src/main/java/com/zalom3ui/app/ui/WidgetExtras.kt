package com.zalom3ui.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MarkChatUnread
import androidx.compose.material.icons.outlined.Subject
import androidx.compose.material.icons.outlined.Widgets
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import com.zalom3ui.app.widget.WidgetOptions
import com.zalom3ui.app.widget.WidgetSync

/** Settings → Extras → Widget: how the "Zalỏ chats" home-screen widget lists chats. */
fun widgetExtrasItems(): List<@Composable () -> Unit> = listOf(
    {
        ListItem(
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            leadingContent = { Icon(Icons.Outlined.Widgets, null) },
            headlineContent = { Text("Chats on your home screen") },
            supportingContent = {
                Text("Add it from your home screen's widget list. It follows “Hide on screen” (names, previews, avatars).")
            },
        )
    },
    { WidgetSwitch(Icons.Outlined.MarkChatUnread, "Unread chats only", "Leave out chats you have read", { it.unreadOnly }) { o, on -> o.copy(unreadOnly = on) } },
    { WidgetSwitch(Icons.Outlined.Subject, "Show message previews", "The last message under each name. Hidden while app lock is on", { it.showPreviews }) { o, on -> o.copy(showPreviews = on) } },
)

@Composable
private fun WidgetSwitch(
    icon: ImageVector,
    title: String,
    summary: String,
    isOn: (WidgetOptions) -> Boolean,
    change: (WidgetOptions, Boolean) -> WidgetOptions,
) {
    val context = LocalContext.current
    var options by remember { mutableStateOf(WidgetSync.loadOptions(context)) }
    val checked = isOn(options)
    val toggle = { on: Boolean ->
        options = change(options, on)
        WidgetSync.saveOptions(context, options)
    }
    ListItem(
        modifier = Modifier.clickable { toggle(!checked) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(icon, null) },
        headlineContent = { Text(title) },
        supportingContent = { Text(summary) },
        trailingContent = { Switch(checked = checked, onCheckedChange = toggle) },
    )
}

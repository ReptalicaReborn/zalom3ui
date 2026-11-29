package com.zalom3ui.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.Badge
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext

/**
 * Settings → Extras → Hide on screen. Tap a hidden bubble to read it for a few seconds (long press is already the
 * message menu, so it can't be the peek gesture).
 */
fun screenPrivacyExtrasItems(): List<@Composable () -> Unit> = listOf(
    { HideRow(Icons.Outlined.VisibilityOff, "Hide latest message", "The chat list shows •••••• instead of the last message or draft", KEY_HIDE_LATEST) { it.hideLatest } },
    { HideRow(Icons.Outlined.ChatBubbleOutline, "Hide messages in chats", "Messages and media are blurred. Tap one to read it for a few seconds.", KEY_HIDE_MESSAGES) { it.hideMessages } },
    { HideRow(Icons.Outlined.AccountCircle, "Hide chat avatars", "Profile pictures and initials are replaced by a plain icon", KEY_HIDE_AVATARS) { it.hideAvatars } },
    { HideRow(Icons.Outlined.Badge, "Hide chat names", "Chats show as “Chat” or “Group”. Search still finds the real names.", KEY_HIDE_NAMES) { it.hideNames } },
)

@Composable
private fun HideRow(icon: ImageVector, title: String, summary: String, key: String, isOn: (ScreenPrivacy) -> Boolean) {
    val context = LocalContext.current
    val checked = isOn(LocalScreenPrivacy.current)
    val change = { on: Boolean -> setScreenPrivacy(context, key, on) }
    ListItem(
        modifier = Modifier.clickable { change(!checked) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(icon, null) },
        headlineContent = { Text(title) },
        supportingContent = { Text(summary) },
        trailingContent = { Switch(checked = checked, onCheckedChange = change) },
    )
}

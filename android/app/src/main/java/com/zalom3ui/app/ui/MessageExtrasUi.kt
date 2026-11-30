package com.zalom3ui.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddReaction
import androidx.compose.material.icons.outlined.Bookmark
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext

/**
 * The "Messages" section of Settings → Extras: the double-tap ❤️ switch, the saved-messages switch and, while that is
 * on, a row that opens the saved list ([onOpenSaved]).
 */
fun messageExtrasItems(onOpenSaved: () -> Unit): List<@Composable () -> Unit> = listOf(
    { DoubleTapRow() },
    { CustomReactionsRow() },
    { SavedSwitchRow() },
    { SavedListRow(onOpenSaved) },
)

@Composable
private fun DoubleTapRow() {
    MessageExtras.init(LocalContext.current)
    val on by MessageExtras.doubleTapHeart.collectAsState()
    SwitchRow(Icons.Outlined.Favorite, "Double-tap to react ❤️", "Double-tap a message to add or remove your ❤️", on, MessageExtras::setDoubleTapHeart)
}

@Composable
private fun CustomReactionsRow() {
    MessageExtras.init(LocalContext.current)
    val on by MessageExtras.customReactions.collectAsState()
    SwitchRow(
        Icons.Outlined.AddReaction,
        "Custom reactions",
        "Adds + to the reactions: any emoji or a short text. Others see it as Zalo shows custom reactions",
        on,
        MessageExtras::setCustomReactions,
    )
}

@Composable
private fun SavedSwitchRow() {
    MessageExtras.init(LocalContext.current)
    val on by MessageExtras.savedEnabled.collectAsState()
    SwitchRow(
        Icons.Outlined.Bookmark,
        "Saved messages",
        "Adds Save to a message's menu. Saved copies stay on this phone until you remove them",
        on,
        MessageExtras::setSavedEnabled,
    )
}

@Composable
private fun SavedListRow(onOpenSaved: () -> Unit) {
    val on by MessageExtras.savedEnabled.collectAsState()
    val saved by MessageExtras.saved.collectAsState()
    if (!on) return
    ListItem(
        modifier = Modifier.clickable(onClick = onOpenSaved),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        headlineContent = { Text("Saved messages (${saved.size})") },
        supportingContent = { Text("Open the list") },
    )
}

@Composable
private fun SwitchRow(icon: ImageVector, title: String, summary: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    ListItem(
        modifier = Modifier.clickable { onChange(!checked) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(icon, null) },
        headlineContent = { Text(title) },
        supportingContent = { Text(summary) },
        trailingContent = { Switch(checked = checked, onCheckedChange = onChange) },
    )
}

/**
 * The heart that pops over a message after a double-tap. [pop] changes with every new double-tap, which restarts it.
 * With reduced motion it only fades, with no scaling.
 */
@Composable
fun HeartPop(pop: Int, modifier: Modifier = Modifier) {
    val reduced = LocalReducedMotion.current
    val progress = remember { Animatable(1f) }
    LaunchedEffect(pop) {
        progress.snapTo(0f)
        progress.animateTo(1f, tween(if (reduced) 500 else 750, easing = LinearEasing))
    }
    val p = progress.value
    if (p >= 1f) return
    // Grows fast to a little over full size, settles, then fades out over the last third.
    val scale = if (reduced) 1f else if (p < 0.25f) 0.4f + 3.2f * p else 1.2f - 0.2f * ((p - 0.25f) / 0.75f)
    val alpha = if (p < 0.6f) 1f else 1f - (p - 0.6f) / 0.4f
    Icon(
        Icons.Filled.Favorite,
        contentDescription = null,
        tint = Color(0xFFE53935),
        modifier = modifier.size(56.dp).graphicsLayer {
            scaleX = scale
            scaleY = scale
            this.alpha = alpha
        },
    )
}

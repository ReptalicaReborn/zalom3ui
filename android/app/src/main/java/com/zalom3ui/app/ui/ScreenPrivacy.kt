package com.zalom3ui.app.ui

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.zalom3ui.app.widget.WidgetSync

/**
 * Settings → Extras → Hide on screen: keeps what is on the screen out of sight of people looking over your shoulder.
 * All off by default. Only drawing changes; the data, search and notifications are untouched.
 */
@Immutable
data class ScreenPrivacy(
    val hideLatest: Boolean = false,
    val hideMessages: Boolean = false,
    val hideAvatars: Boolean = false,
    val hideNames: Boolean = false,
)

/** What shows in the chat list instead of the latest message, draft or "typing…". */
const val HIDDEN_PREVIEW = "••••••"

/** The name shown in place of a chat's real name while names are hidden. */
fun chatNamePlaceholder(isGroup: Boolean): String = if (isGroup) "Group" else "Chat"

/** [name] as it should be drawn: the real one, or a neutral stand-in when names are hidden. */
fun displayChatName(name: String, isGroup: Boolean, hide: Boolean): String =
    if (hide) chatNamePlaceholder(isGroup) else name

/** How long a tapped bubble stays readable before it hides again. */
const val PEEK_MILLIS = 4000L

val LocalScreenPrivacy = staticCompositionLocalOf { ScreenPrivacy() }

private const val PREFS = "extras_screen"
const val KEY_HIDE_LATEST = "hide_latest"
const val KEY_HIDE_MESSAGES = "hide_messages"
const val KEY_HIDE_AVATARS = "hide_avatars"
const val KEY_HIDE_NAMES = "hide_names"

private fun prefs(context: Context): SharedPreferences =
    context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

private fun SharedPreferences.toScreenPrivacy() = ScreenPrivacy(
    hideLatest = getBoolean(KEY_HIDE_LATEST, false),
    hideMessages = getBoolean(KEY_HIDE_MESSAGES, false),
    hideAvatars = getBoolean(KEY_HIDE_AVATARS, false),
    hideNames = getBoolean(KEY_HIDE_NAMES, false),
)

/** The stored switches, for places without Compose (the home-screen widget). */
fun loadScreenPrivacy(context: Context): ScreenPrivacy = prefs(context).toScreenPrivacy()

fun setScreenPrivacy(context: Context, key: String, on: Boolean) {
    prefs(context).edit().putBoolean(key, on).apply()
    // The widget hides the same things.
    WidgetSync.refreshViews(context)
}

/** The stored switches as Compose state, for providing [LocalScreenPrivacy]; a change applies at once. */
@Composable
fun rememberScreenPrivacy(): ScreenPrivacy {
    val context = LocalContext.current
    val state = remember { mutableStateOf(prefs(context).toScreenPrivacy()) }
    DisposableEffect(context) {
        val store = prefs(context)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { p, _ -> state.value = p.toScreenPrivacy() }
        store.registerOnSharedPreferenceChangeListener(listener)
        onDispose { store.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return state.value
}

/**
 * Hides what it is applied to: blurred on Android 12+, where blur exists; a solid [cover] below that, since blur
 * does nothing there and would leave the text readable.
 */
fun Modifier.obscured(active: Boolean, cover: Color): Modifier = when {
    !active -> this
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> this.blur(14.dp)
    else -> this.drawWithContent {
        drawContent()
        drawRect(cover)
    }
}

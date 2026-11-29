package com.zalom3ui.app.ui

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DataSaverOn
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

/**
 * Data saver (Settings → Extras → Data). With it on and the phone on a metered network, photos, GIFs and video
 * previews in chats wait for a tap instead of downloading by themselves. Stickers, avatars and link-preview
 * thumbnails are small and still load as usual; voice messages and files were already fetched only on tap.
 */
@Immutable
data class DataSaverState(val enabled: Boolean = false, val metered: Boolean = false) {
    /** True when big media should wait for a tap. */
    val holdBack: Boolean get() = shouldHoldBack(enabled, metered)
}

/** Whether chat photos must not use the network without a tap. Cached images are not affected: Coil serves them anyway. */
fun shouldHoldBack(saverOn: Boolean, metered: Boolean): Boolean = saverOn && metered

/** May this image hit the network now? Yes unless held back, or once the user has tapped it. */
fun mayUseNetwork(saverOn: Boolean, metered: Boolean, tapped: Boolean): Boolean =
    tapped || !shouldHoldBack(saverOn, metered)

val LocalDataSaver = staticCompositionLocalOf { DataSaverState() }

private const val PREFS = "extras_data"
private const val KEY_SAVER = "data_saver"

private fun prefs(context: Context): SharedPreferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

private fun isMetered(context: Context): Boolean =
    runCatching { context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered }.getOrNull() ?: false

/** The saver switch and the live metered state, for providing [LocalDataSaver]. */
@Composable
fun rememberDataSaver(): DataSaverState {
    val context = LocalContext.current.applicationContext
    val enabled = remember { mutableStateOf(prefs(context).getBoolean(KEY_SAVER, false)) }
    val metered = remember { mutableStateOf(isMetered(context)) }
    DisposableEffect(context) {
        val store = prefs(context)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { p, key ->
            if (key == KEY_SAVER) enabled.value = p.getBoolean(KEY_SAVER, false)
        }
        store.registerOnSharedPreferenceChangeListener(listener)
        // Wi-Fi to mobile data changes the default network; a hotspot can flip its metered flag in place.
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { metered.value = isMetered(context) }
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                metered.value = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            }
            override fun onLost(network: Network) { metered.value = isMetered(context) }
        }
        runCatching { cm?.registerDefaultNetworkCallback(callback) }
        onDispose {
            store.unregisterOnSharedPreferenceChangeListener(listener)
            runCatching { cm?.unregisterNetworkCallback(callback) }
        }
    }
    return remember(enabled.value, metered.value) { DataSaverState(enabled.value, metered.value) }
}

/** The rows of the "Data" section in Settings → Extras. */
fun dataSaverExtrasItems(): List<@Composable () -> Unit> = listOf({ DataSaverRow() })

@Composable
private fun DataSaverRow() {
    val context = LocalContext.current
    val checked = remember { mutableStateOf(prefs(context).getBoolean(KEY_SAVER, false)) }
    val onChange = { on: Boolean ->
        checked.value = on
        prefs(context).edit().putBoolean(KEY_SAVER, on).apply()
    }
    ListItem(
        modifier = Modifier.clickable { onChange(!checked.value) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(Icons.Outlined.DataSaverOn, null) },
        headlineContent = { Text("Data saver on mobile data") },
        supportingContent = { Text("Photos and GIFs load when you tap them") },
        trailingContent = { Switch(checked = checked.value, onCheckedChange = onChange) },
    )
}

package com.zalom3ui.app.ui

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Wallpaper
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.exifinterface.media.ExifInterface
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Chat wallpaper (Settings → Extras → Chat wallpaper, and "Chat wallpaper" in a chat's ⋮ menu). Off until the user
 * picks a picture; then it is drawn behind the message list in place of the tinted background. A chat can have its
 * own picture, or opt out, and that overrides the global one. Pictures are copied (downscaled) into app storage.
 */
@Immutable
data class WallpaperSettings(
    val globalFile: String? = null,
    /** Percent of the theme background painted over the picture so bubbles stay readable. */
    val dim: Int = 0,
    val blur: Boolean = false,
    /** Per-chat entries keyed by chat ref key, in the stored form of [encodeChoice]. */
    val chats: Map<String, String> = emptyMap(),
)

private const val PREFS = "extras_wallpaper"
private const val KEY_GLOBAL = "global"
private const val KEY_DIM = "dim"
private const val KEY_BLUR = "blur"
private const val CHAT_PREFIX = "chat_"

private fun prefs(context: Context): SharedPreferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

private fun wallpaperDir(context: Context): File = File(context.filesDir, "wallpapers")

private fun readSettings(p: SharedPreferences): WallpaperSettings = WallpaperSettings(
    globalFile = p.getString(KEY_GLOBAL, null),
    dim = clampDimPercent(p.getInt(KEY_DIM, 0)),
    blur = p.getBoolean(KEY_BLUR, false),
    chats = p.all.entries
        .filter { it.key.startsWith(CHAT_PREFIX) && it.value is String }
        .associate { it.key.removePrefix(CHAT_PREFIX) to it.value as String },
)

/** Settings as Compose state; any change to the prefs file updates it. */
@Composable
fun rememberWallpaperSettings(): WallpaperSettings {
    val context = LocalContext.current.applicationContext
    val state = remember { mutableStateOf(readSettings(prefs(context))) }
    DisposableEffect(context) {
        val store = prefs(context)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { p, _ -> state.value = readSettings(p) }
        store.registerOnSharedPreferenceChangeListener(listener)
        // A change may have landed between the first read and registering.
        state.value = readSettings(store)
        onDispose { store.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return state.value
}

/** Deletes pictures no setting refers to any more. */
private fun cleanUpWallpapers(context: Context) {
    val dir = wallpaperDir(context)
    val onDisk = dir.list()?.toList() ?: return
    val s = readSettings(prefs(context))
    val inUse = listOf(s.globalFile) + s.chats.values.mapNotNull { (decodeChoice(it) as? ChatWallpaperChoice.File)?.name }
    unusedWallpaperFiles(onDisk, inUse).forEach { File(dir, it).delete() }
}

private fun setGlobal(context: Context, name: String?) {
    prefs(context).edit().apply { if (name == null) remove(KEY_GLOBAL) else putString(KEY_GLOBAL, name) }.commit()
    cleanUpWallpapers(context)
}

private fun setChat(context: Context, chatKey: String, choice: ChatWallpaperChoice?) {
    prefs(context).edit().apply {
        if (choice == null) remove(CHAT_PREFIX + chatKey) else putString(CHAT_PREFIX + chatKey, encodeChoice(choice))
    }.commit()
    cleanUpWallpapers(context)
}

// Outlives the dialog, which closes as soon as the picker returns; the import must not be cancelled with it.
private val wallpaperScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

private var importCounter = 0

/**
 * Copies a picked picture into app storage at about screen size: decode with a sample size (so a 50 MP photo never
 * sits in memory whole), apply the EXIF rotation, save as JPEG 85. Returns the new file name, or null on failure.
 */
private suspend fun importWallpaper(context: Context, uri: Uri): String? = withContext(Dispatchers.IO) {
    runCatching {
        val resolver = context.contentResolver
        val metrics = context.resources.displayMetrics
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = wallpaperSampleSize(bounds.outWidth, bounds.outHeight, metrics.widthPixels, metrics.heightPixels)
        }
        var bitmap = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) } ?: return@runCatching null
        val orientation = resolver.openInputStream(uri)?.use {
            ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        } ?: ExifInterface.ORIENTATION_NORMAL
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.postRotate(90f); matrix.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.postRotate(270f); matrix.postScale(-1f, 1f) }
        }
        if (!matrix.isIdentity) {
            val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            if (rotated !== bitmap) bitmap.recycle()
            bitmap = rotated
        }
        val dir = wallpaperDir(context).apply { mkdirs() }
        val name = wallpaperFileName(System.currentTimeMillis(), importCounter++)
        FileOutputStream(File(dir, name)).use { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        bitmap.recycle()
        name
    }.getOrNull()
}

/**
 * The wallpaper layer for one chat. It reads the settings itself, so the message list on top never recomposes when
 * the wallpaper changes. Draws nothing when no wallpaper applies, so the chat looks as before.
 */
@Composable
fun ChatWallpaperLayer(chatKey: String, modifier: Modifier = Modifier.fillMaxSize()) {
    val settings = rememberWallpaperSettings()
    val file = effectiveWallpaper(settings.globalFile, decodeChoice(settings.chats[chatKey])) ?: return
    WallpaperPicture(file, settings.dim, settings.blur, modifier)
}

@Composable
private fun WallpaperPicture(file: String, dim: Int, blur: Boolean, modifier: Modifier) {
    val context = LocalContext.current
    val request = remember(file) {
        val path = File(wallpaperDir(context), file)
        ImageRequest.Builder(context)
            .data(path)
            .memoryCacheKey("wallpaper:$file")
            .memoryCachePolicy(CachePolicy.ENABLED)
            .crossfade(false)
            .build()
    }
    Box(modifier.clipToBounds()) {
        AsyncImage(
            model = request,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            // Blur only does anything on Android 12+; older versions simply show the sharp picture.
            modifier = if (blur && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Modifier.fillMaxSize().blur(16.dp) else Modifier.fillMaxSize(),
        )
        if (dim > 0) {
            // The theme's own background, so the scrim fits both light and dark.
            Box(Modifier.fillMaxSize().background(LocalChatColors.current.background.copy(alpha = dim / 100f)))
        }
    }
}

/** The rows of the "Chat wallpaper" section in Settings → Extras. */
fun wallpaperExtrasItems(): List<@Composable () -> Unit> = listOf(
    { WallpaperChooseRow() },
    { WallpaperPreviewRow() },
    { WallpaperDimRow() },
    { WallpaperBlurRow() },
)

@Composable
private fun WallpaperChooseRow() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            val name = importWallpaper(context, uri)
            if (name != null) withContext(Dispatchers.IO) { setGlobal(context, name) }
        }
    }
    ListItem(
        modifier = Modifier.clickable { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(Icons.Outlined.Wallpaper, null) },
        headlineContent = { Text("Choose wallpaper") },
        supportingContent = { Text("Shown behind messages in every chat") },
    )
}

@Composable
private fun WallpaperPreviewRow() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings = rememberWallpaperSettings()
    val file = settings.globalFile ?: return
    ListItem(
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = {
            WallpaperPicture(
                file, settings.dim, settings.blur,
                Modifier.size(width = 72.dp, height = 112.dp).clip(RoundedCornerShape(12.dp)),
            )
        },
        headlineContent = { Text("Current wallpaper") },
        trailingContent = {
            TextButton(onClick = { scope.launch(Dispatchers.IO) { setGlobal(context, null) } }) { Text("Remove") }
        },
    )
}

@Composable
private fun WallpaperDimRow() {
    val context = LocalContext.current
    val settings = rememberWallpaperSettings()
    ListItem(
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        headlineContent = { Text("Dim") },
        supportingContent = {
            Column {
                Text("${settings.dim}% — higher keeps bubbles easier to read")
                Slider(
                    value = settings.dim.toFloat(),
                    onValueChange = { prefs(context).edit().putInt(KEY_DIM, clampDimPercent(it.toInt())).apply() },
                    valueRange = 0f..MAX_WALLPAPER_DIM.toFloat(),
                )
            }
        },
    )
}

@Composable
private fun WallpaperBlurRow() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
    val context = LocalContext.current
    val settings = rememberWallpaperSettings()
    val onChange = { on: Boolean -> prefs(context).edit().putBoolean(KEY_BLUR, on).apply() }
    ListItem(
        modifier = Modifier.clickable { onChange(!settings.blur) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        headlineContent = { Text("Blur") },
        supportingContent = { Text("Soften the picture behind messages") },
        trailingContent = { Switch(checked = settings.blur, onCheckedChange = onChange) },
    )
}

/** Per-chat wallpaper choices, opened from the chat's ⋮ menu. */
@Composable
fun ChatWallpaperDialog(chatKey: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val settings = rememberWallpaperSettings()
    val hasOwn = settings.chats.containsKey(chatKey)
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) wallpaperScope.launch {
            val name = importWallpaper(context, uri)
            if (name != null) setChat(context, chatKey, ChatWallpaperChoice.File(name))
        }
        onDismiss()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Chat wallpaper") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "Only for this chat. It replaces the wallpaper chosen in Settings → Extras.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                    Text("Choose picture")
                }
                TextButton(
                    enabled = hasOwn,
                    onClick = { wallpaperScope.launch { setChat(context, chatKey, null) }; onDismiss() },
                ) { Text("Use default") }
                TextButton(
                    onClick = { wallpaperScope.launch { setChat(context, chatKey, ChatWallpaperChoice.None) }; onDismiss() },
                ) { Text("Remove for this chat") }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

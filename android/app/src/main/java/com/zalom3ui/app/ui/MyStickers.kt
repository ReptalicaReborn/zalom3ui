package com.zalom3ui.app.ui

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Photo
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Zalo Web has no custom stickers, so "My stickers" are the user's own pictures and GIFs kept on the phone and sent as
 * ordinary photos / GIFs. This is the file side (copies in the app's private folder) plus the on/off switch; the order
 * lives in [MyStickerIndex].
 */
class MyStickerStore private constructor(private val appContext: Context, private val prefs: SharedPreferences) {
    var enabled by mutableStateOf(prefs.getBoolean(KEY_ENABLED, false))
        private set
    var index by mutableStateOf(MyStickerIndex.fromJson(prefs.getString(KEY_INDEX, null)))
        private set

    private val dir get() = File(appContext.filesDir, DIR).also { it.mkdirs() }

    fun switchTo(on: Boolean) {
        enabled = on
        prefs.edit().putBoolean(KEY_ENABLED, on).apply()
    }

    fun file(entry: MyStickerEntry): File = File(dir, entry.file)

    /** What the image loader shows. */
    fun model(entry: MyStickerEntry): String = file(entry).toURI().toString()

    /** What the normal send path reads: a content URI whose name ends in .png, .jpg or .gif. */
    fun sendUri(entry: MyStickerEntry): Uri = FileProvider.getUriForFile(appContext, "${appContext.packageName}.files", file(entry))

    fun remove(entry: MyStickerEntry) {
        save(index.without(entry.id))
        runCatching { file(entry).delete() }
    }

    fun move(entry: MyStickerEntry, by: Int) = save(index.moved(entry.id, by))

    /** Copies the pictures at [uris] in; returns how many could not be added (unreadable, too big, or the shelf is full). */
    suspend fun addAll(uris: List<Uri>): Int {
        val added = mutableListOf<MyStickerEntry>()
        withContext(Dispatchers.IO) {
            for (uri in uris) {
                if (index.items.size + added.size >= MyStickerIndex.MAX_ITEMS) break
                runCatching { importImage { appContext.contentResolver.openInputStream(uri) ?: error("unreadable") } }.getOrNull()?.let(added::add)
            }
        }
        // Back on the caller's (main) thread, where the Compose state is written.
        added.forEach { save(index.withAdded(it)) }
        return uris.size - added.size
    }

    /** "Save as sticker" on a received photo or GIF. */
    suspend fun addFromUrl(url: String): Boolean {
        val entry = downloadAndImport(url) ?: return false
        save(index.withAdded(entry))
        return true
    }

    private suspend fun downloadAndImport(url: String): MyStickerEntry? = withContext(Dispatchers.IO) {
        if (index.items.size >= MyStickerIndex.MAX_ITEMS) return@withContext null
        val tmp = File(appContext.cacheDir, "mysticker-download")
        try {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            try {
                conn.inputStream.use { input -> tmp.outputStream().use { copyCapped(input, it, MAX_DOWNLOAD_BYTES) } }
            } finally {
                conn.disconnect()
            }
            importImage { tmp.inputStream() }
        } catch (e: Exception) {
            null
        } finally {
            runCatching { tmp.delete() }
        }
    }

    /** Copies one picture into the private folder; null when it can't be read or a GIF is over the size cap. */
    private fun importImage(open: () -> InputStream): MyStickerEntry? {
        val id = UUID.randomUUID().toString().take(8)
        val gif = open().use { s -> ByteArray(4).also { s.read(it) }.decodeToString(throwOnInvalidSequence = false) == "GIF8" }
        val entry = if (gif) {
            // GIFs are kept as they are (resizing would lose the animation), up to a size cap.
            val out = File(dir, "$id.gif")
            val ok = runCatching { open().use { i -> out.outputStream().use { copyCapped(i, it, MAX_GIF_BYTES) } } }.isSuccess
            if (!ok) {
                out.delete()
                return null
            }
            MyStickerEntry(id, out.name, gif = true)
        } else {
            val bitmap = decodeScaled(open) ?: return null
            val hasAlpha = bitmap.hasAlpha()
            val out = File(dir, if (hasAlpha) "$id.png" else "$id.jpg")
            val ok = runCatching {
                out.outputStream().use { bitmap.compress(if (hasAlpha) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 90, it) }
            }.getOrDefault(false)
            bitmap.recycle()
            if (!ok) {
                out.delete()
                return null
            }
            MyStickerEntry(id, out.name)
        }
        return entry
    }

    private fun save(next: MyStickerIndex) {
        index = next
        prefs.edit().putString(KEY_INDEX, next.toJson()).apply()
    }

    companion object {
        private const val KEY_ENABLED = "my_enabled"
        private const val KEY_INDEX = "my_index"
        private const val DIR = "mystickers"
        const val SIDE = 512
        private const val MAX_GIF_BYTES = 6L * 1024 * 1024
        private const val MAX_DOWNLOAD_BYTES = 16L * 1024 * 1024
        @Volatile private var instance: MyStickerStore? = null

        fun get(context: Context): MyStickerStore = instance ?: synchronized(this) {
            instance ?: MyStickerStore(
                context.applicationContext,
                context.applicationContext.getSharedPreferences("extras_stickers", Context.MODE_PRIVATE),
            ).also { instance = it }
        }

        private fun copyCapped(input: InputStream, out: java.io.OutputStream, cap: Long) {
            val buf = ByteArray(16 * 1024)
            var total = 0L
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                if (total > cap) error("too big")
                out.write(buf, 0, n)
            }
        }

        /** Decodes with the longest side at most [SIDE] pixels, upright. */
        private fun decodeScaled(open: () -> InputStream): Bitmap? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            open().use { BitmapFactory.decodeStream(it, null, bounds) }
            val longest = maxOf(bounds.outWidth, bounds.outHeight)
            if (longest <= 0) return null
            var sample = 1
            while (longest / (sample * 2) >= SIDE) sample *= 2
            val decoded = open().use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) } ?: return null
            val orientation = runCatching { open().use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) } }.getOrDefault(1)
            val matrix = Matrix()
            when (orientation) {
                ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
                ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
                ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            }
            val k = minOf(1f, SIDE.toFloat() / maxOf(decoded.width, decoded.height))
            if (k < 1f) matrix.postScale(k, k)
            if (matrix.isIdentity) return decoded
            val out = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
            if (out !== decoded) decoded.recycle()
            return out
        }
    }
}

/** The "My stickers" rows of Settings → Extras → Stickers. */
fun myStickerExtrasItems(): List<@Composable () -> Unit> = listOf(
    { MyStickerSwitchRow() },
    { ManageMyStickersRow() },
)

@Composable
private fun MyStickerSwitchRow() {
    val store = MyStickerStore.get(LocalContext.current)
    ListItem(
        modifier = Modifier.clickable { store.switchTo(!store.enabled) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(Icons.Outlined.Photo, null) },
        headlineContent = { Text("My stickers") },
        supportingContent = { Text("Your own pictures and GIFs in the sticker panel. Zalo has no custom stickers, so they arrive as normal photos or GIFs") },
        trailingContent = { Switch(checked = store.enabled, onCheckedChange = store::switchTo) },
    )
}

@Composable
private fun ManageMyStickersRow() {
    val store = MyStickerStore.get(LocalContext.current)
    var open by remember { mutableStateOf(false) }
    ListItem(
        modifier = Modifier.clickable { open = true },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(Icons.Outlined.Add, null) },
        headlineContent = { Text("Manage my stickers (${store.index.items.size})") },
        supportingContent = { Text("Add, reorder or remove") },
    )
    if (open) MyStickersManageDialog(store) { open = false }
}

/** A photo picker that adds what was chosen; shows a toast when some pictures could not be added. */
@Composable
private fun rememberAddMyStickers(store: MyStickerStore): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(10)) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch {
                val failed = store.addAll(uris)
                if (failed > 0) Toast.makeText(context, "$failed couldn't be added (too big, unreadable or shelf full)", Toast.LENGTH_LONG).show()
            }
        }
    }
    return { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
}

@Composable
private fun MyStickersManageDialog(store: MyStickerStore, onDismiss: () -> Unit) {
    val add = rememberAddMyStickers(store)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("My stickers") },
        text = {
            if (store.index.items.isEmpty()) {
                Text("Nothing yet. Add pictures or GIFs from your photos.")
            } else {
                LazyColumn {
                    items(store.index.items, key = { it.id }) { entry ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            StickerImage(store.model(entry), Modifier.size(48.dp))
                            Box(Modifier.weight(1f))
                            IconButton(onClick = { store.move(entry, -1) }) { Icon(Icons.Outlined.ArrowUpward, "Move up") }
                            IconButton(onClick = { store.move(entry, 1) }) { Icon(Icons.Outlined.ArrowDownward, "Move down") }
                            IconButton(onClick = { store.remove(entry) }) { Icon(Icons.Outlined.DeleteOutline, "Remove") }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
        dismissButton = { TextButton(onClick = add) { Text("Add pictures") } },
    )
}

/** The "My stickers" row in the sticker panel: a "+" tile, then the pictures. Tapping one sends it as a photo or GIF. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MyStickerShelf(store: MyStickerStore, onSend: (Uri) -> Unit) {
    val add = rememberAddMyStickers(store)
    Text(
        "My stickers",
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 16.dp, top = 4.dp),
    )
    LazyRow(contentPadding = PaddingValues(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(0.dp)) {
        item {
            Box(
                Modifier
                    .padding(4.dp)
                    .size(72.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .clickable(onClick = add),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Outlined.Add, "Add a sticker") }
        }
        items(store.index.items, key = { it.id }) { entry ->
            var menu by remember { mutableStateOf(false) }
            StickerImage(
                store.model(entry),
                Modifier
                    .padding(4.dp)
                    .size(72.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .combinedClickable(onClick = { onSend(store.sendUri(entry)) }, onLongClick = { menu = true }),
            )
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("Move earlier") }, onClick = { menu = false; store.move(entry, -1) })
                DropdownMenuItem(text = { Text("Move later") }, onClick = { menu = false; store.move(entry, 1) })
                DropdownMenuItem(text = { Text("Remove") }, onClick = { menu = false; store.remove(entry) })
            }
        }
    }
}

/** For the chat's message menu: saves a received photo or GIF into My stickers. */
@Composable
fun rememberSaveAsSticker(url: String?, onDone: () -> Unit): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    return {
        scope.launch {
            val ok = url != null && MyStickerStore.get(context).addFromUrl(url)
            Toast.makeText(context, if (ok) "Saved to My stickers" else "Couldn't save it as a sticker", Toast.LENGTH_SHORT).show()
            onDone()
        }
    }
}

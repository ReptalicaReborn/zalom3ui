package com.zalom3ui.app.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.zalom3ui.app.data.ApiClient
import com.zalom3ui.app.data.ChatMessage
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Request
import okhttp3.Response

/** What an export produced: the file in the cache and how it was made. */
class ChatExportResult(val file: File, val mime: String, val messageCount: Int, val photosSaved: Int, val photosFailed: Int)

/** Reads a chat's saved history, writes it as chat.txt or a zip with photos, and tells the caller how far it got. */
object ChatExporter {
    /** The core keeps at most 500 per request (see `get_messages` in store.rs), so older pages are fetched by `before`. */
    private const val PAGE = 500
    private const val MAX_PHOTO_BYTES = 40L * 1024 * 1024
    private const val OLD_EXPORT_AGE_MS = 60 * 60_000L

    /** Every saved message, oldest first. */
    suspend fun loadAll(api: ApiClient, kind: String, id: String): List<ChatMessage> {
        val byId = LinkedHashMap<String, ChatMessage>()
        var before: Long? = null
        while (true) {
            val page = api.messages(kind, id, PAGE, before).messages
            val added = page.count { byId.putIfAbsent(it.id, it) == null }
            if (page.isEmpty() || added == 0) break
            val oldest = page.minOf { it.ts }
            // A page that ends on the same timestamp as the last one would never move on.
            if (before != null && oldest >= before) break
            before = oldest
            if (page.size < PAGE) break
        }
        return ChatExportFormat.sorted(byId.values.toList())
    }

    /**
     * Writes the export. [onProgress] gets (photos done, photos total) while photos download; the zip is streamed so
     * only one photo's buffer is in memory at a time. Cancelling the coroutine stops the download and removes the file.
     */
    suspend fun export(
        context: Context,
        chatName: String,
        messages: List<ChatMessage>,
        withPhotos: Boolean,
        onProgress: (Int, Int) -> Unit,
    ): ChatExportResult = withContext(Dispatchers.IO) {
        val dir = exportDir(context)
        val base = "zaloo-chat-" + chatName.replace(Regex("[^A-Za-z0-9]+"), "-").trim('-').take(30).ifEmpty { "export" }
        val now = System.currentTimeMillis()
        if (!withPhotos) {
            val file = File(dir, "$base.txt")
            file.writeText(ChatExportFormat.format(chatName, messages, now))
            return@withContext ChatExportResult(file, "text/plain", messages.size, 0, 0)
        }
        val file = File(dir, "$base.zip")
        try {
            val plan = ChatExportFormat.planPhotos(messages)
            val saved = HashMap<String, String>()
            var failed = 0
            ZipOutputStream(file.outputStream().buffered()).use { zip ->
                zip.setLevel(1) // photos are already compressed
                onProgress(0, plan.size)
                plan.forEachIndexed { i, photo ->
                    ensureActive()
                    zip.putNextEntry(ZipEntry("photos/${photo.fileName}"))
                    val ok = try {
                        download(photo.url, zip)
                        true
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: IOException) {
                        false
                    }
                    zip.closeEntry()
                    if (ok) saved[photo.msgId] = photo.fileName else failed++
                    onProgress(i + 1, plan.size)
                }
                // chat.txt goes last because it names only the photos that really downloaded.
                zip.putNextEntry(ZipEntry("chat.txt"))
                zip.write(ChatExportFormat.format(chatName, messages, now, saved).toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            ChatExportResult(file, "application/zip", messages.size, saved.size, failed)
        } catch (e: Throwable) {
            file.delete()
            throw e
        }
    }

    /**
     * Copies one photo into [out]. A zip entry cannot be taken back, so a photo that fails half way stays in the zip
     * as a cut-off file; chat.txt then lists it by URL instead of by name.
     */
    private suspend fun download(url: String, out: java.io.OutputStream) {
        val call = ApiClient.sharedHttpClient().newCall(Request.Builder().url(url).build())
        val response = awaitResponse(call)
        response.use {
            if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
            val body = it.body ?: throw IOException("empty")
            if (body.contentLength() > MAX_PHOTO_BYTES) throw IOException("too large")
            val buf = ByteArray(16 * 1024)
            var total = 0L
            body.byteStream().use { input ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > MAX_PHOTO_BYTES) throw IOException("too large")
                    out.write(buf, 0, n)
                }
            }
        }
    }

    private suspend fun awaitResponse(call: Call): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWith(Result.failure(e))
            }

            override fun onResponse(call: Call, response: Response) {
                cont.resumeWith(Result.success(response))
            }
        })
    }

    private fun exportDir(context: Context): File {
        val dir = File(context.cacheDir, "shared").apply { mkdirs() }
        val cutoff = System.currentTimeMillis() - OLD_EXPORT_AGE_MS
        dir.listFiles()?.forEach { if (it.isFile && it.name.startsWith("zaloo-chat-") && it.lastModified() < cutoff) it.delete() }
        return dir
    }

    fun uriFor(context: Context, file: File): Uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)

    fun share(context: Context, result: ChatExportResult) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = result.mime
            putExtra(Intent.EXTRA_STREAM, uriFor(context, result.file))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { context.startActivity(Intent.createChooser(send, "Export chat").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    /** Copies the export to a place the user picked (Storage Access Framework). */
    suspend fun saveTo(context: Context, result: ChatExportResult, target: Uri): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val out = context.contentResolver.openOutputStream(target) ?: return@runCatching false
            out.use { o -> result.file.inputStream().use { it.copyTo(o) } }
            true
        }.getOrDefault(false)
    }
}

private sealed interface ExportStage {
    data object Choose : ExportStage
    data class Working(val done: Int, val total: Int, val loading: Boolean) : ExportStage
    data class Done(val result: ChatExportResult) : ExportStage
    data class Failed(val message: String) : ExportStage
}

/** The "Export chat" dialog: pick text or text and photos, watch progress (cancellable), then share or save. */
@Composable
fun ExportChatDialog(kind: String, id: String, chatName: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var stage by remember { mutableStateOf<ExportStage>(ExportStage.Choose) }
    var job by remember { mutableStateOf<Job?>(null) }
    var savedNote by remember { mutableStateOf<String?>(null) }
    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val done = stage as? ExportStage.Done ?: return@rememberLauncherForActivityResult
        if (uri != null) scope.launch { savedNote = if (ChatExporter.saveTo(context, done.result, uri)) "Saved." else "Could not save the file." }
    }

    fun start(withPhotos: Boolean) {
        stage = ExportStage.Working(0, 0, loading = true)
        job = scope.launch {
            try {
                val api = ApiClient.forSettings(context) ?: throw IOException("Not connected")
                val messages = ChatExporter.loadAll(api, kind, id)
                val result = ChatExporter.export(context, chatName, messages, withPhotos) { done, total ->
                    stage = ExportStage.Working(done, total, loading = false)
                }
                stage = ExportStage.Done(result)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                stage = ExportStage.Failed(e.message ?: "Export failed")
            }
        }
    }

    fun cancelAndClose() {
        job?.cancel()
        onDismiss()
    }

    when (val s = stage) {
        ExportStage.Choose -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Export chat") },
            text = {
                Text(
                    "Exports the history saved by Zalỏ for this chat, which may not be everything. " +
                        "Text and photos downloads each photo, so it can take a while and use mobile data.",
                )
            },
            confirmButton = {
                Column {
                    TextButton(onClick = { start(false) }) { Text("Text only (.txt)") }
                    TextButton(onClick = { start(true) }) { Text("Text and photos (.zip)") }
                }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        )
        is ExportStage.Working -> AlertDialog(
            onDismissRequest = {},
            title = { Text("Exporting…") },
            text = {
                Column {
                    Text(
                        when {
                            s.loading -> "Reading saved messages…"
                            s.total == 0 -> "Writing the file…"
                            else -> "Downloading photos: ${s.done} of ${s.total}"
                        },
                    )
                    Spacer(Modifier.height(12.dp))
                    if (s.total > 0 && !s.loading) {
                        LinearProgressIndicator(progress = { s.done.toFloat() / s.total }, modifier = Modifier.fillMaxWidth())
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
            },
            confirmButton = { TextButton(onClick = ::cancelAndClose) { Text("Cancel") } },
        )
        is ExportStage.Done -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Export ready") },
            text = {
                val r = s.result
                val photos = if (r.mime == "application/zip") {
                    " ${r.photosSaved} photos" + if (r.photosFailed > 0) " (${r.photosFailed} could not be downloaded and are listed by link)" else ""
                } else {
                    ""
                }
                Text("${r.messageCount} messages${if (photos.isNotEmpty()) " and$photos" else ""}.${savedNote?.let { "\n$it" }.orEmpty()}")
            },
            confirmButton = {
                Column {
                    TextButton(onClick = { ChatExporter.share(context, s.result) }) { Text("Share") }
                    TextButton(onClick = { saveLauncher.launch(s.result.file.name) }) { Text("Save to device") }
                }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        )
        is ExportStage.Failed -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Export failed") },
            text = { Text(s.message) },
            confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        )
    }
}

private fun Modifier.fillMaxWidth(): Modifier = this.then(Modifier.fillMaxWidth())

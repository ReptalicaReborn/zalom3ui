package com.zalom3ui.app.ui

import android.app.DownloadManager
import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.zalom3ui.app.data.ChatMessage
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What a message bubble shows under the original text. */
sealed interface TranslationState {
    data class Busy(val label: String) : TranslationState
    data class Shown(val text: String, val fromName: String) : TranslationState
    data class Same(val languageName: String) : TranslationState
    data class Failed(val reason: String) : TranslationState
}

enum class ModelState { NotDownloaded, Downloading, Downloaded }

/** A manual translation that waits for the user to agree to a model download. */
class PendingDownload(val message: ChatMessage, val from: String, val to: String, val missing: List<String>)

/**
 * Settings → Extras → Translation and the translating itself. Off by default; nothing is loaded, downloaded or
 * translated until the switch is on. Messages are translated on the phone by a [TranslationEngine]; the settings live
 * in their own preferences file and finished translations in a small capped cache, in memory and on disk.
 */
object MessageTranslation {
    private const val DOWNLOAD_POLL_MS = 500L
    private const val TAG = "MessageTranslation"
    private const val PREFS = "extras_translate"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_TARGET = "target"
    private const val KEY_AUTO = "auto"
    private const val KEY_WIFI_ONLY = "wifi_only"
    private const val CACHE_FILE = "translations.json"
    private const val MAX_TEXT = 4000

    private val lock = Any()
    private var prefs: SharedPreferences? = null
    private var cacheFile: File? = null
    private var engine: TranslationEngine = MlKitEngine()
    @Volatile private var cache = TranslationCache()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val engineLock = Mutex()
    private var saveJob: Job? = null

    private val _enabled = MutableStateFlow(false)
    private val _target = MutableStateFlow("vi")
    private val _auto = MutableStateFlow(false)
    private val _wifiOnly = MutableStateFlow(true)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()
    val target: StateFlow<String> = _target.asStateFlow()
    val auto: StateFlow<Boolean> = _auto.asStateFlow()
    val wifiOnly: StateFlow<Boolean> = _wifiOnly.asStateFlow()

    /** Translations on show, by cache key. Absent means the bubble shows only the original. */
    val states = mutableStateMapOf<String, TranslationState>()

    /** Set when the user taps Translate and a model must be downloaded first; the chat asks about it. */
    var pendingDownload by mutableStateOf<PendingDownload?>(null)
        private set

    /** Models on the phone (null until first checked) and the ones being downloaded now. */
    var downloaded by mutableStateOf<Set<String>?>(null)
        private set
    private var downloading by mutableStateOf<Set<String>>(emptySet())

    /** The running model downloads, for a progress bar; null when none is running or Android doesn't say. */
    var downloadProgress by mutableStateOf<ModelDownloadProgress?>(null)
        private set

    private var appContext: Context? = null

    /** Why translation cannot run on this phone, when it could not; shown in settings. */
    var unavailable by mutableStateOf<String?>(null)
        private set

    // Hidden by the user this session, so auto mode does not bring them back; and auto jobs already running.
    private val dismissed = HashSet<String>()
    private val inFlight = HashSet<String>()

    fun init(context: Context) {
        synchronized(lock) {
            if (prefs != null) return
            val app = context.applicationContext ?: context
            appContext = app
            val p = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            prefs = p
            _enabled.value = p.getBoolean(KEY_ENABLED, false)
            _target.value = p.getString(KEY_TARGET, null)?.takeIf { it in TranslationLanguages.all }
                ?: TranslationLanguages.defaultTarget(Locale.getDefault().language)
            _auto.value = p.getBoolean(KEY_AUTO, false)
            _wifiOnly.value = p.getBoolean(KEY_WIFI_ONLY, true)
            cacheFile = File(app.filesDir, CACHE_FILE)
        }
        // The disk cache is only read once the feature is on, so a fresh install touches nothing.
        if (_enabled.value) loadCache()
    }

    private fun loadCache() {
        val file = synchronized(lock) { cacheFile } ?: return
        scope.launch {
            val json = try { if (file.isFile) file.readText() else null } catch (_: Exception) { null }
            val loaded = TranslationCache.fromJson(json)
            synchronized(lock) { cache = loaded }
        }
    }

    private fun scheduleSave() {
        synchronized(lock) {
            if (saveJob?.isActive == true) return
            saveJob = scope.launch {
                delay(3000)
                val file = synchronized(lock) { cacheFile } ?: return@launch
                val json = cache.toJson()
                try { file.writeText(json) } catch (e: Exception) { Log.w(TAG, "could not save translations", e) }
            }
        }
    }

    fun setEnabled(on: Boolean) {
        val wasOn = _enabled.value
        _enabled.value = on
        prefs?.edit()?.putBoolean(KEY_ENABLED, on)?.apply()
        if (on && !wasOn) loadCache()
    }

    fun setTarget(tag: String) {
        _target.value = tag
        prefs?.edit()?.putString(KEY_TARGET, tag)?.apply()
    }

    fun setAuto(on: Boolean) {
        _auto.value = on
        prefs?.edit()?.putBoolean(KEY_AUTO, on)?.apply()
    }

    fun setWifiOnly(on: Boolean) {
        _wifiOnly.value = on
        prefs?.edit()?.putBoolean(KEY_WIFI_ONLY, on)?.apply()
    }

    fun modelState(tag: String): ModelState = when {
        tag in downloading -> ModelState.Downloading
        downloaded?.contains(tag) == true -> ModelState.Downloaded
        else -> ModelState.NotDownloaded
    }

    /** Re-reads which models are on the phone; a failure here means the libraries cannot run (see [unavailable]). */
    fun refreshModels() {
        scope.launch { loadDownloaded() }
    }

    private suspend fun loadDownloaded(): Set<String>? = try {
        engine.downloadedModels().also {
            downloaded = it
            unavailable = null
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Log.w(TAG, "translation unavailable", e)
        unavailable = "Translation did not start on this phone. It relies on Google's on-device translation, which may need Google Play services."
        null
    }

    fun downloadModel(tag: String) {
        scope.launch { fetch(listOf(tag)) { engine.download(tag, _wifiOnly.value) } }
    }

    fun deleteModel(tag: String) {
        scope.launch {
            try {
                engine.delete(tag)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.w(TAG, "could not delete model $tag", e)
            }
            loadDownloaded()
        }
    }

    private suspend fun fetch(tags: List<String>, block: suspend () -> Unit): Boolean {
        downloading = downloading + tags
        // ML Kit has no progress callback, but it downloads through Android's DownloadManager, which reports bytes.
        val watcher = appContext?.let { app ->
            scope.launch {
                while (true) {
                    downloadProgress = readModelDownloads(app)
                    delay(DOWNLOAD_POLL_MS)
                }
            }
        }
        return try {
            block()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.w(TAG, "model download failed", e)
            false
        } finally {
            watcher?.cancel()
            downloading = downloading - tags.toSet()
            if (downloading.isEmpty()) downloadProgress = null
            loadDownloaded()
        }
    }

    /** This app's unfinished downloads in DownloadManager (an app only sees its own); ML Kit's model downloads. */
    private fun readModelDownloads(context: Context): ModelDownloadProgress? = try {
        val manager = context.getSystemService(DownloadManager::class.java)
        val query = DownloadManager.Query().setFilterByStatus(
            DownloadManager.STATUS_PENDING or DownloadManager.STATUS_RUNNING or DownloadManager.STATUS_PAUSED,
        )
        val rows = ArrayList<ModelDownloadRow>()
        manager?.query(query)?.use { c ->
            val soFar = c.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
            val total = c.getColumnIndex(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
            val status = c.getColumnIndex(DownloadManager.COLUMN_STATUS)
            while (c.moveToNext()) {
                rows += ModelDownloadRow(
                    soFar = if (soFar >= 0) c.getLong(soFar) else 0L,
                    total = if (total >= 0) c.getLong(total) else -1L,
                    // Paused or not started: usually waiting for Wi-Fi (the "Wi-Fi only" setting).
                    waiting = status >= 0 && c.getInt(status) != DownloadManager.STATUS_RUNNING,
                )
            }
        }
        ModelDownloadProgress.of(rows)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    fun clearSavedTranslations() {
        synchronized(lock) {
            cache.clear()
            saveJob?.cancel()
        }
        states.clear()
        dismissed.clear()
        val file = synchronized(lock) { cacheFile }
        scope.launch { try { file?.delete() } catch (_: Exception) {} }
    }

    fun hide(key: String) {
        states.remove(key)
        dismissed.add(key)
    }

    // --- translating messages ---

    private fun keyOf(msg: ChatMessage, target: String) = translationCacheKey(msg.threadId, msg.id, target)

    /** The user tapped Translate. */
    fun translateNow(msg: ChatMessage) {
        if (!TranslationRules.canTranslateManually(msg.text, msg.isText)) return
        val target = _target.value
        val key = keyOf(msg, target)
        dismissed.remove(key)
        scope.launch { run(msg, target, key, manual = true) }
    }

    /** Called while a message is on screen in auto mode; cancelled with the composable when it scrolls away. */
    suspend fun auto(msg: ChatMessage, target: String) {
        if (!_enabled.value || !_auto.value) return
        if (!TranslationRules.shouldAutoTranslate(msg.text, msg.isSelf, msg.isText)) return
        val key = keyOf(msg, target)
        if (key in dismissed || states.containsKey(key)) return
        cache.get(key)?.let {
            states[key] = TranslationState.Shown(it.text, TranslationLanguages.name(it.from))
            return
        }
        // A second bubble for the same message (the long-press preview) must not start a second job.
        if (!synchronized(inFlight) { inFlight.add(key) }) return
        try {
            run(msg, target, key, manual = false)
        } finally {
            synchronized(inFlight) { inFlight.remove(key) }
        }
    }

    private suspend fun run(msg: ChatMessage, target: String, key: String, manual: Boolean) {
        if (manual) {
            if (states[key] is TranslationState.Busy) return
            cache.get(key)?.let {
                states[key] = TranslationState.Shown(it.text, TranslationLanguages.name(it.from))
                return
            }
            states[key] = TranslationState.Busy("Translating…")
        }
        try {
            val text = msg.text.take(MAX_TEXT)
            val outcome = engineLock.withLock {
                val from = TranslationLanguages.fromDetected(engine.detect(text))
                when {
                    from == null -> Outcome.Fail("Couldn't tell which language this is")
                    from == target -> Outcome.Same(from)
                    else -> {
                        val have = downloaded ?: loadDownloaded().orEmpty()
                        val missing = listOf(from, target).filter { it !in have }
                        if (missing.isNotEmpty()) {
                            Outcome.NeedsDownload(from, missing)
                        } else {
                            Outcome.Done(from, engine.translate(text, from, target))
                        }
                    }
                }
            }
            when (outcome) {
                is Outcome.Fail -> if (manual) states[key] = TranslationState.Failed(outcome.reason)
                is Outcome.Same -> if (manual) states[key] = TranslationState.Same(TranslationLanguages.name(outcome.from))
                is Outcome.NeedsDownload -> {
                    // Auto mode never downloads on its own; manual asks first.
                    states.remove(key)
                    if (manual) pendingDownload = PendingDownload(msg, outcome.from, target, outcome.missing)
                }
                is Outcome.Done -> {
                    synchronized(lock) { cache.put(key, TranslationEntry(outcome.from, outcome.text)) }
                    scheduleSave()
                    states[key] = TranslationState.Shown(outcome.text, TranslationLanguages.name(outcome.from))
                }
            }
        } catch (e: CancellationException) {
            if (manual) states.remove(key)
            throw e
        } catch (e: Throwable) {
            Log.w(TAG, "translate failed", e)
            if (manual) {
                states[key] = TranslationState.Failed(unavailable ?: "Couldn't translate this message")
            }
        }
    }

    private sealed interface Outcome {
        class Fail(val reason: String) : Outcome
        class Same(val from: String) : Outcome
        class NeedsDownload(val from: String, val missing: List<String>) : Outcome
        class Done(val from: String, val text: String) : Outcome
    }

    fun cancelDownloadPrompt() {
        pendingDownload = null
    }

    /** The user agreed in the chat dialog: fetch the models, then translate the message. */
    fun confirmDownload(wifiOnly: Boolean) {
        val p = pendingDownload ?: return
        pendingDownload = null
        if (wifiOnly != _wifiOnly.value) setWifiOnly(wifiOnly)
        val key = keyOf(p.message, p.to)
        states[key] = TranslationState.Busy(if (wifiOnly) "Waiting to download language models (Wi-Fi)…" else "Downloading language models…")
        scope.launch {
            val ok = fetch(p.missing) { engine.downloadFor(p.from, p.to, wifiOnly) }
            if (ok) {
                states.remove(key)
                run(p.message, p.to, key, manual = true)
            } else {
                states[key] = TranslationState.Failed("Couldn't download the language models")
            }
        }
    }
}

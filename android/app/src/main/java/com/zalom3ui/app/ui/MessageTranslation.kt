package com.zalom3ui.app.ui

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.compose.runtime.mutableStateMapOf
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

/** What a message bubble shows under the original text. */
sealed interface TranslationState {
    data class Busy(val label: String) : TranslationState
    data class Shown(val text: String, val fromName: String) : TranslationState
    data class Same(val languageName: String) : TranslationState
    data class Failed(val reason: String) : TranslationState
}

/** Whether a service's API key is saved, and whether it can still be read. */
enum class KeyState { None, Saved, Unreadable }

/**
 * Settings → Extras → Translation and the translating itself. Off by default; nothing is sent anywhere until the
 * switch is on and the user taps Translate (or turns on auto mode and confirms). Messages go to the chosen service
 * over HTTPS; the settings live in their own preferences file (API keys encrypted with the Android Keystore) and
 * finished translations in a small capped cache, in memory and on disk.
 */
object MessageTranslation {
    private const val TAG = "MessageTranslation"
    private const val PREFS = "extras_translate"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_TARGET = "target"
    private const val KEY_AUTO = "auto"
    private const val KEY_SERVICE = "service"
    private const val KEY_CUSTOM_URL = "custom_url"
    private const val CACHE_FILE = "translations.json"
    private const val MAX_TEXT = 4000

    private val lock = Any()
    private var prefs: SharedPreferences? = null
    private var cacheFile: File? = null
    @Volatile private var cache = TranslationCache()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var saveJob: Job? = null
    private val cipher by lazy { KeystoreCipher() }
    private val autoGate = AutoGate(perMinute = 20)

    private val _enabled = MutableStateFlow(false)
    private val _target = MutableStateFlow("vi")
    private val _auto = MutableStateFlow(false)
    private val _service = MutableStateFlow(TranslationService.GoogleFree)
    private val _customUrl = MutableStateFlow("")
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()
    val target: StateFlow<String> = _target.asStateFlow()
    val auto: StateFlow<Boolean> = _auto.asStateFlow()
    val service: StateFlow<TranslationService> = _service.asStateFlow()
    val customUrl: StateFlow<String> = _customUrl.asStateFlow()

    /** Translations on show, by cache key. Absent means the bubble shows only the original. */
    val states = mutableStateMapOf<String, TranslationState>()

    /** Model name per service, and whether each key is saved; observable so settings redraw. */
    val models = mutableStateMapOf<TranslationService, String>()
    val keyStates = mutableStateMapOf<TranslationService, KeyState>()

    // Hidden by the user this session, so auto mode does not bring them back; auto jobs already running; and texts a
    // service already said are in the target language.
    private val dismissed = HashSet<String>()
    private val inFlight = HashSet<String>()
    private val sameKeys = HashSet<String>()

    fun init(context: Context) {
        synchronized(lock) {
            if (prefs != null) return
            val app = context.applicationContext ?: context
            val p = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            prefs = p
            _enabled.value = p.getBoolean(KEY_ENABLED, false)
            _target.value = p.getString(KEY_TARGET, null)?.takeIf { it in TranslationLanguages.all }
                ?: TranslationLanguages.defaultTarget(Locale.getDefault().language)
            _service.value = TranslationService.fromId(p.getString(KEY_SERVICE, null))
            _customUrl.value = p.getString(KEY_CUSTOM_URL, "").orEmpty()
            // Auto mode only stays on if the user already agreed to sending messages to this service.
            _auto.value = p.getBoolean(KEY_AUTO, false) && p.getBoolean(ackKey(_service.value), false)
            TranslationService.entries.forEach { s ->
                models[s] = p.getString("model_${s.id}", null) ?: if (s == TranslationService.Claude) CLAUDE_DEFAULT_MODEL else ""
                keyStates[s] = if (p.getString("key_${s.id}", null).isNullOrEmpty()) KeyState.None else KeyState.Saved
            }
            cacheFile = File(app.filesDir, CACHE_FILE)
        }
        // The disk cache is only read once the feature is on, so a fresh install touches nothing.
        if (_enabled.value) loadCache()
    }

    private fun ackKey(s: TranslationService) = "auto_ack_${s.id}"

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

    /** True when turning auto mode on needs the one-time "messages will be sent to X" confirmation first. */
    fun autoNeedsConfirm(): Boolean = prefs?.getBoolean(ackKey(_service.value), false) != true

    /** Turns auto mode on or off; [confirmed] is the user's answer to the confirmation when one was needed. */
    fun setAuto(on: Boolean, confirmed: Boolean = false) {
        if (on) {
            if (autoNeedsConfirm() && !confirmed) return
            prefs?.edit()?.putBoolean(ackKey(_service.value), true)?.apply()
        }
        _auto.value = on
        prefs?.edit()?.putBoolean(KEY_AUTO, on)?.apply()
        autoGate.reset()
    }

    fun setService(service: TranslationService) {
        _service.value = service
        prefs?.edit()?.putString(KEY_SERVICE, service.id)?.apply()
        // Another service has not been agreed to for auto mode yet.
        if (_auto.value && autoNeedsConfirm()) setAuto(false)
        autoGate.reset()
    }

    fun setModel(service: TranslationService, model: String) {
        val clean = model.trim()
        models[service] = clean
        prefs?.edit()?.putString("model_${service.id}", clean)?.apply()
    }

    fun setCustomUrl(url: String) {
        _customUrl.value = url.trim()
        prefs?.edit()?.putString(KEY_CUSTOM_URL, url.trim())?.apply()
    }

    // --- API keys ---

    /** Encrypts and saves the key; false when the Keystore refuses (very rare). The key is never logged. */
    fun saveKey(service: TranslationService, key: String): Boolean {
        val clean = key.trim()
        if (clean.isEmpty()) {
            removeKey(service)
            return true
        }
        return try {
            val sealed = SealedKey.seal(cipher, clean)
            prefs?.edit()?.putString("key_${service.id}", sealed)?.apply()
            keyStates[service] = KeyState.Saved
            true
        } catch (e: Exception) {
            Log.w(TAG, "could not store the API key securely: ${e.javaClass.simpleName}")
            false
        }
    }

    fun removeKey(service: TranslationService) {
        prefs?.edit()?.remove("key_${service.id}")?.apply()
        keyStates[service] = KeyState.None
    }

    /** The saved key for the settings field. Null when none is saved or it cannot be decrypted (then it is marked so). */
    fun readKey(service: TranslationService): String? {
        val stored = prefs?.getString("key_${service.id}", null)
        if (stored.isNullOrEmpty()) {
            keyStates[service] = KeyState.None
            return null
        }
        val key = SealedKey.open(cipher, stored)
        keyStates[service] = if (key == null) KeyState.Unreadable else KeyState.Saved
        return key
    }

    private fun currentConfig(): EngineConfig {
        val s = _service.value
        val key = if (s.needsKey) readKey(s) else ""
        if (s.needsKey && keyStates[s] == KeyState.Unreadable) {
            throw TranslationException("Enter your API key again in Settings → Extras → Translation", TranslationException.Kind.Config)
        }
        if (s.needsKey && key == null && s != TranslationService.Custom) {
            throw TranslationException("Add your API key in Settings → Extras → Translation", TranslationException.Kind.Config)
        }
        return EngineConfig(s, key.orEmpty(), models[s].orEmpty(), _customUrl.value)
    }

    /** The Test button: translates "Hello" with the values on screen (not yet saved) and says how it went. */
    suspend fun test(config: EngineConfig): String = try {
        val result = buildEngine(config).translate("Hello", _target.value)
        "Works. \"Hello\" became \"${result.text.take(60)}\""
    } catch (e: CancellationException) {
        throw e
    } catch (e: TranslationException) {
        e.message.orEmpty()
    } catch (e: Exception) {
        "Couldn't translate (${e.javaClass.simpleName})"
    }

    fun clearSavedTranslations() {
        synchronized(lock) {
            cache.clear()
            saveJob?.cancel()
        }
        states.clear()
        dismissed.clear()
        sameKeys.clear()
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
        if (key in dismissed || key in sameKeys || states.containsKey(key)) return
        cache.get(key)?.let {
            states[key] = TranslationState.Shown(it.text, TranslationLanguages.detectedName(it.from))
            return
        }
        // Text that is plainly in the target language is not worth a request.
        if (LocalLanguageGuess.alreadyIn(target, msg.text)) {
            sameKeys.add(key)
            return
        }
        // A second bubble for the same message (the long-press preview) must not start a second job.
        if (!synchronized(inFlight) { inFlight.add(key) }) return
        try {
            // One request at a time, 20 a minute, and quiet for a while after a failure.
            if (!autoGate.tryStart(System.currentTimeMillis())) return
            run(msg, target, key, manual = false)
        } finally {
            synchronized(inFlight) { inFlight.remove(key) }
        }
    }

    private suspend fun run(msg: ChatMessage, target: String, key: String, manual: Boolean) {
        if (manual) {
            if (states[key] is TranslationState.Busy) return
            cache.get(key)?.let {
                states[key] = TranslationState.Shown(it.text, TranslationLanguages.detectedName(it.from))
                return
            }
            states[key] = TranslationState.Busy("Translating…")
        }
        var pauseMs = 0L
        try {
            val text = msg.text.take(MAX_TEXT)
            val result = buildEngine(currentConfig()).translate(text, target)
            val fromName = TranslationLanguages.detectedName(result.detected)
            if (TranslationLanguages.isSame(result.detected, target)) {
                sameKeys.add(key)
                if (manual) states[key] = TranslationState.Same(fromName)
            } else {
                synchronized(lock) { cache.put(key, TranslationEntry(result.detected.orEmpty(), result.text)) }
                scheduleSave()
                states[key] = TranslationState.Shown(result.text, fromName)
            }
        } catch (e: CancellationException) {
            if (manual) states.remove(key)
            throw e
        } catch (e: TranslationException) {
            pauseMs = e.autoPauseMs()
            if (manual) states[key] = TranslationState.Failed(e.message.orEmpty()) else states.remove(key)
        } catch (e: Throwable) {
            Log.w(TAG, "translate failed: ${e.javaClass.simpleName}")
            pauseMs = 30_000L
            if (manual) states[key] = TranslationState.Failed("Couldn't translate this message") else states.remove(key)
        } finally {
            if (!manual) autoGate.finish(System.currentTimeMillis(), pauseMs)
        }
    }
}

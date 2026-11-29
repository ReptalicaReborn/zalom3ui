package com.zalom3ui.app.call

import android.content.Context
import android.os.SystemClock
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Settings → Extras → Call recording, kept in their own prefs. Everything is off until the user turns it on. */
class CallRecordingPrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("extras_calls", Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = prefs.getBoolean("rec_enabled", false)
        set(v) = prefs.edit().putBoolean("rec_enabled", v).apply()

    var autoStart: Boolean
        get() = prefs.getBoolean("rec_auto", false)
        set(v) = prefs.edit().putBoolean("rec_auto", v).apply()

    /** The reminder beep in the outgoing audio. On unless the user turns it off. */
    var beep: Boolean
        get() = prefs.getBoolean("rec_beep", true)
        set(v) = prefs.edit().putBoolean("rec_beep", v).apply()
}

/** What the call screen shows about recording. */
data class RecordingState(
    /** The feature is on and the call's audio is up, so the Record button is shown. */
    val available: Boolean = false,
    val recording: Boolean = false,
    /** [SystemClock.elapsedRealtime] when recording began, for the timer. */
    val startedAt: Long = 0,
    /** Something went wrong ("Recording stopped: ..."). */
    val notice: String? = null,
)

/**
 * Per-call recording, driven by [CallService] (attach on connect, end on hang-up) and by the Record button.
 * Does nothing at all, and installs no tap, while the feature is off.
 */
object CallRecordingController {
    private val lock = Any()
    private val _state = MutableStateFlow(RecordingState())
    val state: StateFlow<RecordingState> = _state.asStateFlow()

    private var media: CallMedia? = null
    private var recorder: CallRecorder? = null
    private var appContext: Context? = null
    private var peerName = ""
    private var video = false

    /** The audio is up. Shows the Record button if the feature is on, and starts recording if that is wanted. */
    fun onConnected(context: Context, media: CallMedia, name: String, video: Boolean) {
        val app = context.applicationContext
        val prefs = CallRecordingPrefs(app)
        if (!prefs.enabled) return
        synchronized(lock) {
            this.media = media
            appContext = app
            peerName = name
            this.video = video
            _state.value = RecordingState(available = true)
        }
        if (prefs.autoStart) start()
    }

    fun toggle() {
        if (_state.value.recording) stop() else start()
    }

    fun start() {
        synchronized(lock) {
            val m = media ?: return
            val ctx = appContext ?: return
            if (recorder != null) return
            val dir = CallRecordings.dir(ctx)
            val now = System.currentTimeMillis()
            val file = File(dir, RecordingNames.build(now, peerName, video) { File(dir, it).exists() })
            val rec = CallRecorder(file, CallRecordingPrefs(ctx).beep) { _, _, _, error -> onFileDone(error) }
            recorder = rec
            rec.start()
            m.setAudioTap(rec)
            _state.value = RecordingState(available = true, recording = true, startedAt = SystemClock.elapsedRealtime())
        }
    }

    /** The user stopped recording; the call goes on. */
    fun stop() {
        val rec: CallRecorder?
        synchronized(lock) {
            rec = recorder
            recorder = null
            media?.setAudioTap(null)
            if (rec != null) _state.value = _state.value.copy(recording = false)
        }
        rec?.finish()
    }

    /** The call is over (or the service is going away): finish the file and clear the screen's state. */
    fun onCallEnded() {
        val rec: CallRecorder?
        synchronized(lock) {
            rec = recorder
            recorder = null
            media?.setAudioTap(null)
            media = null
            if (_state.value != RecordingState()) _state.value = RecordingState()
        }
        rec?.finish()
    }

    fun clearNotice() {
        _state.value = _state.value.copy(notice = null)
    }

    // On the recorder's thread, when its file is closed.
    private fun onFileDone(error: String?) {
        if (error == null) return
        synchronized(lock) {
            // Still the live recorder (the file failed mid-call): detach so the call stops feeding it.
            if (recorder != null && _state.value.recording) {
                recorder = null
                media?.setAudioTap(null)
                _state.value = _state.value.copy(recording = false, notice = "Recording stopped: $error")
            }
        }
    }
}

/** Where recordings live, and what the list in settings shows. */
object CallRecordings {
    data class Item(val file: File, val name: String, val sizeBytes: Long, val durationMs: Long, val modified: Long)

    private val recovered = AtomicBoolean(false)

    fun dir(context: Context): File = File(context.applicationContext.filesDir, "call_recordings").apply { mkdirs() }

    /** Finished recordings, newest first. Call off the main thread: it reads each file's length of time. */
    fun list(context: Context): List<Item> {
        val dir = dir(context)
        // A crash leaves a journal; save it unless a call is being recorded right now.
        if (!CallService.isRunning && recovered.compareAndSet(false, true)) CallRecorder.recoverJournals(dir)
        return dir.listFiles { f -> f.isFile && f.name.endsWith(".m4a") && !CallRecorder.journalOf(f).exists() }
            .orEmpty()
            .map { Item(it, it.nameWithoutExtension, it.length(), durationOf(it), it.lastModified()) }
            .sortedByDescending { it.modified }
    }

    fun count(context: Context): Int =
        dir(context).listFiles { f -> f.isFile && f.name.endsWith(".m4a") && !CallRecorder.journalOf(f).exists() }?.size ?: 0

    private fun durationOf(file: File): Long = runCatching {
        val r = android.media.MediaMetadataRetriever()
        try {
            r.setDataSource(file.path)
            r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } finally {
            r.release()
        }
    }.getOrDefault(0L)
}

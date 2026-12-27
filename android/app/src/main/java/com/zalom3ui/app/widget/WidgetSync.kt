package com.zalom3ui.app.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import com.zalom3ui.app.R
import com.zalom3ui.app.data.ChatMessage
import com.zalom3ui.app.data.ThreadSummary
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Keeps the widget's snapshot file up to date. Every entry point does nothing at all while no widget is on a home
 * screen, so the feature costs nothing for people who never add it.
 */
object WidgetSync {
    private const val FILE = "widget_chats.json"
    private const val PREFS = "widget_options"
    private const val KEY_UNREAD_ONLY = "unread_only"
    private const val KEY_SHOW_PREVIEWS = "show_previews"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val fileLock = Any()
    private val latest = AtomicReference<Pair<List<ThreadSummary>, Set<String>>?>(null)

    /** The app's chat list as last seen, kept (in memory only) even with no widget, for a widget added later. */
    private val lastKnown = AtomicReference<Pair<List<ThreadSummary>, Set<String>>?>(null)
    private var pending: Job? = null
    private var lastWriteMs: Long? = null

    fun widgetIds(context: Context): IntArray =
        runCatching {
            val manager = AppWidgetManager.getInstance(context)
            manager.getAppWidgetIds(ComponentName(context, ChatsWidgetProvider::class.java)) +
                manager.getAppWidgetIds(ComponentName(context, CoverChatsWidgetProvider::class.java))
        }.getOrDefault(IntArray(0))

    fun hasWidgets(context: Context): Boolean = widgetIds(context).isNotEmpty()

    fun loadOptions(context: Context): WidgetOptions {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return WidgetOptions(
            unreadOnly = p.getBoolean(KEY_UNREAD_ONLY, false),
            showPreviews = p.getBoolean(KEY_SHOW_PREVIEWS, true),
        )
    }

    fun saveOptions(context: Context, options: WidgetOptions) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_UNREAD_ONLY, options.unreadOnly)
            .putBoolean(KEY_SHOW_PREVIEWS, options.showPreviews)
            .apply()
        refreshViews(context)
    }

    fun readSnapshot(context: Context): WidgetSnapshot? = synchronized(fileLock) {
        val file = File(context.filesDir, FILE)
        WidgetLogic.decode(runCatching { if (file.exists()) file.readText() else null }.getOrNull())
    }

    private fun writeSnapshot(context: Context, snapshot: WidgetSnapshot) = synchronized(fileLock) {
        runCatching {
            // Write beside the file and rename, so the widget never reads half a file.
            val tmp = File(context.filesDir, "$FILE.tmp")
            tmp.writeText(WidgetLogic.encode(snapshot))
            if (!tmp.renameTo(File(context.filesDir, FILE))) tmp.delete()
        }
    }

    /** The chat list changed in the app: write it out (at most once per 2 s; the latest list always wins). */
    fun submit(context: Context, threads: List<ThreadSummary>, hiddenKeys: Set<String>) {
        val app = context.applicationContext
        val list = threads to hiddenKeys
        lastKnown.set(list)
        if (!hasWidgets(app)) return
        latest.set(list)
        schedule(app)
    }

    /**
     * A widget was placed (or asks for an update). The chat list only reaches [submit] when it changes, so a widget
     * added while Zalỏ is already open would otherwise wait for the next message: write what the app last showed.
     */
    fun onWidgetsAdded(context: Context) {
        val known = lastKnown.get() ?: return
        latest.set(known)
        schedule(context.applicationContext)
    }

    private fun schedule(app: Context) {
        synchronized(this) {
            if (pending != null) return
            pending = scope.launch {
                var wait = WidgetLogic.writeDelayMs(lastWriteMs, SystemClock.elapsedRealtime())
                while (true) {
                    if (wait > 0) delay(wait)
                    // Checked under the lock, so a submit that lands right now starts a new round instead of being lost.
                    val (threads, hidden) = synchronized(this@WidgetSync) {
                        latest.getAndSet(null).also { if (it == null) pending = null }
                    } ?: break
                    writeSnapshot(app, WidgetLogic.buildSnapshot(threads, hidden, System.currentTimeMillis()))
                    lastWriteMs = SystemClock.elapsedRealtime()
                    refreshViews(app)
                    wait = WidgetLogic.MIN_WRITE_GAP_MS
                }
            }
        }
    }

    /** A message arrived (the background service sees these even when no screen is open): patch the file in place. */
    fun onIncomingMessage(context: Context, msg: ChatMessage, threadName: String) {
        val app = context.applicationContext
        if (!hasWidgets(app)) return
        scope.launch {
            val current = readSnapshot(app) ?: return@launch
            val next = WidgetLogic.withIncoming(current, msg, threadName)
            if (next == current) return@launch
            writeSnapshot(app, next)
            refreshViews(app)
        }
    }

    /** Signing out: forget the chats so the widget goes back to "Open Zalỏ to load your chats". */
    fun clear(context: Context) {
        val app = context.applicationContext
        latest.set(null)
        lastKnown.set(null)
        synchronized(fileLock) { runCatching { File(app.filesDir, FILE).delete() } }
        refreshViews(app)
    }

    /** Redraws the widget: header, empty text, and the list (which reads the file again). */
    fun refreshViews(context: Context) {
        val app = context.applicationContext
        val ids = widgetIds(app)
        if (ids.isEmpty()) return
        val manager = AppWidgetManager.getInstance(app)
        ChatsWidgetProvider.update(app, manager, ids)
        manager.notifyAppWidgetViewDataChanged(ids, R.id.widget_list)
    }
}

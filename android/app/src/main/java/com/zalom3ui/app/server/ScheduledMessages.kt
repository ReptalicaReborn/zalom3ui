package com.zalom3ui.app.server

import android.content.Context
import android.content.SharedPreferences
import com.zalom3ui.app.data.ApiClient
import com.zalom3ui.app.ui.isLikelyOfflineError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Scheduled messages (Settings → Extras, off by default): text the user wrote now and wants sent later.
 *
 * Timing: while the feature is on, one in-process ticker checks the queue every [TICK_MS]. There is no AlarmManager,
 * so no exact-alarm permission is needed, and a message can go out up to about half a minute late. The ticker lives in
 * the app process, which the "Stay connected" service keeps alive with the screen off. If Android or the user stops
 * the process (for example Stay connected is "While open" and the app was closed), nothing is sent until Zalỏ runs
 * again; then everything overdue is sent at once, oldest first.
 *
 * Sending uses [ApiClient.send] on the client the settings ask for: the on-device core (started if needed) or the remote
 * server. A message leaves the queue only after the send succeeded, so a crash can repeat one but not lose it.
 */
object ScheduledMessages {
    private const val PREFS = "extras_scheduled"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_QUEUE = "queue"
    private const val TICK_MS = 30_000L

    private val lock = Any()
    private val sendMutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var prefs: SharedPreferences? = null
    private var queue = ScheduledQueue()
    private var appContext: Context? = null

    private val _enabled = MutableStateFlow(false)
    private val _items = MutableStateFlow<List<ScheduledMessage>>(emptyList())

    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    /** Everything pending, earliest first. */
    val items: StateFlow<List<ScheduledMessage>> = _items.asStateFlow()

    /** Loads the saved queue and starts the ticker. Safe to call again; call it from `Application.onCreate`. */
    fun init(context: Context) {
        synchronized(lock) {
            if (prefs != null) return
            val app = context.applicationContext ?: context
            appContext = app
            val p = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            prefs = p
            queue = ScheduledQueue.fromJson(p.getString(KEY_QUEUE, null))
            _items.value = queue.items
            _enabled.value = p.getBoolean(KEY_ENABLED, false)
        }
        // Off means nothing runs: the loop only exists while the switch is on.
        scope.launch {
            _enabled.collectLatest { on ->
                while (on) {
                    sendDue()
                    delay(TICK_MS)
                }
            }
        }
    }

    fun setEnabled(on: Boolean) {
        prefs?.edit()?.putBoolean(KEY_ENABLED, on)?.apply()
        _enabled.value = on
    }

    fun schedule(threadKey: String, text: String, dueAt: Long) {
        val sep = threadKey.indexOf(':')
        if (sep <= 0 || text.isBlank()) return
        mutate { it.add(threadKey.substring(0, sep), threadKey.substring(sep + 1), text, dueAt, System.currentTimeMillis()) }
    }

    fun cancel(id: String) = mutate { it.cancel(id) }

    fun cancelAll() = mutate { it.clear() }

    private fun <T> mutate(block: (ScheduledQueue) -> T): T = synchronized(lock) {
        val result = block(queue)
        _items.value = queue.items
        prefs?.edit()?.putString(KEY_QUEUE, queue.toJson())?.apply()
        result
    }

    /** Sends what is due, oldest first. Stops at the first offline failure; the next tick tries again. */
    private suspend fun sendDue() {
        val context = appContext ?: return
        sendMutex.withLock {
            val due = synchronized(lock) { queue.due(System.currentTimeMillis()) }
            if (due.isEmpty()) return
            // No client while a remote server is chosen but has no address yet: keep them for later.
            val api = ApiClient.forSettings(context) ?: return
            for (message in due) {
                // It may have been cancelled while an earlier one was sending.
                if (synchronized(lock) { queue.items.none { it.id == message.id } }) continue
                try {
                    api.send(message.kind, message.threadId, message.text)
                    cancel(message.id)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val offline = isLikelyOfflineError(e)
                    mutate { it.markFailed(message.id, e.message, countAttempt = !offline) }
                    if (offline) return
                }
            }
        }
    }
}

package com.zalom3ui.app.server

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import androidx.core.app.NotificationCompat
import com.zalom3ui.app.MainActivity
import com.zalom3ui.app.R
import com.zalom3ui.app.data.ThreadRef
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/**
 * Message reminders (Settings → Extras → Notes & reminders, off by default).
 *
 * Timing: one inexact alarm ([AlarmManager.setAndAllowWhileIdle]) is kept for the earliest reminder, so no exact-alarm
 * permission is needed. Android may deliver it a few minutes late, more so in Doze. When it fires, [ReminderReceiver]
 * posts a notification for every reminder that is due and sets the next alarm. [rescheduleAll] runs again after a
 * reboot or an app update (both clear alarms) and when the app starts. Reminders live on this phone only.
 */
object Reminders {
    private const val PREFS = "extras_reminders"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_LIST = "list"
    const val CHANNEL_ID = "reminders"
    private const val ALARM_REQUEST = 7301

    private val lock = Any()
    private var prefs: SharedPreferences? = null
    private val _enabled = MutableStateFlow(false)
    private val _items = MutableStateFlow<List<Reminder>>(emptyList())

    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    /** Everything pending, earliest first. */
    val items: StateFlow<List<Reminder>> = _items.asStateFlow()

    /** Loads the saved state. Safe to call again. */
    fun init(context: Context) {
        synchronized(lock) {
            if (prefs != null) return
            val p = (context.applicationContext ?: context).getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            prefs = p
            _enabled.value = p.getBoolean(KEY_ENABLED, false)
            _items.value = ReminderLogic.sorted(ReminderLogic.fromJson(p.getString(KEY_LIST, null)))
        }
    }

    fun setEnabled(context: Context, on: Boolean) {
        init(context)
        synchronized(lock) {
            _enabled.value = on
            prefs?.edit()?.putBoolean(KEY_ENABLED, on)?.apply()
        }
        rescheduleAll(context)
    }

    fun add(context: Context, ref: ThreadRef, msgId: String, chatName: String, text: String, dueAt: Long) {
        init(context)
        val r = Reminder(UUID.randomUUID().toString(), ref.kind, ref.id, msgId, chatName, ReminderLogic.snippet(text), dueAt)
        update { it + r }
        rescheduleAll(context)
    }

    fun remove(context: Context, id: String) {
        init(context)
        update { list -> list.filterNot { it.id == id } }
        rescheduleAll(context)
    }

    private fun update(change: (List<Reminder>) -> List<Reminder>) {
        synchronized(lock) {
            val next = ReminderLogic.sorted(change(_items.value))
            _items.value = next
            prefs?.edit()?.putString(KEY_LIST, ReminderLogic.toJson(next))?.apply()
        }
    }

    /** Sets (or clears) the one alarm. Call after any change, a reboot or an update. */
    fun rescheduleAll(context: Context) {
        init(context)
        val app = context.applicationContext ?: context
        val am = app.getSystemService(AlarmManager::class.java) ?: return
        val pi = alarmIntent(app)
        am.cancel(pi)
        if (!_enabled.value) return
        val at = ReminderLogic.alarmTime(_items.value, System.currentTimeMillis()) ?: return
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
    }

    private fun alarmIntent(context: Context): PendingIntent =
        PendingIntent.getBroadcast(
            context, ALARM_REQUEST,
            Intent(context, ReminderReceiver::class.java).setAction(ReminderReceiver.ACTION_FIRE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    /** Shows what is due, drops it from the list and sets the next alarm. */
    internal fun fireDue(context: Context) {
        init(context)
        if (_enabled.value) {
            val due = ReminderLogic.due(_items.value, System.currentTimeMillis())
            if (due.isNotEmpty() && MessageNotifier.canNotify(context)) due.forEach { notify(context, it) }
            val ids = due.map { it.id }.toSet()
            update { list -> list.filterNot { it.id in ids } }
        }
        rescheduleAll(context)
    }

    internal fun snooze(context: Context, r: Reminder) {
        init(context)
        update { it + ReminderLogic.snooze(r, System.currentTimeMillis()) }
        rescheduleAll(context)
    }

    private fun ensureChannel(context: Context) {
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Reminders", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Reminders you set on messages"
            },
        )
    }

    private fun notify(context: Context, r: Reminder) {
        ensureChannel(context)
        // Stable per reminder, so a snoozed one replaces its old notification.
        val code = r.id.hashCode()
        val open = PendingIntent.getActivity(
            context, code,
            MainActivity.openChatIntent(context, ThreadRef(r.kind, r.threadId), r.msgId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val snooze = PendingIntent.getBroadcast(
            context, code,
            ReminderReceiver.snoozeIntent(context, r),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(r.chatName.ifBlank { "Reminder" })
            .setContentText(r.snippet.lineSequence().firstOrNull().orEmpty())
            .setStyle(NotificationCompat.BigTextStyle().bigText(r.snippet))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .addAction(0, "Open", open)
            .addAction(0, "Snooze 1 hour", snooze)
            .build()
        context.getSystemService(NotificationManager::class.java).notify("reminder", code, n)
    }
}

/** Receives the alarm and the "Snooze 1 hour" button. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_FIRE -> Reminders.fireDue(context)
            ACTION_SNOOZE -> {
                val r = Reminder(
                    id = intent.getStringExtra("id") ?: return,
                    kind = intent.getStringExtra("kind") ?: return,
                    threadId = intent.getStringExtra("threadId") ?: return,
                    msgId = intent.getStringExtra("msgId").orEmpty(),
                    chatName = intent.getStringExtra("chatName").orEmpty(),
                    snippet = intent.getStringExtra("snippet").orEmpty(),
                    dueAt = 0,
                )
                context.getSystemService(NotificationManager::class.java).cancel("reminder", r.id.hashCode())
                Reminders.snooze(context, r)
            }
        }
    }

    companion object {
        const val ACTION_FIRE = "com.zalom3ui.app.REMINDER_FIRE"
        const val ACTION_SNOOZE = "com.zalom3ui.app.REMINDER_SNOOZE"

        fun snoozeIntent(context: Context, r: Reminder): Intent =
            Intent(context, ReminderReceiver::class.java).setAction(ACTION_SNOOZE)
                .putExtra("id", r.id).putExtra("kind", r.kind).putExtra("threadId", r.threadId)
                .putExtra("msgId", r.msgId).putExtra("chatName", r.chatName).putExtra("snippet", r.snippet)
    }
}

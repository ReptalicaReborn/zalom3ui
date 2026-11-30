package com.zalom3ui.app.ui

import android.content.Context
import com.zalom3ui.app.data.ChatMessage
import java.util.Calendar
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The parts of [QuietPrefs] the screens watch. */
data class QuietSnapshot(
    val quietOn: Boolean = false,
    val requestsOn: Boolean = false,
    val vips: Set<String> = emptySet(),
    val movedToMain: Set<String> = emptySet(),
)

/**
 * Settings for quiet hours, VIP chats and message requests, in their own prefs file. The notifier builds a new
 * [QuietPrefs] per message (like [AlertPrefs]), so changes apply without restarting the background service. Everything
 * is off by default.
 */
class QuietPrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("extras_quiet", Context.MODE_PRIVATE)

    init {
        refresh()
    }

    var quietOn: Boolean
        get() = prefs.getBoolean(KEY_QUIET_ON, false)
        set(v) = put { putBoolean(KEY_QUIET_ON, v) }

    var startMin: Int
        get() = prefs.getInt(KEY_START, QuietWindow().startMin)
        set(v) = put { putInt(KEY_START, v) }

    var endMin: Int
        get() = prefs.getInt(KEY_END, QuietWindow().endMin)
        set(v) = put { putInt(KEY_END, v) }

    /** ISO weekdays (1 = Monday) on which the window starts. */
    var days: Set<Int>
        get() = prefs.getStringSet(KEY_DAYS, null)?.mapNotNull { it.toIntOrNull() }?.toSet() ?: QuietWindow.ALL_DAYS
        set(v) = put { putStringSet(KEY_DAYS, v.map { it.toString() }.toSet()) }

    /** Silent by default: the message is still listed in the morning, which is gentler than losing it. */
    var mode: QuietMode
        get() = if (prefs.getString(KEY_MODE, null) == "skip") QuietMode.SKIP else QuietMode.SILENT
        set(v) = put { putString(KEY_MODE, if (v == QuietMode.SKIP) "skip" else "silent") }

    /** Thread keys ("kind:id") that always notify normally. */
    var vips: Set<String>
        get() = prefs.getStringSet(KEY_VIPS, emptySet()).orEmpty().toSet()
        set(v) = put { putStringSet(KEY_VIPS, v.toSet()) }

    var requestsOn: Boolean
        get() = prefs.getBoolean(KEY_REQUESTS_ON, false)
        set(v) = put { putBoolean(KEY_REQUESTS_ON, v) }

    var skipRequests: Boolean
        get() = prefs.getBoolean(KEY_REQUESTS_SKIP, false)
        set(v) = put { putBoolean(KEY_REQUESTS_SKIP, v) }

    /** Request chats the user moved to the main list by hand. */
    var movedToMain: Set<String>
        get() = prefs.getStringSet(KEY_MOVED, emptySet()).orEmpty().toSet()
        set(v) = put { putStringSet(KEY_MOVED, v.toSet()) }

    /** Ids of my friends, saved whenever the list loads so the notifier (no UI) knows who is a stranger. */
    var friendIds: Set<String>
        get() = prefs.getStringSet(KEY_FRIENDS, emptySet()).orEmpty().toSet()
        set(v) = put { putStringSet(KEY_FRIENDS, v.toSet()) }

    /** Chats I wrote in myself; they stay in the main list even if the other person is not a friend. */
    var writtenKeys: Set<String>
        get() = prefs.getStringSet(KEY_WRITTEN, emptySet()).orEmpty().toSet()
        set(v) = put { putStringSet(KEY_WRITTEN, v.toSet()) }

    fun isVip(key: String): Boolean = key in vips

    fun setVip(key: String, on: Boolean) {
        vips = if (on) vips + key else vips - key
    }

    fun window(): QuietWindow = QuietWindow(startMin, endMin, days)

    /** True when [now] is inside the quiet window (and the feature is on). */
    fun quietNow(now: Calendar = Calendar.getInstance()): Boolean {
        if (!quietOn) return false
        // Calendar: Sunday = 1 ... Saturday = 7; ISO: Monday = 1 ... Sunday = 7.
        val iso = (now.get(Calendar.DAY_OF_WEEK) + 5) % 7 + 1
        return QuietRules.inWindow(window(), iso, now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE))
    }

    /** How the notification for [msg] should be posted. NORMAL when both features are off. */
    fun deliveryFor(msg: ChatMessage, now: Calendar = Calendar.getInstance()): NotifyMode {
        if (!quietOn && !requestsOn) return NotifyMode.NORMAL
        val key = "${msg.threadKind}:${msg.threadId}"
        val request = requestsOn && QuietRules.isRequest(
            kind = msg.threadKind,
            id = msg.threadId,
            isOfficialAccount = false, // the notifier already dropped Official Accounts it knew about
            pinned = false,
            lastFromMe = false,
            friendIds = friendIds,
            writtenKeys = writtenKeys,
            movedToMain = movedToMain,
        )
        return QuietRules.delivery(
            vip = isVip(key),
            quietNow = quietNow(now),
            mode = mode,
            isRequest = request,
            skipRequests = skipRequests,
        )
    }

    private fun put(edit: android.content.SharedPreferences.Editor.() -> Unit) {
        prefs.edit().apply(edit).apply()
        refresh()
    }

    private fun refresh() {
        _snapshot.value = QuietSnapshot(quietOn, requestsOn, vips, movedToMain)
    }

    companion object {
        private const val KEY_QUIET_ON = "quiet_on"
        private const val KEY_START = "start_min"
        private const val KEY_END = "end_min"
        private const val KEY_DAYS = "days"
        private const val KEY_MODE = "mode"
        private const val KEY_VIPS = "vips"
        private const val KEY_REQUESTS_ON = "requests_on"
        private const val KEY_REQUESTS_SKIP = "requests_skip"
        private const val KEY_MOVED = "moved_to_main"
        private const val KEY_FRIENDS = "friend_ids"
        private const val KEY_WRITTEN = "written_keys"

        private val _snapshot = MutableStateFlow(QuietSnapshot())

        /** Live view for the screens, so a change in Settings or a chat's menu shows in the chat list at once. */
        val snapshot: StateFlow<QuietSnapshot> = _snapshot.asStateFlow()

        /** Chats the VIP picker can offer (key to name); the chat list keeps it current. */
        @Volatile
        var knownChats: List<Pair<String, String>> = emptyList()
    }
}

package com.zalom3ui.app.ui

import com.zalom3ui.app.data.ThreadSummary

/** What to do with quiet hours when a message comes in (Settings → Extras → Notifications). */
enum class QuietMode { SILENT, SKIP }

/** How a message notification is posted. */
enum class NotifyMode { NORMAL, SILENT, SKIP }

/** A daily window in minutes since midnight. It may cross midnight (22:00 to 07:00). */
data class QuietWindow(
    val startMin: Int = 22 * 60,
    val endMin: Int = 7 * 60,
    /** ISO weekdays, 1 = Monday to 7 = Sunday, on which a window STARTS (the part after midnight belongs to the day it began). */
    val days: Set<Int> = ALL_DAYS,
) {
    companion object {
        val ALL_DAYS: Set<Int> = (1..7).toSet()
    }
}

/**
 * Pure rules for quiet hours, VIP chats and message requests, so they are unit tested. The notifier and the chat list
 * both use these.
 */
object QuietRules {
    /** True when [minuteOfDay] on ISO weekday [isoDay] is inside [w]. An empty window (start == end) never matches. */
    fun inWindow(w: QuietWindow, isoDay: Int, minuteOfDay: Int): Boolean {
        if (w.startMin == w.endMin) return false
        if (w.startMin < w.endMin) {
            return isoDay in w.days && minuteOfDay >= w.startMin && minuteOfDay < w.endMin
        }
        // Crosses midnight: the evening part counts for today, the early part for the day before.
        if (minuteOfDay >= w.startMin) return isoDay in w.days
        if (minuteOfDay < w.endMin) return ((isoDay + 5) % 7 + 1) in w.days
        return false
    }

    /**
     * How a message should be posted. A VIP chat always notifies normally. A request chat is skipped when
     * [skipRequests]. Otherwise quiet hours decide: silent, or no notification, by [mode].
     */
    fun delivery(vip: Boolean, quietNow: Boolean, mode: QuietMode, isRequest: Boolean, skipRequests: Boolean): NotifyMode {
        if (vip) return NotifyMode.NORMAL
        if (isRequest && skipRequests) return NotifyMode.SKIP
        if (quietNow) return if (mode == QuietMode.SKIP) NotifyMode.SKIP else NotifyMode.SILENT
        return NotifyMode.NORMAL
    }

    /**
     * True when a 1:1 chat is a message request: the person is not a friend, and it is not an Official Account, not
     * pinned, not written in by me and not moved to the main list by hand. With no friends list known
     * ([friendIds] empty) nothing is a request, so a failed load never hides chats.
     */
    fun isRequest(
        kind: String,
        id: String,
        isOfficialAccount: Boolean,
        pinned: Boolean,
        lastFromMe: Boolean,
        friendIds: Set<String>,
        writtenKeys: Set<String>,
        movedToMain: Set<String>,
    ): Boolean {
        if (kind != "user" || isOfficialAccount || pinned || lastFromMe) return false
        if (friendIds.isEmpty() || id in friendIds) return false
        val key = "$kind:$id"
        return key !in writtenKeys && key !in movedToMain
    }

    /** Keys of the chats that belong in "Message requests". */
    fun requestKeys(
        threads: List<ThreadSummary>,
        friendIds: Set<String>,
        writtenKeys: Set<String>,
        movedToMain: Set<String>,
    ): Set<String> {
        if (friendIds.isEmpty()) return emptySet()
        return threads.filter {
            isRequest(it.kind, it.id, it.isOfficialAccount, it.pinned, it.lastMessage?.isSelf == true, friendIds, writtenKeys, movedToMain)
        }.mapTo(HashSet()) { it.key }
    }
}

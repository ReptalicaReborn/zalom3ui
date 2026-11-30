package com.zalom3ui.app.ui

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** A saved answer. [shortcut] is what the user types after "/" in a chat; [text] may use {name}, {me}, {date}, {time}. */
@Serializable
data class QuickReply(val shortcut: String, val text: String)

/** Pure quick reply logic (no Android), so it can be unit tested. */
object QuickReplyLogic {
    const val MAX_SHORTCUT = 20
    private val json = Json { ignoreUnknownKeys = true }
    private val PLACEHOLDER = Regex("\\{([A-Za-z]+)\\}")

    /** Examples shipped once, when the feature is first turned on. Plain English, meant to be edited. */
    val STARTERS = listOf(
        QuickReply("thanks", "Thanks {name}! I'll check and reply soon."),
        QuickReply("bank", "Bank transfer details:\nBank: (your bank)\nAccount: (your number)\nName: (your name)"),
        QuickReply("ship", "Shipping usually takes 2-4 days. I'll send the tracking code once it's on its way."),
    )

    /**
     * The "/query" being typed right before the cursor: its start index and the text after the slash. The slash must
     * start the message or follow whitespace, so URLs and dates like "1/2" never open the list.
     */
    fun slashTokenAt(text: String, cursor: Int): Pair<Int, String>? {
        if (cursor <= 0 || cursor > text.length) return null
        var i = cursor
        while (i > 0 && !text[i - 1].isWhitespace() && text[i - 1] != '/') i--
        if (i == 0 || text[i - 1] != '/') return null
        val slash = i - 1
        if (slash > 0 && !text[slash - 1].isWhitespace()) return null
        val query = text.substring(i, cursor)
        if (query.length > MAX_SHORTCUT || !query.all { it.isLetterOrDigit() }) return null
        return slash to query
    }

    /** Replies matching [query] in shortcut or text, accent-insensitive; shortcut prefix matches come first. */
    fun filter(replies: List<QuickReply>, query: String): List<QuickReply> {
        val q = foldForSearch(query.trim())
        if (q.isEmpty()) return replies
        val (prefix, rest) = replies.partition { foldForSearch(it.shortcut).startsWith(q) }
        val others = rest.filter { foldForSearch(it.shortcut).contains(q) || foldForSearch(it.text).contains(q) }
        return prefix + others
    }

    /**
     * Fills placeholders. Unknown ones stay as written. [name] is the chat's display name (for a group, the group
     * name); [me] is the user's own name, empty when unknown.
     */
    fun expand(text: String, name: String, me: String, date: String, time: String): String =
        PLACEHOLDER.replace(text) { m ->
            when (m.groupValues[1].lowercase()) {
                "name" -> name
                "me" -> me
                "date" -> date
                "time" -> time
                else -> m.value
            }
        }

    /** Null when [shortcut] is fine, else a short reason. [ignoreIndex] is the reply being edited. */
    fun validateShortcut(shortcut: String, existing: List<QuickReply>, ignoreIndex: Int = -1): String? {
        if (shortcut.isEmpty()) return "Enter a shortcut"
        if (shortcut.length > MAX_SHORTCUT) return "At most $MAX_SHORTCUT characters"
        if (!shortcut.all { it.isLetterOrDigit() }) return "Letters and digits only"
        val key = foldForSearch(shortcut)
        if (existing.withIndex().any { (i, r) -> i != ignoreIndex && foldForSearch(r.shortcut) == key }) return "Already used"
        return null
    }

    /** Moves the item at [from] to [to]; out-of-range moves return the list unchanged. */
    fun move(list: List<QuickReply>, from: Int, to: Int): List<QuickReply> {
        if (from !in list.indices || to !in list.indices || from == to) return list
        return list.toMutableList().also { it.add(to, it.removeAt(from)) }
    }

    fun toJson(list: List<QuickReply>): String = json.encodeToString(list)

    /** Bad or missing data gives an empty list instead of a crash. */
    fun fromJson(s: String?): List<QuickReply> =
        if (s.isNullOrBlank()) emptyList() else runCatching { json.decodeFromString<List<QuickReply>>(s) }.getOrDefault(emptyList())
}

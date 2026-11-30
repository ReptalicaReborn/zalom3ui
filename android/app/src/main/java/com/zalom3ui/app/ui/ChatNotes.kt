package com.zalom3ui.app.ui

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** Note rules with no Android in them, so they can be unit tested. Notes are keyed by the chat's `ThreadRef.key`. */
object ChatNotesLogic {
    private val json = Json { ignoreUnknownKeys = true }
    private val ser = MapSerializer(String.serializer(), String.serializer())

    /** A blank note removes the entry, so an emptied note leaves no trace. */
    fun withNote(notes: Map<String, String>, key: String, text: String): Map<String, String> =
        if (text.isBlank()) notes - key else notes + (key to text)

    /** True if the chat's note contains [foldedQuery] (already run through [foldForSearch]). */
    fun matches(note: String?, foldedQuery: String): Boolean =
        !note.isNullOrBlank() && foldedQuery.isNotEmpty() && foldForSearch(note).contains(foldedQuery)

    fun toJson(notes: Map<String, String>): String = json.encodeToString(ser, notes)

    fun fromJson(s: String?): Map<String, String> =
        if (s.isNullOrBlank()) emptyMap() else runCatching { json.decodeFromString(ser, s) }.getOrDefault(emptyMap())
}

/**
 * Settings → Extras → Notes & reminders → "Notes on chats" (off by default): private notes about a chat, kept on this
 * phone only and never sent to Zalo. Notes stay stored while the switch is off, so turning it off loses nothing.
 */
object ChatNotes {
    private const val PREFS = "extras_notes"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_NOTES = "notes"

    private val lock = Any()
    private var prefs: SharedPreferences? = null
    private val _enabled = MutableStateFlow(false)
    private val _notes = MutableStateFlow<Map<String, String>>(emptyMap())

    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    /** Chat key to note text. */
    val notes: StateFlow<Map<String, String>> = _notes.asStateFlow()

    fun init(context: Context) {
        synchronized(lock) {
            if (prefs != null) return
            val p = (context.applicationContext ?: context).getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            prefs = p
            _enabled.value = p.getBoolean(KEY_ENABLED, false)
            _notes.value = ChatNotesLogic.fromJson(p.getString(KEY_NOTES, null))
        }
    }

    fun setEnabled(on: Boolean) {
        synchronized(lock) {
            _enabled.value = on
            prefs?.edit()?.putBoolean(KEY_ENABLED, on)?.apply()
        }
    }

    fun setNote(key: String, text: String) {
        synchronized(lock) {
            val next = ChatNotesLogic.withNote(_notes.value, key, text)
            if (next == _notes.value) return
            _notes.value = next
            prefs?.edit()?.putString(KEY_NOTES, ChatNotesLogic.toJson(next))?.apply()
        }
    }
}

package com.zalom3ui.app.ui

import android.content.Context
import android.content.SharedPreferences
import com.zalom3ui.app.data.ChatMessage
import com.zalom3ui.app.data.SavedMessage
import com.zalom3ui.app.data.SavedStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * Settings → Extras → Messages: "Double-tap to react ❤️", "Custom reactions" and "Saved messages". All start off. The state lives in its
 * own preferences file and is loaded the first time a screen asks ([init] is safe to call again), so no other
 * startup code has to know about it. The saved list is a [SavedStore] kept as one JSON string.
 */
object MessageExtras {
    private const val PREFS = "extras_messages"
    private const val KEY_DOUBLE_TAP = "double_tap_heart"
    private const val KEY_SAVE_ENABLED = "saved_enabled"
    private const val KEY_SAVED = "saved"
    private const val KEY_CUSTOM_REACTIONS = "custom_reactions"
    private const val KEY_RECENT_CUSTOM = "recent_custom_reactions"

    private val lock = Any()
    private var prefs: SharedPreferences? = null
    private var store = SavedStore()

    private val _doubleTapHeart = MutableStateFlow(false)
    private val _savedEnabled = MutableStateFlow(false)
    private val _saved = MutableStateFlow<List<SavedMessage>>(emptyList())

    val doubleTapHeart: StateFlow<Boolean> = _doubleTapHeart.asStateFlow()
    val savedEnabled: StateFlow<Boolean> = _savedEnabled.asStateFlow()

    private val _customReactions = MutableStateFlow(false)
    private val _recentCustom = MutableStateFlow<List<String>>(emptyList())

    /** Custom reactions (any emoji or short text) are offered in the reaction row. */
    val customReactions: StateFlow<Boolean> = _customReactions.asStateFlow()

    /** The custom reactions used last, newest first. */
    val recentCustomReactions: StateFlow<List<String>> = _recentCustom.asStateFlow()

    /** Newest saved first. Kept (and listed) even while the switch is off, so turning it off loses nothing. */
    val saved: StateFlow<List<SavedMessage>> = _saved.asStateFlow()

    fun init(context: Context) {
        synchronized(lock) {
            if (prefs != null) return
            val p = (context.applicationContext ?: context).getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            prefs = p
            store = SavedStore.fromJson(p.getString(KEY_SAVED, null))
            _saved.value = store.items
            _doubleTapHeart.value = p.getBoolean(KEY_DOUBLE_TAP, false)
            _savedEnabled.value = p.getBoolean(KEY_SAVE_ENABLED, false)
            _customReactions.value = p.getBoolean(KEY_CUSTOM_REACTIONS, false)
            _recentCustom.value = runCatching {
                Json.decodeFromString(ListSerializer(String.serializer()), p.getString(KEY_RECENT_CUSTOM, null) ?: "[]")
            }.getOrDefault(emptyList())
        }
    }

    fun setCustomReactions(on: Boolean) {
        _customReactions.value = on
        prefs?.edit()?.putBoolean(KEY_CUSTOM_REACTIONS, on)?.apply()
    }

    /** Remembers [icon] as the newest custom reaction. */
    fun rememberCustomReaction(icon: String) {
        val next = synchronized(lock) { withRecentCustomReaction(_recentCustom.value, icon).also { _recentCustom.value = it } }
        prefs?.edit()?.putString(KEY_RECENT_CUSTOM, Json.encodeToString(ListSerializer(String.serializer()), next))?.apply()
    }

    fun setDoubleTapHeart(on: Boolean) {
        _doubleTapHeart.value = on
        prefs?.edit()?.putBoolean(KEY_DOUBLE_TAP, on)?.apply()
    }

    fun setSavedEnabled(on: Boolean) {
        _savedEnabled.value = on
        prefs?.edit()?.putBoolean(KEY_SAVE_ENABLED, on)?.apply()
    }

    /** Saves the message or, when it is already saved, unsaves it. Returns true when it is saved afterwards. */
    fun toggleSaved(msg: ChatMessage, chatName: String): Boolean = synchronized(lock) {
        val result = store.toggle(SavedMessage.from(msg, chatName, System.currentTimeMillis()))
        persist()
        result
    }

    fun remove(key: String) = synchronized(lock) {
        if (store.remove(key)) persist()
    }

    private fun persist() {
        _saved.value = store.items
        prefs?.edit()?.putString(KEY_SAVED, store.toJson())?.apply()
    }
}

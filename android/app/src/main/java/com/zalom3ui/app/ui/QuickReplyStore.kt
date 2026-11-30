package com.zalom3ui.app.ui

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Quick replies (Settings → Extras, off by default): saved answers inserted from the composer with "/shortcut".
 * Kept in their own SharedPreferences file as JSON. The three starter examples are added once, the first time the
 * switch is turned on, so a fresh install has nothing and the feature is not empty when first tried.
 */
object QuickReplies {
    private const val PREFS = "extras_quick_replies"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_LIST = "replies"
    private const val KEY_SEEDED = "seeded"

    private var prefs: SharedPreferences? = null
    private val _enabled = MutableStateFlow(false)
    private val _replies = MutableStateFlow<List<QuickReply>>(emptyList())

    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()
    val replies: StateFlow<List<QuickReply>> = _replies.asStateFlow()

    /** Safe to call again. */
    @Synchronized
    fun init(context: Context) {
        if (prefs != null) return
        val p = (context.applicationContext ?: context).getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = p
        _enabled.value = p.getBoolean(KEY_ENABLED, false)
        _replies.value = QuickReplyLogic.fromJson(p.getString(KEY_LIST, null))
    }

    @Synchronized
    fun setEnabled(on: Boolean) {
        val p = prefs ?: return
        if (on && !p.getBoolean(KEY_SEEDED, false)) {
            p.edit().putBoolean(KEY_SEEDED, true).apply()
            if (_replies.value.isEmpty()) setReplies(QuickReplyLogic.STARTERS)
        }
        p.edit().putBoolean(KEY_ENABLED, on).apply()
        _enabled.value = on
    }

    @Synchronized
    fun setReplies(list: List<QuickReply>) {
        prefs?.edit()?.putString(KEY_LIST, QuickReplyLogic.toJson(list))?.apply()
        _replies.value = list
    }
}

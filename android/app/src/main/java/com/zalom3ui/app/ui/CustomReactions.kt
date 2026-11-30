package com.zalom3ui.app.ui

import com.zalom3ui.app.data.ChatMessage

/*
 * Custom reactions (Settings → Extras → Messages): react with any emoji or a short text, not only Zalo's own set.
 * Zalo Web accepts any reaction icon; the core sends it with the same type number the community "Zalo Custom
 * Reactions" userscript uses, so its users see the same reaction (see `custom_reaction_type` in zalo-proto).
 */

/** Marks a reaction picked in the custom picker, so the existing reaction callbacks can carry it unchanged. */
const val CUSTOM_REACTION_PREFIX = "custom:"

/** The longest custom reaction the core accepts, in characters (code points). */
const val MAX_CUSTOM_REACTION_CHARS = 30

/** How many custom reactions the picker remembers. */
const val MAX_RECENT_CUSTOM_REACTIONS = 8

/** What to send for a reaction the user tapped: Zalo's key, or a custom icon. */
data class ReactionRequest(val reaction: String, val custom: Boolean)

/**
 * Turns a tapped reaction into what the core is asked to send. [key] is a Zalo key ("heart"), a reaction already on
 * the message, or [CUSTOM_REACTION_PREFIX] + an icon from the picker. A reaction already on the message is custom when
 * its key and emoji are the same text: the core gives Zalo's own reactions a word key ("heart" for ❤️).
 */
fun reactionRequest(message: ChatMessage, key: String): ReactionRequest {
    if (key.startsWith(CUSTOM_REACTION_PREFIX)) return ReactionRequest(key.removePrefix(CUSTOM_REACTION_PREFIX).trim(), custom = true)
    val existing = message.reactions.firstOrNull { it.key == key }
    return ReactionRequest(key, custom = existing != null && existing.key == existing.emoji)
}

/** Whether I already gave this reaction, so tapping it again removes it (as in the official app). */
fun isMyReaction(message: ChatMessage, request: ReactionRequest): Boolean =
    message.reactions.any { it.mine && it.key == request.reaction }

/** A typed custom reaction as it will be sent: trimmed, or null when empty or too long. */
fun cleanCustomReaction(text: String): String? {
    val t = text.trim()
    if (t.isEmpty() || t.any { it.isISOControl() }) return null
    return t.takeIf { it.codePointCount(0, it.length) <= MAX_CUSTOM_REACTION_CHARS }
}

/** [recent] with [icon] first, without an older copy, at most [MAX_RECENT_CUSTOM_REACTIONS] long. */
fun withRecentCustomReaction(recent: List<String>, icon: String): List<String> =
    (listOf(icon) + recent.filter { it != icon }).take(MAX_RECENT_CUSTOM_REACTIONS)

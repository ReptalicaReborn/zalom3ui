package com.zalom3ui.app.ui

import com.zalom3ui.app.data.ChatMessage
import com.zalom3ui.app.data.ReactionSummary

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

/** Whether I gave any reaction, so the details sheet offers "Remove my reactions". */
fun hasMyReactions(message: ChatMessage): Boolean = message.reactions.any { it.mine }

/** How many different reactions the chip row under a bubble shows before it folds the rest into "+N". */
const val MAX_REACTION_CHIPS = 4

/** The chips under a bubble: the most given reactions, and how many more kinds are folded into "+N". */
data class ReactionChips(val shown: List<ReactionSummary>, val more: Int)

/**
 * Picks the chips to show (the core sends them most given first). One of mine is never folded away, so you can
 * always see what you gave.
 */
fun reactionChips(reactions: List<ReactionSummary>, max: Int = MAX_REACTION_CHIPS): ReactionChips {
    if (reactions.size <= max) return ReactionChips(reactions, 0)
    val top = reactions.take(max).toMutableList()
    if (top.none { it.mine }) {
        val mine = reactions.drop(max).firstOrNull { it.mine }
        if (mine != null) top[max - 1] = mine
    }
    val shown = reactions.filter { it in top }
    return ReactionChips(shown, reactions.size - shown.size)
}

/** The text on a chip: the emoji, and the total when it was given more than once. */
fun reactionChipText(r: ReactionSummary): String = if (r.count > 1) "${r.emoji} ${r.count}" else r.emoji

/** The details sheet line under a reaction: how often it was given, by how many people, and how often by me. */
fun reactionDetailText(r: ReactionSummary): String {
    val taps = if (r.count == 1) "1 reaction" else "${r.count} reactions"
    val byPeople = if (r.people > 1 && r.people != r.count) " from ${r.people} people" else ""
    return taps + byPeople
}

/** The note on my part of a reaction in the details sheet, or null when it is not mine. */
fun reactionMineText(r: ReactionSummary): String? = when {
    !r.mine -> null
    r.mineCount > 1 -> "You gave it ${r.mineCount} times"
    else -> "Includes yours"
}

/** A typed custom reaction as it will be sent: trimmed, or null when empty or too long. */
fun cleanCustomReaction(text: String): String? {
    val t = text.trim()
    if (t.isEmpty() || t.any { it.isISOControl() }) return null
    return t.takeIf { it.codePointCount(0, it.length) <= MAX_CUSTOM_REACTION_CHARS }
}

/** [recent] with [icon] first, without an older copy, at most [MAX_RECENT_CUSTOM_REACTIONS] long. */
fun withRecentCustomReaction(recent: List<String>, icon: String): List<String> =
    (listOf(icon) + recent.filter { it != icon }).take(MAX_RECENT_CUSTOM_REACTIONS)

package com.zalom3ui.app.ui

/**
 * Keyword and mention alerts for muted chats (Settings → Extras → Alerts). Pure functions, so they are unit tested.
 */
object AlertRules {
    /** Keywords from the text field: one per line or comma separated, trimmed, no blanks or repeats. */
    fun parseKeywords(raw: String): List<String> =
        raw.split('\n', ',', ';').map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { foldForSearch(it) }

    /**
     * The first keyword found in [text], or null. Matches whole words (so "an" does not fire on "bạn"), ignoring case
     * and Vietnamese diacritics like the app's search. A keyword of several words matches that phrase.
     */
    fun matchKeyword(text: String, keywords: List<String>): String? {
        if (text.isBlank() || keywords.isEmpty()) return null
        val haystack = foldForSearch(text)
        for (keyword in keywords) {
            val needle = foldForSearch(keyword).trim()
            if (needle.isEmpty()) continue
            var from = 0
            while (true) {
                val at = haystack.indexOf(needle, from)
                if (at < 0) break
                val end = at + needle.length
                val startsWord = at == 0 || !haystack[at - 1].isLetterOrDigit()
                val endsWord = end == haystack.length || !haystack[end].isLetterOrDigit()
                if (startsWord && endsWord) return keyword
                from = at + 1
            }
        }
        return null
    }

    /** Why a muted chat's message should still notify ("Mentioned you" or "Keyword: lunch"), or null. */
    fun reason(
        text: String,
        mentionsMe: Boolean,
        keywordsOn: Boolean,
        keywords: List<String>,
        mentionsOn: Boolean,
    ): String? {
        if (mentionsOn && mentionsMe) return "Mentioned you"
        if (!keywordsOn) return null
        return matchKeyword(text, keywords)?.let { "Keyword: $it" }
    }
}

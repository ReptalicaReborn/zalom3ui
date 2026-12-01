package com.zalom3ui.app.ui

import java.util.Locale
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * The pure parts of message translation (Settings → Extras → Translation): which languages exist, whether a message is
 * worth translating on its own, the cache of finished translations and the auto-mode throttle. No Android in here, so
 * it is all covered by JVM tests.
 */
object TranslationLanguages {
    /** The languages offered as a target (BCP-47 tags); Google Translate and the AI services all cover them. */
    val all: List<String> = listOf(
        "af", "ar", "be", "bg", "bn", "ca", "cs", "cy", "da", "de", "el", "en", "eo", "es", "et", "fa", "fi", "fr",
        "ga", "gl", "gu", "he", "hi", "hr", "ht", "hu", "id", "is", "it", "ja", "ka", "kn", "ko", "lt", "lv", "mk",
        "mr", "ms", "mt", "nl", "no", "pl", "pt", "ro", "ru", "sk", "sl", "sq", "sv", "sw", "ta", "te", "th", "tl",
        "tr", "uk", "ur", "vi", "zh",
    )

    /** The languages most Zalo users want, shown first in the picker. */
    private val common = listOf("vi", "en", "zh", "ko", "ja", "th")

    /** Picker order: the common ones, then the rest by English name. */
    val picker: List<String> = common + (all - common.toSet()).sortedBy { name(it) }

    fun name(tag: String): String =
        Locale.forLanguageTag(tag).getDisplayLanguage(Locale.ENGLISH).ifBlank { tag }

    /** Old and alternate codes phones and services still use, mapped onto the tags above. */
    private fun canonical(primary: String): String = when (primary) {
        "iw" -> "he"
        "in" -> "id"
        "nb", "nn" -> "no"
        "fil" -> "tl"
        else -> primary
    }

    /** The phone's language as a supported tag, or null. */
    fun fromPhone(language: String): String? = canonical(language.lowercase()).takeIf { it in all }

    /** The phone's language when supported, else Vietnamese. */
    fun defaultTarget(phoneLanguage: String): String = fromPhone(phoneLanguage) ?: "vi"

    /** The language a service reported ("vi", "zh-CN", "iw"), as one of [all], or null when unknown or unsupported. */
    fun fromDetected(tag: String?): String? {
        if (tag.isNullOrBlank() || tag.equals("und", true) || tag.equals("auto", true)) return null
        return fromPhone(tag.trim().split('-', '_')[0])
    }

    /** A readable name for whatever the service reported, even a language outside [all]; "" when it said nothing. */
    fun detectedName(tag: String?): String {
        val primary = tag?.trim()?.split('-', '_')?.firstOrNull().orEmpty()
        if (primary.isBlank() || primary.equals("und", true)) return ""
        return name(canonical(primary.lowercase()))
    }

    /** True when the service says the text is already in [target]. */
    fun isSame(detected: String?, target: String): Boolean = fromDetected(detected) == target

    /** The code Google's free endpoint wants for [tag]: it does not take a bare "zh". */
    fun googleCode(tag: String): String = if (tag == "zh") "zh-CN" else tag
}

object TranslationRules {
    /** Texts with fewer letters than this are left alone in auto mode ("ok", "hi", "haha"). */
    const val MIN_LETTERS = 4

    /** Chinese, Japanese and Korean pack a word into one or two characters, so they need fewer. */
    const val MIN_CJK_LETTERS = 2

    private val URL = Regex("""(https?://|www\.)\S+""", RegexOption.IGNORE_CASE)

    private fun isCjk(cp: Int): Boolean = when (Character.UnicodeScript.of(cp)) {
        Character.UnicodeScript.HAN,
        Character.UnicodeScript.HIRAGANA,
        Character.UnicodeScript.KATAKANA,
        Character.UnicodeScript.HANGUL,
        -> true
        else -> false
    }

    /** Whether the text has enough real words, once links, emoji and punctuation are ignored. */
    fun hasEnoughText(text: String): Boolean {
        val stripped = URL.replace(text, " ")
        var letters = 0
        var cjk = 0
        stripped.codePoints().forEach { cp ->
            if (Character.isLetter(cp)) {
                letters++
                if (isCjk(cp)) cjk++
            }
        }
        return letters >= MIN_LETTERS || cjk >= MIN_CJK_LETTERS
    }

    /**
     * Whether a message is translated on its own in auto mode. [isPlainText] is a received text message (not a sticker,
     * photo, system row or recalled message). Own messages are only translated when the user taps Translate.
     */
    fun shouldAutoTranslate(text: String, isSelf: Boolean, isPlainText: Boolean): Boolean =
        !isSelf && isPlainText && hasEnoughText(text)

    /** Tapping Translate works on any plain text with something in it, own messages included. */
    fun canTranslateManually(text: String, isPlainText: Boolean): Boolean =
        isPlainText && text.isNotBlank()
}

/**
 * A cheap check before anything is sent: text that is plainly already in [target] is not worth a request.
 * Only Vietnamese (its own diacritics) and English (plain ASCII with common English words) are recognised.
 */
object LocalLanguageGuess {
    // Letters that exist in Vietnamese only (plus the tone-marked vowels), so French or Portuguese text does not match.
    private val VIETNAMESE = Regex("[ăâđêôơưĂÂĐÊÔƠƯạảấầẩẫậắằẳẵặẹẻẽếềểễệỉịọỏốồổỗộớờởỡợụủứừửữựỳỵỷỹẠẢẤẦẨẪẬẮẰẲẴẶẸẺẼẾỀỂỄỆỈỊỌỎỐỒỔỖỘỚỜỞỠỢỤỦỨỪỬỮỰỲỴỶỸ]")
    private val ENGLISH_WORDS = setOf(
        "the", "and", "is", "are", "you", "i", "to", "of", "in", "it", "that", "for", "with", "this", "not", "have",
        "what", "do", "my", "me", "we", "can", "will", "be", "was", "on", "at", "how", "so", "but",
    )

    fun alreadyIn(target: String, text: String): Boolean = when (target) {
        "vi" -> VIETNAMESE.containsMatchIn(text)
        "en" -> isPlainEnglish(text)
        else -> false
    }

    private fun isPlainEnglish(text: String): Boolean {
        var letters = 0
        text.forEach { c ->
            if (c.isLetter()) {
                if (c.code > 127) return false
                letters++
            }
        }
        if (letters == 0) return false
        return text.lowercase().split(Regex("[^a-z']+")).any { it in ENGLISH_WORDS }
    }
}

/**
 * The brake on auto mode: one request at a time, at most [perMinute] started in any 60 seconds, and a pause after a
 * failure so a wrong key or a rate limit is not hammered by every bubble that scrolls past. Times are in milliseconds.
 */
class AutoGate(private val perMinute: Int = 20) {
    private val starts = ArrayDeque<Long>()
    private var busy = false
    private var pausedUntil = 0L

    /** Takes the single slot if it is free, under the cap and not paused. Pair every true with [finish]. */
    @Synchronized fun tryStart(now: Long): Boolean {
        if (busy || now < pausedUntil) return false
        while (starts.isNotEmpty() && now - starts.first() >= 60_000) starts.removeFirst()
        if (starts.size >= perMinute) return false
        starts.addLast(now)
        busy = true
        return true
    }

    /** Frees the slot; [pauseMs] > 0 also stops new requests for that long. */
    @Synchronized fun finish(now: Long, pauseMs: Long = 0) {
        busy = false
        if (pauseMs > 0) pausedUntil = maxOf(pausedUntil, now + pauseMs)
    }

    @Synchronized fun reset() {
        starts.clear()
        busy = false
        pausedUntil = 0
    }
}

/** A translation as kept in the cache: the language it was written in and the translated text. */
@Serializable
data class TranslationEntry(val from: String, val text: String)

/** Cache key: one translation per message and target language. */
fun translationCacheKey(threadId: String, messageId: String, target: String): String = "$target|$threadId|$messageId"

/**
 * Finished translations by cache key, least recently used dropped first once either cap is passed: [maxEntries]
 * messages or [maxChars] characters of text (it is written to disk, so it must not grow without bound).
 */
class TranslationCache(private val maxEntries: Int = 2000, private val maxChars: Int = 400_000) {
    private val map = LinkedHashMap<String, TranslationEntry>(16, 0.75f, true)
    private var chars = 0

    private fun cost(key: String, e: TranslationEntry) = key.length + e.text.length + e.from.length

    @Synchronized fun get(key: String): TranslationEntry? = map[key]

    @Synchronized fun put(key: String, entry: TranslationEntry) {
        map.put(key, entry)?.let { chars -= cost(key, it) }
        chars += cost(key, entry)
        val it = map.entries.iterator()
        // Never drop the entry just added, even if it alone is over the cap.
        while ((map.size > maxEntries || chars > maxChars) && map.size > 1 && it.hasNext()) {
            val oldest = it.next()
            if (oldest.key == key) continue
            chars -= cost(oldest.key, oldest.value)
            it.remove()
        }
    }

    @Synchronized fun clear() {
        map.clear()
        chars = 0
    }

    @Synchronized fun size(): Int = map.size

    @Synchronized fun totalChars(): Int = chars

    /** Oldest first, so loading it back with [fromJson] keeps the same eviction order. */
    @Synchronized fun toJson(): String =
        Json.encodeToString(ListSerializer(Row.serializer()), map.map { (k, v) -> Row(k, v.from, v.text) })

    @Serializable
    private class Row(val k: String, val f: String, val t: String)

    companion object {
        fun fromJson(json: String?, maxEntries: Int = 2000, maxChars: Int = 400_000): TranslationCache {
            val cache = TranslationCache(maxEntries, maxChars)
            if (json.isNullOrBlank()) return cache
            val rows = try {
                Json { ignoreUnknownKeys = true }.decodeFromString(ListSerializer(Row.serializer()), json)
            } catch (_: Exception) {
                // A damaged file only costs the cached translations.
                emptyList()
            }
            rows.forEach { cache.put(it.k, TranslationEntry(it.f, it.t)) }
            return cache
        }
    }
}

package com.zalom3ui.app.ui

import java.util.Locale
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * The pure parts of message translation (Settings → Extras → Translation): which languages exist, whether a message is
 * worth translating on its own, and the cache of finished translations. No Android and no ML Kit in here, so it is all
 * covered by JVM tests.
 */
object TranslationLanguages {
    /** Every language ML Kit's on-device translator knows (BCP-47 tags). */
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

    /** Old and alternate codes phones and ML Kit still use, mapped onto the translator's tags. */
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

    /**
     * A language tag from language identification, as a translatable tag. Null when it is "und" (unknown), unsupported,
     * or romanized text ("ja-Latn"), which the translator cannot read as that language.
     */
    fun fromDetected(tag: String?): String? {
        if (tag.isNullOrBlank() || tag == "und") return null
        val parts = tag.split('-')
        if (parts.drop(1).any { it.equals("Latn", ignoreCase = true) }) return null
        return fromPhone(parts[0])
    }

    /** True when a message in [detected] still needs translating into [target]. */
    fun needsTranslation(detected: String?, target: String): Boolean {
        val from = fromDetected(detected) ?: return false
        return from != target
    }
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

/** One language-model download as Android's DownloadManager reports it (ML Kit downloads its models through it). */
data class ModelDownloadRow(val soFar: Long, val total: Long, val waiting: Boolean)

/** How far the running model downloads are: bytes so far, total bytes (-1 while unknown), and whether all are waiting. */
data class ModelDownloadProgress(val soFar: Long, val total: Long, val waiting: Boolean) {
    /** 0..1, or null while the total is unknown (an indeterminate bar). */
    val fraction: Float? get() = if (total > 0) (soFar.toFloat() / total).coerceIn(0f, 1f) else null

    /** "12.3 of 29.8 MB", or "12.3 MB" while the total is unknown. */
    fun label(): String {
        val mb = { b: Long -> String.format(Locale.US, "%.1f", b / 1_048_576.0) }
        return if (total > 0) "${mb(soFar)} of ${mb(total)} MB" else "${mb(soFar)} MB"
    }

    companion object {
        /** The downloads together; null when there are none. One with an unknown total makes the total unknown. */
        fun of(rows: List<ModelDownloadRow>): ModelDownloadProgress? {
            if (rows.isEmpty()) return null
            val total = if (rows.any { it.total <= 0 }) -1L else rows.sumOf { it.total }
            return ModelDownloadProgress(rows.sumOf { it.soFar.coerceAtLeast(0) }, total, rows.all { it.waiting })
        }
    }
}

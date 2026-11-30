package com.zalom3ui.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslationLogicTest {
    @Test fun defaultTargetUsesPhoneLanguageWhenSupported() {
        assertEquals("ja", TranslationLanguages.defaultTarget("ja"))
        assertEquals("he", TranslationLanguages.defaultTarget("iw"))
        assertEquals("no", TranslationLanguages.defaultTarget("nb"))
        assertEquals("tl", TranslationLanguages.defaultTarget("fil"))
    }

    @Test fun defaultTargetFallsBackToVietnamese() {
        assertEquals("vi", TranslationLanguages.defaultTarget("yo"))
        assertEquals("vi", TranslationLanguages.defaultTarget(""))
    }

    @Test fun pickerListsCommonLanguagesFirstAndEveryLanguageOnce() {
        assertEquals(listOf("vi", "en", "zh", "ko", "ja", "th"), TranslationLanguages.picker.take(6))
        assertEquals(TranslationLanguages.all.toSet(), TranslationLanguages.picker.toSet())
        assertEquals(TranslationLanguages.all.size, TranslationLanguages.picker.size)
        assertEquals("Vietnamese", TranslationLanguages.name("vi"))
    }

    @Test fun detectedTagsAreNormalised() {
        assertEquals("vi", TranslationLanguages.fromDetected("vi"))
        assertEquals("zh", TranslationLanguages.fromDetected("zh"))
        assertEquals("he", TranslationLanguages.fromDetected("iw"))
        assertNull(TranslationLanguages.fromDetected("und"))
        assertNull(TranslationLanguages.fromDetected(null))
        assertNull(TranslationLanguages.fromDetected("ja-Latn"))
        assertNull(TranslationLanguages.fromDetected("xx"))
    }

    @Test fun needsTranslationOnlyWhenLanguageDiffers() {
        assertTrue(TranslationLanguages.needsTranslation("en", "vi"))
        assertFalse(TranslationLanguages.needsTranslation("vi", "vi"))
        assertFalse(TranslationLanguages.needsTranslation("und", "vi"))
        assertFalse(TranslationLanguages.needsTranslation("ja-Latn", "vi"))
    }

    @Test fun shortTextsEmojiAndLinksAreSkipped() {
        assertFalse(TranslationRules.hasEnoughText("ok"))
        assertFalse(TranslationRules.hasEnoughText("hah"))
        assertFalse(TranslationRules.hasEnoughText("😂😂😂"))
        assertFalse(TranslationRules.hasEnoughText("1234 5678"))
        assertFalse(TranslationRules.hasEnoughText("https://example.com/some/long/path"))
        assertFalse(TranslationRules.hasEnoughText("www.example.com https://example.org"))
        assertTrue(TranslationRules.hasEnoughText("hello there"))
        assertTrue(TranslationRules.hasEnoughText("see https://example.com for details"))
        assertTrue(TranslationRules.hasEnoughText("Xin chào"))
    }

    @Test fun cjkNeedsFewerCharacters() {
        assertTrue(TranslationRules.hasEnoughText("你好"))
        assertTrue(TranslationRules.hasEnoughText("ありがとう"))
        assertTrue(TranslationRules.hasEnoughText("감사"))
        assertFalse(TranslationRules.hasEnoughText("你"))
    }

    @Test fun autoSkipsOwnAndNonTextMessages() {
        assertTrue(TranslationRules.shouldAutoTranslate("Good morning everyone", isSelf = false, isPlainText = true))
        assertFalse(TranslationRules.shouldAutoTranslate("Good morning everyone", isSelf = true, isPlainText = true))
        assertFalse(TranslationRules.shouldAutoTranslate("Good morning everyone", isSelf = false, isPlainText = false))
        assertFalse(TranslationRules.shouldAutoTranslate("ok", isSelf = false, isPlainText = true))
    }

    @Test fun manualWorksOnOwnMessagesAndShortText() {
        assertTrue(TranslationRules.canTranslateManually("ok", isPlainText = true))
        assertFalse(TranslationRules.canTranslateManually("   ", isPlainText = true))
        assertFalse(TranslationRules.canTranslateManually("hello", isPlainText = false))
    }

    @Test fun cacheKeyIncludesTargetThreadAndMessage() {
        assertEquals("vi|t1|m9", translationCacheKey("t1", "m9", "vi"))
        assertTrue(translationCacheKey("t1", "m9", "vi") != translationCacheKey("t1", "m9", "en"))
        assertTrue(translationCacheKey("t1", "m9", "vi") != translationCacheKey("t2", "m9", "vi"))
    }

    @Test fun cacheEvictsLeastRecentlyUsedByEntryCount() {
        val cache = TranslationCache(maxEntries = 3, maxChars = 10_000)
        cache.put("a", TranslationEntry("en", "1"))
        cache.put("b", TranslationEntry("en", "2"))
        cache.put("c", TranslationEntry("en", "3"))
        assertNotNull(cache.get("a")) // "a" is now the most recently used
        cache.put("d", TranslationEntry("en", "4"))
        assertNull(cache.get("b"))
        assertNotNull(cache.get("a"))
        assertNotNull(cache.get("c"))
        assertNotNull(cache.get("d"))
        assertEquals(3, cache.size())
    }

    @Test fun cacheEvictsByCharacterBudgetAndKeepsAccountingExact() {
        val cache = TranslationCache(maxEntries = 100, maxChars = 60)
        cache.put("k1", TranslationEntry("en", "x".repeat(20))) // cost 2 + 20 + 2 = 24
        cache.put("k2", TranslationEntry("en", "y".repeat(20)))
        assertEquals(48, cache.totalChars())
        cache.put("k3", TranslationEntry("en", "z".repeat(20)))
        assertNull(cache.get("k1"))
        assertEquals(2, cache.size())
        assertEquals(48, cache.totalChars())
        cache.put("k2", TranslationEntry("en", "w")) // replacing frees the old text
        assertEquals(24 + 5, cache.totalChars())
    }

    @Test fun cacheKeepsAnEntryThatAloneIsOverTheCap() {
        val cache = TranslationCache(maxEntries = 10, maxChars = 10)
        cache.put("a", TranslationEntry("en", "small"))
        cache.put("big", TranslationEntry("en", "x".repeat(100)))
        assertNull(cache.get("a"))
        assertNotNull(cache.get("big"))
    }

    @Test fun cacheSurvivesJsonRoundTrip() {
        val cache = TranslationCache(maxEntries = 3, maxChars = 10_000)
        cache.put("a", TranslationEntry("en", "one \"quoted\"\nline"))
        cache.put("b", TranslationEntry("ja", "二"))
        cache.put("c", TranslationEntry("ko", "삼"))
        val loaded = TranslationCache.fromJson(cache.toJson(), maxEntries = 3, maxChars = 10_000)
        assertEquals(TranslationEntry("en", "one \"quoted\"\nline"), loaded.get("a"))
        assertEquals(TranslationEntry("ja", "二"), loaded.get("b"))
        assertEquals(3, loaded.size())
    }

    @Test fun loadingTrimsToNewCapsAndToleratesDamage() {
        val cache = TranslationCache(maxEntries = 10, maxChars = 10_000)
        for (i in 1..5) cache.put("k$i", TranslationEntry("en", "t$i"))
        val small = TranslationCache.fromJson(cache.toJson(), maxEntries = 2, maxChars = 10_000)
        assertEquals(2, small.size())
        assertNotNull(small.get("k5"))
        assertNull(small.get("k1"))
        assertEquals(0, TranslationCache.fromJson("{not json").size())
        assertEquals(0, TranslationCache.fromJson(null).size())
    }

    @Test
    fun modelDownloadProgressAddsUpDownloads() {
        assertNull(ModelDownloadProgress.of(emptyList()))
        val two = ModelDownloadProgress.of(listOf(ModelDownloadRow(10_485_760, 31_457_280, false), ModelDownloadRow(0, 31_457_280, true)))!!
        assertEquals(10_485_760L, two.soFar)
        assertEquals(62_914_560L, two.total)
        assertEquals(1f / 6f, two.fraction!!, 0.0001f)
        assertEquals(false, two.waiting)
        assertEquals("10.0 of 60.0 MB", two.label())
        // One size unknown: the bar can't be filled honestly.
        val unknown = ModelDownloadProgress.of(listOf(ModelDownloadRow(5_242_880, -1, false), ModelDownloadRow(0, 100, false)))!!
        assertNull(unknown.fraction)
        assertEquals("5.0 MB", unknown.label())
        // All waiting (Wi-Fi only on mobile data).
        assertEquals(true, ModelDownloadProgress.of(listOf(ModelDownloadRow(0, 100, true)))!!.waiting)
        // Never above 100 %.
        assertEquals(1f, ModelDownloadProgress(200, 100, false).fraction!!, 0f)
    }
}

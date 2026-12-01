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
        assertEquals("zh", TranslationLanguages.fromDetected("zh-CN"))
        assertNull(TranslationLanguages.fromDetected("xx"))
        assertEquals("Vietnamese", TranslationLanguages.detectedName("vi"))
        assertEquals("Hebrew", TranslationLanguages.detectedName("iw"))
        assertEquals("", TranslationLanguages.detectedName(null))
        assertEquals("zh-CN", TranslationLanguages.googleCode("zh"))
        assertEquals("vi", TranslationLanguages.googleCode("vi"))
    }

    @Test fun sameLanguageIsComparedOnThePrimaryTag() {
        assertTrue(TranslationLanguages.isSame("zh-CN", "zh"))
        assertTrue(TranslationLanguages.isSame("iw", "he"))
        assertFalse(TranslationLanguages.isSame("en", "vi"))
        assertFalse(TranslationLanguages.isSame(null, "vi"))
    }

    @Test fun localGuessSkipsTextAlreadyInTheTargetLanguage() {
        assertTrue(LocalLanguageGuess.alreadyIn("vi", "Hôm nay bạn khỏe không?"))
        assertFalse(LocalLanguageGuess.alreadyIn("vi", "Bonjour, ça va très bien"))
        assertFalse(LocalLanguageGuess.alreadyIn("vi", "Hello how are you"))
        assertTrue(LocalLanguageGuess.alreadyIn("en", "Are you coming to the party?"))
        // Plain ASCII but not English (no common English word), or accents: still sent.
        assertFalse(LocalLanguageGuess.alreadyIn("en", "Selamat pagi semuanya"))
        assertFalse(LocalLanguageGuess.alreadyIn("en", "Où est la gare, my friend"))
        assertFalse(LocalLanguageGuess.alreadyIn("en", "12345 😀"))
        assertFalse(LocalLanguageGuess.alreadyIn("ja", "hello you"))
    }

    @Test fun autoGateAllowsOneAtATimeAndTwentyPerMinute() {
        val gate = AutoGate(perMinute = 20)
        assertTrue(gate.tryStart(0))
        assertFalse(gate.tryStart(1))
        gate.finish(2)
        var t = 10L
        repeat(19) {
            assertTrue(gate.tryStart(t))
            gate.finish(t)
            t += 10
        }
        // 20 started within the minute: the 21st waits until the first is 60 s old.
        assertFalse(gate.tryStart(t))
        assertFalse(gate.tryStart(59_999))
        assertTrue(gate.tryStart(60_000))
    }

    @Test fun autoGatePausesAfterAFailure() {
        val gate = AutoGate()
        assertTrue(gate.tryStart(0))
        gate.finish(100, pauseMs = 30_000)
        assertFalse(gate.tryStart(20_000))
        assertTrue(gate.tryStart(30_100))
        gate.finish(30_100)
        gate.reset()
        assertTrue(gate.tryStart(30_101))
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
}

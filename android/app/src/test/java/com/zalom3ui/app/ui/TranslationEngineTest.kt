package com.zalom3ui.app.ui

import java.util.Base64
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class TranslationEngineTest {
    private fun fixture(name: String) =
        requireNotNull(javaClass.getResourceAsStream("/translation/$name")) { "missing fixture $name" }
            .readBytes().toString(Charsets.UTF_8)

    private fun body(spec: HttpSpec): JsonObject = parseObject(spec.body)!!

    private fun failure(block: () -> Unit): TranslationException = try {
        block()
        fail("expected a TranslationException")
        error("unreachable")
    } catch (e: TranslationException) {
        e
    }

    // --- Google free ---

    @Test fun googleRequestIsAFormPostWithEncodedText() {
        val spec = googleRequest("Xin chào & hello\nline 2 😀", "zh")
        assertEquals("https://translate.googleapis.com/translate_a/single", spec.url)
        assertTrue(spec.contentType.startsWith("application/x-www-form-urlencoded"))
        assertTrue(spec.body.startsWith("client=gtx&sl=auto&tl=zh-CN&dt=t&dj=1&q="))
        // The text is encoded, so & and newlines cannot split the form.
        assertFalse(spec.body.substringAfter("&q=").contains("&"))
        assertTrue(spec.body.contains("%26"))
        assertTrue(spec.body.contains("%0A"))
    }

    @Test fun googleParsesMultiLineCaptureAndDetectedLanguage() {
        val r = parseGoogleResponse(fixture("google_multiline_en.json"))
        assertEquals("en", r.detected)
        assertEquals(
            "Xin chào bạn khoẻ không? Tôi ổn.\nDòng thứ 2 😀 @Minh xem https://x.com/a?b=1",
            r.text,
        )
    }

    @Test fun googleParsesOtherLanguages() {
        val vi = parseGoogleResponse(fixture("google_vietnamese.json"))
        assertEquals("vi", vi.detected)
        assertEquals("Hello", vi.text)
        val zh = parseGoogleResponse(fixture("google_chinese.json"))
        assertEquals("zh-cn", zh.detected)
        assertTrue(TranslationLanguages.isSame(zh.detected, "zh"))
        assertEquals("Hello World", zh.text)
    }

    @Test fun googleBlockPageMeansRateLimit() {
        val e = failure { parseGoogleResponse("<HTML><HEAD><TITLE>302 Moved</TITLE></HEAD></HTML>") }
        assertEquals(TranslationException.Kind.RateLimit, e.kind)
        assertEquals(TranslationException.Kind.Failed, failure { parseGoogleResponse("""{"nothing":1}""") }.kind)
    }

    // --- Claude ---

    @Test fun claudeRequestHasTheDocumentedShape() {
        val spec = claudeRequest("sk-ant-test", "claude-opus-5-5", "Hello\nworld", "vi")
        assertEquals("https://api.anthropic.com/v1/messages", spec.url)
        assertEquals("sk-ant-test", spec.headers["x-api-key"])
        assertEquals("2026-10-21", spec.headers["anthropic-version"])
        assertEquals("server-side-fallback-2026-07-01", spec.headers["anthropic-beta"])
        assertEquals("application/json", spec.contentType)
        val b = body(spec)
        assertEquals("claude-opus-5-5", b["model"]!!.jsonPrimitive.content)
        assertEquals(16000, b["max_tokens"]!!.jsonPrimitive.content.toInt())
        assertTrue(b["system"]!!.jsonPrimitive.content.contains("Vietnamese"))
        val msg = b["messages"]!!.jsonArray.single().jsonObject
        assertEquals("user", msg["role"]!!.jsonPrimitive.content)
        assertEquals("Hello\nworld", msg["content"]!!.jsonPrimitive.content)
        val out = b["output_config"]!!.jsonObject
        assertEquals("low", out["effort"]!!.jsonPrimitive.content)
        val format = out["format"]!!.jsonObject
        assertEquals("json_schema", format["type"]!!.jsonPrimitive.content)
        val schema = format["schema"]!!.jsonObject
        assertEquals("false", schema["additionalProperties"]!!.jsonPrimitive.content)
        assertEquals(listOf("detectedLanguage", "translation"), schema["required"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals("default", b["fallbacks"]!!.jsonPrimitive.content)
        // Rejected on current models: never sent.
        listOf("thinking", "temperature", "top_p", "top_k").forEach { assertNull(it, b[it]) }
        assertEquals("user", b["messages"]!!.jsonArray.last().jsonObject["role"]!!.jsonPrimitive.content)
    }

    @Test fun claudeFallbackOnlyForOpusAndSonnet() {
        for (model in listOf("claude-opus-5-5", "claude-sonnet-5-5")) {
            val s = claudeRequest("k", model, "x", "en")
            assertEquals("default", body(s)["fallbacks"]!!.jsonPrimitive.content)
            assertNotNull(s.headers["anthropic-beta"])
        }
        for (model in listOf("claude-haiku-5-5", "my-custom-model")) {
            val s = claudeRequest("k", model, "x", "en")
            assertNull(body(s)["fallbacks"])
            assertNull(s.headers["anthropic-beta"])
        }
    }

    private fun claudeBody(text: String, stop: String = "end_turn") = """
        {"id":"msg_1","type":"message","role":"assistant","model":"claude-opus-5-5","stop_reason":"$stop",
         "content":[{"type":"thinking","thinking":"..."},{"type":"text","text":${kotlinx.serialization.json.JsonPrimitive(text)}}],
         "usage":{"input_tokens":40,"output_tokens":30}}
    """.trimIndent()

    @Test fun claudeParsesTextBlockAsRealJson() {
        val r = parseClaudeResponse(claudeBody("""{"detectedLanguage":"en","translation":"Xin chào \"bạn\"\nHẹn gặp lại"}"""))
        assertEquals("en", r.detected)
        assertEquals("Xin chào \"bạn\"\nHẹn gặp lại", r.text)
    }

    @Test fun claudeRefusalAndMaxTokensFail() {
        val refused = failure { parseClaudeResponse(claudeBody("", stop = "refusal")) }
        assertEquals(TranslationException.Kind.Declined, refused.kind)
        assertEquals("Claude declined to translate this message", refused.message)
        assertEquals(TranslationException.Kind.Failed, failure { parseClaudeResponse(claudeBody("{}", stop = "max_tokens")) }.kind)
        // Text that is not the JSON object is a failure, never string-matched.
        assertEquals(TranslationException.Kind.Failed, failure { parseClaudeResponse(claudeBody("just text")) }.kind)
        assertEquals(TranslationException.Kind.Failed, failure { parseClaudeResponse("""{"stop_reason":"end_turn","content":[]}""") }.kind)
    }

    // --- HTTP errors ---

    @Test fun errorsMapByStatus() {
        val anthropic401 = """{"type":"error","error":{"type":"authentication_error","message":"invalid x-api-key"}}"""
        assertEquals("API key rejected", httpError(401, null, anthropic401).message)
        assertEquals(TranslationException.Kind.Permission, httpError(403, null, "{}").kind)
        val billing = httpError(402, null, """{"type":"error","error":{"type":"billing_error","message":"Your credit balance is too low"}}""")
        assertEquals(TranslationException.Kind.Billing, billing.kind)
        val limited = httpError(429, 20, "{}")
        assertEquals(TranslationException.Kind.RateLimit, limited.kind)
        assertEquals(20L, limited.retryAfterSec)
        assertTrue(limited.message!!.contains("20"))
        assertEquals(TranslationException.Kind.Server, httpError(529, null, "{}").kind)
        assertEquals(TranslationException.Kind.Server, httpError(500, null, "not json").kind)
        val bad = httpError(400, null, """{"type":"error","error":{"type":"invalid_request_error","message":"model: not found"}}""")
        assertEquals("model: not found", bad.message)
        assertEquals("The service refused the request (HTTP 404)", httpError(404, null, "<html>").message)
    }

    @Test fun onlyServerErrorsAreRetriedAndOnlyOnce() {
        assertEquals(1500L, retryDelayMs(500, 0))
        assertEquals(1500L, retryDelayMs(529, 0))
        assertNull(retryDelayMs(529, 1))
        assertNull(retryDelayMs(429, 0))
        assertNull(retryDelayMs(401, 0))
    }

    @Test fun autoPausesLongerForABadKeyThanForABusyServer() {
        val key = TranslationException("x", TranslationException.Kind.Auth).autoPauseMs()
        val busy = TranslationException("x", TranslationException.Kind.Server).autoPauseMs()
        assertTrue(key > busy)
        assertEquals(120_000L, TranslationException("x", TranslationException.Kind.RateLimit, 120).autoPauseMs())
        assertEquals(60_000L, TranslationException("x", TranslationException.Kind.RateLimit, null).autoPauseMs())
    }

    // --- OpenAI and compatible ---

    @Test fun openAiRequestUsesChatCompletionsWithStrictSchema() {
        val spec = openAiRequest("https://api.openai.com/v1", "sk-test", "gpt-6-luna", "Bonjour", "en", structured = true)
        assertEquals("https://api.openai.com/v1/chat/completions", spec.url)
        assertEquals("Bearer sk-test", spec.headers["Authorization"])
        val b = body(spec)
        assertEquals("gpt-6-luna", b["model"]!!.jsonPrimitive.content)
        val messages = b["messages"]!!.jsonArray
        assertEquals(listOf("system", "user"), messages.map { it.jsonObject["role"]!!.jsonPrimitive.content })
        assertEquals("Bonjour", messages[1].jsonObject["content"]!!.jsonPrimitive.content)
        val js = b["response_format"]!!.jsonObject["json_schema"]!!.jsonObject
        assertEquals("true", js["strict"]!!.jsonPrimitive.content)
        assertEquals("translation", js["name"]!!.jsonPrimitive.content)
        assertTrue(js["schema"]!!.jsonObject["properties"]!!.jsonObject.containsKey("translation"))
    }

    @Test fun customRequestUsesTheBaseUrlAndAsksForJsonInThePrompt() {
        val spec = openAiRequest("https://openrouter.ai/api/v1/", "k", "some/model", "Hallo", "vi", structured = true)
        assertEquals("https://openrouter.ai/api/v1/chat/completions", spec.url)
        val system = body(spec)["messages"]!!.jsonArray[0].jsonObject["content"]!!.jsonPrimitive.content
        assertTrue(system.contains("detectedLanguage"))
        // No key: no Authorization header (a local server).
        assertTrue(openAiRequest("http://localhost:8080/v1", "", "m", "x", "en", true).headers.isEmpty())
        // The retry without the JSON format has no response_format.
        assertNull(body(openAiRequest("https://x.example/v1", "k", "m", "x", "en", structured = false))["response_format"])
    }

    private fun openAiBody(content: String?, finish: String = "stop", refusal: String? = null): String {
        val c = if (content == null) "null" else kotlinx.serialization.json.JsonPrimitive(content).toString()
        val r = if (refusal == null) "null" else kotlinx.serialization.json.JsonPrimitive(refusal).toString()
        return """{"id":"c1","object":"chat.completion","choices":[{"index":0,"message":{"role":"assistant","content":$c,"refusal":$r},"finish_reason":"$finish"}]}"""
    }

    @Test fun openAiParsesJsonContent() {
        val r = parseOpenAiResponse(openAiBody("""{"detectedLanguage":"fr","translation":"Hello"}"""), allowPlain = false)
        assertEquals("fr", r.detected)
        assertEquals("Hello", r.text)
    }

    @Test fun openAiRefusalAndLengthFail() {
        assertEquals(
            TranslationException.Kind.Declined,
            failure { parseOpenAiResponse(openAiBody(null, refusal = "I can't help with that"), false) }.kind,
        )
        assertEquals(TranslationException.Kind.Failed, failure { parseOpenAiResponse(openAiBody("{}", finish = "length"), false) }.kind)
        assertEquals(TranslationException.Kind.Failed, failure { parseOpenAiResponse(openAiBody("plain text"), allowPlain = false) }.kind)
    }

    @Test fun customServerPlainTextAndFencedJsonAreAccepted() {
        val plain = parseOpenAiResponse(openAiBody("Xin chào"), allowPlain = true)
        assertNull(plain.detected)
        assertEquals("Xin chào", plain.text)
        val fenced = parseOpenAiResponse(openAiBody("```json\n{\"detectedLanguage\":\"de\",\"translation\":\"Hi\"}\n```"), allowPlain = true)
        assertEquals("de", fenced.detected)
        assertEquals("Hi", fenced.text)
    }

    @Test fun openAiErrorBodyShowsTheMessage() {
        val body = """{"error":{"message":"The model `gpt-x` does not exist","type":"invalid_request_error","param":null,"code":"model_not_found"}}"""
        assertEquals("The model `gpt-x` does not exist", httpError(404, null, body).message)
        assertEquals("API key rejected", httpError(401, null, body).message)
    }

    // --- Gemini ---

    @Test fun geminiRequestUsesGenerateContentWithJsonSchema() {
        val spec = geminiRequest("AIza-test", "gemini-3.5-flash-lite", "Hallo", "en")
        assertEquals("https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent", spec.url)
        assertEquals("AIza-test", spec.headers["x-goog-api-key"])
        assertFalse(spec.url.contains("AIza"))
        val b = body(spec)
        val gc = b["generationConfig"]!!.jsonObject
        assertEquals("application/json", gc["responseMimeType"]!!.jsonPrimitive.content)
        assertTrue(gc["responseJsonSchema"]!!.jsonObject.containsKey("properties"))
        val parts = b["contents"]!!.jsonArray.single().jsonObject["parts"]!!.jsonArray
        assertEquals("Hallo", parts.single().jsonObject["text"]!!.jsonPrimitive.content)
        assertTrue(b["systemInstruction"]!!.jsonObject["parts"]!!.jsonArray.isNotEmpty())
        // A "models/" prefix pasted from the docs does not double up.
        assertTrue(geminiRequest("k", "models/gemini-x", "a", "en").url.endsWith("/models/gemini-x:generateContent"))
    }

    @Test fun geminiParsesCandidatesAndSkipsThoughts() {
        val body = """
            {"candidates":[{"content":{"role":"model","parts":[
              {"text":"thinking...","thought":true},
              {"text":"{\"detectedLanguage\":\"de\",\"translation\":\"Good morning\"}"}]},
              "finishReason":"STOP","index":0}],"usageMetadata":{"promptTokenCount":10}}
        """.trimIndent()
        val r = parseGeminiResponse(body)
        assertEquals("de", r.detected)
        assertEquals("Good morning", r.text)
    }

    @Test fun geminiBlockedAndCutOffFail() {
        val blocked = failure { parseGeminiResponse("""{"promptFeedback":{"blockReason":"SAFETY"}}""") }
        assertEquals(TranslationException.Kind.Declined, blocked.kind)
        val safety = failure { parseGeminiResponse("""{"candidates":[{"finishReason":"SAFETY"}]}""") }
        assertEquals(TranslationException.Kind.Declined, safety.kind)
        val cut = failure { parseGeminiResponse("""{"candidates":[{"content":{"parts":[{"text":"{"}]},"finishReason":"MAX_TOKENS"}]}""") }
        assertEquals(TranslationException.Kind.Failed, cut.kind)
    }

    @Test fun geminiErrorBodyShowsTheMessage() {
        val body = """{"error":{"code":400,"message":"API key not valid. Please pass a valid API key.","status":"INVALID_ARGUMENT"}}"""
        assertEquals("API key not valid. Please pass a valid API key.", httpError(400, null, body).message)
    }

    // --- settings checks ---

    @Test fun baseUrlRules() {
        assertTrue(checkBaseUrl("https://api.deepseek.com/v1/") is BaseUrlCheck.Ok)
        assertEquals("https://api.deepseek.com/v1", (checkBaseUrl(" https://api.deepseek.com/v1/ ") as BaseUrlCheck.Ok).url)
        val local = checkBaseUrl("http://localhost:11434/v1") as BaseUrlCheck.Ok
        assertNotNull(local.warning)
        assertTrue(checkBaseUrl("http://127.0.0.1:8080/v1") is BaseUrlCheck.Ok)
        assertTrue(checkBaseUrl("http://example.com/v1") is BaseUrlCheck.Bad)
        assertTrue(checkBaseUrl("http://192.168.1.5:8080/v1") is BaseUrlCheck.Bad)
        assertTrue(checkBaseUrl("ftp://example.com") is BaseUrlCheck.Bad)
        assertTrue(checkBaseUrl("https://") is BaseUrlCheck.Bad)
        assertTrue(checkBaseUrl("").let { it is BaseUrlCheck.Bad })
        // A look-alike host: the part before @ is credentials, the host is what follows.
        assertTrue(checkBaseUrl("http://localhost@evil.example/v1") is BaseUrlCheck.Bad)
    }

    @Test fun modelIdsKeepToRealCharacters() {
        assertTrue(isPlausibleModelId("gpt-6-luna"))
        assertTrue(isPlausibleModelId("deepseek/deepseek-chat:free"))
        assertFalse(isPlausibleModelId(""))
        assertFalse(isPlausibleModelId("a b"))
        assertFalse(isPlausibleModelId("x?key=1"))
        assertFalse(isPlausibleModelId("../secret"))
    }

    @Test fun buildEngineChecksWhatTheUserMustFillIn() {
        assertTrue(buildEngine(EngineConfig(TranslationService.GoogleFree, "", "", "")) is GoogleFreeEngine)
        assertEquals(TranslationException.Kind.Config, failure { buildEngine(EngineConfig(TranslationService.Claude, "", "claude-opus-5-5", "")) }.kind)
        assertEquals(TranslationException.Kind.Config, failure { buildEngine(EngineConfig(TranslationService.OpenAi, "k", "", "")) }.kind)
        assertTrue(buildEngine(EngineConfig(TranslationService.Gemini, "k", "gemini-3.5-flash-lite", "")) is GeminiEngine)
        assertEquals(TranslationException.Kind.Config, failure { buildEngine(EngineConfig(TranslationService.Custom, "", "m", "http://example.com")) }.kind)
        assertTrue(buildEngine(EngineConfig(TranslationService.Custom, "", "m", "http://localhost:1234/v1")) is CustomOpenAiEngine)
    }

    @Test fun serviceIdsRoundTripAndDefaultToGoogle() {
        TranslationService.entries.forEach { assertEquals(it, TranslationService.fromId(it.id)) }
        assertEquals(TranslationService.GoogleFree, TranslationService.fromId(null))
        assertEquals(TranslationService.GoogleFree, TranslationService.fromId("nonsense"))
        assertEquals(listOf("claude-opus-5-5", "claude-sonnet-5-5", "claude-haiku-5-5"), CLAUDE_MODELS.map { it.id })
    }

    // --- key storage ---

    private class FakeCipher(private val failOnDecrypt: Boolean = false) : KeyCipher {
        override fun encrypt(plain: ByteArray) = byteArrayOf(9, 9, 9) + plain.reversedArray()
        override fun decrypt(sealed: ByteArray): ByteArray {
            if (failOnDecrypt) throw java.security.GeneralSecurityException("key gone")
            return sealed.copyOfRange(3, sealed.size).reversedArray()
        }
    }

    @Test fun sealedKeyRoundTripsAndHidesThePlainKey() {
        val stored = SealedKey.seal(FakeCipher(), "sk-secret-123")
        assertFalse(stored.contains("secret"))
        assertFalse(String(Base64.getDecoder().decode(stored)).contains("sk-secret"))
        assertEquals("sk-secret-123", SealedKey.open(FakeCipher(), stored))
    }

    @Test fun unreadableOrMissingKeyIsNullNotACrash() {
        val stored = SealedKey.seal(FakeCipher(), "sk-x")
        assertNull(SealedKey.open(FakeCipher(failOnDecrypt = true), stored))
        assertNull(SealedKey.open(FakeCipher(), "not base64 !!"))
        assertNull(SealedKey.open(FakeCipher(), null))
        assertNull(SealedKey.open(FakeCipher(), ""))
    }

    @Test fun instructionsMentionTheRulesAndTarget() {
        val s = translationInstructions("Japanese", jsonInReply = false)
        listOf("Japanese", "line breaks", "emoji", "@mentions", "URLs", "already in Japanese", "ISO 639-1").forEach {
            assertTrue(it, s.contains(it))
        }
        assertFalse(s.contains("JSON object"))
        assertTrue(translationInstructions("Japanese", jsonInReply = true).contains("JSON object"))
    }

}

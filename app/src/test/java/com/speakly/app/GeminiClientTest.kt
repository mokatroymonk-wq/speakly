package com.speakly.app

import com.speakly.app.ai.GeminiClient
import com.speakly.app.ai.GeminiException
import com.speakly.app.ai.GeminiModels
import com.speakly.app.data.ChatTurn
import com.speakly.app.domain.GeminiErrorKind
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class GeminiClientTest {

    private fun errorBody(status: String, message: String): String =
        JSONObject().put(
            "error",
            JSONObject().put("code", 400).put("message", message).put("status", status)
        ).toString()

    @Test
    fun `request JSON has system instruction, history and json output`() {
        val json = GeminiClient.buildRequestJson(
            systemPrompt = "You are Speakly.",
            history = listOf(ChatTurn("user", "Hello"), ChatTurn("model", "Hi! How are you?")),
            userText = "I am fine."
        )
        val root = JSONObject(json)

        val systemText = root.getJSONObject("system_instruction")
            .getJSONArray("parts").getJSONObject(0).getString("text")
        assertEquals("You are Speakly.", systemText)

        val contents = root.getJSONArray("contents")
        assertEquals(3, contents.length())
        assertEquals("user", contents.getJSONObject(0).getString("role"))
        assertEquals("model", contents.getJSONObject(1).getString("role"))
        assertEquals("user", contents.getJSONObject(2).getString("role"))
        assertEquals(
            "I am fine.",
            contents.getJSONObject(2).getJSONArray("parts").getJSONObject(0).getString("text")
        )

        val config = root.getJSONObject("generationConfig")
        assertEquals("application/json", config.getString("responseMimeType"))
        assertEquals(1024, config.getInt("maxOutputTokens"))
        assertEquals(0, config.getJSONObject("thinkingConfig").getInt("thinkingBudget"))
    }

    @Test
    fun `request JSON never contains an API key`() {
        val json = GeminiClient.buildRequestJson("sys", emptyList(), "hello")
        assertFalse(json.contains("key", ignoreCase = true))
        assertFalse(json.contains("AIza"))
    }

    @Test
    fun `model list uses current stable Gemini models`() {
        assertEquals("gemini-3.5-flash-lite", GeminiModels.candidates.first())
        assertTrue(GeminiModels.candidates.contains("gemini-3.8-flash"))
        assertTrue(GeminiModels.BASE_URL.contains("v1beta"))
    }

    @Test
    fun `parseTextResponse joins parts and skips thoughts`() {
        val body = """
            {"candidates":[{"content":{"role":"model","parts":[
              {"text":"hidden","thought":true},
              {"text":"Hello "},
              {"text":"there"}
            ]},"finishReason":"STOP"}]}
        """.trimIndent()
        assertEquals("Hello there", GeminiClient.parseTextResponse(body))
    }

    @Test
    fun `parseTextResponse rejects blocked or empty answers`() {
        assertErrorKind(GeminiErrorKind.SAFETY) {
            GeminiClient.parseTextResponse("""{"promptFeedback":{"blockReason":"SAFETY"}}""")
        }
        assertErrorKind(GeminiErrorKind.SAFETY) {
            GeminiClient.parseTextResponse("""{"candidates":[{"finishReason":"SAFETY","content":{"parts":[{"text":"x"}]}}]}""")
        }
        assertErrorKind(GeminiErrorKind.BAD_RESPONSE) {
            GeminiClient.parseTextResponse("""{"candidates":[]}""")
        }
        assertErrorKind(GeminiErrorKind.BAD_RESPONSE) {
            GeminiClient.parseTextResponse("""{"candidates":[{"content":{"parts":[{"text":"  "}]}}]}""")
        }
        assertErrorKind(GeminiErrorKind.BAD_RESPONSE) {
            GeminiClient.parseTextResponse("not json at all")
        }
    }

    @Test
    fun `http errors map to calm specific kinds`() {
        assertEquals(
            GeminiErrorKind.INVALID_KEY,
            GeminiClient.parseError(400, errorBody("INVALID_ARGUMENT", "API key not valid. Please pass a valid API key.")).kind
        )
        assertEquals(
            GeminiErrorKind.INVALID_KEY,
            GeminiClient.parseError(403, errorBody("PERMISSION_DENIED", "The caller does not have permission")).kind
        )
        assertEquals(
            GeminiErrorKind.QUOTA,
            GeminiClient.parseError(429, errorBody("RESOURCE_EXHAUSTED", "Quota exceeded for quota metric")).kind
        )
        assertEquals(
            GeminiErrorKind.MODEL_NOT_FOUND,
            GeminiClient.parseError(404, errorBody("NOT_FOUND", "models/gemini-x is not found")).kind
        )
        assertEquals(
            GeminiErrorKind.SERVER,
            GeminiClient.parseError(503, errorBody("UNAVAILABLE", "The model is overloaded")).kind
        )
        assertEquals(
            GeminiErrorKind.SERVER,
            GeminiClient.parseError(500, null).kind
        )
        assertEquals(
            GeminiErrorKind.UNKNOWN,
            GeminiClient.parseError(400, errorBody("INVALID_ARGUMENT", "Request contains an invalid argument.")).kind
        )
    }

    @Test
    fun `error message is in Arabic and specific`() {
        val quota = GeminiClient.parseError(429, null)
        assertTrue(quota.message!!.contains("جرّب تاني"))
        val invalid = GeminiClient.parseError(401, errorBody("UNAUTHENTICATED", "Bad app token."))
        assertTrue(invalid.message!!.contains("جرّب تاني"))
    }

    @Test
    fun `extractJsonObject handles code fences and surrounding text`() {
        val fenced = "```json\n{\"reply\":\"Hi\"}\n```"
        assertEquals("Hi", GeminiClient.extractJsonObject(fenced).getString("reply"))
        val chatty = "Sure! Here is the JSON: {\"reply\":\"Hello\"} hope that helps"
        assertEquals("Hello", GeminiClient.extractJsonObject(chatty).getString("reply"))
        assertErrorKind(GeminiErrorKind.BAD_RESPONSE) { GeminiClient.extractJsonObject("no json here") }
        assertErrorKind(GeminiErrorKind.BAD_RESPONSE) { GeminiClient.extractJsonObject("{broken json}") }
    }

    private fun assertErrorKind(kind: GeminiErrorKind, block: () -> Unit) {
        try {
            block()
            fail("Expected GeminiException of kind $kind")
        } catch (e: GeminiException) {
            assertEquals(kind, e.kind)
        }
    }
}

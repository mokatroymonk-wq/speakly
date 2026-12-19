package com.speakly.app.ai

import com.speakly.app.data.ChatTurn
import com.speakly.app.domain.ErrorMessages
import com.speakly.app.domain.GeminiErrorKind
import org.json.JSONArray
import org.json.JSONObject

class GeminiException(
    val kind: GeminiErrorKind,
    val detail: String = ""
) : Exception(ErrorMessages.messageFor(kind))

/** Model IDs checked against the Gemini API docs (December 2026). */
object GeminiModels {
    const val BASE_URL = "https://generativelanguage.googleapis.com/v1beta/models"
    /** Fastest model first; the worker uses the same order. */
    val candidates: List<String> = listOf(
        "gemini-3.5-flash-lite",
        "gemini-3.8-flash",
        "gemini-3.6-flash"
    )
}

/**
 * Pure Gemini REST helpers: build the request JSON, read the answer, map errors.
 * No Android imports, so everything here is unit tested on the JVM.
 */
object GeminiClient {

    fun buildRequestJson(systemPrompt: String, history: List<ChatTurn>, userText: String): String {
        val root = JSONObject()
        root.put(
            "system_instruction",
            JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt)))
        )
        val contents = JSONArray()
        for (turn in history) {
            val role = if (turn.role == "model") "model" else "user"
            contents.put(
                JSONObject()
                    .put("role", role)
                    .put("parts", JSONArray().put(JSONObject().put("text", turn.text)))
            )
        }
        contents.put(
            JSONObject()
                .put("role", "user")
                .put("parts", JSONArray().put(JSONObject().put("text", userText)))
        )
        root.put("contents", contents)
        root.put(
            "generationConfig",
            JSONObject()
                .put("responseMimeType", "application/json")
                // Short answers come back sooner.
                .put("maxOutputTokens", 1024)
                // No thinking step: the reply is needed at once.
                .put("thinkingConfig", JSONObject().put("thinkingBudget", 0))
        )
        return root.toString()
    }

    /** Read the text of the first candidate. Throws [GeminiException] when the answer is unusable. */
    fun parseTextResponse(body: String): String {
        val root = try {
            JSONObject(body)
        } catch (e: Exception) {
            throw GeminiException(GeminiErrorKind.BAD_RESPONSE)
        }
        val feedback = root.optJSONObject("promptFeedback")
        if (feedback != null && feedback.optString("blockReason", "").isNotBlank()) {
            throw GeminiException(GeminiErrorKind.SAFETY)
        }
        val candidates = root.optJSONArray("candidates")
        if (candidates == null || candidates.length() == 0) {
            throw GeminiException(GeminiErrorKind.BAD_RESPONSE)
        }
        val candidate = candidates.optJSONObject(0) ?: throw GeminiException(GeminiErrorKind.BAD_RESPONSE)
        val finishReason = candidate.optString("finishReason", "")
        if (finishReason == "SAFETY" || finishReason == "PROHIBITED_CONTENT") {
            throw GeminiException(GeminiErrorKind.SAFETY)
        }
        val content = candidate.optJSONObject("content")
        val parts = content?.optJSONArray("parts") ?: throw GeminiException(GeminiErrorKind.BAD_RESPONSE)
        val text = StringBuilder()
        for (i in 0 until parts.length()) {
            val part = parts.optJSONObject(i) ?: continue
            if (part.optBoolean("thought", false)) continue
            val chunk = part.optString("text", "")
            if (chunk.isNotEmpty()) text.append(chunk)
        }
        val result = text.toString().trim()
        if (result.isEmpty()) throw GeminiException(GeminiErrorKind.BAD_RESPONSE)
        return result
    }

    /** Turn an HTTP error from Gemini into a calm, specific error. */
    fun parseError(httpCode: Int, body: String?): GeminiException {
        var status = ""
        var message = ""
        try {
            val error = JSONObject(body.orEmpty()).optJSONObject("error")
            if (error != null) {
                status = error.optString("status", "")
                message = error.optString("message", "")
            }
        } catch (_: Exception) {
            // Body is not JSON. The HTTP code is enough.
        }
        val upper = "$status $message".uppercase()
        val kind = when {
            upper.contains("API_KEY_INVALID") ||
                upper.contains("API KEY NOT VALID") ||
                upper.contains("API_KEY_EXPIRED") -> GeminiErrorKind.INVALID_KEY

            httpCode == 404 || status == "NOT_FOUND" -> GeminiErrorKind.MODEL_NOT_FOUND

            httpCode == 429 || status == "RESOURCE_EXHAUSTED" ||
                upper.contains("QUOTA") || upper.contains("RATE LIMIT") -> GeminiErrorKind.QUOTA

            httpCode == 401 || httpCode == 403 ||
                status == "UNAUTHENTICATED" || status == "PERMISSION_DENIED" -> GeminiErrorKind.INVALID_KEY

            httpCode == 400 && (upper.contains("API KEY") || upper.contains("API_KEY")) ->
                GeminiErrorKind.INVALID_KEY

            httpCode >= 500 -> GeminiErrorKind.SERVER

            httpCode == 400 && upper.contains("FAILED_PRECONDITION") -> GeminiErrorKind.INVALID_KEY

            else -> GeminiErrorKind.UNKNOWN
        }
        return GeminiException(kind, message.take(300))
    }

    /** Pull the first JSON object out of a model answer, even if it is wrapped in code fences. */
    fun extractJsonObject(text: String): JSONObject {
        var t = text.trim()
        if (t.startsWith("```")) {
            t = t.removePrefix("```json").removePrefix("```JSON").removePrefix("```").trim()
            if (t.endsWith("```")) t = t.removeSuffix("```").trim()
        }
        val start = t.indexOf('{')
        val end = t.lastIndexOf('}')
        if (start < 0 || end <= start) throw GeminiException(GeminiErrorKind.BAD_RESPONSE)
        return try {
            JSONObject(t.substring(start, end + 1))
        } catch (e: Exception) {
            throw GeminiException(GeminiErrorKind.BAD_RESPONSE)
        }
    }
}

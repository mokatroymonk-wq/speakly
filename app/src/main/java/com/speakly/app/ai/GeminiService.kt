package com.speakly.app.ai

import com.speakly.app.data.ChatTurn
import com.speakly.app.domain.GeminiErrorKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL

/**
 * Talks to the Gemini REST API. The key is read from the encrypted local store
 * on every call and sent only to Google, in the x-goog-api-key header.
 */
class GeminiService(private val apiKeyProvider: () -> String?) {

    suspend fun generate(
        systemPrompt: String,
        history: List<ChatTurn>,
        userText: String
    ): String = withContext(Dispatchers.IO) {
        val key = apiKeyProvider()?.trim().orEmpty()
        if (key.isEmpty()) throw GeminiException(GeminiErrorKind.MISSING_KEY)

        val body = GeminiClient.buildRequestJson(systemPrompt, history, userText)
            .toByteArray(Charsets.UTF_8)

        var lastError: GeminiException? = null
        for (model in GeminiModels.candidates) {
            try {
                return@withContext request(model, key, body)
            } catch (e: GeminiException) {
                if (e.kind == GeminiErrorKind.MODEL_NOT_FOUND) {
                    lastError = e
                    continue
                }
                throw e
            }
        }
        throw lastError ?: GeminiException(GeminiErrorKind.MODEL_NOT_FOUND)
    }

    private fun request(model: String, key: String, body: ByteArray): String {
        val url = URL("${GeminiModels.BASE_URL}/$model:generateContent")
        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20_000
            readTimeout = 60_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("x-goog-api-key", key)
        }
        try {
            connection.outputStream.use { it.write(body) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw GeminiClient.parseError(code, text)
            return GeminiClient.parseTextResponse(text)
        } catch (e: GeminiException) {
            throw e
        } catch (e: SocketTimeoutException) {
            throw GeminiException(GeminiErrorKind.NETWORK)
        } catch (e: IOException) {
            throw GeminiException(GeminiErrorKind.NETWORK)
        } catch (e: Exception) {
            throw GeminiException(GeminiErrorKind.UNKNOWN)
        } finally {
            connection.disconnect()
        }
    }
}

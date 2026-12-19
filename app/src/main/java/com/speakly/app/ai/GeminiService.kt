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
 * Talks to the Speakly proxy worker, which adds the Gemini key and calls Gemini.
 * The app never holds a Gemini key and never sends one.
 */
class GeminiService {

    suspend fun generate(
        systemPrompt: String,
        history: List<ChatTurn>,
        userText: String
    ): String = withContext(Dispatchers.IO) {
        if (!BackendConfig.isConfigured()) throw GeminiException(GeminiErrorKind.NETWORK)
        val body = GeminiClient.buildRequestJson(systemPrompt, history, userText)
            .toByteArray(Charsets.UTF_8)
        request(body)
    }

    private fun request(body: ByteArray): String {
        val connection = (URL(BackendConfig.generateUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20_000
            readTimeout = 90_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("x-speakly-token", BackendConfig.appToken)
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

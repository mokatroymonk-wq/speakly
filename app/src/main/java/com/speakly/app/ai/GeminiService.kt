package com.speakly.app.ai

import com.speakly.app.data.ChatTurn
import com.speakly.app.domain.GeminiErrorKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Talks to the Speakly proxy worker, which adds the Gemini key and calls Gemini.
 * The app never holds a Gemini key and never sends one.
 */
class GeminiService {

    private companion object {
        /** Longest wait before the first word of a streamed answer. */
        const val FIRST_BYTE_TIMEOUT_MS = 6_000L
    }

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

    /**
     * The same answer as [generate], but the text comes in pieces as the model writes it.
     * The first words reach the app in about a second, so the reply and its voice start early.
     *
     * A link that says nothing at all is dropped after [FIRST_BYTE_TIMEOUT_MS], so the app
     * never sits and waits for a silent answer. The caller then asks once in the plain way.
     */
    fun streamChat(
        systemPrompt: String,
        history: List<ChatTurn>,
        userText: String
    ): Flow<String> = flow {
        if (!BackendConfig.isConfigured()) throw GeminiException(GeminiErrorKind.NETWORK)
        val body = GeminiClient.buildRequestJson(systemPrompt, history, userText)
            .toByteArray(Charsets.UTF_8)
        val connection = (URL(BackendConfig.chatUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10_000
            // Each piece is small, so a long wait between pieces means a dead link.
            readTimeout = 12_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("x-speakly-token", BackendConfig.appToken)
        }
        val gotFirst = AtomicBoolean(false)
        val silentLink = AtomicBoolean(false)
        var watchdog: Job? = null
        try {
            // A hard limit on the wait before the first word, whatever the link does.
            watchdog = CoroutineScope(Dispatchers.IO).launch {
                delay(FIRST_BYTE_TIMEOUT_MS)
                if (!gotFirst.get()) {
                    silentLink.set(true)
                    try {
                        connection.disconnect()
                    } catch (_: Exception) {
                    }
                }
            }
            connection.outputStream.use { it.write(body) }
            val code = connection.responseCode
            if (code !in 200..299) {
                watchdog.cancel()
                val text = connection.errorStream
                    ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                throw GeminiClient.parseError(code, text)
            }
            connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                val buffer = CharArray(256)
                while (true) {
                    val read = reader.read(buffer)
                    if (read < 0) break
                    if (read == 0) continue
                    if (!gotFirst.getAndSet(true)) watchdog?.cancel()
                    emit(String(buffer, 0, read))
                }
            }
            if (!gotFirst.get() && silentLink.get()) {
                throw GeminiException(GeminiErrorKind.SERVER)
            }
        } catch (e: GeminiException) {
            throw e
        } catch (e: SocketTimeoutException) {
            throw GeminiException(if (silentLink.get()) GeminiErrorKind.SERVER else GeminiErrorKind.NETWORK)
        } catch (e: IOException) {
            throw GeminiException(if (silentLink.get()) GeminiErrorKind.SERVER else GeminiErrorKind.NETWORK)
        } finally {
            watchdog?.cancel()
            connection.disconnect()
        }
    }.flowOn(Dispatchers.IO)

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

package com.speakly.app.speech

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.speakly.app.data.Accent
import com.speakly.app.domain.ErrorMessages

/**
 * Wraps Android SpeechRecognizer (free, on-device or Google app).
 * Every error becomes a calm Arabic message.
 */
class SpeechRecognizerManager(context: Context) {
    data class Failure(val messageAr: String, val code: Int)

    /**
     * One recognition result. [confidence] is null when the device does not report it.
     * [alternatives] holds the other guesses from the recognizer (best alternative first).
     */
    data class SpeechResult(
        val text: String,
        val confidence: Float?,
        val alternatives: List<String>
    )

    private val appContext = context.applicationContext
    private var recognizer: SpeechRecognizer? = null
    private var listening = false

    var onPartial: ((String) -> Unit)? = null
    var onResult: ((SpeechResult) -> Unit)? = null
    var onFailure: ((Failure) -> Unit)? = null

    fun isAvailable(): Boolean = try {
        SpeechRecognizer.isRecognitionAvailable(appContext)
    } catch (e: Exception) {
        false
    }

    fun isListening(): Boolean = listening

    fun start(accent: Accent) {
        if (listening) return
        if (!isAvailable()) {
            onFailure?.invoke(Failure(ErrorMessages.MIC_UNAVAILABLE, ERROR_NOT_AVAILABLE))
            return
        }
        val engine = recognizer ?: createRecognizer().also { recognizer = it }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, accent.localeTag)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, accent.localeTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, appContext.packageName)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1800L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 1500L)
        }
        try {
            listening = true
            engine.startListening(intent)
        } catch (e: Exception) {
            listening = false
            onFailure?.invoke(Failure(ErrorMessages.MIC_GENERIC, ERROR_START_FAILED))
        }
    }

    fun stop() {
        try {
            recognizer?.stopListening()
        } catch (_: Exception) {
        }
    }

    fun cancel() {
        listening = false
        try {
            recognizer?.cancel()
        } catch (_: Exception) {
        }
    }

    fun destroy() {
        listening = false
        try {
            recognizer?.destroy()
        } catch (_: Exception) {
        }
        recognizer = null
    }

    private fun createRecognizer(): SpeechRecognizer =
        SpeechRecognizer.createSpeechRecognizer(appContext).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}

                override fun onError(error: Int) {
                    listening = false
                    onFailure?.invoke(Failure(mapError(error), error))
                }

                override fun onResults(results: Bundle?) {
                    listening = false
                    val list = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        .orEmpty()
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                    val text = list.firstOrNull().orEmpty()
                    if (text.isEmpty()) {
                        onFailure?.invoke(
                            Failure(ErrorMessages.MIC_NO_MATCH, SpeechRecognizer.ERROR_NO_MATCH)
                        )
                    } else {
                        val scores = results?.getFloatArray(CONFIDENCE_SCORES_KEY)
                        val confidence = scores?.firstOrNull()?.takeIf { !it.isNaN() && it in 0f..1f }
                        onResult?.invoke(SpeechResult(text, confidence, list))
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val text = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                    if (text.isNotEmpty()) onPartial?.invoke(text)
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
        }

    companion object {
        const val ERROR_NOT_AVAILABLE = -100
        const val ERROR_START_FAILED = -101
        const val CONFIDENCE_SCORES_KEY = "confidence_scores"

        fun mapError(error: Int): String = when (error) {
            SpeechRecognizer.ERROR_NO_MATCH,
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> ErrorMessages.MIC_NO_MATCH

            SpeechRecognizer.ERROR_NETWORK,
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
            SpeechRecognizer.ERROR_SERVER -> ErrorMessages.MIC_NETWORK

            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> ErrorMessages.MIC_PERMISSION
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> ErrorMessages.MIC_BUSY
            SpeechRecognizer.ERROR_AUDIO -> ErrorMessages.MIC_AUDIO

            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
            SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> ErrorMessages.MIC_LANGUAGE

            else -> ErrorMessages.MIC_GENERIC
        }
    }
}

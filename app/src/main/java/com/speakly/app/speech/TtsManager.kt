package com.speakly.app.speech

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.speakly.app.data.Accent
import com.speakly.app.data.VoiceGender
import java.util.Locale

/** Wraps Android TextToSpeech: picks a voice for the chosen accent and gender, and speaks. */
class TtsManager(context: Context) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ready = false
    private var failed = false
    private var currentDone: (() -> Unit)? = null
    private var currentUnavailable: (() -> Unit)? = null
    private var pending: (() -> Unit)? = null
    private var onReadyCallback: (() -> Unit)? = null

    fun init(onReady: (() -> Unit)? = null) {
        onReadyCallback = onReady
        if (tts != null) {
            if (ready) onReady?.invoke()
            return
        }
        tts = TextToSpeech(appContext) { status ->
            ready = status == TextToSpeech.SUCCESS
            failed = !ready
            if (ready) {
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) {
                        mainHandler.post { finishCurrent() }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        mainHandler.post { finishCurrent() }
                    }

                    override fun onError(utteranceId: String?, errorCode: Int) {
                        mainHandler.post { finishCurrent() }
                    }
                })
            }
            mainHandler.post {
                onReadyCallback?.invoke()
                val action = pending
                pending = null
                action?.invoke()
            }
        }
    }

    fun isReady(): Boolean = ready

    fun availableVoices(): List<VoiceInfo> {
        val engine = tts ?: return emptyList()
        if (!ready) return emptyList()
        return try {
            engine.voices.orEmpty().map { VoiceInfo(it.name, it.locale.toLanguageTag()) }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun hasExactMatch(accent: Accent, gender: VoiceGender): Boolean =
        VoiceSelector.hasExactMatch(availableVoices(), accent, gender)

    fun speak(
        text: String,
        accent: Accent,
        gender: VoiceGender,
        rate: Float,
        onDone: () -> Unit,
        onUnavailable: () -> Unit
    ) {
        if (text.isBlank()) {
            onDone()
            return
        }
        val engine = tts
        if (engine == null || (!ready && !failed)) {
            // TTS is still starting. Speak as soon as it is ready.
            pending = { speak(text, accent, gender, rate, onDone, onUnavailable) }
            return
        }
        if (!ready) {
            onUnavailable()
            return
        }
        currentDone = onDone
        currentUnavailable = onUnavailable
        try {
            val locale = Locale.forLanguageTag(accent.localeTag)
            val langResult = engine.setLanguage(locale)
            if (langResult == TextToSpeech.LANG_MISSING_DATA || langResult == TextToSpeech.LANG_NOT_SUPPORTED) {
                val fallback = engine.setLanguage(Locale.US)
                if (fallback == TextToSpeech.LANG_MISSING_DATA || fallback == TextToSpeech.LANG_NOT_SUPPORTED) {
                    failCurrent()
                    return
                }
            }
            val best = VoiceSelector.pickBest(availableVoices(), accent, gender)
            if (best != null) {
                engine.voices?.firstOrNull { it.name == best.name }?.let { engine.voice = it }
            }
            engine.setSpeechRate(rate.coerceIn(0.5f, 1.5f))
            engine.setPitch(1.0f)
            val result = engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, UTTERANCE_ID)
            if (result != TextToSpeech.SUCCESS) failCurrent()
        } catch (e: Exception) {
            failCurrent()
        }
    }

    fun stop() {
        currentDone = null
        currentUnavailable = null
        pending = null
        try {
            tts?.stop()
        } catch (_: Exception) {
        }
    }

    fun shutdown() {
        stop()
        try {
            tts?.shutdown()
        } catch (_: Exception) {
        }
        tts = null
        ready = false
        failed = false
    }

    private fun finishCurrent() {
        val done = currentDone
        currentDone = null
        currentUnavailable = null
        done?.invoke()
    }

    private fun failCurrent() {
        val unavailable = currentUnavailable
        currentDone = null
        currentUnavailable = null
        unavailable?.invoke()
    }

    private companion object {
        const val UTTERANCE_ID = "speakly_utterance"
    }
}

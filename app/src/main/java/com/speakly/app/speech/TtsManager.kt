package com.speakly.app.speech

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.speakly.app.data.Accent
import com.speakly.app.data.VoiceGender
import java.util.Locale

enum class KokoroFallback { NOT_DOWNLOADED, UNSUPPORTED, FAILED }

/**
 * The app voice.
 * The server voice is the main voice: it starts in about a second.
 * Kokoro (on-device neural voice) and then Android TextToSpeech are the fallbacks when the
 * server cannot answer or is not reachable.
 */
class TtsManager(context: Context) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val kokoro = KokoroTts(appContext)
    private val server = ServerTts()

    // Android TextToSpeech state (fallback voice).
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
            kokoro.prewarm()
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
        kokoro.prewarm()
    }

    fun isReady(): Boolean = ready

    /** True when the Kokoro neural voice is loaded and ready. */
    fun isKokoroReady(): Boolean = kokoro.isReady()

    /** Android TTS voices, used for the fallback voice check in settings. */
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

    /**
     * Speaks [text] with the server voice. When the server cannot answer, Kokoro speaks it on the
     * device, and Android TTS is the last fallback.
     * [onFallback] runs on the main thread when the app has to use the Android voice instead of
     * Kokoro.
     */
    fun speak(
        text: String,
        accent: Accent,
        gender: VoiceGender,
        rate: Float,
        onDone: () -> Unit,
        onUnavailable: () -> Unit,
        onFallback: ((KokoroFallback) -> Unit)? = null
    ) {
        if (text.isBlank()) {
            onDone()
            return
        }
        kokoro.stop()
        val started = server.speak(
            text = text,
            speaker = ServerVoices.speaker(accent, gender),
            rate = rate,
            onDone = onDone,
            onFailed = {
                speakOnDevice(text, accent, gender, rate, onDone, onUnavailable, onFallback)
            }
        )
        if (started) {
            stopAndroid()
            currentDone = null
            currentUnavailable = null
            pending = null
            return
        }
        speakOnDevice(text, accent, gender, rate, onDone, onUnavailable, onFallback)
    }

    /** Kokoro first, Android TTS last. Used when the server voice is not available. */
    private fun speakOnDevice(
        text: String,
        accent: Accent,
        gender: VoiceGender,
        rate: Float,
        onDone: () -> Unit,
        onUnavailable: () -> Unit,
        onFallback: ((KokoroFallback) -> Unit)?
    ) {
        if (text.isBlank()) {
            onDone()
            return
        }
        if (!KokoroModel.isDeviceSupported()) {
            onFallback?.invoke(KokoroFallback.UNSUPPORTED)
            speakAndroid(text, accent, gender, rate, onDone, onUnavailable)
            return
        }
        if (!KokoroModel.isInstalled(appContext)) {
            onFallback?.invoke(KokoroFallback.NOT_DOWNLOADED)
            speakAndroid(text, accent, gender, rate, onDone, onUnavailable)
            return
        }
        // Kokoro is the primary voice.
        stopAndroid()
        currentDone = null
        currentUnavailable = null
        pending = null
        kokoro.speak(
            text = text,
            voiceId = KokoroVoices.pick(accent, gender).id,
            rate = rate,
            onDone = onDone,
            onFallback = {
                onFallback?.invoke(KokoroFallback.FAILED)
                speakAndroid(text, accent, gender, rate, onDone, onUnavailable)
            }
        )
    }

    private fun speakAndroid(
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
            pending = { speakAndroid(text, accent, gender, rate, onDone, onUnavailable) }
            if (engine == null) init()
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
        server.stop()
        kokoro.stop()
        stopAndroid()
    }

    fun shutdown() {
        server.shutdown()
        kokoro.shutdown()
        stopAndroid()
        try {
            tts?.shutdown()
        } catch (_: Exception) {
        }
        tts = null
        ready = false
        failed = false
        onReadyCallback = null
    }

    private fun stopAndroid() {
        currentDone = null
        currentUnavailable = null
        pending = null
        try {
            tts?.stop()
        } catch (_: Exception) {
        }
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

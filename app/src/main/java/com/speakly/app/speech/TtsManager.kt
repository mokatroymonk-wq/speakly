package com.speakly.app.speech

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.speakly.app.data.Accent
import com.speakly.app.data.VoiceGender
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

enum class KokoroFallback { NOT_DOWNLOADED, UNSUPPORTED, FAILED }

/**
 * The app voice.
 * The server voice is the main voice: it starts in about a second.
 * Kokoro (on-device neural voice) and then Android TextToSpeech are the fallbacks when the
 * server cannot answer or is not reachable.
 *
 * Every request reports exactly one end, so the caller always moves on to the next sentence.
 * If the server voice gives no sound, the device speaks at once: Kokoro is skipped after a
 * short wait, and Android TextToSpeech is the last voice.
 */
class TtsManager(context: Context) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val kokoro = KokoroTts(appContext)
    private val server = ServerTts()

    /** The sentence the Android voice is speaking now. */
    private var currentRequest: Request? = null

    // Android TextToSpeech state (fallback voice).
    private var tts: TextToSpeech? = null
    private var ready = false
    private var failed = false
    private var pending: (() -> Unit)? = null
    private var onReadyCallback: (() -> Unit)? = null

    /**
     * One spoken sentence. It reports one end, and only the first report counts.
     * [timer] stops a request that never starts.
     */
    private inner class Request(
        private val onDone: () -> Unit,
        private val onUnavailable: () -> Unit
    ) {
        private val settled = AtomicBoolean(false)
        private var timer: Runnable? = null
        private var began = false

        /** Sound has started: the request no longer needs its start timer. */
        fun started() {
            began = true
            stopTimer()
        }

        fun done() {
            if (!settled.compareAndSet(false, true)) return
            stopTimer()
            mainHandler.post { onDone() }
        }

        fun unavailable() {
            if (!settled.compareAndSet(false, true)) return
            stopTimer()
            mainHandler.post { onUnavailable() }
        }

        fun waitFor(ms: Long, action: () -> Unit) {
            stopTimer()
            if (began || settled.get()) return
            val runnable = Runnable {
                timer = null
                if (!settled.get()) action()
            }
            timer = runnable
            mainHandler.postDelayed(runnable, ms)
        }

        fun stopTimer() {
            timer?.let { mainHandler.removeCallbacks(it) }
            timer = null
        }
    }

    fun init(onReady: (() -> Unit)? = null) {
        onReadyCallback = onReady
        if (tts != null) {
            if (ready) onReady?.invoke()
            // The engine is still starting: the answer of this init call finishes the wait.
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
        stopAndroid()
        val request = Request(onDone, onUnavailable)
        val started = server.speak(
            text = text,
            speaker = ServerVoices.speaker(accent, gender),
            rate = rate,
            onStarted = { request.started() },
            onDone = { request.done() },
            onFailed = {
                request.stopTimer()
                speakOnDevice(text, accent, gender, rate, request, onFallback)
            }
        )
        if (!started) {
            speakOnDevice(text, accent, gender, rate, request, onFallback)
            return
        }
        // The server voice has a short time to make a sound. After that the device speaks,
        // so a sentence never goes unspoken.
        request.waitFor(SERVER_START_MS) {
            server.stop()
            speakOnDevice(text, accent, gender, rate, request, onFallback)
        }
    }

    /** Kokoro first, Android TTS last. Used when the server voice is not available. */
    private fun speakOnDevice(
        text: String,
        accent: Accent,
        gender: VoiceGender,
        rate: Float,
        request: Request,
        onFallback: ((KokoroFallback) -> Unit)?
    ) {
        if (text.isBlank()) {
            request.done()
            return
        }
        if (!KokoroModel.isDeviceSupported()) {
            onFallback?.invoke(KokoroFallback.UNSUPPORTED)
            speakAndroid(text, accent, gender, rate, request)
            return
        }
        if (!KokoroModel.isInstalled(appContext)) {
            onFallback?.invoke(KokoroFallback.NOT_DOWNLOADED)
            speakAndroid(text, accent, gender, rate, request)
            return
        }
        // Kokoro is the primary device voice.
        kokoro.speak(
            text = text,
            voiceId = KokoroVoices.pick(accent, gender).id,
            rate = rate,
            onDone = { request.done() },
            onFallback = {
                request.stopTimer()
                onFallback?.invoke(KokoroFallback.FAILED)
                speakAndroid(text, accent, gender, rate, request)
            }
        )
    }

    private fun speakAndroid(
        text: String,
        accent: Accent,
        gender: VoiceGender,
        rate: Float,
        request: Request
    ) {
        if (text.isBlank()) {
            request.done()
            return
        }
        val engine = tts
        if (engine == null || (!ready && !failed)) {
            // TTS is still starting. Speak as soon as it is ready, and never wait forever.
            pending = { speakAndroid(text, accent, gender, rate, request) }
            init()
            request.waitFor(TTS_READY_MS) {
                pending = null
                request.unavailable()
            }
            return
        }
        if (!ready) {
            request.unavailable()
            return
        }
        currentRequest = request
        try {
            val locale = Locale.forLanguageTag(accent.localeTag)
            val langResult = engine.setLanguage(locale)
            if (langResult == TextToSpeech.LANG_MISSING_DATA || langResult == TextToSpeech.LANG_NOT_SUPPORTED) {
                val fallback = engine.setLanguage(Locale.US)
                if (fallback == TextToSpeech.LANG_MISSING_DATA || fallback == TextToSpeech.LANG_NOT_SUPPORTED) {
                    finishCurrent(failed = true)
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
            if (result != TextToSpeech.SUCCESS) finishCurrent(failed = true)
        } catch (e: Exception) {
            finishCurrent(failed = true)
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
        currentRequest?.stopTimer()
        currentRequest = null
        pending = null
        try {
            tts?.stop()
        } catch (_: Exception) {
        }
    }

    private fun finishCurrent(failed: Boolean = false) {
        val request = currentRequest
        currentRequest = null
        if (request == null) return
        if (failed) request.unavailable() else request.done()
    }

    private companion object {
        const val UTTERANCE_ID = "speakly_utterance"
        /** The server voice must make a sound within this time, or the device speaks. */
        const val SERVER_START_MS = 9_000L
        /** The Android voice must become ready within this time. */
        const val TTS_READY_MS = 6_000L
    }
}

package com.speakly.app.speech

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.google.mediapipe.tasks.audio.texttospeech.SynthesisOptions
import com.google.mediapipe.tasks.audio.texttospeech.TextToSpeech
import com.google.mediapipe.tasks.audio.texttospeech.TextToSpeechOptions
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger

/**
 * On-device neural voice: Kokoro-82M through MediaPipe Tasks Audio (LiteRT-LM bundle).
 * Speech is streamed clause by clause into an AudioTrack, so the first sentence
 * starts playing while the rest is still being generated.
 */
class KokoroTts(context: Context) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val engineLock = Any()
    private val generation = AtomicInteger(0)

    @Volatile
    private var engine: TextToSpeech? = null

    @Volatile
    private var initFailed = false

    @Volatile
    private var speakJob: Job? = null

    @Volatile
    private var track: AudioTrack? = null

    fun isReady(): Boolean = engine != null

    /** Loads the model in the background so the first sentence starts faster. */
    fun prewarm() {
        if (initFailed || !KokoroModel.isInstalled(appContext) || !KokoroModel.isDeviceSupported()) return
        scope.launch { ensureEngine() }
    }

    private fun ensureEngine(): TextToSpeech? {
        engine?.let { return it }
        if (initFailed) return null
        synchronized(engineLock) {
            engine?.let { return it }
            if (initFailed) return null
            val modelFile = KokoroModel.modelFile(appContext)
            if (!modelFile.isFile) return null
            // GPU first (faster, half the memory), CPU as a safe fallback.
            for (delegate in listOf(Delegate.GPU, Delegate.CPU)) {
                try {
                    val options = TextToSpeechOptions(
                        baseOptions = BaseOptions.builder()
                            .setModelAssetPath(modelFile.absolutePath)
                            .setDelegate(delegate)
                            .build(),
                        defaultVoiceId = KokoroVoices.all.first().id,
                        speakingRate = 1.0f,
                        targetBucket = 64,
                        cacheDirectory = appContext.cacheDir.absolutePath
                    )
                    val created = TextToSpeech.create(options)
                    engine = created
                    Log.i(TAG, "Kokoro engine ready with $delegate")
                    return created
                } catch (t: Throwable) {
                    Log.w(TAG, "Kokoro init failed with $delegate: ${t.message}")
                }
            }
            initFailed = true
            return null
        }
    }

    /**
     * Speaks [text] with the Kokoro voice [voiceId].
     * [onDone] runs on the main thread when playback ends.
     * [onFallback] runs on the main thread when the engine cannot start or fails before any audio.
     */
    fun speak(
        text: String,
        voiceId: String,
        rate: Float,
        onDone: () -> Unit,
        onFallback: () -> Unit
    ) {
        stop()
        val gen = generation.get()
        speakJob = scope.launch {
            val tts = ensureEngine()
            if (tts == null) {
                if (gen == generation.get()) mainHandler.post { onFallback() }
                return@launch
            }
            var wroteAny = false
            var audioTrack: AudioTrack? = null
            var writtenSamples = 0L
            var failedBeforeAudio = false
            try {
                val chunks = tts.synthesizeStream(text, SynthesisOptions(voiceId = voiceId))
                chunks.collect { chunk ->
                    val samples = chunk.samples
                    if (samples.isEmpty()) return@collect
                    if (audioTrack == null) {
                        val created = createStreamingTrack(chunk.sampleRateHz)
                        if (created == null) {
                            failedBeforeAudio = true
                            return@collect
                        }
                        audioTrack = created
                        track = created
                        created.play()
                    }
                    val at = audioTrack ?: return@collect
                    val written = at.write(samples, 0, samples.size, AudioTrack.WRITE_BLOCKING)
                    if (written > 0) {
                        writtenSamples += written
                        wroteAny = true
                    }
                }
                val at = audioTrack
                if (at != null && writtenSamples > 0L && !failedBeforeAudio) {
                    // Let the buffered audio finish before reporting "done".
                    val deadline = SystemClock.elapsedRealtime() + 120_000L
                    while (at.playbackHeadPosition.toLong() < writtenSamples &&
                        SystemClock.elapsedRealtime() < deadline &&
                        gen == generation.get()
                    ) {
                        delay(20)
                    }
                }
                if (failedBeforeAudio && !wroteAny) {
                    if (gen == generation.get()) mainHandler.post { onFallback() }
                } else if (gen == generation.get()) {
                    mainHandler.post { onDone() }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.w(TAG, "Kokoro speak failed: ${t.message}")
                if (gen == generation.get()) {
                    if (wroteAny) {
                        mainHandler.post { onDone() }
                    } else {
                        mainHandler.post { onFallback() }
                    }
                }
            } finally {
                val at = audioTrack
                if (at != null) {
                    try {
                        at.stop()
                    } catch (_: Exception) {
                    }
                    try {
                        at.release()
                    } catch (_: Exception) {
                    }
                    if (track === at) track = null
                }
            }
        }
    }

    /** Stops speech and aborts generation immediately. */
    fun stop() {
        generation.incrementAndGet()
        val job = speakJob
        speakJob = null
        job?.cancel()
        try {
            engine?.cancel()
        } catch (_: Exception) {
        }
        val at = track
        track = null
        if (at != null) {
            try {
                at.pause()
                at.flush()
            } catch (_: Exception) {
            }
            try {
                at.release()
            } catch (_: Exception) {
            }
        }
    }

    fun shutdown() {
        stop()
        try {
            engine?.close()
        } catch (_: Exception) {
        }
        engine = null
        scope.cancel()
    }

    private fun createStreamingTrack(sampleRateHz: Int): AudioTrack? {
        val minBuffer = AudioTrack.getMinBufferSize(
            sampleRateHz,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_FLOAT
        )
        if (minBuffer <= 0) return null
        val bufferBytes = maxOf(minBuffer, sampleRateHz * Float.SIZE_BYTES / 2)
        val created = try {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                        .setSampleRate(sampleRateHz)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(bufferBytes)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } catch (t: Throwable) {
            Log.w(TAG, "AudioTrack create failed: ${t.message}")
            return null
        }
        if (created.state != AudioTrack.STATE_INITIALIZED) {
            created.release()
            return null
        }
        return created
    }

    private companion object {
        const val TAG = "KokoroTts"
    }
}

package com.speakly.app.speech

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.PlaybackParams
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
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger

/**
 * On-device neural voice: Kokoro-82M through MediaPipe Tasks Audio (LiteRT-LM bundle).
 *
 * The whole answer is generated into memory first, then played on one AudioTrack as a single
 * continuous run. Nothing is written to the speaker while the model is still working, so the
 * voice never runs dry between words. The price is a short wait before the first sound.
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
            // GPU first (faster synthesis, half the memory), CPU as a safe fallback.
            for (delegate in listOf(Delegate.GPU, Delegate.CPU)) {
                try {
                    val options = TextToSpeechOptions(
                        baseOptions = BaseOptions.builder()
                            .setModelAssetPath(modelFile.absolutePath)
                            .setDelegate(delegate)
                            .build(),
                        defaultVoiceId = KokoroVoices.all.first().id,
                        speakingRate = 1.0f,
                        // A smaller bucket means shorter text pieces, so a piece comes back sooner
                        // and the whole answer is ready with less waiting.
                        targetBucket = 32,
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
            var audioTrack: AudioTrack? = null
            var writtenSamples = 0L
            try {
                // Step 1: build the whole answer in memory. No sound yet.
                val pcm = PcmBuffer()
                tts.synthesizeStream(text, SynthesisOptions(voiceId = voiceId))
                    .takeWhile { gen == generation.get() }
                    .collect { chunk ->
                        val samples = chunk.samples
                        if (samples.isNotEmpty()) pcm.append(samples, chunk.sampleRateHz)
                    }
                if (gen != generation.get()) return@launch
                if (pcm.isEmpty()) {
                    mainHandler.post { onFallback() }
                    return@launch
                }

                // Step 2: one track, one continuous run from the first sample to the last.
                val created = createStreamingTrack(pcm.sampleRate)
                if (created == null) {
                    mainHandler.post { onFallback() }
                    return@launch
                }
                audioTrack = created
                track = created
                created.play()
                applyRate(created, rate)

                var offset = 0
                while (offset < pcm.size && gen == generation.get()) {
                    val want = minOf(WRITE_CHUNK, pcm.size - offset)
                    val written = pcm.writeTo(created, offset, want)
                    if (written <= 0) break
                    offset += written
                }
                writtenSamples = offset.toLong()
                if (gen != generation.get()) return@launch
                if (writtenSamples == 0L) {
                    mainHandler.post { onFallback() }
                    return@launch
                }

                // Let the buffered audio finish before reporting "done".
                val deadline = SystemClock.elapsedRealtime() + 180_000L
                while (gen == generation.get() &&
                    created.playbackHeadPosition.toLong() < writtenSamples &&
                    SystemClock.elapsedRealtime() < deadline
                ) {
                    delay(20)
                }
                if (gen == generation.get()) mainHandler.post { onDone() }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.w(TAG, "Kokoro speak failed: ${t.message}")
                if (gen == generation.get()) {
                    if (writtenSamples > 0L) {
                        mainHandler.post { onDone() }
                    } else {
                        mainHandler.post { onFallback() }
                    }
                }
            } finally {
                val at = audioTrack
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
                    if (track === at) track = null
                }
            }
        }
    }

    /** The speed setting moves the finished audio, so a faster voice never needs a new render. */
    private fun applyRate(audio: AudioTrack, rate: Float) {
        if (rate <= 0f || kotlin.math.abs(rate - 1f) < 0.02f) return
        try {
            audio.playbackParams = PlaybackParams().setSpeed(rate.coerceIn(0.5f, 1.5f))
        } catch (t: Throwable) {
            Log.w(TAG, "Playback rate $rate not applied: ${t.message}")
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
        // A whole second of audio in the buffer, so the track never runs dry mid-word.
        val bufferBytes = maxOf(minBuffer, sampleRateHz * Float.SIZE_BYTES)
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

    /** Growable mono float buffer that holds the full answer. */
    private class PcmBuffer {
        private var data = FloatArray(INITIAL_SAMPLES)
        var size = 0
            private set
        var sampleRate = 24_000
            private set

        fun isEmpty(): Boolean = size == 0

        fun append(samples: FloatArray, rate: Int) {
            if (size == 0 && rate > 0) sampleRate = rate
            if (size + samples.size > data.size) {
                var grown = data.size
                while (grown < size + samples.size) grown *= 2
                val next = FloatArray(grown)
                System.arraycopy(data, 0, next, 0, size)
                data = next
            }
            System.arraycopy(samples, 0, data, size, samples.size)
            size += samples.size
        }

        fun writeTo(audio: AudioTrack, offset: Int, count: Int): Int =
            audio.write(data, offset, count, AudioTrack.WRITE_BLOCKING)

        companion object {
            const val INITIAL_SAMPLES = 24_000 * 4
        }
    }

    private companion object {
        const val TAG = "KokoroTts"
        const val WRITE_CHUNK = 4096
    }
}

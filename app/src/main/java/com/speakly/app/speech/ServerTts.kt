package com.speakly.app.speech

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.PlaybackParams
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.speakly.app.ai.BackendConfig
import com.speakly.app.data.Accent
import com.speakly.app.data.VoiceGender
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicInteger

/** Picks the server voice for the accent and gender the learner chose. */
object ServerVoices {
    fun speaker(accent: Accent, gender: VoiceGender): String = when (accent) {
        Accent.US -> if (gender == VoiceGender.FEMALE) "luna" else "arcas"
        Accent.UK -> if (gender == VoiceGender.FEMALE) "asteria" else "draco"
    }
}

/**
 * The main voice: one sentence goes to the Speakly worker, which returns WAV audio.
 * The audio is played while it is still downloading, so the first sound comes in about a second.
 * When the server cannot answer, the caller falls back to the on-device voice.
 *
 * Every request reports exactly one end: [onStarted] once sound begins, then [onDone], or
 * [onFailed] when no sound could be played. A request that was replaced by a newer one reports
 * nothing, and it never closes the link of the newer request.
 */
class ServerTts {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val generation = AtomicInteger(0)

    /** The live request. Only its owner can close it. */
    private val connections = RequestSlot<HttpURLConnection>()

    @Volatile
    private var job: Job? = null

    @Volatile
    private var track: AudioTrack? = null

    /**
     * Starts speaking [text]. Returns false when the request cannot even start.
     * [onStarted] runs on the main thread when the first sound plays.
     * [onFailed] runs on the main thread when no sound could be played, so the caller can
     * use the on-device voice instead. [onDone] runs on the main thread after the last sound.
     */
    fun speak(
        text: String,
        speaker: String,
        rate: Float,
        onStarted: () -> Unit = {},
        onDone: () -> Unit,
        onFailed: () -> Unit
    ): Boolean {
        if (!BackendConfig.isConfigured()) return false
        stop()
        val gen = generation.get()
        job = scope.launch {
            var audio: AudioTrack? = null
            var conn: HttpURLConnection? = null
            var writtenSamples = 0L
            var started = false
            var reported = false

            fun began() {
                if (started || reported) return
                started = true
                if (gen == generation.get()) mainHandler.post { onStarted() }
            }

            fun failed() {
                if (reported) return
                reported = true
                if (gen == generation.get()) mainHandler.post { onFailed() }
            }

            fun finished() {
                if (reported) return
                reported = true
                if (gen == generation.get()) mainHandler.post { onDone() }
            }

            try {
                val opened = openStream(text, speaker, gen)
                if (opened == null) {
                    failed()
                    return@launch
                }
                conn = opened.connection
                val created = createTrack(opened.format) ?: run {
                    failed()
                    return@launch
                }
                audio = created
                track = created
                applyRate(created, rate)

                val staging = ByteArray(READ_CHUNK_BYTES + 1)
                val chunk = ByteArray(READ_CHUNK_BYTES)
                var carried = -1
                var playing = false
                while (gen == generation.get()) {
                    val read = opened.input.read(chunk)
                    if (read < 0) break
                    if (read == 0) continue
                    var length = read
                    if (carried >= 0) {
                        staging[0] = carried.toByte()
                        System.arraycopy(chunk, 0, staging, 1, length)
                        length += 1
                        carried = -1
                    } else {
                        System.arraycopy(chunk, 0, staging, 0, length)
                    }
                    // Play whole 16-bit samples only.
                    if (length % 2 != 0) {
                        carried = staging[length - 1].toInt() and 0xFF
                        length -= 1
                    }
                    if (length <= 0) continue
                    // A blocking write also gives backpressure: the download waits for the speaker.
                    val written = writePcm(created, staging, length)
                    if (written <= 0) break
                    writtenSamples += written.toLong()
                    if (!playing && writtenSamples * 2 >= PREBUFFER_SAMPLES) {
                        created.play()
                        playing = true
                        began()
                    }
                }
                if (gen != generation.get()) return@launch
                if (!playing && writtenSamples > 0L) {
                    created.play()
                    playing = true
                    began()
                }
                if (writtenSamples == 0L) {
                    failed()
                    return@launch
                }
                val deadline = SystemClock.elapsedRealtime() + 180_000L
                while (gen == generation.get() &&
                    created.playbackHeadPosition.toLong() < writtenSamples &&
                    SystemClock.elapsedRealtime() < deadline
                ) {
                    delay(20)
                }
                if (gen == generation.get()) finished()
            } catch (t: Throwable) {
                Log.w(TAG, "Server voice failed: ${t.message}")
                failed()
            } finally {
                if (audio != null) {
                    try {
                        audio.pause()
                        audio.flush()
                    } catch (_: Exception) {
                    }
                    try {
                        audio.release()
                    } catch (_: Exception) {
                    }
                    if (track === audio) track = null
                }
                // Close this request's link only. A newer request keeps its own link open.
                val own = conn
                if (own != null && connections.release(own)) {
                    try {
                        own.disconnect()
                    } catch (_: Exception) {
                    }
                }
            }
        }
        return true
    }

    fun stop() {
        generation.incrementAndGet()
        val running = job
        job = null
        running?.cancel()
        try {
            connections.clear()?.disconnect()
        } catch (_: Exception) {
        }
        val audio = track
        track = null
        if (audio != null) {
            try {
                audio.pause()
                audio.flush()
            } catch (_: Exception) {
            }
            try {
                audio.release()
            } catch (_: Exception) {
            }
        }
    }

    fun shutdown() {
        stop()
        scope.cancel()
    }

    private class Opened(
        val connection: HttpURLConnection,
        val input: InputStream,
        val format: WavFormat
    )

    /** Opens the request and returns the audio stream positioned at the first sample. */
    private fun openStream(text: String, speaker: String, gen: Int): Opened? {
        val payload = JSONObject()
            .put("text", text)
            .put("speaker", speaker)
            .toString()
            .toByteArray(Charsets.UTF_8)
        val conn = (URL(BackendConfig.ttsUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 8_000
            readTimeout = 20_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("x-speakly-token", BackendConfig.appToken)
        }
        // This request is the live one now. The request it replaced is closed for good.
        try {
            connections.take(conn)?.disconnect()
        } catch (_: Exception) {
        }
        try {
            conn.outputStream.use { it.write(payload) }
            val code = conn.responseCode
            if (gen != generation.get()) {
                connections.release(conn)
                conn.disconnect()
                return null
            }
            if (code !in 200..299) {
                Log.w(TAG, "Server voice answered $code")
                try {
                    conn.errorStream?.close()
                } catch (_: Exception) {
                }
                connections.release(conn)
                conn.disconnect()
                return null
            }
            val input = BufferedInputStream(conn.inputStream, 16 * 1024)
            val format = readWavFormat(input)
            if (format == null) {
                Log.w(TAG, "Server voice sent no WAV audio")
                try {
                    input.close()
                } catch (_: Exception) {
                }
                connections.release(conn)
                conn.disconnect()
                return null
            }
            return Opened(conn, input, format)
        } catch (t: Throwable) {
            Log.w(TAG, "Server voice request failed: ${t.message}")
            try {
                conn.disconnect()
            } catch (_: Exception) {
            }
            return null
        }
    }

    private fun createTrack(format: WavFormat): AudioTrack? {
        val minBuffer = AudioTrack.getMinBufferSize(
            format.sampleRate,
            if (format.channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuffer <= 0) return null
        val bytesPerSecond = format.sampleRate * format.channels * 2
        val bufferBytes = maxOf(minBuffer, bytesPerSecond)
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
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(format.sampleRate)
                        .setChannelMask(
                            if (format.channels == 1) {
                                AudioFormat.CHANNEL_OUT_MONO
                            } else {
                                AudioFormat.CHANNEL_OUT_STEREO
                            }
                        )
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

    /** Writes 16-bit samples. Returns the number of samples written, 0 when nothing was written. */
    private fun writePcm(track: AudioTrack, bytes: ByteArray, size: Int): Int {
        val samples = ShortArray(size / 2)
        var i = 0
        while (i + 1 < size) {
            samples[i / 2] = ((bytes[i + 1].toInt() shl 8) or (bytes[i].toInt() and 0xFF)).toShort()
            i += 2
        }
        if (samples.isEmpty()) return 0
        return track.write(samples, 0, samples.size, AudioTrack.WRITE_BLOCKING)
    }

    private fun applyRate(track: AudioTrack, rate: Float) {
        if (rate <= 0f || kotlin.math.abs(rate - 1f) < 0.02f) return
        try {
            track.playbackParams = PlaybackParams().setSpeed(rate.coerceIn(0.6f, 1.2f))
        } catch (t: Throwable) {
            Log.w(TAG, "Playback rate $rate not applied: ${t.message}")
        }
    }

    private data class WavFormat(val sampleRate: Int, val channels: Int)

    companion object {
        private const val TAG = "ServerTts"
        private const val READ_CHUNK_BYTES = 16 * 1024
        // Start playing after about a quarter of a second, so sound starts fast and never stops.
        private const val PREBUFFER_SAMPLES = 6_000L
        private const val DEFAULT_SAMPLE_RATE = 24_000

        /**
         * Skips the WAV header and stops at the first sample.
         * A server that sends raw PCM (no header) is played as 24 kHz mono.
         */
        private fun readWavFormat(input: InputStream): WavFormat? {
            val head = ByteArray(12)
            var filled = 0
            while (filled < head.size) {
                val read = input.read(head, filled, head.size - filled)
                if (read < 0) return null
                filled += read
            }
            val riff = String(head, 0, 4, Charsets.US_ASCII)
            val wave = String(head, 8, 4, Charsets.US_ASCII)
            if (riff != "RIFF" || wave != "WAVE") return null

            var sampleRate = DEFAULT_SAMPLE_RATE
            var channels = 1
            while (true) {
                val chunk = ByteArray(8)
                var read = 0
                while (read < 8) {
                    val n = input.read(chunk, read, 8 - read)
                    if (n < 0) return null
                    read += n
                }
                val id = String(chunk, 0, 4, Charsets.US_ASCII)
                val size = (chunk[4].toInt() and 0xFF) or
                    ((chunk[5].toInt() and 0xFF) shl 8) or
                    ((chunk[6].toInt() and 0xFF) shl 16) or
                    ((chunk[7].toInt() and 0xFF) shl 24)
                if (id == "data") return WavFormat(sampleRate, channels)
                if (size < 0 || size > 1_000_000) return null
                val body = ByteArray(size)
                read = 0
                while (read < size) {
                    val n = input.read(body, read, size - read)
                    if (n < 0) return null
                    read += n
                }
                if (id == "fmt " && size >= 16) {
                    channels = ((body[2].toInt() and 0xFF) or ((body[3].toInt() and 0xFF) shl 8))
                        .coerceIn(1, 2)
                    sampleRate = (body[4].toInt() and 0xFF) or
                        ((body[5].toInt() and 0xFF) shl 8) or
                        ((body[6].toInt() and 0xFF) shl 16) or
                        ((body[7].toInt() and 0xFF) shl 24)
                    if (sampleRate < 8_000 || sampleRate > 48_000) sampleRate = DEFAULT_SAMPLE_RATE
                }
                // Chunks start on an even byte.
                if (size % 2 != 0) input.read()
            }
        }
    }
}

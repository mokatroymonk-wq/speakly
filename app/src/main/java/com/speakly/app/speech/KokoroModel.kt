package com.speakly.app.speech

import android.content.Context
import android.os.Build
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * The Kokoro-82M on-device voice model (Apache-2.0, litert-community/Kokoro-82M).
 *
 * The official release APK carries the model inside its assets, so the voice is ready
 * from the first launch with no user step and no network. When the asset is missing
 * (for example a development build), the app downloads the same file silently.
 */
object KokoroModel {
    const val FILE_NAME = "kokoro_int8_gpu_fp16.litertlm"
    const val DISPLAY_SIZE = "295 ميجا"
    const val DOWNLOAD_URL =
        "https://huggingface.co/litert-community/Kokoro-82M/resolve/bf1c2405642aa310bd210205c22d3ae1abc253fb/kokoro_int8_gpu_fp16.litertlm"
    const val SHA256 = "1ef178b127ec48c737daf17eabb4cea5f6b3ffbc510aced270fe5c267bbeac52"
    const val SIZE_BYTES = 294_750_530L

    /** MediaPipe TTS runs on arm64 phones only. Other phones use Android TTS. */
    fun isDeviceSupported(): Boolean = try {
        Build.SUPPORTED_ABIS.any { it.equals("arm64-v8a", ignoreCase = true) }
    } catch (e: Exception) {
        false
    }

    fun modelFile(context: Context): File =
        File(context.applicationContext.filesDir, FILE_NAME)

    fun isInstalled(context: Context): Boolean {
        val file = modelFile(context)
        return file.isFile && file.length() == SIZE_BYTES
    }

    /** True when this APK carries the model in its assets. */
    fun hasBundledAsset(context: Context): Boolean = try {
        context.applicationContext.assets.open(FILE_NAME).use { true }
    } catch (e: Exception) {
        false
    }

    fun delete(context: Context): Boolean {
        val file = modelFile(context)
        return !file.exists() || file.delete()
    }

    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(1 shl 16)
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * Copies the model from the APK assets to app storage, so MediaPipe can open a real file.
     * Blocking call with progress (0..1). Returns true only for a complete, verified file.
     */
    fun copyBundled(
        context: Context,
        isCancelled: () -> Boolean = { false },
        onProgress: (Float) -> Unit = {}
    ): Boolean {
        val target = modelFile(context)
        if (target.isFile && target.length() == SIZE_BYTES) {
            onProgress(1f)
            return true
        }
        val part = File(target.parentFile, "$FILE_NAME.part")
        try {
            part.delete()
            context.applicationContext.assets.open(FILE_NAME).use { input ->
                FileOutputStream(part).use { out ->
                    val buffer = ByteArray(256 * 1024)
                    var written = 0L
                    var lastPct = -1
                    while (true) {
                        if (isCancelled()) {
                            part.delete()
                            return false
                        }
                        val read = input.read(buffer)
                        if (read < 0) break
                        out.write(buffer, 0, read)
                        written += read
                        val pct = ((written * 100) / SIZE_BYTES).toInt()
                        if (pct != lastPct) {
                            lastPct = pct
                            onProgress((written.toFloat() / SIZE_BYTES).coerceIn(0f, 1f))
                        }
                    }
                    out.flush()
                }
            }
            if (isCancelled() || part.length() != SIZE_BYTES) {
                part.delete()
                return false
            }
            if (!sha256(part).equals(SHA256, ignoreCase = true)) {
                part.delete()
                return false
            }
            if (target.exists()) target.delete()
            if (!part.renameTo(target)) {
                part.delete()
                return false
            }
            onProgress(1f)
            return true
        } catch (e: Exception) {
            try {
                part.delete()
            } catch (_: Exception) {
            }
            return false
        }
    }

    /**
     * Makes sure the model is on the device: it copies the bundled asset first,
     * and downloads the same file only when the APK does not carry it.
     */
    fun ensureAvailable(
        context: Context,
        isCancelled: () -> Boolean = { false },
        onProgress: (Float) -> Unit = {}
    ): Boolean {
        if (isInstalled(context)) {
            onProgress(1f)
            return true
        }
        if (hasBundledAsset(context)) {
            if (copyBundled(context, isCancelled, onProgress)) return true
        }
        return download(context, isCancelled, onProgress)
    }

    /**
     * Blocking download with progress (0..1) and cancellation.
     * Call from a background thread. Returns true only when the file is complete and verified.
     */
    fun download(
        context: Context,
        isCancelled: () -> Boolean = { false },
        onProgress: (Float) -> Unit = {}
    ): Boolean {
        val target = modelFile(context)
        if (target.isFile && target.length() == SIZE_BYTES) {
            onProgress(1f)
            return true
        }
        val part = File(target.parentFile, "$FILE_NAME.part")
        var conn: HttpURLConnection? = null
        try {
            part.delete()
            var url = URL(DOWNLOAD_URL)
            var hops = 0
            var response = 0
            while (hops <= 5) {
                val current = (url.openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 30_000
                    readTimeout = 60_000
                    setRequestProperty("User-Agent", "Speakly/0.3 (Android)")
                }
                conn = current
                response = current.responseCode
                if (response in 300..399) {
                    val location = current.getHeaderField("Location") ?: break
                    current.disconnect()
                    url = URL(location)
                    hops++
                    continue
                }
                break
            }
            val active = conn
            if (active == null || response != 200) return false
            val total = active.contentLengthLong.takeIf { it > 0L } ?: SIZE_BYTES
            active.inputStream.use { input ->
                FileOutputStream(part).use { out ->
                    val buffer = ByteArray(256 * 1024)
                    var written = 0L
                    var lastPct = -1
                    while (true) {
                        if (isCancelled()) {
                            part.delete()
                            return false
                        }
                        val read = input.read(buffer)
                        if (read < 0) break
                        out.write(buffer, 0, read)
                        written += read
                        val pct = ((written * 100) / total).toInt()
                        if (pct != lastPct) {
                            lastPct = pct
                            onProgress((written.toFloat() / total).coerceIn(0f, 1f))
                        }
                    }
                    out.flush()
                }
            }
            if (isCancelled()) {
                part.delete()
                return false
            }
            if (part.length() != SIZE_BYTES) {
                part.delete()
                return false
            }
            if (!sha256(part).equals(SHA256, ignoreCase = true)) {
                part.delete()
                return false
            }
            if (target.exists()) target.delete()
            if (!part.renameTo(target)) {
                part.delete()
                return false
            }
            onProgress(1f)
            return true
        } catch (e: Exception) {
            try {
                part.delete()
            } catch (_: Exception) {
            }
            return false
        } finally {
            try {
                conn?.disconnect()
            } catch (_: Exception) {
            }
        }
    }
}

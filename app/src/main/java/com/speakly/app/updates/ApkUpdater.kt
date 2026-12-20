package com.speakly.app.updates

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** What happened when the downloaded file was checked. */
sealed interface ApkCheck {
    data class Ok(val versionCode: Int, val versionName: String) : ApkCheck
    data object WrongPackage : ApkCheck
    data object OldVersion : ApkCheck
    data object WrongSignature : ApkCheck
    data object BadFile : ApkCheck
}

/**
 * Downloads a new APK and opens the Android installer. The learner confirms the install.
 * Before installing, the file is checked: same package, newer versionCode, same signature.
 */
object ApkUpdater {

    fun downloadDir(context: Context): File {
        val base = context.getExternalFilesDir(null) ?: context.filesDir
        return File(base, "updates").apply { mkdirs() }
    }

    /** The newest downloaded APK, if there is one. */
    fun latestDownload(context: Context): File? =
        downloadDir(context).listFiles()
            ?.filter { it.name.endsWith(".apk") }
            ?.maxByOrNull { it.lastModified() }

    /** Opens the Android installer on the newest downloaded APK. */
    fun installLatest(context: Context): Boolean {
        val file = latestDownload(context) ?: return false
        return install(context, file)
    }

    /**
     * Blocking download with progress and cancellation. Call it on a background thread.
     * Returns the APK file, or null when the download failed or was cancelled.
     */
    fun download(
        context: Context,
        info: UpdateInfo,
        isCancelled: () -> Boolean = { false },
        onProgress: (Int) -> Unit = {}
    ): File? {
        val dir = downloadDir(context)
        dir.listFiles()?.forEach { if (it.name.endsWith(".apk") || it.name.endsWith(".part")) it.delete() }
        val target = File(dir, "speakly-${info.versionName}.apk")
        val part = File(dir, "${target.name}.part")
        var connection: HttpURLConnection? = null
        try {
            var url = URL(info.apkUrl)
            var hops = 0
            var code = 0
            while (hops <= 5) {
                val current = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 20_000
                    readTimeout = 120_000
                    instanceFollowRedirects = false
                    setRequestProperty("User-Agent", "Speakly-Android")
                }
                connection = current
                code = current.responseCode
                if (code in 300..399) {
                    val location = current.getHeaderField("Location") ?: break
                    current.disconnect()
                    url = URL(location)
                    hops++
                    continue
                }
                break
            }
            val active = connection
            if (active == null || code != 200) return null
            val total = active.contentLengthLong
            var copied = 0L
            var lastPercent = -1
            active.inputStream.use { input ->
                part.outputStream().use { output ->
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
                        if (isCancelled()) {
                            part.delete()
                            return null
                        }
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        copied += read
                        if (total > 0) {
                            val percent = ((copied * 100) / total).toInt().coerceIn(0, 100)
                            if (percent != lastPercent) {
                                lastPercent = percent
                                onProgress(percent)
                            }
                        }
                    }
                    output.flush()
                }
            }
            if (isCancelled() || copied <= 0L) {
                part.delete()
                return null
            }
            if (!part.renameTo(target)) {
                part.delete()
                return null
            }
            onProgress(100)
            return target
        } catch (error: Throwable) {
            try {
                part.delete()
            } catch (_: Exception) {
            }
            return null
        } finally {
            try {
                connection?.disconnect()
            } catch (_: Exception) {
            }
        }
    }

    /** Checks package name, versionCode and signing certificate of the downloaded APK. */
    fun verify(context: Context, file: File): ApkCheck {
        val pm = context.packageManager
        val info = try {
            pm.getPackageArchiveInfo(file.absolutePath, PackageManager.GET_SIGNATURES)
        } catch (e: Exception) {
            null
        } ?: return ApkCheck.BadFile

        val packageName = info.packageName ?: return ApkCheck.BadFile
        if (packageName != context.packageName) return ApkCheck.WrongPackage

        val remoteCode = longVersionCode(info)
        val installed = try {
            pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
        } catch (e: Exception) {
            return ApkCheck.BadFile
        }
        if (remoteCode <= longVersionCode(installed)) return ApkCheck.OldVersion
        if (!sameSignature(appSignature(installed), apkSignature(info))) return ApkCheck.WrongSignature

        val name = info.versionName ?: "0"
        return ApkCheck.Ok(remoteCode, name)
    }

    /** True when the app needs the learner to allow "install unknown apps" first. */
    fun needsInstallPermission(context: Context): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()

    fun openInstallPermissionSettings(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(intent)
        } catch (_: Exception) {
        }
    }

    /** Opens the Android installer on the downloaded APK. */
    fun install(context: Context, file: File): Boolean {
        return try {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            false
        }
    }

    fun openReleasePage(context: Context) {
        try {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(UpdateConfig.releasesPageUrl))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Exception) {
        }
    }

    private fun longVersionCode(info: android.content.pm.PackageInfo): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode.toInt()
        } else {
            @Suppress("DEPRECATION")
            info.versionCode
        }

    @Suppress("DEPRECATION")
    private fun appSignature(info: android.content.pm.PackageInfo): Signature? =
        info.signatures?.firstOrNull()

    @Suppress("DEPRECATION")
    private fun apkSignature(info: android.content.pm.PackageInfo): Signature? =
        info.signatures?.firstOrNull()

    private fun sameSignature(a: Signature?, b: Signature?): Boolean {
        if (a == null || b == null) return false
        return MessageDigest.isEqual(a.toByteArray(), b.toByteArray())
    }
}

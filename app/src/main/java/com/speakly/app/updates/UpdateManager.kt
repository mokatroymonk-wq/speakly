package com.speakly.app.updates

import android.content.Context
import com.speakly.app.service.AppNotifications
import com.speakly.app.service.UpdateService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/** What the update flow is doing now. Screens read this one state. */
sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val info: UpdateInfo) : UpdateState
    data class Downloading(val info: UpdateInfo, val percent: Int) : UpdateState
    data class Ready(val info: UpdateInfo, val versionCode: Int) : UpdateState
    data class Failed(val message: String, val signatureMismatch: Boolean = false) : UpdateState
}

/**
 * App-wide update flow: check, download, verify, install.
 * The download runs in [UpdateService], so it keeps going when the screen is off.
 * The check runs once a day when the app opens, and stays silent without a network.
 */
object UpdateManager {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    private var pendingInfo: UpdateInfo? = null
    private val cancelDownload = AtomicBoolean(false)

    private const val PREFS = "speakly_updates"
    private const val KEY_LAST_CHECK = "last_check"

    fun checkQuietly(context: Context) {
        val app = context.applicationContext
        // A download finished earlier may still be waiting for the install button.
        restoreReady(app)
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val last = prefs.getLong(KEY_LAST_CHECK, 0L)
        val now = System.currentTimeMillis()
        if (!UpdateChecker.shouldCheck(last, now)) return
        // Save the time before the request, so a failed check does not retry every launch.
        prefs.edit().putLong(KEY_LAST_CHECK, now).apply()
        check(app)
    }

    fun checkNow(context: Context) {
        val app = context.applicationContext
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_LAST_CHECK, System.currentTimeMillis())
            .apply()
        check(app)
    }

    private fun check(app: Context) {
        if (_state.value is UpdateState.Downloading) return
        _state.value = UpdateState.Checking
        scope.launch {
            val info = UpdateChecker.fetchLatest()
            if (info == null) {
                // No network or no release: stay silent.
                _state.value = UpdateState.Idle
                return@launch
            }
            val pkg = try {
                app.packageManager.getPackageInfo(app.packageName, 0)
            } catch (e: Exception) {
                _state.value = UpdateState.Idle
                return@launch
            }
            val currentCode = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                pkg.longVersionCode.toInt()
            } else {
                @Suppress("DEPRECATION")
                pkg.versionCode
            }
            val currentName = pkg.versionName ?: "0"
            _state.value = if (UpdateChecker.isNewer(info.versionCode, info.versionName, currentCode, currentName)) {
                UpdateState.Available(info)
            } else {
                UpdateState.UpToDate
            }
        }
    }

    fun dismiss() {
        _state.value = UpdateState.Idle
    }

    /** Starts the download service. It continues with the screen off. */
    fun download(context: Context, info: UpdateInfo) {
        if (_state.value is UpdateState.Downloading) return
        val app = context.applicationContext
        pendingInfo = info
        cancelDownload.set(false)
        _state.value = UpdateState.Downloading(info, 0)
        UpdateService.start(app)
    }

    /**
     * The download itself, called from [UpdateService]. Blocking work.
     * Returns true when the file is downloaded and checked, so the install button can open it.
     */
    fun downloadHere(context: Context, onProgress: (Int) -> Unit): Boolean {
        val app = context.applicationContext
        val info = pendingInfo ?: return false
        val file = ApkUpdater.download(
            context = app,
            info = info,
            isCancelled = { cancelDownload.get() },
            onProgress = { percent ->
                val current = _state.value
                if (current is UpdateState.Downloading) {
                    _state.value = current.copy(percent = percent)
                }
                onProgress(percent)
            }
        )
        if (cancelDownload.get()) {
            _state.value = UpdateState.Idle
            return false
        }
        if (file == null) {
            _state.value = UpdateState.Failed(
                "التنزيل وقف قبل ما يخلص. جرّب تاني لما تكون الشبكة ثابتة."
            )
            return false
        }
        return when (val check = ApkUpdater.verify(app, file)) {
            is ApkCheck.Ok -> {
                _state.value = UpdateState.Ready(
                    info.copy(versionName = check.versionName),
                    check.versionCode
                )
                true
            }

            ApkCheck.WrongPackage -> {
                file.delete()
                _state.value = UpdateState.Failed("الملف اللي نزل مش النسخة الصحيحة، فمسحته. جرّب تاني.")
                false
            }

            ApkCheck.OldVersion -> {
                file.delete()
                _state.value = UpdateState.Failed("الملف اللي نزل قديم أو نفس نسختك، فمسحته. جرّب تاني.")
                false
            }

            ApkCheck.WrongSignature -> {
                file.delete()
                _state.value = UpdateState.Failed(
                    "التحديث معمول بتوقيع مختلف، فأندرويد مش هيقدر يسطّبه فوق النسخة الحالية. " +
                        "نزّل النسخة الجديدة من صفحة الإصدارات مرة واحدة، وبعد كده التحديث هيشتغل من جوه التطبيق.",
                    signatureMismatch = true
                )
                false
            }

            ApkCheck.BadFile -> {
                file.delete()
                _state.value = UpdateState.Failed("الملف اللي نزل مش سليم، فمسحته. جرّب تاني.")
                false
            }
        }
    }

    /** Stops the download and the update service. */
    fun cancel(context: Context) {
        cancelDownload.set(true)
        UpdateService.cancel(context.applicationContext)
        _state.value = UpdateState.Idle
    }

    /** Called by the update service when it starts to stop. */
    fun requestCancel() {
        cancelDownload.set(true)
    }

    fun isCancelled(): Boolean = cancelDownload.get()

    fun clearCancel() {
        cancelDownload.set(false)
    }

    fun markFailed() {
        if (cancelDownload.get()) return
        _state.value = UpdateState.Failed("التنزيل ما كمّلش. جرّب تاني.")
    }

    /** Opens the Android installer. Returns false when the install permission is still off. */
    fun install(context: Context): Boolean {
        val app = context.applicationContext
        if (ApkUpdater.needsInstallPermission(app)) {
            ApkUpdater.openInstallPermissionSettings(app)
            return false
        }
        return ApkUpdater.installLatest(app)
    }

    fun openReleasePage(context: Context) {
        ApkUpdater.openReleasePage(context.applicationContext)
    }

    /** After a restart: a downloaded file from an earlier run is still usable. */
    private fun restoreReady(context: Context) {
        if (_state.value is UpdateState.Downloading || _state.value is UpdateState.Ready) return
        val file = ApkUpdater.latestDownload(context) ?: return
        val check = ApkUpdater.verify(context, file)
        if (check is ApkCheck.Ok) {
            _state.value = UpdateState.Ready(
                UpdateInfo(versionName = check.versionName, versionCode = check.versionCode),
                check.versionCode
            )
            AppNotifications.showUpdateReady(context)
        }
    }
}

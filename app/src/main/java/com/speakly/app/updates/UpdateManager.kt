package com.speakly.app.updates

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
 * The check runs once a day when the app opens, and stays silent without a network.
 */
object UpdateManager {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    private var downloadJob: Job? = null
    private val cancelDownload = AtomicBoolean(false)

    private const val PREFS = "speakly_updates"
    private const val KEY_LAST_CHECK = "last_check"

    fun checkQuietly(context: Context) {
        val app = context.applicationContext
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

    fun download(context: Context, info: UpdateInfo) {
        val app = context.applicationContext
        if (downloadJob?.isActive == true) return
        cancelDownload.set(false)
        _state.value = UpdateState.Downloading(info, 0)
        downloadJob = scope.launch {
            val file = ApkUpdater.download(
                context = app,
                info = info,
                isCancelled = { cancelDownload.get() },
                onProgress = { percent ->
                    val current = _state.value
                    if (current is UpdateState.Downloading) {
                        _state.value = current.copy(percent = percent)
                    }
                }
            )
            if (cancelDownload.get()) {
                _state.value = UpdateState.Idle
                return@launch
            }
            if (file == null) {
                _state.value = UpdateState.Failed("التنزيل ما كمّلش. اتأكد من الإنترنت وجرّب تاني.")
                return@launch
            }
            when (val check = ApkUpdater.verify(app, file)) {
                is ApkCheck.Ok -> {
                    _state.value = UpdateState.Ready(info.copy(versionName = check.versionName), check.versionCode)
                }

                ApkCheck.WrongPackage -> {
                    file.delete()
                    _state.value = UpdateState.Failed("الملف اللي نزل مش النسخة الصحيحة، فمسحته. جرّب تاني.")
                }

                ApkCheck.OldVersion -> {
                    file.delete()
                    _state.value = UpdateState.Failed("الملف اللي نزل قديم أو نفس نسختك، فمسحته. جرّب تاني.")
                }

                ApkCheck.WrongSignature -> {
                    file.delete()
                    _state.value = UpdateState.Failed(
                        "التحديث معمول بتوقيع مختلف، فأندرويد مش هيقدر يسطّبه فوق النسخة الحالية. " +
                            "نزّل النسخة الجديدة من صفحة الإصدارات مرة واحدة، وبعد كده التحديث هيشتغل من جوه التطبيق.",
                        signatureMismatch = true
                    )
                }

                ApkCheck.BadFile -> {
                    file.delete()
                    _state.value = UpdateState.Failed("الملف اللي نزل مش سليم، فمسحته. جرّب تاني.")
                }
            }
        }
    }

    fun cancel() {
        cancelDownload.set(true)
        downloadJob?.cancel()
        _state.value = UpdateState.Idle
    }

    /** Opens the Android installer. Returns false when the install permission is still off. */
    fun install(context: Context): Boolean {
        val app = context.applicationContext
        if (ApkUpdater.needsInstallPermission(app)) {
            ApkUpdater.openInstallPermissionSettings(app)
            return false
        }
        val dir = ApkUpdater.downloadDir(app)
        val file = dir.listFiles()
            ?.filter { it.name.endsWith(".apk") }
            ?.maxByOrNull { it.lastModified() }
            ?: return false
        return ApkUpdater.install(app, file)
    }

    fun openReleasePage(context: Context) {
        ApkUpdater.openReleasePage(context.applicationContext)
    }
}

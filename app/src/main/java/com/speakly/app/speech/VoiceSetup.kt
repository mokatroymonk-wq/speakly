package com.speakly.app.speech

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/** Where the on-device voice is in its automatic setup. */
enum class VoiceSetupPhase { IDLE, PREPARING, READY, FAILED, UNSUPPORTED }

data class VoiceSetup(
    val phase: VoiceSetupPhase = VoiceSetupPhase.IDLE,
    val progress: Float = 0f,
    val fromBundle: Boolean = false
)

/**
 * Prepares the Kokoro voice with no user action.
 * The model is already inside the official APK, so this is only a fast copy to app storage.
 * If a build has no bundled model, the same file is downloaded silently.
 */
object VoiceSetupStatus {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(VoiceSetup())
    val state: StateFlow<VoiceSetup> = _state.asStateFlow()

    private val started = AtomicBoolean(false)

    fun start(context: Context) {
        val app = context.applicationContext
        if (!started.compareAndSet(false, true)) return
        if (!KokoroModel.isDeviceSupported()) {
            _state.value = VoiceSetup(VoiceSetupPhase.UNSUPPORTED)
            return
        }
        if (KokoroModel.isInstalled(app)) {
            _state.value = VoiceSetup(VoiceSetupPhase.READY, 1f)
            return
        }
        val bundled = KokoroModel.hasBundledAsset(app)
        _state.value = VoiceSetup(VoiceSetupPhase.PREPARING, 0f, bundled)
        scope.launch {
            var lastPercent = -1
            val ok = KokoroModel.ensureAvailable(
                context = app,
                onProgress = { value ->
                    val percent = (value * 100).toInt()
                    if (percent != lastPercent) {
                        lastPercent = percent
                        _state.value = VoiceSetup(
                            phase = VoiceSetupPhase.PREPARING,
                            progress = value.coerceIn(0f, 1f),
                            fromBundle = bundled
                        )
                    }
                }
            )
            _state.value = if (ok) {
                VoiceSetup(VoiceSetupPhase.READY, 1f, bundled)
            } else {
                VoiceSetup(VoiceSetupPhase.FAILED, 0f, bundled)
            }
        }
    }

    /** Lets the app try again from settings after a failed setup. */
    fun retry(context: Context) {
        started.set(false)
        _state.value = VoiceSetup()
        start(context)
    }
}

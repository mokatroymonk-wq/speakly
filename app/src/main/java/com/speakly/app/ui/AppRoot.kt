package com.speakly.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.speakly.app.data.AppRepository
import com.speakly.app.data.SessionRecord
import com.speakly.app.speech.VoiceSetupStatus
import com.speakly.app.ui.chat.ChatScreen
import com.speakly.app.ui.home.HomeScreen
import com.speakly.app.ui.onboarding.OnboardingScreen
import com.speakly.app.ui.settings.SettingsScreen
import com.speakly.app.ui.summary.SessionSummaryScreen
import com.speakly.app.ui.update.UpdateDialogs
import com.speakly.app.updates.UpdateManager

/** The screen the app shows. The name is kept so the app returns to the same place. */
private object ScreenName {
    const val ONBOARDING = "onboarding"
    const val HOME = "home"
    const val CHAT = "chat"
    const val SETTINGS = "settings"
    const val SUMMARY = "summary"
}

@Composable
fun SpeaklyRoot() {
    val context = LocalContext.current
    val repo = remember { AppRepository.get(context) }
    val viewModelOwner = LocalViewModelStoreOwner.current

    // rememberSaveable: locking the screen or turning the phone does not send the learner home.
    var screen by rememberSaveable {
        mutableStateOf(
            if (repo.loadProfile()?.placementDone == true) ScreenName.HOME else ScreenName.ONBOARDING
        )
    }
    var refreshKey by rememberSaveable { mutableIntStateOf(0) }
    var chatKey by rememberSaveable { mutableIntStateOf(0) }
    var summaryRecord by remember { mutableStateOf<SessionRecord?>(null) }
    var summaryFromChat by rememberSaveable { mutableStateOf(true) }

    // No user action: prepare the on-device voice and look for a newer release.
    LaunchedEffect(Unit) {
        VoiceSetupStatus.start(context)
        UpdateManager.checkQuietly(context)
    }

    fun openHome() {
        viewModelOwner?.viewModelStore?.clear()
        refreshKey++
        summaryRecord = null
        screen = ScreenName.HOME
    }

    fun openChat() {
        viewModelOwner?.viewModelStore?.clear()
        chatKey++
        summaryRecord = null
        screen = ScreenName.CHAT
    }

    // A summary cannot be rebuilt after the app was closed for a long time: go home instead.
    if (screen == ScreenName.SUMMARY && summaryRecord == null) {
        screen = ScreenName.HOME
    }

    BackHandler(enabled = screen == ScreenName.SETTINGS || (screen == ScreenName.SUMMARY && !summaryFromChat)) {
        if (screen == ScreenName.SUMMARY) {
            openHome()
        } else {
            screen = if (repo.loadProfile()?.placementDone == true) ScreenName.HOME else ScreenName.ONBOARDING
            refreshKey++
        }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(modifier = Modifier.fillMaxSize()) {
            when (screen) {
                ScreenName.ONBOARDING -> OnboardingScreen(
                    repo = repo,
                    onFinished = { openHome() },
                    onOpenSettings = {
                        viewModelOwner?.viewModelStore?.clear()
                        screen = ScreenName.SETTINGS
                    }
                )

                ScreenName.HOME -> HomeScreen(
                    repo = repo,
                    refreshKey = refreshKey,
                    onStartChat = { openChat() },
                    onSettings = {
                        viewModelOwner?.viewModelStore?.clear()
                        screen = ScreenName.SETTINGS
                    },
                    onOpenSession = { record ->
                        summaryRecord = record
                        summaryFromChat = false
                        screen = ScreenName.SUMMARY
                    }
                )

                ScreenName.CHAT -> ChatScreen(
                    sessionKey = chatKey,
                    onExit = { openHome() },
                    onSessionEnded = { record ->
                        viewModelOwner?.viewModelStore?.clear()
                        refreshKey++
                        summaryRecord = record
                        summaryFromChat = true
                        screen = ScreenName.SUMMARY
                    },
                    onOpenSettings = {
                        viewModelOwner?.viewModelStore?.clear()
                        screen = ScreenName.SETTINGS
                    }
                )

                ScreenName.SETTINGS -> SettingsScreen(
                    repo = repo,
                    onBack = {
                        if (repo.loadProfile()?.placementDone == true) openHome() else {
                            refreshKey++
                            screen = ScreenName.ONBOARDING
                        }
                    }
                )

                ScreenName.SUMMARY -> {
                    val record = summaryRecord
                    if (record != null) {
                        SessionSummaryScreen(
                            record = record,
                            repo = repo,
                            fromChat = summaryFromChat,
                            onHome = { openHome() },
                            onNewChat = { openChat() }
                        )
                    }
                }
            }
            UpdateDialogs()
        }
    }
}

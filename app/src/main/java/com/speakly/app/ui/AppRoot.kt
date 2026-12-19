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

private sealed interface Screen {
    data object Onboarding : Screen
    data object Home : Screen
    data object Chat : Screen
    data object Settings : Screen
    data class Summary(val record: SessionRecord, val fromChat: Boolean) : Screen
}

@Composable
fun SpeaklyRoot() {
    val context = LocalContext.current
    val repo = remember { AppRepository.get(context) }
    val viewModelOwner = LocalViewModelStoreOwner.current

    var screen by remember {
        mutableStateOf<Screen>(
            if (repo.loadProfile()?.placementDone == true) Screen.Home else Screen.Onboarding
        )
    }
    var refreshKey by remember { mutableIntStateOf(0) }
    var chatKey by remember { mutableIntStateOf(0) }

    // No user action: prepare the on-device voice and look for a newer release.
    LaunchedEffect(Unit) {
        VoiceSetupStatus.start(context)
        UpdateManager.checkQuietly(context)
    }

    fun openHome() {
        viewModelOwner?.viewModelStore?.clear()
        refreshKey++
        screen = Screen.Home
    }

    fun openChat() {
        viewModelOwner?.viewModelStore?.clear()
        chatKey++
        screen = Screen.Chat
    }

    BackHandler(enabled = screen is Screen.Settings || (screen is Screen.Summary && !(screen as Screen.Summary).fromChat)) {
        if (screen is Screen.Summary) {
            openHome()
        } else {
            screen = if (repo.loadProfile()?.placementDone == true) Screen.Home else Screen.Onboarding
            refreshKey++
        }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(modifier = Modifier.fillMaxSize()) {
            when (val current = screen) {
                Screen.Onboarding -> OnboardingScreen(
                    repo = repo,
                    onFinished = { openHome() },
                    onOpenSettings = {
                        viewModelOwner?.viewModelStore?.clear()
                        screen = Screen.Settings
                    }
                )

                Screen.Home -> HomeScreen(
                    repo = repo,
                    refreshKey = refreshKey,
                    onStartChat = { openChat() },
                    onSettings = {
                        viewModelOwner?.viewModelStore?.clear()
                        screen = Screen.Settings
                    },
                    onOpenSession = { record -> screen = Screen.Summary(record, fromChat = false) }
                )

                Screen.Chat -> ChatScreen(
                    sessionKey = chatKey,
                    onExit = { openHome() },
                    onSessionEnded = { record ->
                        viewModelOwner?.viewModelStore?.clear()
                        refreshKey++
                        screen = Screen.Summary(record, fromChat = true)
                    },
                    onOpenSettings = {
                        viewModelOwner?.viewModelStore?.clear()
                        screen = Screen.Settings
                    }
                )

                Screen.Settings -> SettingsScreen(
                    repo = repo,
                    onBack = {
                        if (repo.loadProfile()?.placementDone == true) openHome() else {
                            refreshKey++
                            screen = Screen.Onboarding
                        }
                    }
                )

                is Screen.Summary -> SessionSummaryScreen(
                    record = current.record,
                    repo = repo,
                    fromChat = current.fromChat,
                    onHome = { openHome() },
                    onNewChat = { openChat() }
                )
            }
            UpdateDialogs()
        }
    }
}

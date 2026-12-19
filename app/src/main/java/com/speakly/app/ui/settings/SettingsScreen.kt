package com.speakly.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.speakly.app.data.AppRepository
import com.speakly.app.data.AppSettings
import com.speakly.app.domain.ErrorMessages
import com.speakly.app.speech.KokoroFallback
import com.speakly.app.speech.KokoroModel
import com.speakly.app.speech.KokoroVoices
import com.speakly.app.speech.TtsManager
import com.speakly.app.speech.VoiceSelector
import com.speakly.app.speech.VoiceSetupPhase
import com.speakly.app.speech.VoiceSetupStatus
import com.speakly.app.ui.components.SectionCard
import com.speakly.app.ui.update.UpdateSection
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(repo: AppRepository, onBack: () -> Unit) {
    val context = LocalContext.current
    val tts = remember { TtsManager(context) }
    var ttsReady by remember { mutableStateOf(false) }
    var testMessage by remember { mutableStateOf<String?>(null) }
    var testIsError by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        tts.init { ttsReady = true }
        onDispose { tts.shutdown() }
    }

    var settings by remember { mutableStateOf(repo.loadSettings()) }
    var versionTaps by remember { mutableIntStateOf(0) }
    var showKeyEntry by remember { mutableStateOf(false) }
    var keyInput by remember { mutableStateOf("") }
    var keyMessage by remember { mutableStateOf<String?>(null) }
    val voiceSetup by VoiceSetupStatus.state.collectAsState()
    var exactVoice by remember { mutableStateOf(true) }

    LaunchedEffect(ttsReady, settings.accent, settings.voiceGender, voiceSetup.phase) {
        if (ttsReady && voiceSetup.phase != VoiceSetupPhase.READY) {
            val voices = tts.availableVoices()
            exactVoice = voices.isEmpty() ||
                VoiceSelector.hasExactMatch(voices, settings.accent, settings.voiceGender)
        } else {
            exactVoice = true
        }
    }

    fun update(newSettings: AppSettings) {
        settings = newSettings
        repo.saveSettings(newSettings)
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("الإعدادات", fontWeight = FontWeight.Bold) },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            SectionCard {
                Text("الصوت", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "الصوت الأساسي Kokoro: صوت إنجليزي طبيعي على الجهاز، والشغل كله أوفلاين بعد أول تحضير.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))

                when (voiceSetup.phase) {
                    VoiceSetupPhase.READY -> Text(
                        text = "صوت Kokoro جاهز ✓",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary
                    )

                    VoiceSetupPhase.PREPARING -> {
                        Text(
                            text = "بنجهّز صوت Kokoro… ${(voiceSetup.progress * 100).roundToInt()}٪ " +
                                "(أول مرة بس)",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Spacer(Modifier.height(6.dp))
                        LinearProgressIndicator(
                            progress = { voiceSetup.progress },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(8.dp))
                        )
                    }

                    VoiceSetupPhase.UNSUPPORTED -> Text(
                        text = "جهازك مش مدعوم لصوت Kokoro (محتاج معالج 64-bit)، فهيشتغل صوت أندرويد.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    VoiceSetupPhase.FAILED -> {
                        Text(
                            text = "تحضير صوت Kokoro ما كمّلش، فهنستخدم صوت أندرويد. اتأكد من الإنترنت واضغط «حاول تاني».",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                        TextButton(onClick = { VoiceSetupStatus.retry(context) }) {
                            Text("حاول تاني")
                        }
                    }

                    VoiceSetupPhase.IDLE -> Text(
                        text = "بنجهّز الصوت…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Spacer(Modifier.height(14.dp))
                Text("الصوت المختار", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(6.dp))
                KokoroVoices.all.chunked(2).forEach { pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        pair.forEach { voice ->
                            val selected = settings.accent == voice.accent &&
                                settings.voiceGender == voice.gender
                            ChoiceChip(
                                selected = selected,
                                label = voice.labelAr,
                                onClick = {
                                    update(
                                        settings.copy(
                                            accent = voice.accent,
                                            voiceGender = voice.gender
                                        )
                                    )
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(8.dp))
                }
                Text(
                    text = "لو الصوت ده مش متاح على الجهاز، هنستخدم أقرب صوت متاح تلقائيًا.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "سرعة الكلام: ${String.format(Locale.US, "%.2f", settings.speechRate)}×",
                    style = MaterialTheme.typography.labelLarge
                )
                Slider(
                    value = settings.speechRate,
                    onValueChange = {
                        update(settings.copy(speechRate = (it * 20).roundToInt() / 20f))
                    },
                    valueRange = 0.6f..1.2f,
                    steps = 11
                )
                if (!exactVoice) {
                    Text(
                        text = "جهازك مش فيه الصوت المطلوب بالظبط، فهستخدم أقرب صوت متاح.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                    Spacer(Modifier.height(6.dp))
                }
                OutlinedButton(
                    onClick = {
                        tts.init { ttsReady = true }
                        testMessage = null
                        val accent = settings.accent
                        val gender = settings.voiceGender
                        val rate = settings.speechRate
                        tts.speak(
                            text = "Hello! This is how I sound. Let's practice English together.",
                            accent = accent,
                            gender = gender,
                            rate = rate,
                            onDone = {},
                            onUnavailable = {
                                testMessage = ErrorMessages.TTS_UNAVAILABLE
                                testIsError = true
                            },
                            onFallback = { reason ->
                                testMessage = when (reason) {
                                    KokoroFallback.NOT_DOWNLOADED -> ErrorMessages.KOKORO_PREPARING
                                    KokoroFallback.UNSUPPORTED -> ErrorMessages.KOKORO_UNSUPPORTED
                                    KokoroFallback.FAILED -> ErrorMessages.KOKORO_FAILED
                                }
                                testIsError = false
                            }
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp)
                ) {
                    Text("تجربة الصوت")
                }
                testMessage?.let { message ->
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (testIsError) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.secondary
                        }
                    )
                }
            }

            UpdateSection()

            SectionCard {
                Text("عن التطبيق", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Text(
                    modifier = Modifier.clickable {
                        versionTaps++
                        if (versionTaps >= 5) showKeyEntry = true
                    },
                    text = "Speakly — نسخة 0.3 (تجربة شخصية).\n" +
                        "بياناتك محفوظة على جهازك بس. التطبيق بيتكلم مع Google Gemini بس. " +
                        "الكلام بيتفهم بخدمة التعرف على الكلام في أندرويد، والردود بتتقرأ بصوت Kokoro المفتوح (رخصة Apache 2.0) على الجهاز، " +
                        "أو بصوت أندرويد لو الجهاز مش مدعوم. حجم موديل الصوت حوالي ${KokoroModel.DISPLAY_SIZE}، وهو جوه التطبيق.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "التطبيق بيتأكد من التحديثات لوحده، وبيعرض «تحديث» لما تنزل نسخة جديدة.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                // Hidden escape hatch for a build without a built-in key. Normal builds never show it.
                if (!repo.hasApiKey() && showKeyEntry) {
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = keyInput,
                        onValueChange = { keyInput = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("مفتاح للتجربة") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        shape = RoundedCornerShape(14.dp)
                    )
                    TextButton(onClick = {
                        val saved = repo.saveApiKey(keyInput.trim())
                        keyMessage = if (saved && repo.hasApiKey()) "تم حفظ المفتاح على الجهاز." else "مش قادر أحفظ المفتاح."
                        if (saved) keyInput = ""
                    }) {
                        Text("حفظ")
                    }
                    keyMessage?.let { message ->
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun ChoiceChip(
    selected: Boolean,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val background = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.surfaceVariant
    }
    val foreground = if (selected) {
        MaterialTheme.colorScheme.onPrimary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(background)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = foreground,
            fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp,
            textAlign = TextAlign.Center
        )
    }
}

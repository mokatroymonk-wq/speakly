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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.speakly.app.ai.GeminiException
import com.speakly.app.ai.GeminiService
import com.speakly.app.data.Accent
import com.speakly.app.data.AppRepository
import com.speakly.app.data.AppSettings
import com.speakly.app.data.VoiceGender
import com.speakly.app.domain.ErrorMessages
import com.speakly.app.speech.TtsManager
import com.speakly.app.speech.VoiceSelector
import com.speakly.app.ui.components.SectionCard
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(repo: AppRepository, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current

    val tts = remember { TtsManager(context) }
    var ttsReady by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        tts.init { ttsReady = true }
        onDispose { tts.shutdown() }
    }

    var settings by remember { mutableStateOf(repo.loadSettings()) }
    var hasKey by remember { mutableStateOf(repo.hasApiKey()) }
    var keyInput by remember { mutableStateOf("") }
    var showKey by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var messageIsError by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var exactVoice by remember { mutableStateOf(true) }

    LaunchedEffect(ttsReady, settings.accent, settings.voiceGender) {
        if (ttsReady) {
            val voices = tts.availableVoices()
            exactVoice = voices.isEmpty() ||
                VoiceSelector.hasExactMatch(voices, settings.accent, settings.voiceGender)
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
                Text("مفتاح Gemini", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(
                    text = if (hasKey) {
                        "المفتاح متخزن مشفّر على جهازك ✓"
                    } else {
                        "مفيش مفتاح محفوظ دلوقتي"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (hasKey) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = keyInput,
                    onValueChange = { keyInput = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("الصق المفتاح هنا") },
                    singleLine = true,
                    visualTransformation = if (showKey) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    trailingIcon = {
                        TextButton(onClick = { showKey = !showKey }) {
                            Text(if (showKey) "إخفاء" else "إظهار", fontSize = 12.sp)
                        }
                    },
                    shape = RoundedCornerShape(14.dp)
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            val trimmed = keyInput.trim()
                            if (trimmed.isEmpty()) {
                                message = "الصق المفتاح الأول."
                                messageIsError = true
                            } else {
                                val saved = repo.saveApiKey(trimmed)
                                hasKey = repo.hasApiKey()
                                if (saved && hasKey) {
                                    keyInput = ""
                                    message = "تم حفظ المفتاح مشفّر على جهازك ✓"
                                    messageIsError = false
                                } else {
                                    message = "مش قادر أحفظ المفتاح على الجهاز ده. جرّب تاني."
                                    messageIsError = true
                                }
                            }
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(18.dp)
                    ) {
                        Text("حفظ المفتاح")
                    }
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                testing = true
                                message = null
                                try {
                                    val service = GeminiService { repo.apiKey() }
                                    service.generate(
                                        "You are a connection test. Always answer with JSON.",
                                        emptyList(),
                                        "Return {\"ok\": true}"
                                    )
                                    message = "المفتاح شغال ✓"
                                    messageIsError = false
                                } catch (e: GeminiException) {
                                    message = ErrorMessages.messageFor(e.kind)
                                    messageIsError = true
                                } catch (e: Exception) {
                                    message = ErrorMessages.UNKNOWN
                                    messageIsError = true
                                } finally {
                                    testing = false
                                }
                            }
                        },
                        enabled = !testing && hasKey,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(18.dp)
                    ) {
                        if (testing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp
                            )
                        } else {
                            Text("اختبار المفتاح")
                        }
                    }
                }
                message?.let { text ->
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = text,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (messageIsError) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.primary
                        }
                    )
                }
                if (hasKey) {
                    TextButton(onClick = {
                        repo.clearApiKey()
                        hasKey = false
                        keyInput = ""
                        message = "تم مسح المفتاح من الجهاز."
                        messageIsError = false
                    }) {
                        Text("مسح المفتاح")
                    }
                }
            }

            SectionCard {
                Text("إزاي تجيب مفتاح Gemini المجاني؟", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                val steps = listOf(
                    "1. افتح موقع Google AI Studio من المتصفح على الموبايل أو الكمبيوتر.",
                    "2. سجّل دخول بحساب Google بتاعك.",
                    "3. اضغط Create API key، واختار مشروع (أو Create API key in new project).",
                    "4. انسخ المفتاح (بيبدأ بـ AIza...).",
                    "5. ارجع هنا، الصقه في الخانة اللي فوق، واضغط «حفظ المفتاح»."
                )
                steps.forEach { step ->
                    Text(
                        text = step,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(vertical = 3.dp)
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "المفتاح بيتخزن مشفّر على موبايلك بس، ومش بيتبعت لأي مكان غير Google. لو خلصت الحصة المجانية، التطبيق هيقولك بهدوء.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                TextButton(onClick = {
                    try {
                        uriHandler.openUri("https://aistudio.google.com/apikey")
                    } catch (e: Exception) {
                        message = "مش قادر أفتح المتصفح. افتح الرابط: aistudio.google.com/apikey"
                        messageIsError = false
                    }
                }) {
                    Text("افتح موقع المفتاح")
                }
            }

            SectionCard {
                Text("الصوت", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(10.dp))
                Text("نوع الصوت", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    VoiceGender.entries.forEach { gender ->
                        ChoiceChip(
                            selected = settings.voiceGender == gender,
                            label = gender.labelAr,
                            onClick = { update(settings.copy(voiceGender = gender)) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text("اللهجة", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Accent.entries.forEach { accent ->
                        ChoiceChip(
                            selected = settings.accent == accent,
                            label = "لهجة ${accent.labelAr}",
                            onClick = { update(settings.copy(accent = accent)) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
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
                        tts.speak(
                            text = "Hello! This is how I sound. Let's practice English together.",
                            accent = settings.accent,
                            gender = settings.voiceGender,
                            rate = settings.speechRate,
                            onDone = {},
                            onUnavailable = {
                                message = ErrorMessages.TTS_UNAVAILABLE
                                messageIsError = true
                            }
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp)
                ) {
                    Text("تجربة الصوت")
                }
            }

            SectionCard {
                Text("عن التطبيق", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Speakly — نسخة 0.1 (تجربة شخصية).\nبياناتك ومفتاحك محفوظين على جهازك بس. التطبيق بيكلم Google Gemini بس، وباقي الكلام بيتفهم ويتقرأ من خدمات أندرويد المجانية على جهازك.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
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

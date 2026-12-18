package com.speakly.app.ui.onboarding

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.speakly.app.ai.GeminiService
import com.speakly.app.ai.PlacementEvaluation
import com.speakly.app.ai.PromptBuilder
import com.speakly.app.ai.ResponseParser
import com.speakly.app.data.AppRepository
import com.speakly.app.data.SelfLevel
import com.speakly.app.data.UserProfile
import com.speakly.app.domain.ErrorMessages
import com.speakly.app.domain.PlacementTest
import com.speakly.app.domain.SpeechConfidence
import com.speakly.app.speech.SpeechRecognizerManager
import com.speakly.app.speech.TtsManager
import com.speakly.app.ui.components.LtrText
import com.speakly.app.ui.components.SectionCard
import kotlinx.coroutines.launch

private enum class OnboardingStep { WELCOME, SELF_LEVEL, PLACEMENT_INTRO, PLACEMENT_TEST, EVALUATING, RESULT }

/** Short spoken encouragements after each placement answer. */
private val encouragements = listOf("Great job!", "Nice!", "Good answer!", "Well done!", "Perfect!")

@Composable
fun OnboardingScreen(
    repo: AppRepository,
    onFinished: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val recognizer = remember { SpeechRecognizerManager(context) }
    val tts = remember { TtsManager(context) }
    DisposableEffect(Unit) {
        tts.init()
        onDispose {
            tts.shutdown()
            recognizer.destroy()
        }
    }

    var step by remember { mutableStateOf(OnboardingStep.WELCOME) }
    var selfLevel by remember { mutableStateOf(SelfLevel.BEGINNER) }
    var answers by remember { mutableStateOf(List(PlacementTest.questions.size) { "" }) }
    var index by remember { mutableIntStateOf(0) }
    var listening by remember { mutableStateOf(false) }
    var partial by remember { mutableStateOf("") }
    var micNotice by remember { mutableStateOf<String?>(null) }
    var evaluation by remember { mutableStateOf<PlacementEvaluation?>(null) }
    var evaluatedByAi by remember { mutableStateOf(false) }
    var hasKey by remember { mutableStateOf(repo.hasApiKey()) }

    fun startListening() {
        tts.stop()
        micNotice = null
        partial = ""
        listening = true
        recognizer.start(repo.loadSettings().accent)
    }

    fun speakEnglish(text: String, onDone: () -> Unit = {}) {
        val settings = repo.loadSettings()
        tts.speak(
            text = text,
            accent = settings.accent,
            gender = settings.voiceGender,
            rate = settings.speechRate,
            onDone = onDone,
            onUnavailable = { onDone() },
            onFallback = { onDone() }
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startListening()
        } else {
            listening = false
            micNotice = ErrorMessages.MIC_PERMISSION
        }
    }

    fun onMicClick() {
        if (listening) {
            recognizer.stop()
            return
        }
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) startListening() else permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }

    SideEffect {
        recognizer.onPartial = { text -> partial = text }
        recognizer.onResult = { result ->
            listening = false
            partial = ""
            // Unclear speech is never accepted or evaluated: ask the learner to repeat.
            val assessment = SpeechConfidence.assess(
                text = result.text,
                confidence = result.confidence,
                alternatives = result.alternatives,
                fromVoice = true,
                firstSession = false
            )
            if (assessment.unclear) {
                micNotice = ErrorMessages.SPEECH_UNCLEAR
            } else {
                micNotice = null
                answers = answers.toMutableList().also { if (index in it.indices) it[index] = result.text }
                speakEnglish(encouragements[index % encouragements.size])
            }
        }
        recognizer.onFailure = { failure ->
            listening = false
            partial = ""
            micNotice = failure.messageAr
        }
    }

    // Read each placement question out loud (Kokoro when available, Android TTS otherwise).
    LaunchedEffect(step, index) {
        if (step == OnboardingStep.PLACEMENT_TEST && answers[index].isBlank()) {
            speakEnglish(PlacementTest.questions[index].promptEn)
        }
    }

    fun finishEvaluation() {
        recognizer.cancel()
        tts.stop()
        listening = false
        micNotice = null
        step = OnboardingStep.EVALUATING
        scope.launch {
            val pairs = PlacementTest.questions.mapIndexed { i, q -> q to answers[i] }
            var result: PlacementEvaluation? = null
            var byAi = false
            if (!repo.apiKey().isNullOrBlank()) {
                try {
                    val service = GeminiService { repo.apiKey() }
                    val raw = service.generate(
                        PromptBuilder.placementEvalPrompt(pairs, selfLevel),
                        emptyList(),
                        "Evaluate the answers now."
                    )
                    result = ResponseParser.parsePlacement(raw)
                    byAi = true
                } catch (e: Exception) {
                    result = null
                }
            }
            if (result == null) {
                result = PlacementEvaluation(
                    cefr = PlacementTest.estimateLevel(answers, selfLevel),
                    summaryAr = ""
                )
            }
            evaluatedByAi = byAi
            evaluation = result
            val actual = result.cefr
            repo.saveProfile(
                UserProfile(
                    language = "en",
                    selfLevel = selfLevel,
                    placementDone = true,
                    cefrLevel = actual,
                    startLevel = PlacementTest.startLevelFor(actual),
                    placementSummaryAr = result.summaryAr,
                    createdAt = System.currentTimeMillis()
                )
            )
            step = OnboardingStep.RESULT
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 22.dp, vertical = 18.dp)
    ) {
        when (step) {
            OnboardingStep.WELCOME -> WelcomeStep(onContinue = { step = OnboardingStep.SELF_LEVEL })

            OnboardingStep.SELF_LEVEL -> {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("مستواك إيه دلوقتي؟", style = MaterialTheme.typography.headlineMedium)
                    Text(
                        text = "اختار اللي يقرب منك، وبعدين اختبار قصير بالصوت هيحدد مستواك الحقيقي.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(4.dp))
                    SelfLevel.entries.forEach { level ->
                        SelectableCard(
                            title = level.labelAr,
                            subtitle = level.hintAr,
                            selected = selfLevel == level,
                            onClick = { selfLevel = level }
                        )
                    }
                }
                Button(
                    onClick = { step = OnboardingStep.PLACEMENT_INTRO },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(58.dp),
                    shape = RoundedCornerShape(22.dp)
                ) {
                    Text("كمّل", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                }
            }

            OnboardingStep.PLACEMENT_INTRO -> {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Text("اختبار سريع بالصوت", style = MaterialTheme.typography.headlineMedium)
                    SectionCard {
                        Text(
                            text = "6 أسئلة بسيطة، حوالي دقيقتين. هسألك بالإنجليزي، وترد بصوتك.",
                            style = MaterialTheme.typography.bodyLarge
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "متقلقش من الغلط. ده مش امتحان، ده بس عشان أعرف أبدأ معاك منين.",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    SectionCard {
                        Text(
                            text = if (hasKey) {
                                "مفتاح Gemini متظبط، فالتقييم هيبقى أدق."
                            } else {
                                "مش هحتاج مفتاح Gemini في الاختبار ده. التقييم هيكون تقدير سريع من إجاباتك، وتقدر تضيف المفتاح بعدين من الإعدادات."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        text = "هطلب منك إذن الميكروفون أول ما تضغط «ابدأ الاختبار».",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Button(
                    onClick = {
                        index = 0
                        micNotice = null
                        step = OnboardingStep.PLACEMENT_TEST
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(58.dp),
                    shape = RoundedCornerShape(22.dp)
                ) {
                    Text("ابدأ الاختبار", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                }
            }

            OnboardingStep.PLACEMENT_TEST -> {
                val question = PlacementTest.questions[index]
                val answer = answers[index]
                Column(Modifier.fillMaxSize()) {
                    LinearProgressIndicator(
                        progress = { (index + 1f) / PlacementTest.questions.size },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(8.dp)),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.primaryContainer
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "سؤال ${index + 1} من ${PlacementTest.questions.size}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(14.dp))
                    LtrText(
                        text = question.promptEn,
                        style = MaterialTheme.typography.titleLarge
                    )
                    TextButton(
                        onClick = { speakEnglish(question.promptEn) },
                        contentPadding = PaddingValues(horizontal = 0.dp, vertical = 4.dp)
                    ) {
                        Text("🔊 اسمع السؤال تاني")
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = question.promptAr,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(18.dp))

                    if (answer.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(Modifier.padding(14.dp)) {
                                Text(
                                    text = "إجابتك:",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                Spacer(Modifier.height(4.dp))
                                LtrText(
                                    text = answer,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }
                    } else if (listening) {
                        Text(
                            text = "بسمعك… اتكلم براحتك.",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        if (partial.isNotBlank()) {
                            Spacer(Modifier.height(6.dp))
                            LtrText(
                                text = partial,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        Text(
                            text = "اضغط على الميكروفون واتكلم بالإنجليزي. لو مش عارف، تقدر تتخطى السؤال.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    micNotice?.let { notice ->
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = notice,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }

                    Spacer(Modifier.weight(1f))
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier
                                .size(76.dp)
                                .clip(CircleShape)
                                .background(
                                    if (listening) {
                                        MaterialTheme.colorScheme.secondary
                                    } else {
                                        MaterialTheme.colorScheme.primary
                                    }
                                )
                                .clickable { onMicClick() },
                            contentAlignment = Alignment.Center
                        ) {
                            Text("🎤", fontSize = 30.sp)
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = when {
                                listening -> "خلصت؟ اضغط تاني"
                                answer.isNotBlank() -> "أعد الإجابة"
                                else -> "اضغط وتكلم"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(
                            onClick = {
                                listening = false
                                recognizer.cancel()
                                tts.stop()
                                micNotice = null
                                partial = ""
                                if (index == PlacementTest.questions.lastIndex) {
                                    finishEvaluation()
                                } else {
                                    index++
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(54.dp),
                            shape = RoundedCornerShape(20.dp)
                        ) {
                            Text("تخطي")
                        }
                        Button(
                            onClick = {
                                if (index == PlacementTest.questions.lastIndex) {
                                    finishEvaluation()
                                } else {
                                    listening = false
                                    recognizer.cancel()
                                    tts.stop()
                                    micNotice = null
                                    partial = ""
                                    index++
                                }
                            },
                            enabled = answer.isNotBlank(),
                            modifier = Modifier
                                .weight(1f)
                                .height(54.dp),
                            shape = RoundedCornerShape(20.dp)
                        ) {
                            Text(if (index == PlacementTest.questions.lastIndex) "خلص الاختبار" else "التالي")
                        }
                    }
                }
            }

            OnboardingStep.EVALUATING -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = 80.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                    Text("بقيّم مستواك…", style = MaterialTheme.typography.titleLarge)
                    Text(
                        text = "استنى لحظة، بقرأ إجاباتك.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            OnboardingStep.RESULT -> {
                val result = evaluation ?: PlacementEvaluation(com.speakly.app.data.CefrLevel.A1, "")
                val start = PlacementTest.startLevelFor(result.cefr)
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("نتيجة الاختبار", style = MaterialTheme.typography.headlineMedium)
                    SectionCard {
                        Text(
                            text = "مستواك الحقيقي",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = result.cefr.labelAr,
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        if (result.summaryAr.isNotBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(result.summaryAr, style = MaterialTheme.typography.bodyLarge)
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = PlacementTest.resultTextAr(result.cefr, start),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (!evaluatedByAi) {
                        Text(
                            text = "التقييم ده تقدير سريع من إجاباتك. لو ضفت مفتاح Gemini المجاني في الإعدادات، التقييم هيبقى أدق.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (!hasKey) {
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "خطوة أخيرة: مفتاح Gemini المجاني",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                                Text(
                                    text = "عشان أبدأ أتكلم معاك، محتاج مفتاح Gemini المجاني. الخطوات بسيطة وموجودة في الإعدادات.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                                Button(
                                    onClick = {
                                        hasKey = repo.hasApiKey()
                                        onOpenSettings()
                                    },
                                    shape = RoundedCornerShape(18.dp)
                                ) {
                                    Text("افتح الإعدادات")
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = onFinished,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(58.dp),
                    shape = RoundedCornerShape(22.dp)
                ) {
                    Text(
                        text = if (hasKey) "يلا نبدأ" else "كمّل، هضيف المفتاح بعدين",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun WelcomeStep(onContinue: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Spacer(Modifier.height(24.dp))
        Text(
            text = "Speakly",
            style = MaterialTheme.typography.headlineMedium.copy(fontSize = 40.sp),
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "اتكلم إنجليزي… وهتتعلمه.",
            style = MaterialTheme.typography.titleLarge
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "رفيق محادثة بيتكلم معاك بالصوت، ويصحح لك بلطف. من غير دروس ولا قوائم طويلة.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(28.dp))
        Text("اللغة الهدف", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(10.dp))
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "الإنجليزية",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Text(
                        text = "British / American English",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
                Icon(
                    Icons.Default.Check,
                    contentDescription = "مختارة",
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = "لغات تانية هتتضاف قريب.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.weight(1f))
        Button(
            onClick = onContinue,
            modifier = Modifier
                .fillMaxWidth()
                .height(58.dp),
            shape = RoundedCornerShape(22.dp)
        ) {
            Text("يلا نبدأ", fontSize = 18.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun SelectableCard(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val background = if (selected) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surface
    }
    val border = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
    }
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = background,
        border = androidx.compose.foundation.BorderStroke(if (selected) 2.dp else 1.dp, border),
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleLarge)
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (selected) {
                Icon(
                    Icons.Default.Check,
                    contentDescription = "مختار",
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

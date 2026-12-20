package com.speakly.app.ui.chat

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.speakly.app.ai.ChatReply
import com.speakly.app.ai.GeminiException
import com.speakly.app.ai.GeminiService
import com.speakly.app.ai.LiveWordFactory
import com.speakly.app.ai.NewWord
import com.speakly.app.ai.PromptBuilder
import com.speakly.app.ai.ResponseParser
import com.speakly.app.ai.SessionFactory
import com.speakly.app.ai.SessionSummary
import com.speakly.app.ai.StreamingReply
import com.speakly.app.data.AppRepository
import com.speakly.app.data.AppSettings
import com.speakly.app.data.ChatTurn
import com.speakly.app.data.LiveWord
import com.speakly.app.data.MistakeNote
import com.speakly.app.data.SessionMode
import com.speakly.app.data.SessionRecord
import com.speakly.app.data.UserProfile
import com.speakly.app.domain.CorrectionGuard
import com.speakly.app.domain.ErrorMessages
import com.speakly.app.domain.GeminiErrorKind
import com.speakly.app.domain.LiveWords
import com.speakly.app.domain.MistakeTags
import com.speakly.app.domain.SpeechConfidence
import com.speakly.app.speech.KokoroFallback
import com.speakly.app.speech.SpeechRecognizerManager
import com.speakly.app.speech.TtsManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class ChatRole { USER, ASSISTANT, ERROR }

data class UiMessage(
    val id: Long,
    val role: ChatRole,
    val text: String,
    val arabicHint: String = "",
    val correction: String = "",
    val correctionNoteAr: String = "",
    val correctionTag: String = "",
    val correctionDismissed: Boolean = false,
    /** The learner line this reply answers (used when a correction is dismissed). */
    val repliedToUserText: String = "",
    /** Live Words keys that this reply added for the first time. */
    val addedNewWordKeys: List<String> = emptyList(),
    val newWords: List<NewWord> = emptyList(),
    val retryText: String? = null,
    val includeInHistory: Boolean = true
)

enum class ChatPhase { IDLE, LISTENING, THINKING, SPEAKING, SUMMARIZING }

data class ChatUiState(
    val messages: List<UiMessage> = emptyList(),
    val phase: ChatPhase = ChatPhase.IDLE,
    val mode: SessionMode = SessionMode.NORMAL,
    val partialText: String = "",
    val notice: String? = null,
    /** A key is never needed now: the proxy holds it. Always false. */
    val keyMissing: Boolean = false,
    val speakingMs: Long = 0L,
    val turns: Int = 0,
    val sessionDone: SessionRecord? = null,
    val closedWithoutSession: Boolean = false,
    val micAvailable: Boolean = true,
    /** Recognized text waiting for the learner to confirm it is what they said. */
    val pendingSpeech: String? = null
)

class ChatViewModel(application: Application) : ViewModel() {

    private val repo = AppRepository.get(application)
    private val gemini = GeminiService()
    private val tts = TtsManager(application)
    private val recognizer = SpeechRecognizerManager(application)

    private val _state = MutableStateFlow(ChatUiState())
    val state: StateFlow<ChatUiState> = _state.asStateFlow()

    private var started = false
    private var sessionStartedAt = 0L
    private var listenStartedAt = 0L
    private var profile = UserProfile()
    private var settings = AppSettings()
    private var dueWordsAtStart: List<LiveWord> = emptyList()
    private val sessionNotes = LinkedHashMap<String, MistakeNote>()
    private val sessionNewWords = LinkedHashMap<String, NewWord>()
    private val dismissedLines = LinkedHashSet<String>()
    private var isFirstSession = false
    private var kokoroNoticeShown = false
    private var nextId = 1L

    // The reply as it arrives: the text is shown at once and spoken sentence by sentence.
    private var liveReplyText = ""
    private var liveMessageId = 0L
    private var speechBuffer = ""
    private val speechQueue = ArrayDeque<String>()
    private var speechRunning = false
    private var speechStartedForReply = false
    // A newer question makes the answer of an older one useless.
    private var replyGeneration = 0

    init {
        tts.init()
        recognizer.onPartial = { text -> _state.update { it.copy(partialText = text) } }
        recognizer.onResult = { result -> handleSpeechResult(result) }
        recognizer.onFailure = { failure -> handleSpeechFailure(failure) }
    }

    fun startSession() {
        if (started) return
        started = true
        profile = repo.loadProfile() ?: UserProfile()
        settings = repo.loadSettings()
        sessionStartedAt = System.currentTimeMillis()
        dueWordsAtStart = LiveWords.due(repo.loadWords(), sessionStartedAt, 8)
        isFirstSession = repo.loadSessions().isEmpty()
        _state.update { it.copy(micAvailable = recognizer.isAvailable()) }
        val greeting = "Hi! I'm Speakly. Let's have a quick chat. How are you today?"
        _state.update {
            it.copy(
                messages = it.messages + UiMessage(
                    id = nextId++,
                    role = ChatRole.ASSISTANT,
                    text = greeting,
                    includeInHistory = false
                )
            )
        }
        speak(greeting)
    }

    fun setMode(mode: SessionMode) {
        val phase = _state.value.phase
        if (phase == ChatPhase.THINKING || phase == ChatPhase.SUMMARIZING) return
        _state.update { it.copy(mode = mode) }
    }

    fun onMicTap() {
        when (_state.value.phase) {
            ChatPhase.SPEAKING -> stopSpeaking()
            ChatPhase.LISTENING -> recognizer.stop()
            ChatPhase.IDLE -> startListening()
            ChatPhase.THINKING, ChatPhase.SUMMARIZING -> Unit
        }
    }

    fun startListening() {
        if (!recognizer.isAvailable()) {
            _state.update {
                it.copy(
                    micAvailable = false,
                    notice = ErrorMessages.MIC_UNAVAILABLE
                )
            }
            return
        }
        stopSpeech()
        listenStartedAt = SystemClock.elapsedRealtime()
        _state.update {
            it.copy(
                phase = ChatPhase.LISTENING,
                partialText = "",
                notice = null,
                pendingSpeech = null
            )
        }
        recognizer.start(settings.accent)
    }

    fun onPermissionDenied() {
        _state.update { it.copy(phase = ChatPhase.IDLE, notice = ErrorMessages.MIC_PERMISSION) }
    }

    fun stopSpeaking() {
        stopSpeech()
        _state.update { if (it.phase == ChatPhase.SPEAKING) it.copy(phase = ChatPhase.IDLE) else it }
    }

    fun dismissNotice() {
        _state.update { it.copy(notice = null) }
    }

    /** The learner confirmed that the recognized sentence is what they said. */
    fun confirmPendingSpeech() {
        val text = _state.value.pendingSpeech?.trim().orEmpty()
        if (text.isEmpty()) {
            _state.update { it.copy(pendingSpeech = null) }
            return
        }
        _state.update { it.copy(pendingSpeech = null, notice = null) }
        submitUserText(text)
    }

    /** The learner says the recognized sentence is not what they said. Nothing is sent or corrected. */
    fun rejectPendingSpeech() {
        _state.update {
            it.copy(pendingSpeech = null, notice = ErrorMessages.REPEAT_PROMPT)
        }
    }

    fun submitUserText(raw: String) {
        val text = raw.trim()
        if (text.isEmpty()) return
        val phase = _state.value.phase
        if (phase == ChatPhase.THINKING || phase == ChatPhase.SUMMARIZING) return
        stopSpeech()
        _state.update {
            it.copy(
                phase = ChatPhase.THINKING,
                partialText = "",
                notice = null,
                pendingSpeech = null,
                turns = it.turns + 1,
                messages = it.messages + UiMessage(
                    id = nextId++,
                    role = ChatRole.USER,
                    text = text
                )
            )
        }
        requestReply(text)
    }

    fun retry(retryText: String) {
        val phase = _state.value.phase
        if (phase == ChatPhase.THINKING || phase == ChatPhase.SUMMARIZING) return
        _state.update { current ->
            current.copy(messages = current.messages.filterNot { it.role == ChatRole.ERROR && it.retryText == retryText })
        }
        requestReply(retryText)
    }

    /**
     * The learner pressed "الفهم غلط / ده مش كلامي" on a correction.
     * The correction is removed, its note leaves the session, and the Live Words it added are removed.
     * The session continues normally.
     */
    fun dismissCorrection(messageId: Long) {
        val msg = _state.value.messages.firstOrNull { it.id == messageId } ?: return
        if (msg.correction.isBlank() && msg.correctionTag.isBlank()) return
        val said = msg.repliedToUserText.trim()
        val noteAr = msg.correctionNoteAr.ifEmpty { msg.correction }
        if (msg.correctionTag.isNotBlank()) {
            val current = sessionNotes[msg.correctionTag]
            if (current != null && current.noteAr == noteAr) sessionNotes.remove(msg.correctionTag)
        }
        if (said.isNotEmpty()) {
            dismissedLines.add(said)
            val normalized = SpeechConfidence.normalize(said)
            val iterator = sessionNotes.entries.iterator()
            while (iterator.hasNext()) {
                val note = iterator.next().value
                if (note.said.isNotBlank() && SpeechConfidence.normalize(note.said) == normalized) {
                    iterator.remove()
                }
            }
        }
        if (msg.addedNewWordKeys.isNotEmpty()) {
            val keys = msg.addedNewWordKeys.map { it.trim().lowercase() }.toSet()
            repo.saveWords(repo.loadWords().filterNot { it.word.trim().lowercase() in keys })
            for (key in keys) sessionNewWords.remove(key)
        }
        _state.update { state ->
            state.copy(
                messages = state.messages.map {
                    if (it.id == messageId) {
                        it.copy(
                            correction = "",
                            correctionNoteAr = "",
                            correctionTag = "",
                            correctionDismissed = true
                        )
                    } else {
                        it
                    }
                }
            )
        }
    }

    fun endSession() {
        val snapshot = _state.value
        if (snapshot.phase == ChatPhase.SUMMARIZING) return
        if (snapshot.turns == 0) {
            stopSpeech()
            recognizer.cancel()
            _state.update { it.copy(closedWithoutSession = true) }
            return
        }
        stopSpeech()
        recognizer.cancel()
        _state.update { it.copy(phase = ChatPhase.SUMMARIZING, notice = null) }
        viewModelScope.launch {
            val endedAt = System.currentTimeMillis()
            val current = _state.value
            val transcript = current.messages
                .filter { it.includeInHistory && (it.role == ChatRole.USER || it.role == ChatRole.ASSISTANT) }
                .map { ChatTurn(if (it.role == ChatRole.USER) "user" else "model", it.text) }
            val mode = current.mode
            val dismissed = dismissedLines.toList()

            var summary: SessionSummary? = null
            try {
                val raw = gemini.generate(
                    PromptBuilder.summaryPrompt(mode, profile, transcript, dismissed),
                    emptyList(),
                    "Write the end-of-session feedback now."
                )
                val parsed = ResponseParser.parseSummary(raw)
                summary = parsed.copy(
                    notes = CorrectionGuard.filterSummaryNotes(parsed.notes, dismissed),
                    newWords = parsed.newWords.filterNot { word ->
                        dismissed.any { said -> CorrectionGuard.isWordLinkedToSentence(word.word, said) }
                    }
                )
            } catch (e: Exception) {
                summary = null
            }
            if (summary == null) {
                summary = ResponseParser.fallbackSummary(
                    CorrectionGuard.filterSummaryNotes(sessionNotes.values.toList(), dismissed),
                    sessionNewWords.values.filterNot { word ->
                        dismissed.any { said -> CorrectionGuard.isWordLinkedToSentence(word.word, said) }
                    },
                    current.turns
                )
            }

            val record = SessionFactory.build(
                id = "s-$sessionStartedAt",
                startedAt = sessionStartedAt,
                endedAt = endedAt,
                mode = mode,
                speakingMs = current.speakingMs,
                turns = current.turns,
                summary = summary,
                transcript = transcript,
                now = endedAt
            )
            repo.addSession(record)

            val extraWords = summary.newWords.map { LiveWordFactory.create(it, endedAt) }
            if (extraWords.isNotEmpty()) {
                repo.saveWords(LiveWords.merge(repo.loadWords(), extraWords, endedAt))
            }
            if (dueWordsAtStart.isNotEmpty()) {
                repo.saveWords(
                    LiveWords.markReviewed(repo.loadWords(), dueWordsAtStart.map { it.word }, endedAt)
                )
            }
            _state.update { it.copy(phase = ChatPhase.IDLE, sessionDone = record) }
        }
    }

    override fun onCleared() {
        tts.shutdown()
        recognizer.destroy()
        super.onCleared()
    }

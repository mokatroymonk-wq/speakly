package com.speakly.app.ui.chat

import android.app.Application
import android.os.Handler
import android.os.Looper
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
import com.speakly.app.speech.SpeechQueue
import com.speakly.app.speech.SpeechRecognizerManager
import com.speakly.app.speech.TtsManager
import com.speakly.app.service.SessionService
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

private const val SPEECH_PIECE_CHARS = 180
// A sentence that reports nothing back gets this long, then the next one plays anyway.
private const val SPEECH_STALL_MS = 45_000L

class ChatViewModel(application: Application) : ViewModel() {

    private val repo = AppRepository.get(application)
    private val appContext = application.applicationContext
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
    private var speechNoticeShown = false
    private var nextId = 1L

    // The reply as it arrives: the text is shown at once and spoken sentence by sentence.
    private var liveReplyText = ""
    private var liveMessageId = 0L
    private var speechBuffer = ""
    private val speech = SpeechQueue()
    private val speechHandler = Handler(Looper.getMainLooper())
    private var speechWatchdog: Runnable? = null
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
        // The conversation stays alive while the screen is off.
        SessionService.start(appContext)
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

    /** The same sentence is sent again, with the same history. Nothing new is added to the chat. */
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
            SessionService.stop(appContext)
            _state.update { it.copy(closedWithoutSession = true) }
            return
        }
        stopSpeech()
        recognizer.cancel()
        SessionService.stop(appContext)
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
        SessionService.stop(appContext)
        tts.shutdown()
        recognizer.destroy()
        super.onCleared()
    }

    private fun handleSpeechResult(result: SpeechRecognizerManager.SpeechResult) {
        val elapsed = (SystemClock.elapsedRealtime() - listenStartedAt).coerceAtLeast(0L)
        val assessment = SpeechConfidence.assess(
            text = result.text,
            confidence = result.confidence,
            alternatives = result.alternatives,
            fromVoice = true,
            firstSession = isFirstSession
        )
        if (assessment.unclear) {
            _state.update {
                it.copy(
                    phase = ChatPhase.IDLE,
                    partialText = "",
                    pendingSpeech = null,
                    notice = ErrorMessages.SPEECH_UNCLEAR,
                    speakingMs = it.speakingMs + elapsed
                )
            }
            return
        }
        if (assessment.needsConfirm) {
            _state.update {
                it.copy(
                    phase = ChatPhase.IDLE,
                    partialText = "",
                    pendingSpeech = result.text,
                    notice = ErrorMessages.CONFIRM_SPEECH_HINT,
                    speakingMs = it.speakingMs + elapsed
                )
            }
            return
        }
        _state.update {
            it.copy(
                phase = ChatPhase.IDLE,
                partialText = "",
                pendingSpeech = null,
                notice = null,
                speakingMs = it.speakingMs + elapsed
            )
        }
        submitUserText(result.text)
    }

    private fun handleSpeechFailure(failure: SpeechRecognizerManager.Failure) {
        _state.update {
            it.copy(phase = ChatPhase.IDLE, partialText = "", notice = failure.messageAr)
        }
    }

    private fun requestReply(text: String) {
        _state.update { it.copy(phase = ChatPhase.THINKING) }
        viewModelScope.launch {
            val history = _state.value.messages
                .filter { it.includeInHistory && (it.role == ChatRole.USER || it.role == ChatRole.ASSISTANT) }
                .dropLast(1)
                .map { ChatTurn(if (it.role == ChatRole.USER) "user" else "model", it.text) }
                // A short memory keeps every request small and fast. The reply needs the last
                // few lines, not the whole chat.
                .takeLast(12)
            val mode = _state.value.mode
            val systemPrompt = PromptBuilder.chatSystemPrompt(
                profile = profile,
                mode = mode,
                dueWords = dueWordsAtStart,
                recentSessions = repo.loadSessions().takeLast(5),
                now = System.currentTimeMillis()
            )
            startReplyStream()
            val gen = ++replyGeneration
            val raw = StringBuilder()
            var failure: GeminiException? = null
            try {
                gemini.streamChat(systemPrompt, history, text).collect { piece ->
                    if (gen != replyGeneration) return@collect
                    raw.append(piece)
                    onReplyPiece(raw.toString())
                }
            } catch (e: GeminiException) {
                failure = e
            } catch (e: Exception) {
                failure = GeminiException(GeminiErrorKind.NETWORK)
            }
            if (gen != replyGeneration) return@launch
            // A full answer that already arrived is used even when the link broke after it.
            if (raw.isNotEmpty() && finishReply(raw.toString(), mode, text)) return@launch
            finishWithFallback(
                gen = gen,
                systemPrompt = systemPrompt,
                history = history,
                userText = text,
                first = failure ?: GeminiException(GeminiErrorKind.BAD_RESPONSE)
            )
        }
    }

    /**
     * The streaming answer failed. Ask once more in the other way before an error is shown,
     * so one busy model does not stop the conversation.
     */
    private suspend fun finishWithFallback(
        gen: Int,
        systemPrompt: String,
        history: List<ChatTurn>,
        userText: String,
        first: GeminiException
    ) {
        var failure = first
        val second = try {
            gemini.generate(systemPrompt, history, userText)
        } catch (e: GeminiException) {
            // The second answer failed too. Its reason is the more useful one.
            failure = e
            null
        } catch (e: Exception) {
            null
        }
        if (gen != replyGeneration) return
        val reply = second?.let { text ->
            try {
                ResponseParser.parseChatReply(text)
            } catch (e: Exception) {
                null
            }
        }
        if (reply != null && reply.reply.isNotBlank()) {
            removeLiveReply()
            applyPlainReply(reply.reply, userText)
            speak(reply.reply)
            return
        }
        removeLiveReply()
        showError(failure, userText)
    }

    private fun startReplyStream() {
        liveReplyText = ""
        liveMessageId = 0L
        speechBuffer = ""
        speechStartedForReply = false
    }

    /** Shows the reply text as it arrives and speaks each finished sentence at once. */
    private fun onReplyPiece(raw: String) {
        val shown = StreamingReply.replySoFar(raw)
        if (shown.length <= liveReplyText.length) return
        val fresh = shown.substring(liveReplyText.length)
        liveReplyText = shown
        showLiveReply(shown)
        speechBuffer += fresh
        val (ready, rest) = StreamingReply.takeSentences(speechBuffer)
        speechBuffer = rest
        for (sentence in ready) queueSpeech(sentence)
    }

    private fun showLiveReply(text: String) {
        val currentId = liveMessageId
        if (currentId == 0L) {
            val newId = nextId++
            liveMessageId = newId
            _state.update {
                it.copy(
                    messages = it.messages + UiMessage(
                        id = newId,
                        role = ChatRole.ASSISTANT,
                        text = text
                    )
                )
            }
            return
        }
        _state.update { state ->
            state.copy(
                messages = state.messages.map {
                    if (it.id == currentId) it.copy(text = text) else it
                }
            )
        }
    }

    /**
     * The stream is done. The JSON is read for the correction and the new words, the last
     * sentence is spoken, and the message is finished.
     * Returns false when nothing usable arrived, so the caller can ask again.
     */
    private fun finishReply(raw: String, mode: SessionMode, userText: String): Boolean {
        val reply = try {
            ResponseParser.parseChatReply(raw)
        } catch (e: Exception) {
            null
        }
        if (reply != null && reply.reply.isNotBlank()) {
            applyReply(reply, mode, userText)
        } else if (liveReplyText.isNotBlank()) {
            applyPlainReply(liveReplyText.trim(), userText)
        } else {
            // Nothing usable arrived: the caller asks again in the other way.
            return false
        }
        val tail = speechBuffer.trim()
        speechBuffer = ""
        if (tail.isNotEmpty()) queueSpeech(tail)
        if (!speechStartedForReply) {
            val fallback = if (reply != null && reply.reply.isNotBlank()) reply.reply else liveReplyText
            queueSpeech(fallback)
        }
        return true
    }

    private fun removeLiveReply() {
        val currentId = liveMessageId
        liveMessageId = 0L
        if (currentId == 0L) return
        _state.update { state ->
            state.copy(messages = state.messages.filterNot { it.id == currentId })
        }
    }

    private fun applyPlainReply(text: String, userText: String) {
        val currentId = liveMessageId
        if (currentId != 0L) {
            _state.update { state ->
                state.copy(
                    messages = state.messages.map {
                        if (it.id == currentId) it.copy(text = text, repliedToUserText = userText) else it
                    }
                )
            }
            return
        }
        _state.update {
            it.copy(
                messages = it.messages + UiMessage(
                    id = nextId++,
                    role = ChatRole.ASSISTANT,
                    text = text,
                    repliedToUserText = userText
                )
            )
        }
    }

    private fun applyReply(reply: ChatReply, mode: SessionMode, userText: String) {
        val now = System.currentTimeMillis()
        val existingWords = repo.loadWords()
        val existingKeys = existingWords.map { it.word.trim().lowercase() }.toSet()
        val addedKeys = if (reply.newWords.isNotEmpty()) {
            val incoming = reply.newWords.map { LiveWordFactory.create(it, now) }
            repo.saveWords(LiveWords.merge(existingWords, incoming, now))
            for (word in reply.newWords) {
                sessionNewWords.putIfAbsent(word.word.lowercase(), word)
            }
            CorrectionGuard.keysAddedByReply(reply.newWords.map { it.word }, existingKeys)
        } else {
            emptyList()
        }
        val showCorrection = mode == SessionMode.NORMAL && reply.correctionCertain && reply.correction.isNotBlank()
        val noteAr = reply.correctionNoteAr.ifEmpty { reply.correction }
        if (showCorrection && reply.mistakeTag != MistakeTags.NONE) {
            sessionNotes[reply.mistakeTag] = MistakeNote(
                tag = reply.mistakeTag,
                titleAr = MistakeTags.titleFor(reply.mistakeTag),
                noteAr = noteAr,
                said = userText,
                better = reply.correction
            )
        }
        val currentId = liveMessageId
        _state.update { state ->
            if (currentId != 0L) {
                state.copy(
                    messages = state.messages.map {
                        if (it.id != currentId) {
                            it
                        } else {
                            it.copy(
                                text = reply.reply,
                                arabicHint = reply.arabicHint,
                                correction = if (showCorrection) reply.correction else "",
                                correctionNoteAr = if (showCorrection) reply.correctionNoteAr else "",
                                correctionTag = if (showCorrection) reply.mistakeTag else "",
                                repliedToUserText = userText,
                                addedNewWordKeys = addedKeys,
                                newWords = reply.newWords
                            )
                        }
                    }
                )
            } else {
                state.copy(
                    messages = state.messages + UiMessage(
                        id = nextId++,
                        role = ChatRole.ASSISTANT,
                        text = reply.reply,
                        arabicHint = reply.arabicHint,
                        correction = if (showCorrection) reply.correction else "",
                        correctionNoteAr = if (showCorrection) reply.correctionNoteAr else "",
                        correctionTag = if (showCorrection) reply.mistakeTag else "",
                        repliedToUserText = userText,
                        addedNewWordKeys = addedKeys,
                        newWords = reply.newWords
                    )
                )
            }
        }
    }

    /**
     * Speaks one sentence now, and the next one after it.
     * A long sentence goes to the voice in clean pieces, because one very long request is slow
     * and the server cuts it.
     */
    private fun queueSpeech(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        speechStartedForReply = true
        speech.addAll(StreamingReply.parts(clean, SPEECH_PIECE_CHARS))
        if (!speech.isRunning) playNextSpeech()
    }

    private fun playNextSpeech() {
        cancelSpeechWatchdog()
        val piece = speech.take()
        if (piece == null) {
            _state.update {
                if (it.phase == ChatPhase.SPEAKING) it.copy(phase = ChatPhase.IDLE) else it
            }
            return
        }
        _state.update { it.copy(phase = ChatPhase.SPEAKING) }
        val token = piece.token
        // A report from an older sentence is ignored. If this sentence never reports
        // back, the next one plays anyway, so the reply is never left silent.
        val watchdog = Runnable {
            if (speech.isCurrent(token)) {
                speechWatchdog = null
                tts.stop()
                playNextSpeech()
            }
        }
        speechWatchdog = watchdog
        speechHandler.postDelayed(watchdog, SPEECH_STALL_MS)
        tts.speak(
            text = piece.text,
            accent = settings.accent,
            gender = settings.voiceGender,
            rate = settings.speechRate,
            onDone = { advanceSpeech(token) },
            onUnavailable = {
                // The voice failed for this piece only. The rest of the reply still plays,
                // and the learner is told once.
                if (!speechNoticeShown) {
                    speechNoticeShown = true
                    _state.update { it.copy(notice = ErrorMessages.TTS_UNAVAILABLE) }
                }
                advanceSpeech(token)
            },
            onFallback = { reason ->
                if (!kokoroNoticeShown) {
                    kokoroNoticeShown = true
                    val noticeText = when (reason) {
                        KokoroFallback.NOT_DOWNLOADED -> ErrorMessages.KOKORO_PREPARING
                        KokoroFallback.UNSUPPORTED -> ErrorMessages.KOKORO_UNSUPPORTED
                        KokoroFallback.FAILED -> ErrorMessages.KOKORO_FAILED
                    }
                    _state.update { it.copy(notice = noticeText) }
                }
            }
        )
    }

    private fun advanceSpeech(token: Int) {
        if (!speech.isCurrent(token)) return
        playNextSpeech()
    }

    private fun cancelSpeechWatchdog() {
        speechWatchdog?.let { speechHandler.removeCallbacks(it) }
        speechWatchdog = null
    }

    private fun stopSpeech() {
        cancelSpeechWatchdog()
        speech.clear()
        speechBuffer = ""
        speechNoticeShown = false
        tts.stop()
    }

    private fun speak(text: String) {
        queueSpeech(text)
    }

    private fun showError(error: GeminiException, retryText: String) {
        val message = UiMessage(
            id = nextId++,
            role = ChatRole.ERROR,
            text = ErrorMessages.messageFor(error.kind),
            retryText = retryText,
            includeInHistory = false
        )
        _state.update {
            it.copy(
                messages = it.messages + message,
                phase = ChatPhase.IDLE
            )
        }
    }
}

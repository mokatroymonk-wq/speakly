package com.speakly.app.ai

import com.speakly.app.data.CefrLevel
import com.speakly.app.data.ChatTurn
import com.speakly.app.data.LiveWord
import com.speakly.app.data.MistakeNote
import com.speakly.app.data.SessionMode
import com.speakly.app.data.SessionRecord
import com.speakly.app.domain.CorrectionGuard
import com.speakly.app.domain.GeminiErrorKind
import com.speakly.app.domain.LiveWords
import com.speakly.app.domain.MistakeTags
import org.json.JSONArray
import org.json.JSONObject

data class NewWord(
    val word: String,
    val meaningAr: String,
    val example: String
)

data class ChatReply(
    val reply: String,
    val arabicHint: String = "",
    val correction: String = "",
    val correctionNoteAr: String = "",
    val mistakeTag: String = MistakeTags.NONE,
    val newWords: List<NewWord> = emptyList(),
    val retryExpected: Boolean = false,
    val correctionCertain: Boolean = false
)

data class SessionSummary(
    val summaryAr: String,
    val strengthsAr: List<String>,
    val notes: List<MistakeNote>,
    val newWords: List<NewWord>,
    val nextFocusAr: String
)

data class PlacementEvaluation(
    val cefr: CefrLevel,
    val summaryAr: String
)

/** Parse the JSON answers from Gemini into app models. Tolerates missing optional fields. */
object ResponseParser {

    fun parseChatReply(raw: String): ChatReply {
        val obj = readAnswer(raw)
        val reply = obj.optString("reply", "").trim()
        if (reply.isEmpty()) throw GeminiException(GeminiErrorKind.BAD_RESPONSE)
        val rawCorrection = obj.optString("correction", "").trim()
        val rawNote = obj.optString("correction_note_ar", "").trim()
        val rawTag = MistakeTags.normalize(obj.optString("mistake_tag", MistakeTags.NONE))
        // Accuracy guard: a correction is kept only when the model declares it is 100% certain.
        val certain = CorrectionGuard.acceptChatCorrection(rawCorrection, obj.optBoolean("correction_certain", false))
        return ChatReply(
            reply = reply,
            arabicHint = obj.optString("arabic_hint", "").trim(),
            correction = if (certain) rawCorrection else "",
            correctionNoteAr = if (certain) rawNote else "",
            mistakeTag = if (certain) rawTag else MistakeTags.NONE,
            newWords = parseNewWords(obj.optJSONArray("new_words")),
            retryExpected = certain && obj.optBoolean("retry_expected", false),
            correctionCertain = certain
        )
    }

    fun parseSummary(raw: String): SessionSummary {
        val obj = readAnswer(raw)
        val summary = obj.optString("summary_ar", "").trim()
        if (summary.isEmpty()) throw GeminiException(GeminiErrorKind.BAD_RESPONSE)
        return SessionSummary(
            summaryAr = summary,
            strengthsAr = parseStringList(obj.optJSONArray("strengths_ar")),
            notes = parseNotes(obj.optJSONArray("notes")),
            newWords = parseNewWords(obj.optJSONArray("new_words")),
            nextFocusAr = obj.optString("next_focus_ar", "").trim()
        )
    }

    fun parsePlacement(raw: String): PlacementEvaluation {
        val obj = readAnswer(raw)
        val code = obj.optString("cefr", "").trim().uppercase()
        val level = when (code) {
            "A1" -> CefrLevel.A1
            "A2" -> CefrLevel.A2
            "B1", "B2", "C1", "C2" -> CefrLevel.B1
            else -> throw GeminiException(GeminiErrorKind.BAD_RESPONSE)
        }
        return PlacementEvaluation(
            cefr = level,
            summaryAr = obj.optString("summary_ar", "").trim()
        )
    }

    /**
     * The answer object of the model.
     * The server normally sends the model answer alone. Some server builds send the whole
     * Gemini envelope around it, so the text inside is read first when it is there.
     * The chat never stops because of that.
     */
    private fun readAnswer(raw: String): JSONObject {
        val text = raw.trim()
        if (text.contains("\"candidates\"")) {
            val inner = try {
                GeminiClient.parseTextResponse(text)
            } catch (e: Exception) {
                ""
            }
            if (inner.isNotBlank() && inner.contains('{')) {
                return GeminiClient.extractJsonObject(inner)
            }
        }
        return GeminiClient.extractJsonObject(text)
    }

    fun parseNewWords(array: JSONArray?): List<NewWord> {
        if (array == null) return emptyList()
        val result = ArrayList<NewWord>()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val word = item.optString("word", "").trim()
            if (word.isEmpty()) continue
            result.add(
                NewWord(
                    word = word,
                    meaningAr = item.optString("meaning_ar", "").trim(),
                    example = item.optString("example", "").trim()
                )
            )
        }
        return result.distinctBy { it.word.lowercase() }.take(5)
    }

    /** Only certain notes are kept. A note without "certain": true is dropped (accuracy first). */
    private fun parseNotes(array: JSONArray?): List<MistakeNote> {
        if (array == null) return emptyList()
        val result = ArrayList<MistakeNote>()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val note = item.optString("note_ar", "").trim()
            if (note.isEmpty()) continue
            if (!item.optBoolean("certain", false)) continue
            val tag = MistakeTags.normalize(item.optString("tag", "other"))
            if (tag == MistakeTags.NONE) continue
            val title = item.optString("title_ar", "").trim().ifEmpty { MistakeTags.titleFor(tag) }
            result.add(
                MistakeNote(
                    tag = tag,
                    titleAr = title,
                    noteAr = note,
                    said = item.optString("said", "").trim(),
                    better = item.optString("better", "").trim()
                )
            )
        }
        return result.distinctBy { it.tag + "|" + it.said + "|" + it.noteAr }.take(4)
    }

    private fun parseStringList(array: JSONArray?): List<String> {
        if (array == null) return emptyList()
        val result = ArrayList<String>()
        for (i in 0 until array.length()) {
            val value = array.optString(i, "").trim()
            if (value.isNotEmpty()) result.add(value)
        }
        return result.take(4)
    }

    /** Local summary used when Gemini is not reachable at the end of a session. */
    fun fallbackSummary(
        notes: List<MistakeNote>,
        newWords: List<NewWord>,
        turns: Int
    ): SessionSummary {
        val summary = if (turns > 0) {
            "خلصت جلسة حلوة فيها $turns ردود بالإنجليزي. كمّل كده، كل محادثة بتفرق."
        } else {
            "الجلسة دي كانت قصيرة. جرّب تبدأ محادثة جديدة وتتكلم بحرية."
        }
        val strengths = if (turns > 0) {
            listOf("اتكلمت إنجليزي من غير خوف", "كمّلت المحادثة لآخرها")
        } else {
            emptyList()
        }
        val nextFocus = notes.firstOrNull()?.titleAr?.let { "ركّز شوية على: $it" }
            ?: "كمّل محادثة قصيرة كل يوم."
        return SessionSummary(
            summaryAr = summary,
            strengthsAr = strengths,
            notes = notes.take(4),
            newWords = newWords.take(5),
            nextFocusAr = nextFocus
        )
    }
}

object LiveWordFactory {
    fun create(word: NewWord, now: Long): LiveWord = LiveWord(
        word = word.word.trim(),
        meaningAr = word.meaningAr.trim(),
        example = word.example.trim(),
        addedAt = now,
        dueAt = LiveWords.nextDueAt(now)
    )
}

/** Small helpers used by the chat screen to turn session data into stored records. */
object SessionFactory {
    fun build(
        id: String,
        startedAt: Long,
        endedAt: Long,
        mode: SessionMode,
        speakingMs: Long,
        turns: Int,
        summary: SessionSummary,
        transcript: List<ChatTurn>,
        now: Long
    ): SessionRecord = SessionRecord(
        id = id,
        startedAt = startedAt,
        endedAt = endedAt,
        mode = mode,
        speakingMs = speakingMs,
        turns = turns,
        summaryAr = summary.summaryAr,
        strengthsAr = summary.strengthsAr,
        notes = summary.notes,
        newWords = summary.newWords.map { word ->
            LiveWordFactory.create(word, now)
        },
        nextFocusAr = summary.nextFocusAr,
        transcript = transcript
    )
}

package com.speakly.app

import com.speakly.app.ai.PromptBuilder
import com.speakly.app.data.CefrLevel
import com.speakly.app.data.ChatTurn
import com.speakly.app.data.LiveWord
import com.speakly.app.data.MistakeNote
import com.speakly.app.data.SelfLevel
import com.speakly.app.data.SessionMode
import com.speakly.app.data.SessionRecord
import com.speakly.app.data.UserProfile
import com.speakly.app.domain.PlacementTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PromptBuilderTest {

    private val profile = UserProfile(
        selfLevel = SelfLevel.SOME,
        placementDone = true,
        cefrLevel = CefrLevel.A2,
        startLevel = CefrLevel.A2,
        createdAt = 1L
    )

    private fun session(id: String, startedAt: Long, tags: List<String>, summary: String = "ملخص الجلسة") =
        SessionRecord(
            id = id,
            startedAt = startedAt,
            endedAt = startedAt + 1000,
            mode = SessionMode.NORMAL,
            speakingMs = 500,
            turns = 3,
            summaryAr = summary,
            strengthsAr = emptyList(),
            notes = tags.map { MistakeNote(it, it, "note") },
            newWords = emptyList(),
            nextFocusAr = "",
            transcript = emptyList()
        )

    @Test
    fun `normal chat prompt carries level, mode and correction pattern`() {
        val prompt = PromptBuilder.chatSystemPrompt(profile, SessionMode.NORMAL, emptyList(), emptyList(), 1L)
        assertTrue(prompt.contains("Real level: A2"))
        assertTrue(prompt.contains("MODE: NORMAL"))
        assertTrue(prompt.contains("Nice try! We say:"))
        assertTrue(prompt.contains("This is the first chat."))
        assertTrue(prompt.contains("No review words are due today."))
        assertTrue(prompt.contains("responseMimeType") || prompt.contains("\"reply\""))
        assertTrue(prompt.contains("past_tense"))
    }

    @Test
    fun `courage mode prompt forbids interruption`() {
        val prompt = PromptBuilder.chatSystemPrompt(profile, SessionMode.COURAGE, emptyList(), emptyList(), 1L)
        assertTrue(prompt.contains("MODE: COURAGE MODE"))
        assertTrue(prompt.contains("Never correct"))
        assertFalse(prompt.contains("MODE: NORMAL"))
    }

    @Test
    fun `chat prompt includes due live words and earlier sessions`() {
        val words = listOf(
            LiveWord("market", "سوق", "I went to the market.", 1L, 2L)
        )
        val sessions = listOf(
            session("a", 1_000L, listOf("past_tense")),
            session("b", 2_000L, listOf("past_tense", "prepositions"), "كلام عن الشغل")
        )
        val prompt = PromptBuilder.chatSystemPrompt(profile, SessionMode.NORMAL, words, sessions, 3L)
        assertTrue(prompt.contains("market (سوق)"))
        assertTrue(prompt.contains("كلام عن الشغل"))
        assertTrue(prompt.contains("past_tense (2)"))
        assertTrue(prompt.contains("prepositions (1)"))
    }

    @Test
    fun `placement prompt lists every question and answer`() {
        val answers = PlacementTest.questions.mapIndexed { i, q -> q to "answer number $i" }
        val prompt = PromptBuilder.placementEvalPrompt(answers, SelfLevel.INTERMEDIATE)
        PlacementTest.questions.forEach { q ->
            assertTrue(prompt.contains("Q${q.id} (${q.level.code})"))
            assertTrue(prompt.contains(q.promptEn))
        }
        assertTrue(prompt.contains("answer number 5"))
        assertTrue(prompt.contains("متوسط"))
        assertTrue(prompt.contains("A1|A2|B1"))
    }

    @Test
    fun `summary prompt contains the whole transcript`() {
        val transcript = listOf(
            ChatTurn("model", "How are you today?"),
            ChatTurn("user", "I go to market yesterday")
        )
        val prompt = PromptBuilder.summaryPrompt(SessionMode.COURAGE, profile, transcript)
        assertTrue(prompt.contains("COURAGE MODE"))
        assertTrue(prompt.contains("Learner: I go to market yesterday"))
        assertTrue(prompt.contains("Speakly: How are you today?"))
        assertTrue(prompt.contains("summary_ar"))
        assertTrue(prompt.contains("next_focus_ar"))
    }

    @Test
    fun `recurring mistakes count once per session`() {
        val sessions = listOf(
            session("a", 1, listOf("past_tense", "past_tense", "articles")),
            session("b", 2, listOf("past_tense")),
            session("c", 3, listOf("none", "prepositions"))
        )
        val recurring = PromptBuilder.recurringMistakes(sessions)
        assertTrue(recurring.contains("past_tense" to 2))
        assertTrue(recurring.none { it.first == "none" })
    }
}

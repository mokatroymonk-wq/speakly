package com.speakly.app

import com.speakly.app.ai.GeminiException
import com.speakly.app.ai.ResponseParser
import com.speakly.app.data.CefrLevel
import com.speakly.app.data.MistakeNote
import com.speakly.app.domain.GeminiErrorKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ResponseParserTest {

    @Test
    fun `parseChatReply reads a full answer`() {
        val raw = """
            {
              "reply": "Nice try! We say: I went to the market yesterday. Can you try saying it again?",
              "arabic_hint": "",
              "correction": "I went to the market yesterday.",
              "correction_note_ar": "بنقول went مش go لما نتكلم عن إمبارح.",
              "mistake_tag": "past_tense",
              "correction_certain": true,
              "new_words": [{"word": "market", "meaning_ar": "سوق", "example": "I went to the market."}],
              "retry_expected": true
            }
        """.trimIndent()
        val reply = ResponseParser.parseChatReply(raw)
        assertTrue(reply.reply.startsWith("Nice try!"))
        assertEquals("I went to the market yesterday.", reply.correction)
        assertEquals("past_tense", reply.mistakeTag)
        assertTrue(reply.retryExpected)
        assertTrue(reply.correctionCertain)
        assertEquals(1, reply.newWords.size)
        assertEquals("market", reply.newWords[0].word)
        assertEquals("سوق", reply.newWords[0].meaningAr)
    }

    @Test
    fun `an uncertain correction is dropped completely`() {
        val raw = """
            {
              "reply": "Nice try! We say: I went to the market. Can you try saying it again?",
              "correction": "I went to the market.",
              "correction_note_ar": "بنقول went",
              "mistake_tag": "past_tense",
              "correction_certain": false,
              "retry_expected": true
            }
        """.trimIndent()
        val reply = ResponseParser.parseChatReply(raw)
        assertEquals("Nice try! We say: I went to the market. Can you try saying it again?", reply.reply)
        assertEquals("", reply.correction)
        assertEquals("", reply.correctionNoteAr)
        assertEquals("none", reply.mistakeTag)
        assertFalse(reply.correctionCertain)
        assertFalse(reply.retryExpected)
    }

    @Test
    fun `a correction without the certain flag is dropped`() {
        val reply = ResponseParser.parseChatReply(
            """{"reply":"ok","correction":"I went.","mistake_tag":"past_tense","retry_expected":true}"""
        )
        assertEquals("", reply.correction)
        assertEquals("none", reply.mistakeTag)
        assertFalse(reply.retryExpected)
    }

    @Test
    fun `parseChatReply fills defaults for missing optional fields`() {
        val reply = ResponseParser.parseChatReply("```json\n{\"reply\":\"Great job!\"}\n```")
        assertEquals("Great job!", reply.reply)
        assertEquals("", reply.correction)
        assertEquals("none", reply.mistakeTag)
        assertFalse(reply.retryExpected)
        assertTrue(reply.newWords.isEmpty())
    }

    @Test
    fun `parseChatReply maps unknown mistake tags to other`() {
        val reply = ResponseParser.parseChatReply(
            """{"reply":"ok","mistake_tag":"spelling_magic","correction":"fixed it","correction_certain":true}"""
        )
        assertEquals("other", reply.mistakeTag)
        assertEquals("fixed it", reply.correction)
    }

    @Test
    fun `parseChatReply rejects an empty reply`() {
        assertBadResponse { ResponseParser.parseChatReply("""{"reply":""}""") }
        assertBadResponse { ResponseParser.parseChatReply("""{"correction":"x"}""") }
    }

    @Test
    fun `parseSummary reads notes, strengths and words`() {
        val raw = """
            {
              "summary_ar": "جلسة حلوة جدا!",
              "strengths_ar": ["اتكلمت بثقة", "استخدمت كلمات جديدة"],
              "notes": [
                {"tag": "past_tense", "title_ar": "الماضي", "note_ar": "قل I went مش I go.", "said": "I go to market yesterday", "better": "I went to the market yesterday.", "certain": true},
                {"tag": "weird", "note_ar": "ملاحظة بدون عنوان", "said": "a cat", "better": "a cat", "certain": true},
                {"tag": "articles", "title_ar": "a / an / the", "note_ar": "", "certain": true},
                {"tag": "prepositions", "note_ar": "ملاحظة مش متأكد منها", "said": "in Monday", "better": "on Monday", "certain": false},
                {"tag": "future", "note_ar": "ملاحظة من غير تأكيد"}
              ],
              "new_words": [{"word": "market", "meaning_ar": "سوق", "example": "I went to the market."}],
              "next_focus_ar": "ذاكر الأفعال في الماضي."
            }
        """.trimIndent()
        val summary = ResponseParser.parseSummary(raw)
        assertEquals("جلسة حلوة جدا!", summary.summaryAr)
        assertEquals(2, summary.strengthsAr.size)
        assertEquals(2, summary.notes.size)
        assertEquals("past_tense", summary.notes[0].tag)
        assertEquals("الماضي", summary.notes[0].titleAr)
        assertEquals("I go to market yesterday", summary.notes[0].said)
        assertEquals("I went to the market yesterday.", summary.notes[0].better)
        assertEquals("other", summary.notes[1].tag)
        assertEquals("أخطاء تانية", summary.notes[1].titleAr)
        assertEquals(1, summary.newWords.size)
        assertEquals("ذاكر الأفعال في الماضي.", summary.nextFocusAr)
    }

    @Test
    fun `parsePlacement accepts A1 A2 B1 and caps higher levels at B1`() {
        assertEquals(CefrLevel.A1, ResponseParser.parsePlacement("""{"cefr":"A1","summary_ar":"بداية كويسة"}""").cefr)
        assertEquals(CefrLevel.A2, ResponseParser.parsePlacement("""{"cefr":"a2"}""").cefr)
        assertEquals(CefrLevel.B1, ResponseParser.parsePlacement("""{"cefr":"B1"}""").cefr)
        assertEquals(CefrLevel.B1, ResponseParser.parsePlacement("""{"cefr":"C1"}""").cefr)
        assertBadResponse { ResponseParser.parsePlacement("""{"cefr":"D9"}""") }
        assertBadResponse { ResponseParser.parsePlacement("""{}""") }
    }

    @Test
    fun `fallback summary works without the network`() {
        val notes = listOf(MistakeNote("past_tense", "الماضي", "قل went"))
        val summary = ResponseParser.fallbackSummary(notes, emptyList(), turns = 4)
        assertTrue(summary.summaryAr.contains("4"))
        assertTrue(summary.strengthsAr.isNotEmpty())
        assertEquals(1, summary.notes.size)
        assertTrue(summary.nextFocusAr.contains("الماضي"))

        val empty = ResponseParser.fallbackSummary(emptyList(), emptyList(), turns = 0)
        assertTrue(empty.strengthsAr.isEmpty())
        assertTrue(empty.nextFocusAr.isNotBlank())
    }

    private fun assertBadResponse(block: () -> Unit) {
        try {
            block()
            fail("Expected GeminiException")
        } catch (e: GeminiException) {
            assertEquals(GeminiErrorKind.BAD_RESPONSE, e.kind)
        }
    }
}

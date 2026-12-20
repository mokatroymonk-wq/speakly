package com.speakly.app

import com.speakly.app.ai.GeminiClient
import com.speakly.app.ai.GeminiException
import com.speakly.app.ai.ResponseParser
import com.speakly.app.domain.ErrorMessages
import com.speakly.app.domain.GeminiErrorKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The chat stopped after the first reply on a real phone.
 * The server sent the whole Gemini answer (the "envelope") instead of the model text,
 * so the app could not read the reply and showed the same red error for every message.
 * These tests keep that from coming back, and check the error reasons.
 */
class ChatRecoveryTest {

    /** The whole Gemini answer, as the server sent it in v0.7. */
    private val envelope = """
        {
          "candidates": [
            {
              "content": {
                "parts": [
                  {
                    "text": "{\"reply\": \"That's great! What did you learn at school?\", \"arabic_hint\": \"للتحدث عن الماضي استخدم went.\", \"correction\": \"I went to school yesterday.\", \"correction_note_ar\": \"كلمة go في الماضي تصبح went.\", \"mistake_tag\": \"past_tense\", \"correction_certain\": true, \"new_words\": [{\"word\": \"went\", \"meaning_ar\": \"راح\", \"example\": \"I went to school.\"}], \"retry_expected\": false}",
                    "thoughtSignature": "EqQBCqEB"
                  }
                ],
                "role": "model"
              },
              "finishReason": "STOP"
            }
          ]
        }
    """.trimIndent()

    @Test
    fun `the reply is read from the whole server answer`() {
        val reply = ResponseParser.parseChatReply(envelope)
        assertEquals("That's great! What did you learn at school?", reply.reply)
        assertEquals("I went to school yesterday.", reply.correction)
        assertEquals("past_tense", reply.mistakeTag)
        assertEquals(1, reply.newWords.size)
        assertEquals("went", reply.newWords.first().word)
    }

    @Test
    fun `the plain model text still works`() {
        val reply = ResponseParser.parseChatReply(
            """{"reply":"Nice! What did you do after school?","new_words":[]}"""
        )
        assertEquals("Nice! What did you do after school?", reply.reply)
    }

    @Test
    fun `several pieces of the answer are joined`() {
        val twoParts = """
            {"candidates":[{"content":{"parts":[
              {"text":"{\"reply\": \"Hello "},
              {"text":"there!\"}"}
            ]}}]}
        """.trimIndent()
        assertEquals("Hello there!", ResponseParser.parseChatReply(twoParts).reply)
    }

    @Test
    fun `a thought part is not used as the reply`() {
        val withThought = """
            {"candidates":[{"content":{"parts":[
              {"text":"{\"reply\": \"hidden\"}","thought":true},
              {"text":"{\"reply\": \"Say it again please.\"}"}
            ]}}]}
        """.trimIndent()
        assertEquals("Say it again please.", ResponseParser.parseChatReply(withThought).reply)
    }

    @Test
    fun `an empty answer is still an error`() {
        try {
            ResponseParser.parseChatReply("""{"candidates":[]}""")
            throw AssertionError("An empty answer must fail")
        } catch (e: GeminiException) {
            assertEquals(GeminiErrorKind.BAD_RESPONSE, e.kind)
        }
    }

    @Test
    fun `the quota answer is read as a used up quota`() {
        val error = GeminiClient.parseError(
            429,
            """{"error":{"status":"RESOURCE_EXHAUSTED","message":"The free quota of every model is used up."}}"""
        )
        assertEquals(GeminiErrorKind.QUOTA, error.kind)
        assertEquals(ErrorMessages.QUOTA, error.message)
    }

    @Test
    fun `a busy service is read as busy`() {
        val error = GeminiClient.parseError(503, """{"error":{"status":"UNAVAILABLE"}}""")
        assertEquals(GeminiErrorKind.SERVER, error.kind)
    }

    @Test
    fun `a gateway timeout is read as a busy service`() {
        val error = GeminiClient.parseError(504, "")
        assertEquals(GeminiErrorKind.SERVER, error.kind)
        assertTrue(ErrorMessages.NO_INTERNET.contains("نت"))
    }

    @Test
    fun `each error reason has its own words`() {
        val messages = listOf(
            ErrorMessages.NO_INTERNET,
            ErrorMessages.QUOTA,
            ErrorMessages.SERVER,
            ErrorMessages.BAD_RESPONSE
        )
        assertEquals(messages.size, messages.toSet().size)
        assertNotEquals(ErrorMessages.SERVER, ErrorMessages.QUOTA)
        assertTrue(ErrorMessages.QUOTA.contains("الرصيد"))
        assertTrue(ErrorMessages.SERVER.contains("مزنوقة"))
    }
}

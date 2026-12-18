package com.speakly.app

import com.speakly.app.domain.SpeechConfidence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechConfidenceTest {

    @Test
    fun `clear speech with high confidence goes straight through in later sessions`() {
        val result = SpeechConfidence.assess(
            text = "I went to the market yesterday",
            confidence = 0.95f,
            alternatives = listOf("I went to the market yesterday", "I went to the market today"),
            firstSession = false
        )
        assertFalse(result.unclear)
        assertFalse(result.needsConfirm)
        assertEquals("clear", result.reason)
    }

    @Test
    fun `low confidence speech is unclear and never confirmed or corrected`() {
        val result = SpeechConfidence.assess(
            text = "I go to market yesterday",
            confidence = 0.42f,
            alternatives = emptyList(),
            firstSession = false
        )
        assertTrue(result.unclear)
        assertFalse(result.needsConfirm)
        assertEquals("low_confidence", result.reason)
    }

    @Test
    fun `without a confidence score, disagreeing hypotheses are unclear`() {
        val result = SpeechConfidence.assess(
            text = "I like to eat apples",
            confidence = null,
            alternatives = listOf("I like to eat apples", "I like the heat of candles"),
            firstSession = false
        )
        assertTrue(result.unclear)
        assertEquals("disagreement", result.reason)
    }

    @Test
    fun `without a confidence score, agreeing hypotheses need confirmation`() {
        val result = SpeechConfidence.assess(
            text = "I go to the market yesterday",
            confidence = null,
            alternatives = listOf("I go to the market yesterday", "I go to market yesterday"),
            firstSession = false
        )
        assertFalse(result.unclear)
        assertTrue(result.needsConfirm)
        assertEquals("no_confidence", result.reason)
    }

    @Test
    fun `first voice session always asks the learner to confirm the sentence`() {
        val result = SpeechConfidence.assess(
            text = "I went to the market yesterday",
            confidence = 0.97f,
            alternatives = emptyList(),
            firstSession = true
        )
        assertFalse(result.unclear)
        assertTrue(result.needsConfirm)
        assertEquals("first_session", result.reason)
    }

    @Test
    fun `filler sounds and blank text are unclear`() {
        assertTrue(SpeechConfidence.assess("uh", 0.99f).unclear)
        assertTrue(SpeechConfidence.assess("hmm um", 0.99f).unclear)
        assertTrue(SpeechConfidence.assess("...", 0.99f).unclear)
        assertTrue(SpeechConfidence.assess("", 0.99f).unclear)
    }

    @Test
    fun `typed text is always clear and never needs confirmation`() {
        val result = SpeechConfidence.assess("I go yesterday", 0.1f, emptyList(), fromVoice = false, firstSession = true)
        assertFalse(result.unclear)
        assertFalse(result.needsConfirm)
        assertEquals("typed", result.reason)
    }

    @Test
    fun `medium confidence asks for confirmation`() {
        val result = SpeechConfidence.assess(
            text = "I like apples",
            confidence = 0.80f,
            alternatives = emptyList(),
            firstSession = false
        )
        assertFalse(result.unclear)
        assertTrue(result.needsConfirm)
        assertEquals("medium_confidence", result.reason)
    }

    @Test
    fun `similarity compares sentences and single words`() {
        assertEquals(1f, SpeechConfidence.similarity("Hello there!", "hello there"), 0.0001f)
        assertTrue(SpeechConfidence.similarity("market", "market") > 0.99f)
        assertTrue(SpeechConfidence.similarity("cat", "dog") < 0.2f)
    }
}

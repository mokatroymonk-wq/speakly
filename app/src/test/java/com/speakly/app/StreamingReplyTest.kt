package com.speakly.app

import com.speakly.app.ai.StreamingReply
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamingReplyTest {

    @Test
    fun `reads the reply while the json is still opening`() {
        assertEquals("Hello", StreamingReply.replySoFar("{\"reply\": \"Hello"))
        assertEquals("Hi! How was", StreamingReply.replySoFar("{\"reply\":\"Hi! How was"))
        assertEquals("", StreamingReply.replySoFar("{\"repl"))
        assertEquals("", StreamingReply.replySoFar("{\"arabic_hint\":\"x\""))
    }

    @Test
    fun `stops at the end of the reply value`() {
        val json = "{\"reply\":\"All good, thanks!\",\"correction\":\"\",\"mistake_tag\":\"none\"}"
        assertEquals("All good, thanks!", StreamingReply.replySoFar(json))
    }

    @Test
    fun `reads escaped characters`() {
        val json = "{\"reply\":\"He said \\\"hello\\\" \\u0645\\u0631\\u062d\\u0628\\u0627\\nBye\"}"
        assertEquals("He said \"hello\" مرحبا\nBye", StreamingReply.replySoFar(json))
    }

    @Test
    fun `takes only finished sentences`() {
        val (ready, rest) = StreamingReply.takeSentences("Hi there! How are you do")
        assertEquals(listOf("Hi there!"), ready)
        assertEquals(" How are you do", rest)
    }

    @Test
    fun `keeps a number in the middle together`() {
        val (ready, rest) = StreamingReply.takeSentences("I have 3.5 points. Nice")
        assertEquals(listOf("I have 3.5 points."), ready)
        assertEquals(" Nice", rest)
    }

    @Test
    fun `splits a finished answer into every sentence`() {
        val sentences = StreamingReply.sentences("Hi! I am good. How about you")
        assertEquals(listOf("Hi!", "I am good.", "How about you"), sentences)
    }

    @Test
    fun `a long sentence is cut at a space for the voice`() {
        val long = "This is a rather long sentence that keeps going and going until it is too " +
            "long for one voice request, so it must be cut in two clean pieces without losing a word."
        val pieces = StreamingReply.parts(long, 60)
        assertTrue(pieces.size >= 2)
        assertTrue(pieces.all { it.length <= 60 })
        assertEquals(long, pieces.joinToString(" "))
    }

    @Test
    fun `a short sentence stays one piece`() {
        assertEquals(listOf("Hi there!"), StreamingReply.parts("  Hi there!  "))
        assertEquals(emptyList<String>(), StreamingReply.parts("   "))
    }

    @Test
    fun `empty text gives no sentence`() {
        assertEquals(emptyList<String>(), StreamingReply.sentences("   "))
    }
}

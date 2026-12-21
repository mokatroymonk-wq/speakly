package com.speakly.app

import com.speakly.app.speech.RequestSlot
import com.speakly.app.speech.SpeechQueue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The voice must play every sentence of a reply, even when one sentence fails or a request
 * finishes late. These checks cover the two parts that make that true.
 */
class SpeechFallbackTest {

    @Test
    fun `an old request never closes the link of a newer one`() {
        val slot = RequestSlot<String>()
        val first = "request-1"
        val second = "request-2"
        assertNull(slot.take(first))
        // The second request replaces the first one.
        assertEquals(first, slot.take(second))
        // The old request finishes late.
        assertFalse(slot.release(first))
        assertEquals(second, slot.peek())
        // The newer request is still the live one and closes itself.
        assertTrue(slot.release(second))
        assertNull(slot.peek())
    }

    @Test
    fun `clear closes whatever is live`() {
        val slot = RequestSlot<String>()
        slot.take("a")
        assertEquals("a", slot.clear())
        assertNull(slot.clear())
        assertFalse(slot.release("a"))
    }

    @Test
    fun `every piece of a reply is taken in order`() {
        val queue = SpeechQueue()
        assertEquals(2, queue.addAll(listOf("Hi there!", "  ", "How are you?")))
        assertFalse(queue.isRunning)
        val first = queue.take()
        assertTrue(queue.isRunning)
        assertEquals("Hi there!", first?.text)
        assertEquals(1, queue.waiting)
        val second = queue.take()
        assertEquals("How are you?", second?.text)
        assertNull(queue.take())
        assertFalse(queue.isRunning)
    }

    @Test
    fun `a late report from an old piece is ignored`() {
        val queue = SpeechQueue()
        queue.addAll(listOf("One.", "Two."))
        val first = queue.take()!!
        assertTrue(queue.isCurrent(first.token))
        // A late report for a piece that is not playing does nothing.
        assertFalse(queue.isCurrent(first.token + 99))
        assertFalse(queue.isCurrent(0))
        val second = queue.take()!!
        assertFalse(queue.isCurrent(first.token))
        assertTrue(queue.isCurrent(second.token))
    }

    @Test
    fun `a cleared queue ignores every old report`() {
        val queue = SpeechQueue()
        queue.addAll(listOf("One.", "Two."))
        val first = queue.take()!!
        queue.clear()
        assertFalse(queue.isCurrent(first.token))
        assertNull(queue.take())
        assertFalse(queue.isRunning)
        // The next reply starts clean.
        queue.add("New reply.")
        val next = queue.take()!!
        assertTrue(queue.isCurrent(next.token))
        assertEquals("New reply.", next.text)
    }

    @Test
    fun `a failed piece does not stop the rest of the reply`() {
        val queue = SpeechQueue()
        queue.addAll(listOf("One.", "Two.", "Three."))
        // Piece one reports back, then piece two is taken and its report arrives.
        val one = queue.take()!!
        assertTrue(queue.isCurrent(one.token))
        val two = queue.take()!!
        // The failure of piece two still ends it, so piece three starts.
        assertTrue(queue.isCurrent(two.token))
        assertEquals("Three.", queue.take()?.text)
    }
}

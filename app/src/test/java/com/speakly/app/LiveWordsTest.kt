package com.speakly.app

import com.speakly.app.data.LiveWord
import com.speakly.app.domain.LiveWords
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveWordsTest {

    private val day = LiveWords.DAY_MS
    private val now = 1_800_000_000_000L

    private fun word(
        text: String,
        addedAt: Long = now,
        dueAt: Long = now + day,
        meaning: String = "معنى",
        example: String = "example"
    ) = LiveWord(text, meaning, example, addedAt, dueAt)

    @Test
    fun `new words are due the next day`() {
        val merged = LiveWords.merge(emptyList(), listOf(word("market")), now)
        assertEquals(1, merged.size)
        assertEquals(now, merged[0].addedAt)
        assertEquals(now + day, merged[0].dueAt)
        assertEquals(0, merged[0].reviewCount)
    }

    @Test
    fun `merge skips blank words and removes duplicate words ignoring case`() {
        val existing = listOf(word("Market", addedAt = now - 5 * day, dueAt = now - 4 * day))
        val incoming = listOf(
            word("market", meaning = "سوق", example = "I went to the market."),
            word("  "),
            word("MARKET", meaning = "سوق تاني")
        )
        val merged = LiveWords.merge(existing, incoming, now)
        assertEquals(1, merged.size)
        assertEquals("سوق", merged[0].meaningAr)
        assertEquals("I went to the market.", merged[0].example)
        // The schedule of the existing word does not change.
        assertEquals(now - 4 * day, merged[0].dueAt)
    }

    @Test
    fun `due returns words whose day came sorted oldest first`() {
        val words = listOf(
            word("later", dueAt = now - 1000),
            word("tomorrow", dueAt = now + day),
            word("oldest", dueAt = now - 5 * day),
            word("today", dueAt = now)
        )
        val due = LiveWords.due(words, now)
        assertEquals(listOf("oldest", "later", "today"), due.map { it.word })
        assertEquals(2, LiveWords.due(words, now, limit = 2).size)
        assertTrue(LiveWords.due(words, now - 10 * day).isEmpty())
    }

    @Test
    fun `markReviewed counts the review and moves the due date forward`() {
        val words = listOf(word("market"), word("library"))
        val reviewed = LiveWords.markReviewed(words, listOf("Market"), now)
        val market = reviewed.first { it.word == "market" }
        val library = reviewed.first { it.word == "library" }
        assertEquals(1, market.reviewCount)
        assertEquals(now, market.lastReviewedAt)
        assertTrue(market.dueAt > now)
        assertEquals(0, library.reviewCount)
        assertEquals(now + day, library.dueAt)
    }

    @Test
    fun `markReviewed with empty list changes nothing`() {
        val words = listOf(word("market"))
        assertEquals(words, LiveWords.markReviewed(words, emptyList(), now))
    }

    @Test
    fun `stored list never grows past the cap`() {
        val existing = (1..LiveWords.MAX_STORED).map {
            word("old$it", addedAt = now - (LiveWords.MAX_STORED - it) * 1000L)
        }
        val merged = LiveWords.merge(existing, listOf(word("fresh")), now)
        assertEquals(LiveWords.MAX_STORED, merged.size)
        assertTrue(merged.any { it.word == "fresh" })
        assertTrue(merged.none { it.word == "old1" })
    }
}

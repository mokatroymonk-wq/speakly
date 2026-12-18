package com.speakly.app

import com.speakly.app.data.MistakeNote
import com.speakly.app.domain.CorrectionGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CorrectionGuardTest {

    private fun note(tag: String, said: String, noteAr: String = "صحح") =
        MistakeNote(tag = tag, titleAr = tag, noteAr = noteAr, said = said, better = "fixed")

    @Test
    fun `a chat correction is accepted only when it is certain and not blank`() {
        assertTrue(CorrectionGuard.acceptChatCorrection("I went home.", certain = true))
        assertFalse(CorrectionGuard.acceptChatCorrection("I went home.", certain = false))
        assertFalse(CorrectionGuard.acceptChatCorrection("", certain = true))
        assertFalse(CorrectionGuard.acceptChatCorrection("  ", certain = true))
    }

    @Test
    fun `notes about a dismissed sentence are removed and other notes stay`() {
        val notes = listOf(
            note("past_tense", "I go to market yesterday"),
            note("articles", "I have a dog"),
            note("prepositions", "I go to school")
        )
        val kept = CorrectionGuard.filterSummaryNotes(notes, listOf("i go to market yesterday."))
        assertEquals(2, kept.size)
        assertTrue(kept.none { it.said.contains("market") })
        assertTrue(kept.any { it.tag == "articles" })
    }

    @Test
    fun `notes without a tag or with tag none are dropped`() {
        val notes = listOf(
            note("none", "hello"),
            note("", "hello"),
            note("articles", "")
        )
        assertTrue(CorrectionGuard.filterSummaryNotes(notes, emptyList()).isEmpty())
    }

    @Test
    fun `keys added by a reply ignore words that already existed`() {
        val added = CorrectionGuard.keysAddedByReply(
            newWords = listOf("Market", "recipe", "MARKET"),
            existingKeys = setOf("market")
        )
        assertEquals(listOf("recipe"), added)
    }

    @Test
    fun `a word linked to a dismissed sentence is detected`() {
        assertTrue(CorrectionGuard.isWordLinkedToSentence("market", "I go to market yesterday"))
        assertTrue(CorrectionGuard.isWordLinkedToSentence("apple", "I like apples"))
        assertFalse(CorrectionGuard.isWordLinkedToSentence("recipe", "I go to market yesterday"))
        assertFalse(CorrectionGuard.isWordLinkedToSentence("market", ""))
        assertFalse(CorrectionGuard.isWordLinkedToSentence("", "I go to market yesterday"))
    }
}

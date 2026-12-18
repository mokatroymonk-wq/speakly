package com.speakly.app.domain

import com.speakly.app.data.MistakeNote

/**
 * Guards that keep uncertain or dismissed corrections out of progress,
 * Live Words, the repetition plan and the prompts.
 */
object CorrectionGuard {

    /** A correction is accepted only when the model says it is 100% certain. */
    fun acceptChatCorrection(correction: String, certain: Boolean): Boolean =
        certain && correction.isNotBlank()

    /**
     * Drops summary notes that are about a learner line the user marked as misheard
     * ("ده مش كلامي"), notes without a real tag, and notes that do not show both sentences.
     */
    fun filterSummaryNotes(notes: List<MistakeNote>, dismissedLines: List<String>): List<MistakeNote> {
        val dismissed = dismissedLines.map { SpeechConfidence.normalize(it) }.filter { it.isNotEmpty() }
        return notes.filter { note ->
            if (note.tag.isBlank() || note.tag == MistakeTags.NONE) return@filter false
            // A note must show the learner's sentence and the corrected one to be verifiable.
            if (note.said.isBlank() || note.better.isBlank()) return@filter false
            val said = SpeechConfidence.normalize(note.said)
            if (said.isNotEmpty() && dismissed.any { it == said || it.contains(said) || said.contains(it) }) {
                return@filter false
            }
            true
        }
    }

    /** Keys of words that a reply added (they did not exist in Live Words before it). */
    fun keysAddedByReply(newWords: List<String>, existingKeys: Set<String>): List<String> =
        newWords.map { it.trim().lowercase() }
            .filter { it.isNotEmpty() && it !in existingKeys }
            .distinct()

    /** True when a word looks like it came from this (misheard) learner sentence. */
    fun isWordLinkedToSentence(word: String, said: String): Boolean {
        val key = SpeechConfidence.normalize(word)
        if (key.isEmpty()) return false
        val padded = " " + SpeechConfidence.normalize(said) + " "
        if (padded.trim().isEmpty()) return false
        return padded.contains(" $key ") ||
            padded.contains(" ${key}s ") ||
            padded.contains(" ${key}ed ") ||
            padded.contains(" ${key}ing ")
    }
}

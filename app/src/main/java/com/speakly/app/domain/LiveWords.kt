package com.speakly.app.domain

import com.speakly.app.data.LiveWord

/**
 * Live Words logic: words from a chat come back the next day in new sentences.
 * All functions are pure and return new lists.
 */
object LiveWords {
    const val DAY_MS = 24 * 60 * 60 * 1000L
    const val MAX_STORED = 200
    const val REVIEW_GAP_MS = 3 * DAY_MS

    fun normalize(word: String): String = word.trim().lowercase()

    fun nextDueAt(now: Long): Long = now + DAY_MS

    /**
     * Add new words to the stored list. A word that already exists is not duplicated:
     * its meaning and example are refreshed, and its schedule stays as it is.
     */
    fun merge(existing: List<LiveWord>, incoming: List<LiveWord>, now: Long): List<LiveWord> {
        val result = existing.toMutableList()
        val seenInBatch = HashSet<String>()
        for (word in incoming) {
            val key = normalize(word.word)
            if (key.isEmpty() || !seenInBatch.add(key)) continue
            val index = result.indexOfFirst { normalize(it.word) == key }
            if (index >= 0) {
                val old = result[index]
                result[index] = old.copy(
                    word = word.word.trim(),
                    meaningAr = word.meaningAr.ifBlank { old.meaningAr },
                    example = word.example.ifBlank { old.example }
                )
            } else {
                result.add(
                    LiveWord(
                        word = word.word.trim(),
                        meaningAr = word.meaningAr.trim(),
                        example = word.example.trim(),
                        addedAt = word.addedAt.takeIf { it > 0L } ?: now,
                        dueAt = word.dueAt.takeIf { it > 0L } ?: nextDueAt(now),
                        reviewCount = word.reviewCount,
                        lastReviewedAt = word.lastReviewedAt
                    )
                )
            }
        }
        if (result.size <= MAX_STORED) return result
        // Drop the oldest reviewed words first, then the oldest new words.
        return result.sortedWith(
            compareBy<LiveWord> { if (it.reviewCount > 0) 0 else 1 }
                .thenBy { it.addedAt }
        ).takeLast(MAX_STORED)
    }

    /** Words whose review day has come, oldest first. */
    fun due(words: List<LiveWord>, now: Long, limit: Int = 8): List<LiveWord> =
        words.filter { it.dueAt <= now }
            .sortedBy { it.dueAt }
            .take(limit)

    /** Mark the words that were used in a chat as reviewed and schedule them again later. */
    fun markReviewed(words: List<LiveWord>, reviewedWords: Collection<String>, now: Long): List<LiveWord> {
        val keys = reviewedWords.map { normalize(it) }.filter { it.isNotEmpty() }.toSet()
        if (keys.isEmpty()) return words
        return words.map { word ->
            if (normalize(word.word) in keys) {
                word.copy(
                    reviewCount = word.reviewCount + 1,
                    lastReviewedAt = now,
                    dueAt = now + REVIEW_GAP_MS
                )
            } else {
                word
            }
        }
    }
}

package com.speakly.app

import com.speakly.app.data.MistakeNote
import com.speakly.app.data.SessionMode
import com.speakly.app.data.SessionRecord
import com.speakly.app.domain.ProgressCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class ProgressCalculatorTest {

    private val now = Calendar.getInstance().apply {
        set(2026, Calendar.DECEMBER, 18, 12, 0, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private fun session(
        id: String,
        startedAt: Long,
        durationMs: Long,
        speakingMs: Long,
        notes: List<MistakeNote> = emptyList()
    ) = SessionRecord(
        id = id,
        startedAt = startedAt,
        endedAt = startedAt + durationMs,
        mode = SessionMode.NORMAL,
        speakingMs = speakingMs,
        turns = 5,
        summaryAr = "ملخص",
        strengthsAr = emptyList(),
        notes = notes,
        newWords = emptyList(),
        nextFocusAr = "",
        transcript = emptyList()
    )

    private fun note(tag: String) = MistakeNote(tag, tag, "note")

    @Test
    fun `minutes are rounded to the nearest minute`() {
        assertEquals(0, ProgressCalculator.msToMinutes(-5))
        assertEquals(0, ProgressCalculator.msToMinutes(29_000))
        assertEquals(1, ProgressCalculator.msToMinutes(30_000))
        assertEquals(1, ProgressCalculator.msToMinutes(60_000))
        assertEquals(2, ProgressCalculator.msToMinutes(90_000))
    }

    @Test
    fun `week starts on Saturday at midnight`() {
        val weekStart = ProgressCalculator.startOfWeek(now)
        val cal = Calendar.getInstance().apply { timeInMillis = weekStart }
        assertEquals(Calendar.SATURDAY, cal.get(Calendar.DAY_OF_WEEK))
        assertEquals(0, cal.get(Calendar.HOUR_OF_DAY))
        assertEquals(0, cal.get(Calendar.MINUTE))
        assertTrue(weekStart <= now)
        assertTrue(now - weekStart < 7 * 24 * 60 * 60 * 1000L)
    }

    @Test
    fun `weekly numbers only count sessions of this week`() {
        val weekStart = ProgressCalculator.startOfWeek(now)
        val lastWeek = session("old", weekStart - 2 * 24 * 60 * 60 * 1000L, 600_000, 300_000)
        val thisWeek1 = session("a", weekStart + 60_000, 300_000, 120_000)
        val thisWeek2 = session("b", now - 60_000, 200_000, 60_000)

        val stats = ProgressCalculator.compute(listOf(lastWeek, thisWeek1, thisWeek2), now)

        assertEquals(2, stats.weeklySessions)
        assertEquals(3, stats.totalSessions)
        // 2 + 1 = 3 minutes this week, 5 + 2 + 1 = 8 minutes in total.
        assertEquals(3, stats.weeklySpeakingMinutes)
        assertEquals(8, stats.totalSpeakingMinutes)
        assertEquals(30, stats.weeklyGoalMinutes)
        assertEquals(2, stats.activeDaysThisWeek)
    }

    @Test
    fun `longest session uses full session duration`() {
        val a = session("a", now - 500_000, 180_000, 100_000)
        val b = session("b", now - 400_000, 480_000, 200_000)
        val stats = ProgressCalculator.compute(listOf(a, b), now)
        assertEquals(8, stats.longestSessionMinutes)
    }

    @Test
    fun `top mistakes are counted per session and sorted`() {
        val a = session(
            "a", now - 500_000, 60_000, 30_000,
            listOf(note("past_tense"), note("articles"))
        )
        val b = session(
            "b", now - 400_000, 60_000, 30_000,
            listOf(note("past_tense"), note("past_tense"), note("prepositions"))
        )
        val c = session("c", now -300_000, 60_000, 30_000, listOf(note("past_tense")))
        val stats = ProgressCalculator.compute(listOf(a, b, c), now)

        assertEquals(listOf("past_tense" to 3, "articles" to 1, "prepositions" to 1), stats.topMistakes)
    }

    @Test
    fun `empty history gives zeros`() {
        val stats = ProgressCalculator.compute(emptyList(), now)
        assertEquals(0, stats.totalSessions)
        assertEquals(0, stats.totalSpeakingMinutes)
        assertEquals(0, stats.weeklySpeakingMinutes)
        assertEquals(0, stats.longestSessionMinutes)
        assertTrue(stats.topMistakes.isEmpty())
    }
}

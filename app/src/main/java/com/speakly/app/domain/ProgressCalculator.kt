package com.speakly.app.domain

import com.speakly.app.data.SessionRecord
import java.util.Calendar

data class ProgressStats(
    val totalSpeakingMinutes: Int,
    val totalSessions: Int,
    val longestSessionMinutes: Int,
    val weeklySpeakingMinutes: Int,
    val weeklySessions: Int,
    val weeklyGoalMinutes: Int,
    val activeDaysThisWeek: Int,
    /** Pairs of mistake tag and how many sessions had it. Sorted by count, then tag. */
    val topMistakes: List<Pair<String, Int>>
)

/** Pure progress math. The week starts on Saturday (Egypt). */
object ProgressCalculator {
    const val WEEKLY_GOAL_MINUTES = 30
    private const val DAY_MS = 24 * 60 * 60 * 1000L

    fun msToMinutes(ms: Long): Int {
        if (ms <= 0L) return 0
        return ((ms + 30_000L) / 60_000L).toInt()
    }

    fun startOfDay(now: Long): Long {
        val cal = Calendar.getInstance()
        cal.timeInMillis = now
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    fun startOfWeek(now: Long): Long {
        val cal = Calendar.getInstance()
        cal.timeInMillis = startOfDay(now)
        val dayOfWeek = cal.get(Calendar.DAY_OF_WEEK) // SUNDAY = 1 ... SATURDAY = 7
        val daysSinceSaturday = (dayOfWeek - Calendar.SATURDAY + 7) % 7
        cal.add(Calendar.DAY_OF_YEAR, -daysSinceSaturday)
        return cal.timeInMillis
    }

    fun compute(sessions: List<SessionRecord>, now: Long): ProgressStats {
        val weekStart = startOfWeek(now)
        val weekSessions = sessions.filter { it.startedAt >= weekStart && it.startedAt <= now + DAY_MS }

        val mistakeCounts = LinkedHashMap<String, Int>()
        for (session in sessions) {
            for (tag in session.notes.map { it.tag }.distinct()) {
                if (tag.isBlank() || tag == "none") continue
                mistakeCounts[tag] = (mistakeCounts[tag] ?: 0) + 1
            }
        }
        val top = mistakeCounts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .take(3)
            .map { it.key to it.value }

        val longestMs = sessions.maxOfOrNull { (it.endedAt - it.startedAt).coerceAtLeast(0L) } ?: 0L

        return ProgressStats(
            totalSpeakingMinutes = msToMinutes(sessions.sumOf { it.speakingMs }),
            totalSessions = sessions.size,
            longestSessionMinutes = msToMinutes(longestMs),
            weeklySpeakingMinutes = msToMinutes(weekSessions.sumOf { it.speakingMs }),
            weeklySessions = weekSessions.size,
            weeklyGoalMinutes = WEEKLY_GOAL_MINUTES,
            activeDaysThisWeek = weekSessions.map { startOfDay(it.startedAt) }.distinct().size,
            topMistakes = top
        )
    }
}

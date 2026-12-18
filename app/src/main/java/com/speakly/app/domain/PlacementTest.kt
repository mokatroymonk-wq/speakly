package com.speakly.app.domain

import com.speakly.app.data.CefrLevel
import com.speakly.app.data.SelfLevel

data class PlacementQuestion(
    val id: Int,
    val promptEn: String,
    val promptAr: String,
    val level: CefrLevel
)

/**
 * Short spoken placement test: six questions, about two minutes in total.
 * The AI can grade the answers; [estimateLevel] is the offline fallback.
 */
object PlacementTest {
    const val TOTAL_SECONDS = 120
    const val QUESTION_SECONDS = 20

    val questions: List<PlacementQuestion> = listOf(
        PlacementQuestion(
            1,
            "Tell me about yourself. What is your name and what do you do?",
            "عرّفني بنفسك: اسمك إيه وإيه شغلك؟",
            CefrLevel.A1
        ),
        PlacementQuestion(
            2,
            "What did you do yesterday? Tell me two or three things.",
            "عملت إيه إمبارح؟ قولّي حاجتين أو تلاتة.",
            CefrLevel.A1
        ),
        PlacementQuestion(
            3,
            "Describe your favorite place in your city.",
            "اوصف مكانك المفضل في مدينتك.",
            CefrLevel.A2
        ),
        PlacementQuestion(
            4,
            "What are you going to do this weekend?",
            "هتعمل إيه في الويك إند؟",
            CefrLevel.A2
        ),
        PlacementQuestion(
            5,
            "Do you think learning English is important? Why?",
            "تفتكر تعلّم الإنجليزي مهم؟ ليه؟",
            CefrLevel.B1
        ),
        PlacementQuestion(
            6,
            "What would you do if you had a free month?",
            "هتعمل إيه لو كان عندك شهر فاضي؟",
            CefrLevel.B1
        )
    )

    private val pastSignals = listOf(
        " yesterday ", " last ", " ago ", " went ", " was ", " were ", " did ", " had ",
        " saw ", " ate ", " visited ", " played ", " watched ", " studied ", " worked ",
        " bought ", " made ", " took ", " came ", " got "
    )
    private val complexSignals = listOf(
        " because ", " but ", " if ", " would ", " will ", " going to ", " think ",
        " important ", " although ", " when ", " which ", " that ", " so ", " also ",
        " usually ", " probably ", " should ", " could ", " maybe ", " however "
    )
    private val wordRegex = Regex("[A-Za-z']+")

    /** Offline estimate from the spoken answers (speech-to-text text). */
    fun estimateLevel(answers: List<String>, selfLevel: SelfLevel): CefrLevel {
        val cleaned = answers.map { it.trim() }.filter { it.isNotEmpty() }
        if (cleaned.isEmpty()) return CefrLevel.A1

        val total = cleaned.sumOf { scoreAnswer(it) }
        val enoughAnswers = cleaned.size >= 4

        val base = when {
            total >= 20 && enoughAnswers -> CefrLevel.B1
            total >= 9 -> CefrLevel.A2
            else -> CefrLevel.A1
        }
        return when (selfLevel) {
            SelfLevel.INTERMEDIATE ->
                if (base == CefrLevel.A2 && total >= 12 && enoughAnswers) CefrLevel.B1 else base

            SelfLevel.SOME ->
                if (base == CefrLevel.A1 && total >= 6 && cleaned.size >= 2) CefrLevel.A2 else base

            SelfLevel.BEGINNER -> base
        }
    }

    /** Score one answer from 0 to 5: length, past tense, linking words, rich vocabulary. */
    fun scoreAnswer(answer: String): Int {
        val words = wordRegex.findAll(answer).map { it.value.lowercase() }.toList()
        val n = words.size
        if (n == 0) return 0

        var score = when {
            n < 4 -> 0
            n <= 7 -> 1
            n <= 14 -> 2
            else -> 3
        }
        val text = " " + words.joinToString(" ") + " "
        if (n >= 6 && pastSignals.any { text.contains(it) }) score += 1
        if (n >= 8 && complexSignals.any { text.contains(it) }) score += 1
        val distinct = words.toSet().size
        if (n >= 12 && distinct >= 10 && words.any { it.length >= 7 }) score += 1
        return score.coerceAtMost(5)
    }

    /** Where the learner starts. B1 learners start at A2 to build confidence first. */
    fun startLevelFor(actual: CefrLevel): CefrLevel = when (actual) {
        CefrLevel.A1 -> CefrLevel.A1
        CefrLevel.A2 -> CefrLevel.A2
        CefrLevel.B1 -> CefrLevel.A2
    }

    fun resultTextAr(actual: CefrLevel, start: CefrLevel): String =
        if (actual == start) {
            "مستواك الحقيقي ${actual.code}، وهنبدأ المحادثات من نفس المستوى."
        } else {
            "مستواك الحقيقي ${actual.code}، وهنبدأ من ${start.code} عشان نبني ثقتك الأول."
        }
}

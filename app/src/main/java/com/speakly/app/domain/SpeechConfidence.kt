package com.speakly.app.domain

/** How clear a speech-recognition result is. Used to avoid correcting misheard text. */
data class SpeechAssessment(
    val unclear: Boolean,
    val confidence: Float?,
    val needsConfirm: Boolean,
    val reason: String
)

/**
 * Decides whether a speech-to-text result is clear enough to send to the AI.
 * Unclear speech is never corrected: the learner is asked to say it again.
 * This is pure Kotlin so every rule is unit tested.
 */
object SpeechConfidence {
    const val UNCLEAR_CONFIDENCE = 0.70f
    const val CONFIRM_CONFIDENCE = 0.88f
    const val ALTERNATIVE_AGREEMENT = 0.55f
    const val CONFIRM_AGREEMENT = 0.75f

    private val fillers = setOf(
        "uh", "um", "umm", "hmm", "hmmm", "mmm", "mm", "ah", "eh", "er", "erm", "hm", "huh"
    )

    /**
     * @param confidence recognizer confidence of the best result, when the device reports it.
     * @param alternatives other hypotheses from the recognizer (best alternative is index 1).
     * @param fromVoice false for text the learner typed by hand.
     * @param firstSession true for the learner's first chat (extra confirmation).
     */
    fun assess(
        text: String,
        confidence: Float?,
        alternatives: List<String> = emptyList(),
        fromVoice: Boolean = true,
        firstSession: Boolean = false
    ): SpeechAssessment {
        if (!fromVoice) return SpeechAssessment(false, 1f, false, "typed")
        val trimmed = text.trim()
        val conf = confidence?.takeIf { !it.isNaN() }?.coerceIn(0f, 1f)
        val words = normalize(trimmed).split(' ').filter { it.isNotEmpty() }

        val unclearReason = when {
            trimmed.length < 2 || !trimmed.any { it.isLetter() } -> "no_speech"
            words.isNotEmpty() && words.all { it in fillers } -> "filler"
            conf != null && conf < UNCLEAR_CONFIDENCE -> "low_confidence"
            conf == null && alternatives.size >= 2 && similarity(trimmed, alternatives[1]) < ALTERNATIVE_AGREEMENT -> "disagreement"
            else -> null
        }
        if (unclearReason != null) {
            return SpeechAssessment(unclear = true, confidence = conf, needsConfirm = false, reason = unclearReason)
        }

        val disagree = alternatives.size >= 2 && similarity(trimmed, alternatives[1]) < CONFIRM_AGREEMENT
        val needsConfirm = firstSession || conf == null || conf < CONFIRM_CONFIDENCE || disagree
        return SpeechAssessment(
            unclear = false,
            confidence = conf,
            needsConfirm = needsConfirm,
            reason = when {
                needsConfirm && firstSession -> "first_session"
                needsConfirm && conf == null -> "no_confidence"
                needsConfirm && conf!! < CONFIRM_CONFIDENCE -> "medium_confidence"
                needsConfirm -> "disagreement"
                else -> "clear"
            }
        )
    }

    /** Lowercase, keep letters, digits and single spaces. */
    fun normalize(s: String): String {
        val sb = StringBuilder(s.length)
        var lastSpace = true
        for (ch in s.lowercase()) {
            if (ch.isLetterOrDigit()) {
                sb.append(ch)
                lastSpace = false
            } else if (!lastSpace) {
                sb.append(' ')
                lastSpace = true
            }
        }
        return sb.toString().trim()
    }

    /**
     * Similarity of two hypotheses, 0..1.
     * Whole sentences are compared word by word; single words by character bigrams.
     */
    fun similarity(a: String, b: String): Float {
        val na = normalize(a)
        val nb = normalize(b)
        if (na == nb) return 1f
        if (na.isEmpty() || nb.isEmpty()) return 0f
        val wa = na.split(' ').distinct()
        val wb = nb.split(' ').distinct()
        if (wa.size >= 2 && wb.size >= 2) {
            val common = wa.count { it in wb }
            return (2f * common) / (wa.size + wb.size).toFloat()
        }
        val x = na.replace(" ", "")
        val y = nb.replace(" ", "")
        if (x.length < 2 || y.length < 2) return 0f
        val bigrams = HashMap<String, Int>()
        for (i in 0 until x.length - 1) {
            val g = x.substring(i, i + 2)
            bigrams[g] = (bigrams[g] ?: 0) + 1
        }
        var common = 0
        for (i in 0 until y.length - 1) {
            val g = y.substring(i, i + 2)
            val count = bigrams[g] ?: 0
            if (count > 0) {
                common++
                bigrams[g] = count - 1
            }
        }
        return (2f * common) / ((x.length - 1) + (y.length - 1)).toFloat()
    }
}

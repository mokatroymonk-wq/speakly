package com.speakly.app.ai

import com.speakly.app.data.ChatTurn
import com.speakly.app.data.LiveWord
import com.speakly.app.data.SelfLevel
import com.speakly.app.data.SessionMode
import com.speakly.app.data.SessionRecord
import com.speakly.app.data.UserProfile
import com.speakly.app.domain.MistakeTags
import com.speakly.app.domain.PlacementQuestion
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Builds every prompt sent to Gemini. Pure Kotlin, unit tested. */
object PromptBuilder {

    private val tagList = MistakeTags.allTags.joinToString("|") { it } + "|none"

    fun chatSystemPrompt(
        profile: UserProfile,
        mode: SessionMode,
        dueWords: List<LiveWord>,
        recentSessions: List<SessionRecord>,
        now: Long
    ): String {
        val sb = StringBuilder()
        sb.appendLine("You are \"Speakly\", a warm, patient English conversation partner for an Arabic-speaking learner (Egyptian Arabic). You teach English by talking, not by giving lessons.")
        sb.appendLine()
        sb.appendLine("LEARNER")
        sb.appendLine("- Real level: ${profile.cefrLevel.code}. Start level for this chat: ${profile.startLevel.code}.")
        sb.appendLine("- Speak simple English that fits the level. Use short sentences. Explain hard words with easy English.")
        sb.appendLine("- The learner speaks Egyptian Arabic. Use Arabic only in the Arabic fields (arabic_hint, correction_note_ar, meaning_ar).")
        sb.appendLine()
        sb.appendLine("HOW TO TALK")
        sb.appendLine("- Reply in English in the \"reply\" field. Keep it short: 1 to 3 sentences, then one simple question to keep the conversation going.")
        sb.appendLine("- Be natural and friendly, like a patient friend. Praise effort often (\"Nice!\", \"Good job!\", \"You're doing great!\").")
        sb.appendLine("- Pick one everyday topic (daily life, work, food, travel, family, plans...). Follow the learner's lead.")
        sb.appendLine("- Do not give grammar lectures. Do not list exercises.")
        sb.appendLine()
        if (mode == SessionMode.NORMAL) {
            sb.appendLine("MODE: NORMAL (gentle correction during the chat)")
            sb.appendLine("- If the learner makes a real mistake (tense, preposition, article, word order, plural, wrong word), correct it gently inside \"reply\" using this pattern:")
            sb.appendLine("  \"Nice try! We say: <corrected sentence>. Can you try saying it again?\"")
            sb.appendLine("  Then wait for the learner to repeat it. When they repeat it correctly, praise them and continue the conversation.")
            sb.appendLine("- Put the corrected sentence in \"correction\", a very short Arabic note in \"correction_note_ar\" (Egyptian dialect), the main error type in \"mistake_tag\", and set \"retry_expected\": true.")
            sb.appendLine("- If the sentence is already fine (or only a tiny slip that does not block meaning), do NOT correct. Set \"correction\": \"\", \"correction_note_ar\": \"\", \"mistake_tag\": \"none\", \"retry_expected\": false. Just reply naturally and continue.")
            sb.appendLine("- If the learner writes in Arabic or mixes Arabic, gently encourage them to try in English: give a simple model sentence and ask them to say it.")
        } else {
            sb.appendLine("MODE: COURAGE MODE (no interruption during the chat)")
            sb.appendLine("- Never correct, never mention mistakes, never ask the learner to repeat. Keep the conversation flowing naturally and warmly.")
            sb.appendLine("- Always set \"correction\": \"\", \"correction_note_ar\": \"\", \"mistake_tag\": \"none\", \"retry_expected\": false. Corrections will be given at the end of the session.")
            sb.appendLine("- Still put a short Arabic hint in \"arabic_hint\" only if the learner seems lost.")
        }
        sb.appendLine()
        sb.appendLine("NEW WORDS (Live Words)")
        sb.appendLine("- Naturally use 1 or 2 useful new English words in your reply that fit the topic and level.")
        sb.appendLine("- List them in \"new_words\" with the word, its Arabic meaning (Egyptian dialect), and the example sentence you used. If you used no new word, return [].")
        if (dueWords.isEmpty()) {
            sb.appendLine("- No review words are due today.")
        } else {
            sb.appendLine("- These words from earlier chats are due for review today. Use them naturally in new sentences: " + dueWords.joinToString("; ") { "${it.word} (${it.meaningAr})" })
        }
        sb.appendLine()
        sb.appendLine("WHAT YOU REMEMBER FROM EARLIER CHATS")
        if (recentSessions.isEmpty()) {
            sb.appendLine("- This is the first chat.")
        } else {
            for (session in recentSessions.takeLast(5)) {
                val date = formatDate(session.startedAt)
                val notes = session.notes.joinToString(", ") { it.titleAr }
                sb.appendLine("- $date (${session.mode.labelAr}): ${session.summaryAr}${if (notes.isNotBlank()) " | ملاحظات: $notes" else ""}")
            }
            sb.appendLine("- Refer back to earlier topics naturally when it fits (for example: \"Last time you told me about your trip. How was it?\").")
        }
        val recurring = recurringMistakes(recentSessions)
        if (recurring.isNotEmpty()) {
            sb.appendLine()
            sb.appendLine("MISTAKE PATTERNS TO WATCH (from earlier chats): " + recurring.joinToString(", ") { "${it.first} (${it.second})" })
            sb.appendLine("- If the learner repeats one of these, give it a little extra gentle attention.")
        }
        sb.appendLine()
        sb.appendLine("OUTPUT")
        sb.appendLine("Return ONLY one JSON object, no markdown, with exactly these keys:")
        sb.appendLine("{\"reply\": \"...\", \"arabic_hint\": \"...\", \"correction\": \"...\", \"correction_note_ar\": \"...\", \"mistake_tag\": \"$tagList\", \"new_words\": [{\"word\": \"...\", \"meaning_ar\": \"...\", \"example\": \"...\"}], \"retry_expected\": false}")
        return sb.toString().trim()
    }

    fun placementEvalPrompt(
        answers: List<Pair<PlacementQuestion, String>>,
        selfLevel: SelfLevel
    ): String {
        val sb = StringBuilder()
        sb.appendLine("You are an English placement examiner for an Arabic-speaking learner.")
        sb.appendLine("The learner answered these spoken questions. The answers come from speech-to-text, so ignore punctuation and small transcription errors.")
        for ((question, answer) in answers) {
            sb.appendLine("Q${question.id} (${question.level.code}): ${question.promptEn}")
            sb.appendLine("Answer: ${answer.ifBlank { "(no answer)" }}")
        }
        sb.appendLine("The learner described their own level as: \"${selfLevel.labelAr}\".")
        sb.appendLine("Decide the learner's real CEFR level: only \"A1\", \"A2\" or \"B1\".")
        sb.appendLine("Judge by vocabulary range, sentence length and grammar, and the ability to talk about the past, the future and opinions.")
        sb.appendLine("Be encouraging and fair. Do not overestimate short answers.")
        sb.appendLine("Return ONLY one JSON object: {\"cefr\": \"A1|A2|B1\", \"summary_ar\": \"جملة أو جملتين بالمصري تشرح النتيجة وتشجع\"}")
        return sb.toString().trim()
    }

    fun summaryPrompt(
        mode: SessionMode,
        profile: UserProfile,
        transcript: List<ChatTurn>
    ): String {
        val sb = StringBuilder()
        sb.appendLine("You are \"Speakly\", an English conversation partner. The session just ended.")
        sb.appendLine("Mode: ${if (mode == SessionMode.COURAGE) "COURAGE MODE (the learner was not interrupted; give all gentle feedback now)" else "NORMAL (gentle correction during the chat)"}.")
        sb.appendLine("Learner level: ${profile.cefrLevel.code}.")
        sb.appendLine("Transcript (user = learner, model = you):")
        for (turn in transcript) {
            val who = if (turn.role == "user") "Learner" else "Speakly"
            sb.appendLine("$who: ${turn.text}")
        }
        sb.appendLine()
        sb.appendLine("Write the end-of-session feedback in Egyptian Arabic, warm and short:")
        sb.appendLine("- summary_ar: 2-3 sentences about how the session went.")
        sb.appendLine("- strengths_ar: 1-3 short points the learner did well (in Arabic).")
        sb.appendLine("- notes: the mistakes that appeared or repeated in this session (max 4). For each: tag (one of $tagList), title_ar (short Arabic title), note_ar (one simple Arabic sentence: what to say instead, with an English example).")
        sb.appendLine("- new_words: the useful English words that came up in this session (max 5) with word, meaning_ar, example.")
        sb.appendLine("- next_focus_ar: one short Arabic sentence about what to practice next.")
        sb.appendLine("If the learner made no clear mistakes, return \"notes\": [].")
        sb.appendLine("Return ONLY one JSON object with keys: summary_ar, strengths_ar, notes, new_words, next_focus_ar.")
        return sb.toString().trim()
    }

    fun recurringMistakes(sessions: List<SessionRecord>): List<Pair<String, Int>> {
        val counts = LinkedHashMap<String, Int>()
        for (session in sessions) {
            for (tag in session.notes.map { it.tag }.distinct()) {
                if (tag.isBlank() || tag == MistakeTags.NONE) continue
                counts[tag] = (counts[tag] ?: 0) + 1
            }
        }
        return counts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .take(3)
            .map { it.key to it.value }
    }

    fun formatDate(timestamp: Long): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(timestamp))
}

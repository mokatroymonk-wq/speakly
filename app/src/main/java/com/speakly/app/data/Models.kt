package com.speakly.app.data

/** CEFR level shown to the learner. */
enum class CefrLevel(val code: String, val labelAr: String) {
    A1("A1", "مبتدئ (A1)"),
    A2("A2", "أساسي (A2)"),
    B1("B1", "متوسط (B1)");

    companion object {
        fun fromCode(code: String?): CefrLevel =
            entries.firstOrNull { it.code.equals(code?.trim(), ignoreCase = true) } ?: A1
    }
}

/** Level the learner picks about themselves before the placement test. */
enum class SelfLevel(val code: String, val labelAr: String, val hintAr: String) {
    BEGINNER("beginner", "مبتدئ جدًا", "لسه بادئ، أعرف كلمات بسيطة"),
    SOME("some", "أعرف شوية", "أقدر أقول جمل قصيرة"),
    INTERMEDIATE("intermediate", "متوسط", "أقدر أتكلم في مواضيع بسيطة");

    companion object {
        fun fromCode(code: String?): SelfLevel =
            entries.firstOrNull { it.code == code } ?: BEGINNER
    }
}

enum class SessionMode(val code: String, val labelAr: String, val descAr: String) {
    NORMAL("normal", "محادثة عادية", "أصحح لك بلطف أول ما تغلط"),
    COURAGE("courage", "Courage Mode", "مش هقاطعك. الملاحظات في آخر الجلسة");

    companion object {
        fun fromCode(code: String?): SessionMode =
            entries.firstOrNull { it.code == code } ?: NORMAL
    }
}

enum class VoiceGender(val code: String, val labelAr: String) {
    MALE("male", "صوت رجالي"),
    FEMALE("female", "صوت حريمي");

    companion object {
        fun fromCode(code: String?): VoiceGender =
            entries.firstOrNull { it.code == code } ?: FEMALE
    }
}

enum class Accent(val code: String, val labelAr: String, val localeTag: String) {
    US("us", "أمريكية", "en-US"),
    UK("uk", "بريطانية", "en-GB");

    companion object {
        fun fromCode(code: String?): Accent =
            entries.firstOrNull { it.code == code } ?: US
    }
}

data class UserProfile(
    val language: String = "en",
    val selfLevel: SelfLevel = SelfLevel.BEGINNER,
    val placementDone: Boolean = false,
    val cefrLevel: CefrLevel = CefrLevel.A1,
    val startLevel: CefrLevel = CefrLevel.A1,
    val placementSummaryAr: String = "",
    val createdAt: Long = 0L
)

data class AppSettings(
    val voiceGender: VoiceGender = VoiceGender.FEMALE,
    val accent: Accent = Accent.US,
    val speechRate: Float = 1.0f
)

/** A word the learner met in a chat. It comes back in new sentences the next day. */
data class LiveWord(
    val word: String,
    val meaningAr: String,
    val example: String,
    val addedAt: Long,
    val dueAt: Long,
    val reviewCount: Int = 0,
    val lastReviewedAt: Long = 0L
)

/**
 * One gentle correction note.
 * [said] is the learner's sentence as heard by the app, [better] is the corrected sentence.
 * Both are empty for old stored sessions.
 */
data class MistakeNote(
    val tag: String,
    val titleAr: String,
    val noteAr: String,
    val said: String = "",
    val better: String = ""
)

/** One turn of a conversation. [role] is "user" or "model". */
data class ChatTurn(val role: String, val text: String)

data class SessionRecord(
    val id: String,
    val startedAt: Long,
    val endedAt: Long,
    val mode: SessionMode,
    val speakingMs: Long,
    val turns: Int,
    val summaryAr: String,
    val strengthsAr: List<String>,
    val notes: List<MistakeNote>,
    val newWords: List<LiveWord>,
    val nextFocusAr: String,
    val transcript: List<ChatTurn>
)

package com.speakly.app.domain

/** Mistake categories shared by the AI prompt, the summary and the progress screen. */
object MistakeTags {
    const val NONE = "none"

    private val titles: Map<String, String> = linkedMapOf(
        "past_tense" to "الماضي",
        "present_tense" to "المضارع",
        "future" to "المستقبل",
        "articles" to "a / an / the",
        "prepositions" to "حروف الجر",
        "plurals" to "الجمع",
        "word_order" to "ترتيب الكلمات",
        "questions" to "السؤال",
        "subject_verb_agreement" to "الفعل والفاعل",
        "vocabulary" to "اختيار الكلمة",
        "pronunciation" to "النطق",
        "other" to "أخطاء تانية"
    )

    val allTags: List<String> get() = titles.keys.toList()

    fun titleFor(tag: String): String = titles[tag] ?: "أخطاء تانية"

    fun isValid(tag: String): Boolean = tag == NONE || titles.containsKey(tag)

    fun normalize(tag: String?): String {
        val t = tag?.trim()?.lowercase().orEmpty()
        return when {
            t.isEmpty() || t == NONE -> NONE
            titles.containsKey(t) -> t
            else -> "other"
        }
    }
}

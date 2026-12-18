package com.speakly.app.speech

import com.speakly.app.data.Accent
import com.speakly.app.data.VoiceGender

/** One Kokoro voice choice exposed in settings. */
data class KokoroVoice(
    val id: String,
    val accent: Accent,
    val gender: VoiceGender,
    val labelAr: String
)

/** The four English Kokoro voices used by Speakly (two accents x two genders). */
object KokoroVoices {
    val all: List<KokoroVoice> = listOf(
        KokoroVoice("af_heart", Accent.US, VoiceGender.FEMALE, "أمريكي حريمي"),
        KokoroVoice("am_michael", Accent.US, VoiceGender.MALE, "أمريكي رجالي"),
        KokoroVoice("bf_emma", Accent.UK, VoiceGender.FEMALE, "بريطاني حريمي"),
        KokoroVoice("bm_george", Accent.UK, VoiceGender.MALE, "بريطاني رجالي")
    )

    fun pick(accent: Accent, gender: VoiceGender): KokoroVoice =
        all.firstOrNull { it.accent == accent && it.gender == gender } ?: all.first()

    fun forId(id: String): KokoroVoice? = all.firstOrNull { it.id == id }
}

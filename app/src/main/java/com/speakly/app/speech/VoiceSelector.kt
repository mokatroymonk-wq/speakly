package com.speakly.app.speech

import com.speakly.app.data.Accent
import com.speakly.app.data.VoiceGender

/** A TTS voice without Android types, so the choice logic can be unit tested. */
data class VoiceInfo(val name: String, val localeTag: String)

/**
 * Android TTS voices do not expose a gender field. We guess it from the voice name
 * and pick the best match for the requested accent and gender.
 */
object VoiceSelector {

    private val femaleHints = listOf(
        "female", "-f-", "_f_", "woman", "samantha", "victoria", "karen", "moira", "tessa",
        "fiona", "serena", "kate", "zira", "susan", "allison", "ava", "nicky", "joanna",
        "salli", "kimberly", "ivy", "aria", "jenny", "sonia", "libby", "emma", "amy",
        "olivia", "catherine", "claire", "emily", "heather", "linda", "michelle", "nicole",
        "sarah", "stephanie", "tiffany", "veena", "zoe", "hazel", "maisie", "sara", "laura",
        "alice", "amelie", "anna", "carmit", "ellen", "ioana", "kanya", "lekha", "mariska",
        "melina", "milena", "monica", "nora", "paulina"
    )

    private val maleHints = listOf(
        "male", "-m-", "_m_", "man", "daniel", "alex", "fred", "tom", "aaron", "arthur",
        "gordon", "rishi", "oliver", "thomas", "guy", "ryan", "brian", "christopher", "eric",
        "roger", "steffan", "george", "james", "matthew", "joey", "justin", "kevin", "stephen",
        "david", "mark", "richard", "sean", "william", "liam", "noah", "ethan", "lucas",
        "mason", "jack", "harry", "charlie", "ben", "adam", "andrew", "anthony", "carl",
        "craig", "edward", "frank", "henry", "joe", "john", "michael", "paul", "peter",
        "robert", "steve", "tim", "tony", "victor"
    )

    fun guessGender(voiceName: String): VoiceGender? {
        val n = voiceName.lowercase()
        // "female" contains "male", so check female hints first.
        if (femaleHints.any { n.contains(it) }) return VoiceGender.FEMALE
        if (maleHints.any { n.contains(it) }) return VoiceGender.MALE
        return null
    }

    fun normalizeLocale(tag: String): String = tag.trim().lowercase().replace('_', '-')

    fun matchesAccent(voice: VoiceInfo, accent: Accent): Boolean {
        val locale = normalizeLocale(voice.localeTag)
        val country = if (accent == Accent.UK) "gb" else "us"
        return locale == "en-$country" || locale.startsWith("en-$country-")
    }

    fun pickBest(voices: List<VoiceInfo>, accent: Accent, gender: VoiceGender): VoiceInfo? {
        val english = voices.filter { normalizeLocale(it.localeTag).startsWith("en") }
        if (english.isEmpty()) return null
        val sameAccent = english.filter { matchesAccent(it, accent) }
        val pool = if (sameAccent.isNotEmpty()) sameAccent else english
        return pool.maxByOrNull { voice ->
            var score = 0
            if (guessGender(voice.name) == gender) score += 4
            if (matchesAccent(voice, accent)) score += 2
            if (voice.name.contains("local", ignoreCase = true)) score += 1
            score
        }
    }

    /** True when the device has a voice for the requested accent and gender. */
    fun hasExactMatch(voices: List<VoiceInfo>, accent: Accent, gender: VoiceGender): Boolean =
        voices.any { matchesAccent(it, accent) && guessGender(it.name) == gender }
}

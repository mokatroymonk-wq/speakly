package com.speakly.app

import com.speakly.app.data.Accent
import com.speakly.app.data.VoiceGender
import com.speakly.app.speech.VoiceInfo
import com.speakly.app.speech.VoiceSelector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceSelectorTest {

    private val voices = listOf(
        VoiceInfo("en-us-x-sfg#female_1-local", "en_US"),
        VoiceInfo("en-us-x-tpd#male_1-local", "en_US"),
        VoiceInfo("en-gb-x-gba#female_2-local", "en_GB"),
        VoiceInfo("en-gb-x-gbb#male_2-local", "en_GB"),
        VoiceInfo("ar-eg-x-abc#female_1-local", "ar_EG")
    )

    @Test
    fun `female is checked before male because female contains male`() {
        assertEquals(VoiceGender.FEMALE, VoiceSelector.guessGender("en-us-x-sfg#female_1-local"))
        assertEquals(VoiceGender.MALE, VoiceSelector.guessGender("en-us-x-tpd#male_1-local"))
        assertEquals(VoiceGender.FEMALE, VoiceSelector.guessGender("Samantha"))
        assertEquals(VoiceGender.MALE, VoiceSelector.guessGender("Daniel"))
        assertNull(VoiceSelector.guessGender("en-us-x-xyz-local"))
    }

    @Test
    fun `picks the requested accent and gender`() {
        assertEquals(
            "en-gb-x-gbb#male_2-local",
            VoiceSelector.pickBest(voices, Accent.UK, VoiceGender.MALE)?.name
        )
        assertEquals(
            "en-us-x-sfg#female_1-local",
            VoiceSelector.pickBest(voices, Accent.US, VoiceGender.FEMALE)?.name
        )
        assertTrue(VoiceSelector.hasExactMatch(voices, Accent.UK, VoiceGender.MALE))
        assertFalse(VoiceSelector.hasExactMatch(listOf(VoiceInfo("en-us-x-xyz-local", "en-US")), Accent.UK, VoiceGender.MALE))
    }

    @Test
    fun `falls back to another English voice when the accent is missing`() {
        val onlyUs = listOf(
            VoiceInfo("en-us-x-sfg#female_1-local", "en_US"),
            VoiceInfo("en-us-x-tpd#male_1-local", "en_US")
        )
        val picked = VoiceSelector.pickBest(onlyUs, Accent.UK, VoiceGender.MALE)
        assertEquals("en-us-x-tpd#male_1-local", picked?.name)
        assertNull(VoiceSelector.pickBest(listOf(VoiceInfo("ar-eg-x-abc", "ar_EG")), Accent.US, VoiceGender.MALE))
        assertNull(VoiceSelector.pickBest(emptyList(), Accent.US, VoiceGender.FEMALE))
    }
}

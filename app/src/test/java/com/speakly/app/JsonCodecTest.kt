package com.speakly.app

import com.speakly.app.data.Accent
import com.speakly.app.data.AppSettings
import com.speakly.app.data.CefrLevel
import com.speakly.app.data.ChatTurn
import com.speakly.app.data.JsonCodec
import com.speakly.app.data.LiveWord
import com.speakly.app.data.MistakeNote
import com.speakly.app.data.SelfLevel
import com.speakly.app.data.SessionMode
import com.speakly.app.data.SessionRecord
import com.speakly.app.data.UserProfile
import com.speakly.app.data.VoiceGender
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JsonCodecTest {

    @Test
    fun `profile survives a round trip`() {
        val profile = UserProfile(
            language = "en",
            selfLevel = SelfLevel.INTERMEDIATE,
            placementDone = true,
            cefrLevel = CefrLevel.B1,
            startLevel = CefrLevel.A2,
            placementSummaryAr = "مستواك حلو",
            createdAt = 123456789L
        )
        assertEquals(profile, JsonCodec.profileFromJson(JsonCodec.profileToJson(profile)))
        assertNull(JsonCodec.profileFromJson("not json"))
    }

    @Test
    fun `settings survive a round trip and bad values fall back to defaults`() {
        val settings = AppSettings(VoiceGender.MALE, Accent.UK, 1.05f)
        val back = JsonCodec.settingsFromJson(JsonCodec.settingsToJson(settings))
        assertEquals(VoiceGender.MALE, back.voiceGender)
        assertEquals(Accent.UK, back.accent)
        assertEquals(1.05f, back.speechRate, 0.0001f)

        val defaults = JsonCodec.settingsFromJson("{broken")
        assertEquals(AppSettings(), defaults)

        val clamped = JsonCodec.settingsFromJson("""{"voiceGender":"female","accent":"us","speechRate":9.0}""")
        assertEquals(1.2f, clamped.speechRate, 0.0001f)
    }

    @Test
    fun `words survive a round trip`() {
        val words = listOf(
            LiveWord("market", "سوق", "I went to the market.", 10L, 20L, 2, 15L),
            LiveWord("library", "مكتبة", "The library is quiet.", 11L, 21L)
        )
        val back = JsonCodec.wordsFromJson(JsonCodec.wordsToJson(words))
        assertEquals(2, back.size)
        assertEquals(words[0], back[0])
        assertEquals(words[1], back[1])
        assertTrue(JsonCodec.wordsFromJson("oops").isEmpty())
        assertTrue(JsonCodec.wordsFromJson("""[{"word":""},{"meaningAr":"x"}]""").isEmpty())
    }

    @Test
    fun `sessions survive a round trip`() {
        val session = SessionRecord(
            id = "s-1",
            startedAt = 100L,
            endedAt = 200L,
            mode = SessionMode.COURAGE,
            speakingMs = 60_000L,
            turns = 4,
            summaryAr = "ملخص",
            strengthsAr = listOf("ثقة", "نطق حلو"),
            notes = listOf(
                MistakeNote("past_tense", "الماضي", "قل went", said = "I go yesterday", better = "I went yesterday"),
                MistakeNote("articles", "a / an / the", "ملاحظة قديمة")
            ),
            newWords = listOf(LiveWord("market", "سوق", "example", 1L, 2L)),
            nextFocusAr = "الماضي",
            transcript = listOf(ChatTurn("user", "hello"), ChatTurn("model", "hi"))
        )
        val back = JsonCodec.sessionsFromJson(JsonCodec.sessionsToJson(listOf(session)))
        assertEquals(listOf(session), back)
        assertTrue(JsonCodec.sessionsFromJson("nope").isEmpty())
        assertTrue(JsonCodec.sessionsFromJson("""[{"summaryAr":"no id"}]""").isEmpty())

        // Old sessions without said/better still load with empty values.
        val old = JsonCodec.sessionsFromJson(
            """[{"id":"s-old","notes":[{"tag":"past_tense","titleAr":"الماضي","noteAr":"قل went"}]}]"""
        )
        assertEquals(1, old.size)
        assertEquals("", old[0].notes[0].said)
        assertEquals("", old[0].notes[0].better)
    }
}

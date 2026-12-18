package com.speakly.app

import com.speakly.app.data.Accent
import com.speakly.app.data.VoiceGender
import com.speakly.app.speech.KokoroModel
import com.speakly.app.speech.KokoroVoices
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class KokoroVoicesTest {

    @Test
    fun `there are at least four voices covering both accents and genders`() {
        assertTrue(KokoroVoices.all.size >= 4)
        Accent.entries.forEach { accent ->
            VoiceGender.entries.forEach { gender ->
                val voice = KokoroVoices.pick(accent, gender)
                assertEquals(accent, voice.accent)
                assertEquals(gender, voice.gender)
            }
        }
        assertEquals(listOf("af_heart", "am_michael", "bf_emma", "bm_george").toSet(), KokoroVoices.all.map { it.id }.toSet())
    }

    @Test
    fun `voice ids follow Kokoro naming - first letter language, second letter gender`() {
        KokoroVoices.all.forEach { voice ->
            assertEquals(if (voice.gender == VoiceGender.FEMALE) 'f' else 'm', voice.id[1])
            assertEquals(if (voice.accent == Accent.US) 'a' else 'b', voice.id[0])
        }
        assertNotNull(KokoroVoices.forId("bf_emma"))
        assertNull(KokoroVoices.forId("xx_unknown"))
    }

    @Test
    fun `model constants describe the official Kokoro-82M bundle`() {
        assertEquals("kokoro_int8_gpu_fp16.litertlm", KokoroModel.FILE_NAME)
        assertTrue(KokoroModel.DOWNLOAD_URL.startsWith("https://huggingface.co/litert-community/Kokoro-82M/resolve/"))
        assertTrue(KokoroModel.DOWNLOAD_URL.endsWith("/" + KokoroModel.FILE_NAME))
        assertEquals(64, KokoroModel.SHA256.length)
        assertTrue(KokoroModel.SIZE_BYTES in 280_000_000L..300_000_000L)
    }

    @Test
    fun `sha256 matches a known test vector`() {
        val file = File.createTempFile("speakly-sha", ".txt")
        try {
            file.writeText("abc")
            assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", KokoroModel.sha256(file))
        } finally {
            file.delete()
        }
    }
}

package com.speakly.app.data

import android.content.Context
import com.speakly.app.BuildConfig
import com.speakly.app.domain.CorrectionGuard
import java.io.File

/**
 * Local storage for Speakly. Everything stays on the device as JSON files
 * in the app's private folder. No server is contacted except Gemini.
 */
class AppRepository private constructor(context: Context) {
    private val filesDir: File = context.applicationContext.filesDir
    private val keyStore = SecureKeyStore(context.applicationContext)

    fun loadProfile(): UserProfile? = readText(FILE_PROFILE)?.let { JsonCodec.profileFromJson(it) }

    fun saveProfile(profile: UserProfile) {
        writeText(FILE_PROFILE, JsonCodec.profileToJson(profile))
    }

    fun loadSettings(): AppSettings =
        readText(FILE_SETTINGS)?.let { JsonCodec.settingsFromJson(it) } ?: AppSettings()

    fun saveSettings(settings: AppSettings) {
        writeText(FILE_SETTINGS, JsonCodec.settingsToJson(settings))
    }

    fun loadSessions(): List<SessionRecord> =
        readText(FILE_SESSIONS)?.let { JsonCodec.sessionsFromJson(it) } ?: emptyList()

    fun addSession(session: SessionRecord) {
        val all = loadSessions() + session
        writeText(FILE_SESSIONS, JsonCodec.sessionsToJson(all))
    }

    /**
     * Removes a correction note the learner marked as misheard ("ده مش كلامي") from a saved session.
     * Live Words that came from that misheard sentence are removed too, so the mistake never
     * returns in the repetition plan. Returns the updated session, or null when nothing changed.
     */
    fun dismissNote(sessionId: String, note: MistakeNote): SessionRecord? {
        val all = loadSessions()
        val index = all.indexOfFirst { it.id == sessionId }
        if (index < 0) return null
        val session = all[index]
        val remaining = session.notes.filterNot { it == note }
        if (remaining.size == session.notes.size) return session
        val linkedKeys = session.newWords
            .filter { CorrectionGuard.isWordLinkedToSentence(it.word, note.said) }
            .map { it.word.trim().lowercase() }
            .toSet()
        val updated = session.copy(
            notes = remaining,
            newWords = session.newWords.filterNot { it.word.trim().lowercase() in linkedKeys }
        )
        val updatedAll = all.toMutableList().also { it[index] = updated }
        writeText(FILE_SESSIONS, JsonCodec.sessionsToJson(updatedAll))
        if (linkedKeys.isNotEmpty()) {
            saveWords(loadWords().filterNot { it.word.trim().lowercase() in linkedKeys })
        }
        return updated
    }

    fun loadWords(): List<LiveWord> =
        readText(FILE_WORDS)?.let { JsonCodec.wordsFromJson(it) } ?: emptyList()

    fun saveWords(words: List<LiveWord>) {
        writeText(FILE_WORDS, JsonCodec.wordsToJson(words))
    }

    /**
     * True when a Gemini key is available: a key the learner stored in an older build first,
     * then the key built into the APK from the GEMINI_API_KEY build secret.
     */
    fun hasApiKey(): Boolean = apiKey() != null

    fun apiKey(): String? {
        val stored = keyStore.getKey()?.trim().orEmpty()
        if (stored.isNotEmpty()) return stored
        val builtIn = BuildConfig.GEMINI_API_KEY.trim()
        return builtIn.ifEmpty { null }
    }

    fun saveApiKey(key: String): Boolean = keyStore.saveKey(key)

    fun clearApiKey() = keyStore.clearKey()

    private fun readText(name: String): String? = try {
        val file = File(filesDir, name)
        if (file.exists()) file.readText(Charsets.UTF_8) else null
    } catch (e: Exception) {
        null
    }

    private fun writeText(name: String, content: String) {
        try {
            val target = File(filesDir, name)
            val tmp = File(filesDir, "$name.tmp")
            tmp.writeText(content, Charsets.UTF_8)
            if (!tmp.renameTo(target)) {
                target.writeText(content, Charsets.UTF_8)
                tmp.delete()
            }
        } catch (_: Exception) {
            // Keep the old file if writing fails. The app stays usable.
        }
    }

    companion object {
        private const val FILE_PROFILE = "profile.json"
        private const val FILE_SETTINGS = "settings.json"
        private const val FILE_SESSIONS = "sessions.json"
        private const val FILE_WORDS = "words.json"

        @Volatile
        private var instance: AppRepository? = null

        fun get(context: Context): AppRepository =
            instance ?: synchronized(this) {
                instance ?: AppRepository(context).also { instance = it }
            }
    }
}

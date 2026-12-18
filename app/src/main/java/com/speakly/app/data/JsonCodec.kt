package com.speakly.app.data

import org.json.JSONArray
import org.json.JSONObject

/** JSON (de)serialization for everything stored on the device. Pure Kotlin + org.json. */
object JsonCodec {

    fun profileToJson(profile: UserProfile): String = JSONObject()
        .put("language", profile.language)
        .put("selfLevel", profile.selfLevel.code)
        .put("placementDone", profile.placementDone)
        .put("cefrLevel", profile.cefrLevel.code)
        .put("startLevel", profile.startLevel.code)
        .put("placementSummaryAr", profile.placementSummaryAr)
        .put("createdAt", profile.createdAt)
        .toString()

    fun profileFromJson(json: String): UserProfile? = try {
        val o = JSONObject(json)
        UserProfile(
            language = o.optString("language", "en"),
            selfLevel = SelfLevel.fromCode(o.optString("selfLevel")),
            placementDone = o.optBoolean("placementDone", false),
            cefrLevel = CefrLevel.fromCode(o.optString("cefrLevel")),
            startLevel = CefrLevel.fromCode(o.optString("startLevel")),
            placementSummaryAr = o.optString("placementSummaryAr", ""),
            createdAt = o.optLong("createdAt", 0L)
        )
    } catch (e: Exception) {
        null
    }

    fun settingsToJson(settings: AppSettings): String = JSONObject()
        .put("voiceGender", settings.voiceGender.code)
        .put("accent", settings.accent.code)
        .put("speechRate", settings.speechRate.toDouble())
        .toString()

    fun settingsFromJson(json: String): AppSettings = try {
        val o = JSONObject(json)
        AppSettings(
            voiceGender = VoiceGender.fromCode(o.optString("voiceGender")),
            accent = Accent.fromCode(o.optString("accent")),
            speechRate = o.optDouble("speechRate", 0.9).toFloat().coerceIn(0.6f, 1.2f)
        )
    } catch (e: Exception) {
        AppSettings()
    }

    fun wordToJson(word: LiveWord): JSONObject = JSONObject()
        .put("word", word.word)
        .put("meaningAr", word.meaningAr)
        .put("example", word.example)
        .put("addedAt", word.addedAt)
        .put("dueAt", word.dueAt)
        .put("reviewCount", word.reviewCount)
        .put("lastReviewedAt", word.lastReviewedAt)

    fun wordFromJson(o: JSONObject): LiveWord? {
        val word = o.optString("word", "").trim()
        if (word.isEmpty()) return null
        return LiveWord(
            word = word,
            meaningAr = o.optString("meaningAr", ""),
            example = o.optString("example", ""),
            addedAt = o.optLong("addedAt", 0L),
            dueAt = o.optLong("dueAt", 0L),
            reviewCount = o.optInt("reviewCount", 0),
            lastReviewedAt = o.optLong("lastReviewedAt", 0L)
        )
    }

    fun wordsToJson(words: List<LiveWord>): String {
        val array = JSONArray()
        for (word in words) array.put(wordToJson(word))
        return array.toString()
    }

    fun wordsFromJson(json: String): List<LiveWord> = try {
        val array = JSONArray(json)
        val result = ArrayList<LiveWord>()
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            wordFromJson(o)?.let { result.add(it) }
        }
        result
    } catch (e: Exception) {
        emptyList()
    }

    fun noteToJson(note: MistakeNote): JSONObject = JSONObject()
        .put("tag", note.tag)
        .put("titleAr", note.titleAr)
        .put("noteAr", note.noteAr)
        .put("said", note.said)
        .put("better", note.better)

    fun noteFromJson(o: JSONObject): MistakeNote = MistakeNote(
        tag = o.optString("tag", "other"),
        titleAr = o.optString("titleAr", ""),
        noteAr = o.optString("noteAr", ""),
        said = o.optString("said", ""),
        better = o.optString("better", "")
    )

    fun turnToJson(turn: ChatTurn): JSONObject = JSONObject()
        .put("role", turn.role)
        .put("text", turn.text)

    fun turnFromJson(o: JSONObject): ChatTurn = ChatTurn(
        role = o.optString("role", "user"),
        text = o.optString("text", "")
    )

    fun sessionToJson(session: SessionRecord): JSONObject {
        val notes = JSONArray()
        for (note in session.notes) notes.put(noteToJson(note))
        val words = JSONArray()
        for (word in session.newWords) words.put(wordToJson(word))
        val strengths = JSONArray()
        for (s in session.strengthsAr) strengths.put(s)
        val transcript = JSONArray()
        for (turn in session.transcript) transcript.put(turnToJson(turn))
        return JSONObject()
            .put("id", session.id)
            .put("startedAt", session.startedAt)
            .put("endedAt", session.endedAt)
            .put("mode", session.mode.code)
            .put("speakingMs", session.speakingMs)
            .put("turns", session.turns)
            .put("summaryAr", session.summaryAr)
            .put("strengthsAr", strengths)
            .put("notes", notes)
            .put("newWords", words)
            .put("nextFocusAr", session.nextFocusAr)
            .put("transcript", transcript)
    }

    fun sessionFromJson(o: JSONObject): SessionRecord? {
        val id = o.optString("id", "")
        if (id.isEmpty()) return null
        val notes = ArrayList<MistakeNote>()
        o.optJSONArray("notes")?.let { array ->
            for (i in 0 until array.length()) array.optJSONObject(i)?.let { notes.add(noteFromJson(it)) }
        }
        val words = ArrayList<LiveWord>()
        o.optJSONArray("newWords")?.let { array ->
            for (i in 0 until array.length()) array.optJSONObject(i)?.let { wordFromJson(it)?.let(words::add) }
        }
        val strengths = ArrayList<String>()
        o.optJSONArray("strengthsAr")?.let { array ->
            for (i in 0 until array.length()) strengths.add(array.optString(i, ""))
        }
        val transcript = ArrayList<ChatTurn>()
        o.optJSONArray("transcript")?.let { array ->
            for (i in 0 until array.length()) array.optJSONObject(i)?.let { transcript.add(turnFromJson(it)) }
        }
        return SessionRecord(
            id = id,
            startedAt = o.optLong("startedAt", 0L),
            endedAt = o.optLong("endedAt", 0L),
            mode = SessionMode.fromCode(o.optString("mode")),
            speakingMs = o.optLong("speakingMs", 0L),
            turns = o.optInt("turns", 0),
            summaryAr = o.optString("summaryAr", ""),
            strengthsAr = strengths,
            notes = notes,
            newWords = words,
            nextFocusAr = o.optString("nextFocusAr", ""),
            transcript = transcript
        )
    }

    fun sessionsToJson(sessions: List<SessionRecord>): String {
        val array = JSONArray()
        for (session in sessions) array.put(sessionToJson(session))
        return array.toString()
    }

    fun sessionsFromJson(json: String): List<SessionRecord> = try {
        val array = JSONArray(json)
        val result = ArrayList<SessionRecord>()
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            sessionFromJson(o)?.let { result.add(it) }
        }
        result
    } catch (e: Exception) {
        emptyList()
    }
}

package com.speakly.app.ai

/**
 * Reads the answer while it is still arriving.
 * The server sends the same JSON object the app always got, but in pieces,
 * so the "reply" text can be shown and spoken before the object is complete.
 */
object StreamingReply {

    /** The text of the "reply" field that has arrived so far. Empty when it has not started. */
    fun replySoFar(json: String): String {
        val key = json.indexOf("\"reply\"")
        if (key < 0) return ""
        var i = key + "\"reply\"".length
        while (i < json.length && json[i].isWhitespace()) i++
        if (i >= json.length || json[i] != ':') return ""
        i++
        while (i < json.length && json[i].isWhitespace()) i++
        if (i >= json.length || json[i] != '"') return ""
        i++
        val out = StringBuilder()
        while (i < json.length) {
            val c = json[i]
            when {
                c == '"' -> return out.toString()
                c == '\\' -> {
                    if (i + 1 >= json.length) return out.toString()
                    when (val escaped = json[i + 1]) {
                        '"', '\\', '/' -> {
                            out.append(escaped)
                            i += 2
                        }

                        'n' -> {
                            out.append('\n')
                            i += 2
                        }

                        't' -> {
                            out.append(' ')
                            i += 2
                        }

                        'r', 'b', 'f' -> i += 2

                        'u' -> {
                            if (i + 5 >= json.length) return out.toString()
                            val code = json.substring(i + 2, i + 6).toIntOrNull(16)
                            if (code == null) {
                                i += 2
                            } else {
                                out.append(code.toChar())
                                i += 6
                            }
                        }

                        else -> {
                            out.append(escaped)
                            i += 2
                        }
                    }
                }

                else -> {
                    out.append(c)
                    i++
                }
            }
        }
        // The closing quote has not arrived yet: this is the text so far.
        return out.toString()
    }

    /**
     * Splits finished sentences from [text].
     * A sentence is finished only when its end mark is followed by a space, so a half word is
     * never spoken. The unfinished tail comes back as the second value.
     */
    fun takeSentences(text: String, minLength: Int = 3): Pair<List<String>, String> {
        val sentences = ArrayList<String>()
        var start = 0
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '.' || c == '!' || c == '?' || c == '\n') {
                var j = i + 1
                while (j < text.length && (text[j] == '.' || text[j] == '!' || text[j] == '?' ||
                        text[j] == '"' || text[j] == '\'' || text[j] == ')')
                ) {
                    j++
                }
                val finished = j < text.length && text[j].isWhitespace()
                if (finished) {
                    val sentence = text.substring(start, j).trim()
                    if (sentence.length >= minLength) sentences.add(sentence)
                    start = j
                    i = j
                    continue
                }
            }
            i++
        }
        return sentences to text.substring(start)
    }

    /**
     * Splits a sentence into the pieces the server voice can say in one go.
     * A long sentence is cut at a space, so no word is lost and no piece is dropped.
     */
    fun parts(text: String, maxLength: Int = 180): List<String> {
        val clean = text.trim()
        if (clean.isEmpty()) return emptyList()
        if (maxLength <= 0 || clean.length <= maxLength) return listOf(clean)
        val pieces = ArrayList<String>()
        var rest = clean
        while (rest.length > maxLength) {
            var cut = rest.lastIndexOf(' ', maxLength)
            if (cut <= 0) cut = maxLength
            val piece = rest.substring(0, cut).trim()
            if (piece.isNotEmpty()) pieces.add(piece)
            rest = rest.substring(cut).trim()
        }
        if (rest.isNotEmpty()) pieces.add(rest)
        return pieces
    }

    /** Every sentence of a finished text, including the last one without an end mark. */
    fun sentences(text: String): List<String> {
        val (ready, rest) = takeSentences(text)
        val tail = rest.trim()
        return if (tail.isEmpty()) ready else ready + tail
    }
}

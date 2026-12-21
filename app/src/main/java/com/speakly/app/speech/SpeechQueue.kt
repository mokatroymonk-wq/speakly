package com.speakly.app.speech

/**
 * The pieces of one reply, in the order they are spoken.
 *
 * Every piece gets a token. The caller reports the end of a piece with its token, and a late
 * report from an older piece is ignored. So a slow or failed piece never stops the rest of
 * the reply, and the voice never jumps back to an old sentence.
 */
class SpeechQueue {

    data class Piece(val text: String, val token: Int)

    private val pieces = ArrayDeque<String>()
    private var issued = 0

    /** The piece that is playing now, or null when the queue is idle. */
    var active: Piece? = null
        private set

    val isRunning: Boolean get() = active != null

    /** Pieces that are waiting. */
    val waiting: Int get() = pieces.size

    /** Adds [texts] in order. Returns the number of pieces that were added. */
    fun addAll(texts: List<String>): Int {
        var added = 0
        for (text in texts) {
            val clean = text.trim()
            if (clean.isEmpty()) continue
            pieces.addLast(clean)
            added++
        }
        return added
    }

    /** Adds one piece. True when it was not empty. */
    fun add(text: String): Boolean {
        val clean = text.trim()
        if (clean.isEmpty()) return false
        pieces.addLast(clean)
        return true
    }

    /** Takes the next piece to speak, or null when nothing is left. */
    fun take(): Piece? {
        val text = pieces.removeFirstOrNull()
        if (text == null) {
            active = null
            return null
        }
        val piece = Piece(text, ++issued)
        active = piece
        return piece
    }

    /** True when [token] belongs to the piece that is playing now. */
    fun isCurrent(token: Int): Boolean = token > 0 && active?.token == token

    /** Drops everything. A report from an older piece is ignored after this. */
    fun clear() {
        pieces.clear()
        active = null
        issued++
    }
}

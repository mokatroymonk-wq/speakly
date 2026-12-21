package com.speakly.app.speech

/**
 * Holds the live request of the server voice.
 *
 * Only the owner of the live request can close it. An old request that finishes late can
 * never close the request that replaced it, so the voice never goes silent because of an
 * old request.
 */
class RequestSlot<T : Any> {

    @Volatile
    private var live: T? = null

    /** Makes [item] the live request. Returns the request it replaced. */
    @Synchronized
    fun take(item: T): T? {
        val old = live
        live = item
        return old
    }

    /** Clears [item] only when it is still the live request. True when it was. */
    @Synchronized
    fun release(item: T): Boolean {
        if (live !== item) return false
        live = null
        return true
    }

    /** Clears the live request and returns it. */
    @Synchronized
    fun clear(): T? {
        val old = live
        live = null
        return old
    }

    fun peek(): T? = live
}

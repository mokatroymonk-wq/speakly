package com.speakly.app.ai

import com.speakly.app.BuildConfig

/**
 * The Speakly proxy worker that sits between the app and Gemini.
 * Both values are build constants, not secrets: the worker's job is to keep the Gemini key out.
 */
object BackendConfig {

    val proxyUrl: String
        get() = BuildConfig.SPEAKLY_PROXY_URL.trim().trimEnd('/')

    /** Sent in the x-speakly-token header. The worker rejects requests without it. */
    val appToken: String
        get() = BuildConfig.SPEAKLY_PROXY_TOKEN.trim()

    val generateUrl: String
        get() = "$proxyUrl/v1/generate"

    /** The chat answer, sent piece by piece while the model is still writing it. */
    val chatUrl: String
        get() = "$proxyUrl/v1/chat"

    /** One sentence in, WAV audio out. */
    val ttsUrl: String
        get() = "$proxyUrl/v1/tts"

    fun isConfigured(): Boolean = proxyUrl.startsWith("https://") && appToken.isNotEmpty()
}

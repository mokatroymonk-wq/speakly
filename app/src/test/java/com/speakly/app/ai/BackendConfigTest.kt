package com.speakly.app.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackendConfigTest {

    @Test
    fun `the app talks to the speakly worker, not to google`() {
        assertTrue(BackendConfig.proxyUrl.startsWith("https://"))
        assertTrue(BackendConfig.proxyUrl.endsWith("workers.dev"))
        assertTrue(BackendConfig.generateUrl.endsWith("/v1/generate"))
        assertTrue(BackendConfig.appToken.isNotBlank())
        assertTrue(BackendConfig.isConfigured())
        assertFalse(BackendConfig.proxyUrl.contains("generativelanguage.googleapis.com"))
    }

    @Test
    fun `no api key is built into the proxy settings`() {
        val text = BackendConfig.proxyUrl + BackendConfig.appToken
        assertFalse(Regex("AIza[0-9A-Za-z_-]{30,}").containsMatchIn(text))
    }
}

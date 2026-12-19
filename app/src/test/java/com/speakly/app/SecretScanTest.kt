package com.speakly.app

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Guards the repository: the Gemini key and GitHub tokens must never be written to a file.
 * The Gemini key lives on the Cloudflare Worker as a Worker secret only.
 */
class SecretScanTest {

    @Test
    fun `no api key or token is written in the project files`() {
        val root = projectRoot()
        assertTrue("لم أجد جذر المشروع", root != null)

        val findings = mutableListOf<String>()
        root!!.walkTopDown()
            .onEnter { dir -> dir.name !in skippedDirs }
            .filter { it.isFile && it.extension.lowercase() in textExtensions }
            .filter { it.length() < 2_000_000L }
            .forEach { file ->
                val text = runCatching { file.readText() }.getOrDefault("")
                if (text.isEmpty()) return@forEach
                if (googleKey.find(text) != null || githubToken.find(text) != null) {
                    findings += file.relativeTo(root).path
                }
            }

        assertTrue("مفاتيح مكتوبة في ملفات المشروع: $findings", findings.isEmpty())
    }

    private fun projectRoot(): File? {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile) return dir
            dir = dir.parentFile
        }
        return null
    }

    private companion object {
        val skippedDirs = setOf(".git", "build", ".gradle", ".idea", ".tmp-ref", "caches", ".ref")
        val textExtensions = setOf(
            "kt", "kts", "java", "xml", "json", "properties", "md", "yml", "yaml", "txt", "pro", "toml", "js", "ts"
        )
        val googleKey = Regex("AIza[0-9A-Za-z_-]{30,}")
        val githubToken = Regex("(ghp_[0-9A-Za-z]{30,}|github_pat_[0-9A-Za-z_]{30,})")
    }
}

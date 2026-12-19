package com.speakly.app.updates

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * A newer version found on GitHub Releases.
 * [versionCode] comes from version.json inside the release when it exists.
 */
data class UpdateInfo(
    val versionName: String,
    val versionCode: Int? = null,
    val apkUrl: String = "",
    val pageUrl: String? = null,
    val notes: String? = null,
    val versionJsonUrl: String? = null
)

/**
 * Reads the latest GitHub Release. Pure JVM code, so it is unit tested.
 * Returns null when there is no network or no usable release.
 */
object UpdateChecker {

    fun fetchLatest(): UpdateInfo? {
        val raw = runCatching { httpGet(UpdateConfig.releasesUrl) }.getOrNull() ?: return null
        val parsed = parseReleaseJson(raw) ?: return null
        val versionJsonUrl = parsed.versionJsonUrl ?: return parsed
        val versionJson = runCatching { httpGet(versionJsonUrl) }.getOrNull() ?: return parsed
        return parseVersionJson(parsed, versionJson) ?: parsed
    }

    /** Reads the GitHub release JSON and finds the APK link. */
    fun parseReleaseJson(json: String): UpdateInfo? {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
        val tag = root.optString("tag_name").trim()

        var apkUrl: String? = null
        var otherApkUrl: String? = null
        var versionJsonUrl: String? = null
        val assets: JSONArray = root.optJSONArray("assets") ?: JSONArray()
        for (index in 0 until assets.length()) {
            val asset = assets.optJSONObject(index) ?: continue
            val name = asset.optString("name")
            val lower = name.lowercase()
            val url = asset.optString("browser_download_url").ifBlank {
                asset.optString("url")
            }
            if (url.isBlank()) continue
            when {
                lower == UpdateConfig.APK_ASSET_NAME.lowercase() && apkUrl == null -> apkUrl = url
                lower.endsWith(".apk") && otherApkUrl == null -> otherApkUrl = url
                lower == UpdateConfig.VERSION_ASSET_NAME -> versionJsonUrl = url
            }
        }
        // Prefer the official name, but accept any APK asset.
        val download = apkUrl ?: otherApkUrl ?: return null

        return UpdateInfo(
            versionName = versionNameFromTag(tag),
            versionCode = null,
            apkUrl = download,
            pageUrl = root.optString("html_url").ifBlank { null },
            notes = root.optString("body").ifBlank { null },
            versionJsonUrl = versionJsonUrl
        )
    }

    /** Reads version.json inside the release: {"versionCode": 3, "versionName": "0.3"}. */
    fun parseVersionJson(info: UpdateInfo, json: String): UpdateInfo? {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
        val code = root.optInt("versionCode", 0).takeIf { it > 0 } ?: return null
        val name = root.optString("versionName").trim()
        return info.copy(
            versionCode = code,
            versionName = name.ifBlank { info.versionName }
        )
    }

    /** "v0.3", "0.3" or "release-0.3" gives "0.3". */
    fun versionNameFromTag(tag: String): String {
        val cleaned = tag.trim().removePrefix("v").removePrefix("V")
        val match = Regex("""\d+(\.\d+)*""").find(cleaned)
        return match?.value ?: cleaned
    }

    /** Is the GitHub version newer than the installed version? */
    fun isNewer(
        remoteCode: Int?,
        remoteName: String,
        currentCode: Int,
        currentName: String
    ): Boolean {
        if (remoteCode != null) return remoteCode > currentCode
        return compareVersionNames(remoteName, currentName) > 0
    }

    /** Compares version numbers part by part: "0.10" is newer than "0.9". */
    fun compareVersionNames(a: String, b: String): Int {
        val left = versionParts(a)
        val right = versionParts(b)
        val size = maxOf(left.size, right.size)
        for (index in 0 until size) {
            val x = left.getOrElse(index) { 0 }
            val y = right.getOrElse(index) { 0 }
            if (x != y) return x.compareTo(y)
        }
        return 0
    }

    /** Auto check runs about once a day. */
    fun shouldCheck(lastCheckMillis: Long, nowMillis: Long): Boolean =
        lastCheckMillis <= 0L || nowMillis - lastCheckMillis >= UpdateConfig.CHECK_INTERVAL_MILLIS

    private fun versionParts(value: String): List<Int> =
        versionNameFromTag(value)
            .split('.', '-', '_')
            .map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }

    private fun httpGet(url: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            connection.requestMethod = "GET"
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            connection.setRequestProperty("User-Agent", "Speakly-Android")
            if (connection.responseCode !in 200..299) error("HTTP ${connection.responseCode}")
            connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }
}

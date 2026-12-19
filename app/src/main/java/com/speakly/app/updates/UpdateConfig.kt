package com.speakly.app.updates

/**
 * The only place that names the GitHub repository used for updates.
 * Every new release published there is offered inside the app.
 */
object UpdateConfig {
    const val GITHUB_OWNER = "mokatroymonk-wq"
    const val GITHUB_REPO = "speakly"

    val releasesUrl: String
        get() = "https://api.github.com/repos/$GITHUB_OWNER/$GITHUB_REPO/releases/latest"

    val releasesPageUrl: String
        get() = "https://github.com/$GITHUB_OWNER/$GITHUB_REPO/releases/latest"

    /** The APK file name inside a release. */
    const val APK_ASSET_NAME = "speakly.apk"

    /** The small JSON file inside a release with the exact versionCode. */
    const val VERSION_ASSET_NAME = "version.json"

    /** Automatic check interval: 24 hours. */
    const val CHECK_INTERVAL_MILLIS = 24L * 60L * 60L * 1000L
}

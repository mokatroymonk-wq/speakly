import java.io.File

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// The Speakly proxy worker. These are not secrets: they only name the endpoint and the app token.
// The Gemini key lives on the worker as a Worker secret and never reaches the APK.
val proxyUrl: String =
    (System.getenv("SPEAKLY_PROXY_URL") ?: "https://speakly-api.mokatroymonk.workers.dev").trim()
val proxyToken: String =
    (System.getenv("SPEAKLY_PROXY_TOKEN") ?: "speakly-app-3f9c1a7d64b2e815").trim()

// Release signing: the workflow restores a fixed keystore from GitHub Secrets, so every
// APK has the same signature and a new version installs over the old one.
val releaseKeystorePath: String = System.getenv("SPEAKLY_KEYSTORE_FILE") ?: ""
val releaseKeystore = File(releaseKeystorePath)
val hasReleaseKeystore = releaseKeystorePath.isNotBlank() && releaseKeystore.isFile

android {
    namespace = "com.speakly.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.speakly.app"
        // MediaPipe Tasks Audio 1.5.0 (Kokoro TTS) declares minSdk 28 (Android 9+).
        minSdk = 28
        targetSdk = 35
        // Speakly v0.11: the voice plays every sentence of the reply, with a guaranteed
        // device voice when the server voice cannot speak.
        versionCode = 11
        versionName = "0.11"

        ndk {
            // Kokoro runs on arm64-v8a. armeabi-v7a is kept so 32-bit phones can still install
            // and use the Android TTS fallback.
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }

        buildConfigField("String", "SPEAKLY_PROXY_URL", "\"$proxyUrl\"")
        buildConfigField("String", "SPEAKLY_PROXY_TOKEN", "\"$proxyToken\"")
    }

    signingConfigs {
        if (hasReleaseKeystore) {
            create("release") {
                storeFile = releaseKeystore
                storePassword = System.getenv("SPEAKLY_KEYSTORE_PASSWORD") ?: ""
                keyAlias = System.getenv("SPEAKLY_KEY_ALIAS") ?: "speakly"
                keyPassword = System.getenv("SPEAKLY_KEY_PASSWORD")
                    ?: System.getenv("SPEAKLY_KEYSTORE_PASSWORD")
                    ?: ""
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Same key for every release, so in-app updates install over the old version.
            signingConfig = signingConfigs.findByName("release")
                ?: signingConfigs.getByName("debug")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    lint {
        // Lint is not part of the release gate; release lint analysis crashes on the
        // AGP 8.7 + lifecycle lint detector combination used by the MediaPipe dependency.
        checkReleaseBuilds = false
        abortOnError = false
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    // On-device neural TTS (Kokoro-82M .litertlm bundle). Apache-2.0.
    implementation("com.google.mediapipe:tasks-audio:1.5.0")

    debugImplementation("androidx.compose.ui:ui-tooling")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}

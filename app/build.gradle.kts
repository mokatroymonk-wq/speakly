plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.speakly.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.speakly.app"
        minSdk = 28
        targetSdk = 35
        versionCode = 9
        versionName = "0.9"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // The Speakly proxy worker. Not secrets: the worker holds the Gemini key.
        buildConfigField(
            "String",
            "SPEAKLY_PROXY_URL",
            "\"https://speakly-api.mokatroymonk.workers.dev\""
        )
        buildConfigField(
            "String",
            "SPEAKLY_PROXY_TOKEN",
            "\"speakly-app-3f9c1a7d64b2e815\""
        )
    }

    signingConfigs {
        create("release") {
            val keystorePath = System.getenv("SPEAKLY_KEYSTORE_FILE")
            if (!keystorePath.isNullOrBlank() && file(keystorePath).exists()) {
                storeFile = file(keystorePath)
                storePassword = System.getenv("SPEAKLY_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("SPEAKLY_KEY_ALIAS") ?: "speakly"
                keyPassword = System.getenv("SPEAKLY_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            val keystorePath = System.getenv("SPEAKLY_KEYSTORE_FILE")
            signingConfig = if (!keystorePath.isNullOrBlank() && file(keystorePath).exists()) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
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

    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.15"
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    // The voice model is a big asset: keep it out of the APK compression step.
    androidResources {
        noCompress += "litertlm"
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // On-device voice
    implementation("com.google.mediapipe:tasks-genai:0.10.20")

    debugImplementation("androidx.compose.ui:ui-tooling")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
}

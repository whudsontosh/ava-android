plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// Release signing comes from the CI secrets (see .github/workflows/build.yml). Without them, the release build is
// signed with the debug key, which works for testing but can't update an app signed with the real key.
val ksFile = System.getenv("AVA_KEYSTORE_FILE")

android {
    namespace = "io.github.whudsontosh.ava"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.whudsontosh.ava"
        minSdk = 26
        targetSdk = 35
        versionCode = (System.getenv("AVA_VERSION_CODE") ?: "1").toInt()
        versionName = System.getenv("AVA_VERSION_NAME") ?: "2.0.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (ksFile != null) {
            create("release") {
                storeFile = file(ksFile)
                storePassword = System.getenv("AVA_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("AVA_KEY_ALIAS") ?: "ava"
                keyPassword = System.getenv("AVA_KEY_PASSWORD") ?: System.getenv("AVA_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = if (ksFile != null) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
        debug {
            // The emulator test talks to a stand-in PC on the host over plain http.
            manifestPlaceholders["cleartext"] = "true"
        }
        release { manifestPlaceholders["cleartext"] = "false" }
    }

    buildFeatures { compose = true }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging { resources { excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "META-INF/DEPENDENCIES") } }
    testOptions { animationsDisabled = true }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    val compose = platform("androidx.compose:compose-bom:2025.06.00")
    implementation(compose)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.core:core-ktx:1.16.0")
    // Play services brings an old Fragment library; activity results need 1.3+.
    implementation("androidx.fragment:fragment-ktx:1.8.8")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.1")
    implementation("androidx.lifecycle:lifecycle-process:2.9.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.squareup.okhttp3:okhttp-sse:4.12.0")
    // Ava's answers: Markdown with maths and tables.
    implementation("io.noties.markwon:core:4.6.2")
    implementation("io.noties.markwon:ext-latex:4.6.2")
    implementation("io.noties.markwon:ext-tables:4.6.2")
    implementation("io.noties.markwon:ext-strikethrough:4.6.2")
    implementation("io.noties.markwon:inline-parser:4.6.2")
    // Ava's diagrams on note pages (cleaned SVG).
    implementation("com.caverock:androidsvg-aar:1.4")
    // Low-latency ink: the pen's stroke is drawn straight to the screen's front buffer.
    implementation("androidx.graphics:graphics-core:1.0.2")
    // Checking for Ava's notifications in the background.
    implementation("androidx.work:work-runtime-ktx:2.10.1")
    // Scans the pairing QR code through Google Play services (no camera permission needed).
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")

    androidTestImplementation(compose)
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:rules:1.6.1")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
}

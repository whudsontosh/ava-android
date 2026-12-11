plugins {
    id("com.android.application")
}

// Release signing comes from the CI secrets (see .github/workflows/build.yml). Without them, the release build is
// signed with the debug key, which works for testing but can't update an app signed with the real key.
val ksFile = System.getenv("AVA_KEYSTORE_FILE")

android {
    namespace = "io.github.whudsontosh.ava"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.whudsontosh.ava"
        minSdk = 24
        targetSdk = 35
        versionCode = (System.getenv("AVA_VERSION_CODE") ?: "1").toInt()
        versionName = System.getenv("AVA_VERSION_NAME") ?: "1.0.0"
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
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    // Trusted Web Activity: shows Ava's phone app full screen with Chrome's engine (notifications, live updates and
    // uploads all work as in Chrome).
    implementation("com.google.androidbrowserhelper:androidbrowserhelper:2.5.0")
    // Scans the pairing QR code through Google Play services (no camera permission needed).
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
}

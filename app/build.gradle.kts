plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "io.github.esteemworks.apps"
    compileSdk = 34

    defaultConfig {
        applicationId = "io.github.esteemworks.apps"
        minSdk = 28
        // Silent updates need the updated app and the manager to target a recent API (Android 14 asks for 31,
        // Android 15 for 33). 34 like TV Home and Laterna.
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

// No libraries on purpose, like TV Home: TVs with 1.4 to 1.8 GB of memory, the platform's own views only.
dependencies {
}

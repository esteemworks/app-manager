import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// The release key is read from keystore.properties beside settings.gradle.kts, which is never committed: the
// release workflow writes it from the repository's secrets, and on the author's PC it points to the key outside
// the repository (tools/new-release-key.ps1). Without the file a release build stays unsigned.
val keystore = rootProject.file("keystore.properties").takeIf { it.exists() }?.let { file ->
    Properties().apply { file.inputStream().use { load(it) } }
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
        versionCode = 10
        versionName = "0.1.9"
    }

    signingConfigs {
        if (keystore != null) create("release") {
            storeFile = file(keystore.getProperty("storeFile"))
            storePassword = keystore.getProperty("storePassword")
            keyAlias = keystore.getProperty("keyAlias")
            keyPassword = keystore.getProperty("keyPassword")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (keystore != null) signingConfig = signingConfigs.getByName("release")
        }
    }

    buildFeatures {
        buildConfig = true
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

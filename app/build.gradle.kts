// Kotlin support is built into the Android Gradle plugin from version 9,
// so no separate Kotlin plugin is applied.
plugins {
    id("com.android.application")
}

android {
    namespace = "io.github.lborgman.remotemic"
    compileSdk = 37 // Android 17

    defaultConfig {
        applicationId = "io.github.lborgman.remotemic"
        minSdk = 26
        targetSdk = 37
        versionCode = 2
        versionName = "1.1.0"
    }

    // A fixed key, kept in the repository, so a new build installs over the old one.
    // This is for a personal sideloaded app only.
    signingConfigs {
        create("fixed") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("fixed")
        }
        release {
            signingConfig = signingConfigs.getByName("fixed")
            isMinifyEnabled = false
        }
    }

    // The Kotlin jvmTarget follows targetCompatibility
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

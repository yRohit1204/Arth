import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.arth.meaning"
    compileSdk = 35

    // GitHub builds count up, so every new APK installs as an update over the old one.
    val ciBuild = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()

    defaultConfig {
        applicationId = "com.arth.meaning"
        minSdk = 26
        targetSdk = 35
        versionCode = 2 + (ciBuild ?: 0)
        versionName = "1.1" + (ciBuild?.let { ".$it" } ?: "")
    }

    // One fixed key for every build (GitHub and Android Studio alike), so Android
    // accepts new versions as updates instead of asking you to uninstall first.
    // It's a debug key for personal use; for a Play Store release, make a private key.
    signingConfigs {
        getByName("debug") {
            storeFile = file("arth-debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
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

    lint {
        // Personal app: don't block a release build on lint warnings.
        abortOnError = false
        checkReleaseBuilds = false
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

// No libraries needed: the app uses only the Android platform + Kotlin standard library.
dependencies {
}

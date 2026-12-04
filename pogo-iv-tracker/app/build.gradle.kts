import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "dev.ivtracker"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.ivtracker"
        minSdk = 29 // Android 10: typed foreground services + overlay APIs we rely on
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Sideload-only for now: sign the release with your own key, or install the debug build.
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    implementation(project(":core"))
    // On-device OCR, model bundled in the APK (no Play Services download, no network).
    implementation("com.google.mlkit:text-recognition:16.0.1")
}

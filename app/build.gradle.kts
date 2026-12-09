import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "org.marlinski.draunch"
    compileSdk = 36
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "org.marlinski.draunch"
        minSdk = 34
        targetSdk = 36
        // the commit count: grows with every commit, the same on CI and on a local build
        val commits = providers.exec { commandLine("git", "rev-list", "--count", "HEAD") }
            .standardOutput.asText.get().trim().toIntOrNull() ?: 1
        versionCode = 100 + commits // above the builds made before the history was squashed
        versionName = "0.1.$commits"
        ndk { abiFilters += "arm64-v8a" }
    }
    signingConfigs {
        // the release key comes from the environment (CI secrets, or build.sh's local copy)
        System.getenv("DRAUNCH_KEYSTORE")?.takeIf { it.isNotEmpty() && file(it).exists() }?.let { path ->
            create("release") {
                storeFile = file(path)
                storePassword = System.getenv("DRAUNCH_KEYSTORE_PASSWORD")
                keyAlias = "draunch"
                keyPassword = System.getenv("DRAUNCH_KEYSTORE_PASSWORD")
            }
        }
    }
    buildTypes {
        debug {
            // a separate app beside the real one, for development and screenshots
            applicationIdSuffix = ".dev"
            resValue("string", "app_name", "Draunch dev")
        }
        release {
            resValue("string", "app_name", "Draunch")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
    packaging { jniLibs { useLegacyPackaging = false } }
}

kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("net.java.dev.jna:jna:5.17.0@aar")
}

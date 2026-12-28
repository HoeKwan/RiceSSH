// Application module build script for RiceSSH.
// Configures Android application packaging, Compose, Room/KSP, and signed debug/release builds.
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

// Android platform, signing, and build-type configuration.
android {
    namespace = "com.rice.ssh"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.rice.ssh"
        minSdk = 26
        targetSdk = 37
        versionCode = 25
        versionName = "1.0.4-pre.19"
    }

    signingConfigs {
        create("rice") {
            storeFile = rootProject.file("ricessh-signing.jks")
            storePassword = "RiceSSH"
            keyAlias = "RiceSSH"
            keyPassword = "RiceSSH"
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("rice")
        }
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.getByName("rice")
        }
    }

    // Java and Kotlin bytecode target shared by app sources and generated Room code.
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    buildFeatures {
        compose = true
    }

    packaging {
        resources.excludes += setOf(
            "META-INF/DEPENDENCIES*",
            "META-INF/LICENSE*",
            "META-INF/NOTICE*",
            "META-INF/COPYING*",
            "META-INF/ATTRIBUTION*",
            "META-INF/**/LICENSE*",
            "META-INF/**/NOTICE*",
        )
    }
}

// Runtime and compile-time libraries:
// AndroidX/Compose UI, lifecycle, navigation, DataStore, Room, coroutines, serialization,
// OkHttp for WebDAV, JSch for SSH, and BouncyCastle for modern key formats.
dependencies {
    // Compose BOM aligns all Compose artifact versions.
    val composeBom = platform("androidx.compose:compose-bom:2025.04.01")
    implementation(composeBom)
    implementation("org.jmdns:jmdns:3.5.9")

    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.fragment:fragment-ktx:1.8.9")
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.lifecycle:lifecycle-service:2.9.4")
    implementation("androidx.navigation:navigation-compose:2.9.5")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.foundation:foundation-layout")
    implementation("sh.calvin.reorderable:reorderable:2.4.3")

    implementation("androidx.datastore:datastore-preferences:1.1.7")
    implementation("androidx.room:room-runtime:2.8.4")
    implementation("androidx.room:room-ktx:2.8.4")
    ksp("androidx.room:room-compiler:2.8.4")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.github.mwiede:jsch:2.28.10")
    
    implementation("org.bouncycastle:bcprov-jdk18on:1.81")
}


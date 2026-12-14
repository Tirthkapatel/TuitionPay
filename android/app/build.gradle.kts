import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// FCM prep: google-services plugin ONLY when the Firebase config file is
// present. Without android/app/google-services.json the app builds and runs
// exactly as before (push off, no crash — see Push.kt firebaseReady guard).
// To enable push: put google-services.json (package com.tuitionpay.app)
// in android/app/ and rebuild; no code change needed.
if (file("google-services.json").exists()) {
    // plugin skipped: resources pre-generated from google-services.json
}

// Self-host config: set in android/local.properties or environment.
// ADMIN_EMAIL must match the server ADMIN_EMAIL env var.
fun cfg(name: String, fallback: String): String {
    val local = Properties().apply {
        val f = rootProject.file("local.properties")
        if (f.exists()) f.inputStream().use { load(it) }
    }
    return local.getProperty(name) ?: System.getenv(name) ?: fallback
}
// Optional release signing: create keystore/keystore.properties + your own
// keystore (see README). Without it, release builds use the debug key.
val keystoreProps = Properties().apply {
    val f = rootProject.file("../keystore/keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val hasReleaseKey = rootProject.file("../keystore/release.keystore").exists() && !keystoreProps.isEmpty
android {
    namespace = "com.tuitionpay.app"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.tuitionpay.app"
        minSdk = 26
        // v1.3.6: back to 36 to match another production app (installs fine on the
        // same Android 16 Redmi). Deps (core-ktx 1.17, activity 1.12.3)
        // require compileSdk 36, so 34 is not possible without downgrading
        // the whole Compose stack.
        targetSdk = 36
        versionCode = 34
        versionName = "1.4.3"
        buildConfigField("String", "ADMIN_EMAIL", "\"${cfg("ADMIN_EMAIL", "admin@example.com")}\"")
        buildConfigField("String", "SERVER_URL", "\"${cfg("SERVER_URL", "")}\"")
        buildConfigField("String", "CLASS_NAME_EN", "\"${cfg("CLASS_NAME_EN", "Your Tuition Classes")}\"")
        buildConfigField("String", "CLASS_NAME_GU", "\"${cfg("CLASS_NAME_GU", "તમારા ટ્યુશન ક્લાસીસ")}\"")
    }
    signingConfigs {
        create("release") {
            storeFile = rootProject.file("../keystore/release.keystore")
            storePassword = keystoreProps.getProperty("storePassword")
            keyAlias = keystoreProps.getProperty("keyAlias")
            keyPassword = keystoreProps.getProperty("keyPassword")
            // v1.3.6: v1+v2 only, v3 OFF — exactly like another production app
            // (v2-only in practice at minSdk 26). v1.3.5's v3 block was
            // one of the few things differing from the installing APK.
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = false
        }
    }
    buildTypes {
        // Test APK (delivered): Demo Mode visible for testing.
        // Production APK: ./gradlew assembleReleasePro  -> Demo hidden.
        getByName("debug") {
            buildConfigField("boolean", "PRODUCTION", "false")
        }
        release {
            buildConfigField("boolean", "PRODUCTION", "false")
            // Release (non-debuggable, R8-minified) build: debug Compose builds
            // lag badly on low-end phones. Signed with the permanent release
            // keystore above so every future version installs over the last.
            isMinifyEnabled = true
            isShrinkResources = true
            if (hasReleaseKey) signingConfig = signingConfigs.getByName("release")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        create("releasePro") {
            initWith(getByName("release"))
            buildConfigField("boolean", "PRODUCTION", "true")
            matchingFallbacks += listOf("release")
        }
    }
    buildFeatures { compose = true; buildConfig = true }
    packaging {
        // v1.3.6: legacy packaging OFF (was true in v1.3.5) so native libs
        // are stored uncompressed + 16KB-page aligned in the APK and
        // extractNativeLibs=false, matching another production app on Android 16.
        jniLibs { useLegacyPackaging = false }
        resources {
            // Drop generated baseline profile from the APK.
            excludes += setOf("assets/dexopt/baseline.prof", "assets/dexopt/baseline.profm")
        }
    }
    lint { checkReleaseBuilds = false }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
dependencies {
    implementation("androidx.activity:activity-compose:1.12.3")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.compose.ui:ui:1.10.2")
    implementation("androidx.compose.ui:ui-graphics:1.10.2")
    implementation("androidx.compose.foundation:foundation:1.10.2")
    implementation("androidx.compose.animation:animation:1.10.2")
    implementation("androidx.compose.material3:material3:1.5.0-alpha18")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("com.google.zxing:core:3.5.3")
    // FCM (BoM-managed). Safe without google-services.json: FirebaseApp
    // simply never initialises and Push.kt guards every call.
    implementation(platform("com.google.firebase:firebase-bom:34.4.0"))
    implementation("com.google.firebase:firebase-messaging")
    // Pin above firebase-common's transitive 1.1.7 (not in the offline
    // cache; 1.2.0 is, same pin as another production app).
    implementation("androidx.datastore:datastore-preferences:1.2.0")
}

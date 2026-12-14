buildscript {
    repositories {
        google()
        mavenCentral()
    }
    dependencies {
        // Via google() directly: the Gradle Plugin Portal is not reliably
        // reachable from this build environment (same as another production app).
        // Applied in app/build.gradle.kts ONLY if google-services.json exists.
        // google-services resources generated in res/values/google_services.xml (plugin download blocked in sandbox)
    }
}

plugins {
    id("com.android.application") version "9.2.1" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.3.10" apply false
}

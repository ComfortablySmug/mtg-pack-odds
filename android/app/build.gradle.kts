import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Meta Wearables DAT credentials come from local.properties (never committed):
//   mwdat_application_id=<id from the Wearables Developer Center project>
//   mwdat_client_token=<redacted>
// With no values set, both default to "0", which is what the SDK expects in
// Developer Mode.
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "com.mtgpackodds"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.mtgpackodds"
        minSdk = 29
        targetSdk = 35
        versionCode = 15
        versionName = "0.2.13"

        // His phone (S24 Ultra) is arm64 — one ABI keeps the APK small.
        ndk {
            abiFilters += "arm64-v8a"
        }

        // Consumed by the DAT meta-data entries in AndroidManifest.xml.
        manifestPlaceholders["mwdat_application_id"] =
            localProps.getProperty("mwdat_application_id", "0")
        manifestPlaceholders["mwdat_client_token"] =
            localProps.getProperty("mwdat_client_token", "0")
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
    buildFeatures {
        compose = true
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.09.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.4")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // CameraX — phone-camera stills for Break Watch.
    val cameraxVersion = "1.3.4"
    implementation("androidx.camera:camera-core:$cameraxVersion")
    implementation("androidx.camera:camera-camera2:$cameraxVersion")
    implementation("androidx.camera:camera-lifecycle:$cameraxVersion")
    implementation("androidx.camera:camera-view:$cameraxVersion")

    // ML Kit text recognition — bundled Latin model (works fully offline);
    // reads the card name and the collector info line off the card face.
    implementation("com.google.mlkit:text-recognition:16.0.1")

    // EXIF orientation for photos captured from the glasses (HEIC path)
    implementation("androidx.exifinterface:exifinterface:1.3.7")

    // Meta Wearables Device Access Toolkit (DAT) — Ray-Ban Meta glasses
    // camera integration (package com.mtgpackodds.glasses). Published on
    // Maven Central, so it resolves through the Maven Central mirror
    // configured in settings.gradle.kts; no extra repository is needed.
    val mwdatVersion = "1.1.0"
    implementation("com.meta.wearable:mwdat-core:$mwdatVersion")
    implementation("com.meta.wearable:mwdat-camera:$mwdatVersion")
    // Simulated glasses for testing without hardware (debug builds only)
    debugImplementation("com.meta.wearable:mwdat-mockdevice:$mwdatVersion")
}

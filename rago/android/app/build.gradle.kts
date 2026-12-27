plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "app.rago.browser"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.rago.browser"
        minSdk = 24
        targetSdk = 35
        versionCode = 110
        versionName = "1.1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    buildFeatures {
        viewBinding = true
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

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.drawerlayout:drawerlayout:1.1.1")
    implementation("androidx.customview:customview:1.1.0")  // DrawerLayout supertypes (AbsSavedState) for Kotlin
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.2.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")

    // Biometric unlock (Settings → Security)
    implementation("androidx.biometric:biometric:1.1.0")

    // QR/barcode + OCR (Scan): CameraX preview + ML Kit on-device ML
    implementation("androidx.camera:camera-core:1.4.1")
    implementation("androidx.camera:camera-camera2:1.4.1")
    implementation("androidx.camera:camera-lifecycle:1.4.1")
    implementation("androidx.camera:camera-view:1.4.1")
    implementation("com.google.mlkit:barcode-scanning:17.3.0")
    implementation("com.google.mlkit:text-recognition:16.0.1")

    // Torrent streaming engine (same native lib family Soul ships).
    // TorrentEngine wraps its high-level SessionManager API in one file.
    // libtorrent via FrostWire's Maven repo (dl.frostwire.com/maven, see settings.gradle.kts).
    // Core + per-ABI native jars (x86 32-bit omitted: modern devices/emulators are 64-bit).
    implementation("com.frostwire:jlibtorrent:2.1.3.5")
    implementation("com.frostwire:jlibtorrent-android-arm64:2.1.3.5")
    implementation("com.frostwire:jlibtorrent-android-arm:2.1.3.5")
    implementation("com.frostwire:jlibtorrent-android-x86_64:2.1.3.5")
}

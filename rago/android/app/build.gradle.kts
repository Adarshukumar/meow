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
        versionCode = 100
        versionName = "1.0.0"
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
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.2.0")
    // Feature parity with the RAGO web release (see ../README.md mapping):
    // - Torrent streaming: FrostWire libtorrent  (org.frostwire:jlibtorrent)
    // - DoH resolver: OkHttp + dnsjava, or a Go gomobile tunnel like Soul's
    // - QR/barcode: ML Kit barcode-scanning; OCR: ML Kit text-recognition
    // - Cast: play-services-cast-framework
    // Uncomment when wiring the native modules:
    // implementation("org.frostwire:jlibtorrent:1.2.19.0")
    // implementation("com.google.mlkit:barcode-scanning:17.3.0")
    // implementation("com.google.mlkit:text-recognition:16.0.1")
    // implementation("com.google.android.gms:play-services-cast-framework:21.5.0")
}

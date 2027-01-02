plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.freevpn"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.freevpn"
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
        // ABIs the prebuilt native core is produced for; other ABIs would ship
        // no libovpn3core.so and fail System.loadLibrary at runtime. x86_64 is
        // included so emulator (x86_64) validation is possible alongside real
        // arm64 devices.
        ndk {
            abiFilters += "arm64-v8a"
            abiFilters += "x86_64"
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
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }

    kotlinOptions {
        jvmTarget = "1.8"
    }

    buildFeatures {
        viewBinding = true
    }

    // Prebuilt libovpn3core.so produced by native/build-android.ps1. Missing
    // directories are ignored by Gradle, so a plain assembleDebug without the
    // native build still works (the library then fails to load at runtime).
    sourceSets {
        getByName("main") {
            // native/build/<abi>/libovpn3core.so. The ABI is derived from the
            // folder directly under this root, so the root must be build/ and
            // not the ABI folder itself -- otherwise mergeDebugNativeLibs fails
            // with "libovpn3core.so is not an ABI".
            jniLibs.srcDir("../native/build")
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.fragment:fragment-ktx:1.6.2")
    // Explicit: the VPN consent flow uses ActivityResultContracts, which lives
    // in androidx.activity (fragment only exposes it transitively at runtime).
    implementation("androidx.activity:activity-ktx:1.8.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    // Server list rendering (~100 published servers).
    implementation("androidx.recyclerview:recyclerview:1.1.0")
    // Persists the selected server's identity across restarts (file-backed,
    // app-private; no other persistence mechanism existed in the project).
    implementation("androidx.datastore:datastore-preferences:1.1.1")
    // Google Mobile Ads (AdMob). Pinned to the 23.x line — the last release that
    // is compileSdk-34 safe (24.x/25.x raise the required compileSdk). Resolved
    // from google() declared in settings.gradle.kts; Maven Central 404s for it.
    implementation("com.google.android.gms:play-services-ads:23.6.0")

    testImplementation("junit:junit:4.13.2")
}
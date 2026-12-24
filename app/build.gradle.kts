plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "nafa.nekolabs.compressbkp"
    compileSdk = 35
    defaultConfig {
        applicationId = "nafa.nekolabs.compressbkp"
        minSdk = 29
        targetSdk = 35
        versionCode = 2
        versionName = "0.0.2"
        ndk { abiFilters += "arm64-v8a" }
    }
    // FFmpeg harus diekstrak ke disk agar bisa dijalankan
    packaging { jniLibs { useLegacyPackaging = true } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

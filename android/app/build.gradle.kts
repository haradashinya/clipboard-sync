plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.haradashinya.clipboardsync"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.haradashinya.clipboardsync"
        minSdk = 33 // タイル追加の確認画面に Android 13 以降の API を使う
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
    }
    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

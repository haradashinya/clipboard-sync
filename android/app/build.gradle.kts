plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.haradashinya.clipboardsync"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.haradashinya.clipboardsync"
        minSdk = 33 // コピーの検知に Android 13 以降のコピー表示を使う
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

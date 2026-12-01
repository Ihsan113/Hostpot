plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "id.danzku.link"
    compileSdk = 35

    defaultConfig {
        applicationId = "id.danzku.link"
        minSdk = 31
        targetSdk = 35
        versionCode = 2
        versionName = "0.2.0"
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
    // Google Play services hosts the scanner module, keeping the camera UI out of the APK.
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")

    // QR creation only; camera scanning is delegated to Google Code Scanner.
    implementation("com.google.zxing:core:3.5.4")
}

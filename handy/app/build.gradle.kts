plugins {
    id("com.android.application")
}

android {
    namespace = "de.lauftakt.test"
    compileSdk = 35

    defaultConfig {
        applicationId = "de.lauftakt.test"
        minSdk = 29
        targetSdk = 34
        versionCode = 5
        versionName = "0.5"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("com.garmin.connectiq:ciq-companion-app-sdk:2.4.0@aar")
    // Wird vom Garmin-SDK zur Laufzeit benötigt, aber nicht automatisch mitgeladen.
    implementation("org.jetbrains.kotlin:kotlin-stdlib:1.9.20")
    testImplementation("junit:junit:4.13.2")
}

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "de.lauftakt"
    compileSdk = 35

    defaultConfig {
        // Nie ändern: Mit einer anderen Kennung wäre es für Android eine neue App, ohne Läufe und Updates.
        applicationId = "de.lauftakt.test"
        minSdk = 29
        targetSdk = 34
        versionCode = 39
        versionName = "0.33"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    // Robolectric zeichnet die Bildschirme in den Tests ohne Handy oder Emulator.
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all { it.maxParallelForks = 4 }
    }
}

dependencies {
    implementation(project(":kern"))
    implementation("com.garmin.connectiq:ciq-companion-app-sdk:2.4.0@aar")

    val compose = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(compose)
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")

    testImplementation(testFixtures(project(":kern")))
    testImplementation("junit:junit:4.13.2")
    testImplementation(compose)
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("org.robolectric:robolectric:4.14.1")
    debugImplementation(compose)
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

plugins {
    val kotlin = "2.3.21"
    id("org.jetbrains.kotlin.jvm") version kotlin
    id("org.jetbrains.kotlin.plugin.serialization") version kotlin
    application
}

version = "0.10"

// Die App baut dieselben Module mit einer anderen Kotlin-Version, die Ergebnisse dürfen sich nicht mischen.
subprojects { layout.buildDirectory = rootProject.layout.buildDirectory.dir(name) }

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin { compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17 } }

application {
    applicationName = "lauftakt"
    mainClass = "de.lauftakt.server.MainKt"
}

dependencies {
    val ktor = "3.6.3"
    implementation(project(":kern"))
    implementation(project(":json"))
    implementation("io.ktor:ktor-server-netty:$ktor")
    implementation("io.ktor:ktor-server-content-negotiation:$ktor")
    implementation("io.ktor:ktor-serialization-kotlinx-json:$ktor")
    implementation("io.ktor:ktor-server-status-pages:$ktor")
    implementation("io.ktor:ktor-server-body-limit:$ktor")
    implementation("io.ktor:ktor-server-auto-head-response:$ktor")
    implementation("org.xerial:sqlite-jdbc:3.55.0.0")
    implementation("org.bouncycastle:bcprov-jdk18on:1.87")
    implementation("com.nimbusds:oauth2-oidc-sdk:11.39.1")
    implementation("org.eclipse.angus:angus-mail:2.0.5")
    implementation("ch.qos.logback:logback-classic:1.6.10")
    testImplementation("io.ktor:ktor-server-test-host:$ktor")
    testImplementation(testFixtures(project(":kern")))
    testImplementation("com.icegreen:greenmail:2.1.19")
    testImplementation("junit:junit:4.13.2")
}

tasks.processResources {
    val version = project.version.toString()
    inputs.property("version", version)
    filesMatching("version.txt") { expand("version" to version) }
}

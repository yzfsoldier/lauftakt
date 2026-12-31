plugins {
    id("org.jetbrains.kotlin.jvm")
    `java-test-fixtures`
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin { compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17 } }

dependencies {
    // Android bringt org.json mit, siehe handy/json/build.gradle.kts.
    compileOnly(project(":json"))
    testFixturesCompileOnly(project(":json"))
    testImplementation(project(":json"))
    testImplementation("junit:junit:4.13.2")
}

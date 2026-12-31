plugins {
    id("org.jetbrains.kotlin.jvm")
    `java-test-fixtures`
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin { compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17 } }

// Android bringt org.json mit. Außerhalb davon dient dieselbe Umsetzung als Bibliothek, denn die
// gleichnamige von json.org vertauscht die Reihenfolge der Felder und liest strenger.
val json = "com.vaadin.external.google:android-json:0.0.20131108.vaadin1"

dependencies {
    compileOnly(json)
    testFixturesCompileOnly(json)
    testImplementation(json)
    testImplementation("junit:junit:4.13.2")
}

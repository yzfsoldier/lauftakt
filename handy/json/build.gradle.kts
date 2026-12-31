// org.json aus dem Quelltext von Android (Apache-Lizenz 2.0). Auf dem Handy bringt das System es mit;
// Server und Tests nutzen dieselbe Umsetzung, denn andere vertauschen die Reihenfolge der Felder.
plugins { `java-library` }

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

tasks.withType<JavaCompile> { options.compilerArgs.add("-Xlint:-unchecked"); options.encoding = "UTF-8" }

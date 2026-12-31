pluginManagement {
    repositories { mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositories { mavenCentral() }
}
rootProject.name = "lauftakt-server"
// Derselbe Code wie in der App, hier ohne Android-Werkzeuge gebaut.
include(":kern", ":json")
project(":kern").projectDir = file("../handy/kern")
project(":json").projectDir = file("../handy/json")

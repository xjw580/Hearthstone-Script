plugins {
    `java-library`
    id("org.jetbrains.kotlin.jvm")
}

base {
    archivesName.set("hs-plugin-config")
}

dependencies {
    api(project(":shared:hs-plugin-sdk"))
    api("org.openjfx:javafx-controls:27.0.1")
    api("org.openjfx:javafx-graphics:27.0.1:win")
    api("org.openjfx:javafx-base:27.0.1:win")
}

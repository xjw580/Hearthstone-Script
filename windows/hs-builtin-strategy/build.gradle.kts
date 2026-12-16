plugins {
    `java-library`
    id("org.jetbrains.kotlin.jvm")
}

dependencies {
    api(project(":shared:hs-builtin-strategy-core"))
    compileOnly(project(":windows:hs-plugin-config-javafx"))
    testRuntimeOnly(project(":windows:hs-plugin-config-javafx"))
    compileOnly("org.openjfx:javafx-base:27.0.1:win")
    compileOnly("org.openjfx:javafx-graphics:27.0.1:win")
    compileOnly("org.openjfx:javafx-controls:27.0.1:win")
    compileOnly(libs.javafx.kt) {
        isTransitive = false
    }
    compileOnly(libs.javafx.ui) {
        exclude(group = "org.openjfx")
    }
}

tasks.jar {
    manifest.attributes(
        "Hearthstone-Api-Major" to "1",
        "Hearthstone-Api-Min-Revision" to "0",
    )
}

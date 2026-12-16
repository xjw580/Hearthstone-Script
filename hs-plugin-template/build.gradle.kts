plugins {
    `java-library`
    id("org.jetbrains.kotlin.jvm")
}

dependencies {
    compileOnly(project(":shared:hs-plugin-sdk"))
    compileOnly(project(":windows:hs-plugin-config-javafx"))
    compileOnly("org.openjfx:javafx-controls:27.0.1:win")
    compileOnly(libs.javafx.kt) { isTransitive = false }
    testImplementation(project(":hs-sdk-testkit"))
    testImplementation("org.jetbrains.kotlin:kotlin-compiler-embeddable:2.4.21")
    testImplementation(project(":windows:hs-plugin-config-javafx"))
    testRuntimeOnly("org.openjfx:javafx-controls:27.0.1:win")
}

tasks.jar {
    manifest.attributes(
        "Hearthstone-Api-Major" to "1",
        "Hearthstone-Api-Min-Revision" to "0",
    )
}

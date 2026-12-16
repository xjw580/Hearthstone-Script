plugins {
    `java-library`
    id("org.jetbrains.kotlin.jvm")
}

apply(from = layout.projectDirectory.file("../../gradle/visual-references.gradle.kts"))

kotlin.sourceSets.main {
    val visualOutput = layout.buildDirectory.dir("generated/sources/visual")
    kotlin.srcDir(files(visualOutput).builtBy(tasks.named("generateVisualReferences")))
}

dependencies {
    api(project(":shared:hs-game-core"))
    api(project(":shared:hs-plugin-sdk"))
    implementation(project(":shared:hs-common"))
    implementation("org.slf4j:slf4j-api:2.0.9")
}

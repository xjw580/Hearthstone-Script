plugins {
    `java-library`
    id("org.jetbrains.kotlin.jvm")
}

dependencies {
    api(project(":shared:hs-plugin-sdk"))
    implementation(project(":shared:hs-game-api"))
    implementation("com.fasterxml.jackson.core:jackson-databind:2.18.0")
}

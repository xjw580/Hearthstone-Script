plugins {
    `java-library`
    id("org.jetbrains.kotlin.jvm")
}

dependencies {
    implementation(project(":shared:hs-common"))
    implementation("com.fasterxml.jackson.core:jackson-databind:2.18.0")
    api(project(":shared:hs-game-core"))
    api(project(":shared:hs-plugin-sdk"))
}

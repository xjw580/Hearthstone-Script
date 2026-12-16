plugins {
    `java-library`
    id("org.jetbrains.kotlin.jvm")
}

dependencies {
    api(project(":shared:hs-game-api"))
    api(project(":shared:hs-game-log"))
}

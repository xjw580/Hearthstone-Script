plugins {
    `java-library`
    id("org.jetbrains.kotlin.jvm")
}

dependencies {
    api(project(":shared:hs-plugin-runtime"))
    api(project(":shared:hs-game-core"))
    testImplementation(project(":shared:hs-simulation"))
    testImplementation(project(":hs-card-rule-generator"))
}

plugins {
    `java-library`
    id("org.jetbrains.kotlin.jvm")
}

dependencies {
    api(project(":shared:hs-common"))
    implementation("com.fasterxml.jackson.core:jackson-databind:2.18.0")
    compileOnly("org.openpnp:opencv:4.9.0-0")
    testImplementation(kotlin("test-junit5"))
}

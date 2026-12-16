plugins {
    `java-library`
    id("org.jetbrains.kotlin.jvm")
}

dependencies {
    implementation(project(":shared:hs-common"))
    implementation("org.xerial:sqlite-jdbc:3.47.0.0")
    implementation("org.lz4:lz4-java:1.8.0")
    implementation("be.twofold:tinybcdec:2.0")
    implementation("com.fasterxml.jackson.core:jackson-databind:2.18.0")
}

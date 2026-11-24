import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Pure Kotlin/JVM module shared by the Android app and the backend.
// Targets Java 17 bytecode so the Android build can consume it.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        freeCompilerArgs.add("-Xjdk-release=17")
    }
}

dependencies {
    testImplementation(libs.kotest.runner.junit5)
    testImplementation(libs.kotest.assertions.core)
    testImplementation(libs.kotest.property)
    testImplementation(libs.tink)
}

tasks.test {
    useJUnitPlatform()
}

import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Pure Kotlin/JVM store-carry-forward engine. No Android imports: tested without a device.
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
    api(project(":core:protocol"))

    // Only for the end-to-end scenario test with real encryption.
    testImplementation(project(":core:crypto"))
    testImplementation(libs.kotest.runner.junit5)
    testImplementation(libs.kotest.assertions.core)
    testImplementation(libs.kotest.property)
    testImplementation(libs.tink)
}

tasks.test {
    useJUnitPlatform()
}

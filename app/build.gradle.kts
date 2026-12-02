import java.util.Properties

// AGP 9 compiles Kotlin itself (built-in Kotlin), so the kotlin-android plugin is not applied.
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Release signing comes from keystore.properties at the repository root (git-ignored), with
// storeFile, storePassword, keyAlias and keyPassword. Without it, release builds stay unsigned.
val releaseSigning: Properties? = rootProject.file("keystore.properties").takeIf { it.isFile }?.let { file ->
    Properties().apply { file.inputStream().use { load(it) } }
}

android {
    namespace = "app.afterlight.rescue"
    // Compose 1.13 (BOM 2026.11.01) requires compiling against API 37.1.
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "app.afterlight.rescue"
        minSdk = 26
        // Deliberately 36 for the spike: targeting 37 adds the ACCESS_LOCAL_NETWORK runtime
        // permission for Nearby's Wi-Fi LAN medium. Raise it once onboarding handles that permission.
        targetSdk = 36
        versionCode = 2
        versionName = "1.0.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (releaseSigning != null) {
            create("release") {
                storeFile = file(releaseSigning.getProperty("storeFile"))
                storePassword = releaseSigning.getProperty("storePassword")
                keyAlias = releaseSigning.getProperty("keyAlias")
                keyPassword = releaseSigning.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            // R8 shrinking and obfuscation. Library rules (Tink, Health Connect, ML Kit, Nearby)
            // come from their AARs; app-specific rules are in proguard-rules.pro.
            // Off until the minified build passes the instrumented tests
            // (./gradlew :app:installRelease :app:installReleaseAndroidTest -Pafterlight.testRelease).
            // Set -Pafterlight.minify to try it; the rules below are ready.
            isMinifyEnabled = providers.gradleProperty("afterlight.minify").isPresent || providers.gradleProperty("afterlight.testRelease").isPresent
            isShrinkResources = isMinifyEnabled
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // -Pafterlight.testRelease runs the instrumented tests against the minified build, signed
            // with the local debug key for that test only. Real releases use the release key below.
            if (providers.gradleProperty("afterlight.testRelease").isPresent) {
                signingConfig = signingConfigs.getByName("debug")
                proguardFile("proguard-test-release.pro")
            } else if (releaseSigning != null) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    if (providers.gradleProperty("afterlight.testRelease").isPresent) testBuildType = "release"

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    // JVM unit tests for the pure parts of the app (simulation scenario). Kotest runs on JUnit 5.
    testOptions {
        unitTests.all { it.useJUnitPlatform() }
    }
}

dependencies {
    implementation(project(":core:protocol"))
    implementation(project(":core:mesh"))
    implementation(project(":core:crypto"))
    implementation(project(":core:lifesignal"))

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui.tooling.preview)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.core.ktx)

    implementation(libs.play.services.nearby)
    implementation(libs.tink.android)
    implementation(libs.androidx.health.connect)
    // QR pairing: zxing draws the code; the Google code scanner reads it without the camera permission.
    implementation(libs.zxing.core)
    implementation(libs.play.services.code.scanner)

    testImplementation(libs.kotest.runner.junit5)
    testImplementation(libs.kotest.assertions.core)
    testImplementation(libs.kotest.property)

    // Instrumented tests on an emulator or phone: Keystore, SQLite, services and UI on real Android.
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.rules)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}

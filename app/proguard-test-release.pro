# Applied ONLY with -Pafterlight.testRelease, to run the instrumented tests against the minified app.
# Real release builds do not use this file.
#
# The test APK shares the app's classpath, so classes the tests (or the test runner) use but the app
# does not would be removed by R8. These rules keep them, plus the app's own classes, which the tests
# call directly. What this run validates is that the shrunk LIBRARIES (Tink, Health Connect, ML Kit,
# Nearby, Compose) still work at runtime; the app's own code uses no reflection.
-keep class androidx.tracing.** { *; }
-keep class androidx.test.** { *; }
-keep class kotlin.** { *; }
-keep class kotlinx.coroutines.** { *; }
-keep class app.afterlight.** { *; }
# Used only by test code: Compose test internals, the QR decoder (the app only encodes), and the
# Tink Ed25519 entry points the tests call. HPKE stays shrunk, so its runtime check stays meaningful.
-keep class androidx.compose.ui.** { *; }
-keep class com.google.zxing.** { *; }
-keep class com.google.crypto.tink.subtle.Ed25519Sign { *; }
-keep class com.google.crypto.tink.subtle.Ed25519Sign$KeyPair { *; }
-keep class com.google.crypto.tink.subtle.Ed25519Verify { *; }
-dontwarn androidx.test.**

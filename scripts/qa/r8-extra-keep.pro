co# Test-only rules for the R8 instrumented run (passed through r8-extra-keep.init.gradle).
# The Compose UI test harness lives in the test APK and calls library code the app never uses,
# so R8 strips or renames it in the app APK. Observed, one per run:
#   androidx.core.os.HandlerCompat                     (AndroidComposeUiTestEnvironment.<init>)
#   androidx.compose.runtime.MonotonicFrameClock$DefaultImpls (TestMonotonicFrameClock.fold)
#   androidx.collection.IntSetKt.intSetOf              (AndroidInputDispatcher_androidKt.<clinit>)
-keep class androidx.core.** { *; }
-keep class androidx.compose.runtime.** { *; }
-keep class androidx.lifecycle.** { *; }
-keep class androidx.collection.** { *; }

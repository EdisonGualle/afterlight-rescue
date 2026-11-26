plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.spring) apply false
    alias(libs.plugins.spring.boot) apply false
}

// Optional: put every build/ folder outside the repository, for example when the repository lives
// in a synced folder (OneDrive locks generated files while it uploads them and builds then fail
// with "Unable to delete directory"). Set AFTERLIGHT_BUILD_ROOT to a local path to enable it.
providers.environmentVariable("AFTERLIGHT_BUILD_ROOT").orNull?.let { root ->
    allprojects {
        val relative = if (path == ":") "root" else path.removePrefix(":").replace(':', '/')
        layout.buildDirectory.set(file("$root/$relative"))
    }
}

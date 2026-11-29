# App-specific R8 rules. Library rules ship inside their AARs.
# Verified by running the instrumented tests against the minified build:
#   ./gradlew :app:connectedReleaseAndroidTest -Pafterlight.testRelease

# Stack traces in crash reports stay readable with the mapping file.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Receivers, services and activities are referenced from the manifest; AGP keeps them. Nothing in
# the app uses reflection or serialization by class name, so no further keep rules are needed.

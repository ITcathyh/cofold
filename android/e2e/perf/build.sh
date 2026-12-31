#!/bin/sh
# Run from the repository root. Source may also be an older checkout's android/ directory.
set -eu
input=${1:-android}
bench=$(mktemp -d)
trap 'rm -r "$bench"' EXIT
cp -R "$input/gradle" "$input/gradlew" "$input/"*.gradle.kts "$input/gradle.properties" "$bench/"
mkdir -p "$bench/app/src"
cp -R "$input/app/src/main" "$bench/app/src/"
cp "$input/app/proguard-rules.pro" "$bench/app/"
cp android/e2e/perf/BrowserPerf.kt "$bench/app/src/main/java/"
# Count completed file writes without requiring access to /proc on the device.
model="$bench/app/src/main/java/dk/kildahl/cra/android/BrowserModels.kt"
sed '/temporary.writeText(contents)/a\
        BrowserPerf.writtenBytes += temporary.length()
' "$model" >"$model.tmp"
mv "$model.tmp" "$model"
sed -e 's/applicationId = "dk.kildahl.cra.android"/applicationId = "dk.kildahl.cra.android.benchmark"/' \
    -e '/^        release {/a\
            signingConfig = signingConfigs.getByName("debug")
' "$input/app/build.gradle.kts" >"$bench/app/build.gradle.kts"
sed '/<application$/i\
    <instrumentation android:name="dk.kildahl.cra.android.BrowserPerf" android:targetPackage="dk.kildahl.cra.android.benchmark" />
' "$input/app/src/main/AndroidManifest.xml" > "$bench/app/src/main/AndroidManifest.xml"
(cd "$bench" && ./gradlew assembleRelease)
mkdir -p build/android
cp "$bench/app/build/outputs/apk/release/app-release.apk" build/android/benchmark.apk

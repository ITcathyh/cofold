# Cofold for Android

This module is the Android product surface for Cofold. It is a native Android host around the platform WebView and keeps the mobile product model local to the device.

## Product scope

- persistent tabs with restore-after-relaunch behavior
- Spaces for grouping tabs, pinned pages, archive and restore
- address search, external-link handoff and incoming `http`/`https` intents
- private tabs that are excluded from session history and persisted archive data
- back and forward navigation, downloads, sharing and Android safe-browsing prompts
- local tracker blocking for the default ruleset, reader mode and browsing-data controls
- history, a tab switcher, recent pages on the home surface and system dark/light navigation bars

The Android engine is intentionally the platform WebView. The Mac app's Chromium framework is tied to AppKit and cannot be linked into an Android APK. CraCore's mobile decisions are the behavioral reference, while Android's host, persistence and WebView lifecycle live in this module.

## Build on the 49 development machine

The repository is kept in `/data00/home/huangyuhang.edu/cra-android-20261230124431` on the `bdev-he` host (`10.37.33.49`). Build there with the JDK 17 toolchain already installed on that machine.

```sh
cd /data00/home/huangyuhang.edu/cra-android-20261230124431/android
export JAVA_HOME=/data00/home/huangyuhang.edu/opt/jdk-17.0.20.1+1
export ANDROID_HOME=/data00/home/huangyuhang.edu/.cache/pairfob-android-toolchain/sdk
./gradlew test
./gradlew assembleDebug

cd ..
scripts/android-e2e.sh
```

Use a disposable English-language emulator for `scripts/android-e2e.sh`. It
installs the APK, clears Cofold data on the selected device and starts a local
fixture server. Set `CRA_ANDROID_DEVICE` to the emulator serial and
`CRA_ANDROID_APK` to test an APK from another build directory. The script checks
incoming links, switching spaces, private tabs, close and undo, reading mode,
saved pages, history, a real download, back navigation and the export picker.

Run `python3 -m unittest discover -s android/e2e` for the UI driver's checks.
With Chrome and `playwright-core` available, `node android/e2e/test_reader.cjs`
checks reading position, font changes and restoring the original document.

The app package is `dk.kildahl.cra.android`. The first Android release deliberately has no account, sync service or analytics SDK. A future device-to-Mac sync can be added behind a local export/import contract once the Android data model has settled.

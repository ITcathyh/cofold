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

## Search and identify objects

Under **Menu → Settings**, choose the default search engine for the address bar.
DuckDuckGo remains the default until you choose Google, Bing or Baidu. **Search
after identification** follows this choice unless you select another engine.

Tap the scan icon in the search field to take a picture or choose a local image.
On a web page, press and hold an image to use its visible area. Center the object
in the picture. The preview shows the square that Cofold used. Tap a possible
match to search for that name in a new tab in the current space and browsing
mode. Closing the sheet leaves the original page open.

Cofold runs [EfficientNet-Lite0](https://ai.google.dev/edge/mediapipe/solutions/vision/image_classifier)
on the device. Its 1,000 categories cover common objects, plants and animals.
It can miss a match or misidentify an object. Cofold does not upload the image
or its URL. Only a name you tap becomes a web search. The bundled model and
English labels are from MediaPipe under the Apache 2.0 license. The
[source and license](app/src/main/assets/NOTICE.txt) ship in the APK.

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
saved pages, history, a real download, back navigation, the export picker,
denying or cancelling a location request, engine selection and identifying a
linked image with the bundled model.

To verify a successful approximate location fix, use a fresh Android 15
emulator with `ANDROID_SERIAL` set to that emulator. The following commands
temporarily replace its fused location provider with a test provider.

```sh
(
  set -e
  adb shell appops set com.android.shell android:mock_location allow
  trap 'adb shell cmd location providers remove-test-provider fused; adb shell appops set com.android.shell android:mock_location default' EXIT
  adb shell cmd location providers add-test-provider fused
  adb shell cmd location providers set-test-provider-enabled fused true
  CRA_ANDROID_E2E_MOCK_LOCATION=1 scripts/android-e2e.sh
)
```

Run `python3 -m unittest discover -s android/e2e` for the UI driver's checks.
With Chrome and `playwright-core` available, `node android/e2e/test_reader.cjs`
checks reading position, font changes and restoring the original document.

The app package is `dk.kildahl.cra.android`. The first Android release deliberately has no account, sync service or analytics SDK. A future device-to-Mac sync can be added behind a local export/import contract once the Android data model has settled.

## Compare Android performance

From the repository root with the Android SDK and JDK 17 configured, build
a separate release-mode test APK. Use the same runner and emulator for both
versions. Pass another checkout's Android directory to measure an earlier build,
for example `android/e2e/perf/build.sh ../baseline/android`. The script only
modifies a temporary copy and signs the benchmark package with the debug key.

```sh
android/e2e/perf/build.sh
adb install -r build/android/benchmark.apk
adb shell pm clear dk.kildahl.cra.android.benchmark
adb shell cmd package compile -m speed -f dk.kildahl.cra.android.benchmark
adb shell am instrument -w dk.kildahl.cra.android.benchmark/dk.kildahl.cra.android.BrowserPerf
```

Expect `INSTRUMENTATION_CODE: -1`. Discard iterations 0 and 1 and compare
the median of iterations 2 through 8. Each row reports elapsed nanoseconds,
main-thread CPU nanoseconds, ART bytes allocated across the process and
session/history payload bytes written to temporary files. Allocation counters
are approximate. They do not measure resident memory.

The fixture has 64 tabs, 500 visits and 600 bookmarks. Each iteration queries
suggestions 100 times, checks 5,000 resource URLs, updates 32 tabs and visits,
and closes the other 63 tabs. Both storage cases wait for writes to finish.
The UI cases lay out the history sheet once, change and lay out the address
field 30 times, open and lay out the overview six times and move the grid 20
times. They measure synchronous work through layout, excluding GPU presentation
and external network latency.

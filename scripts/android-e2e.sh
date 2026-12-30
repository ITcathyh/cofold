#!/bin/sh
set -eu

ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
PORT=${CRA_ANDROID_E2E_PORT:-18765}
FIXTURE="$ROOT/android/e2e"

python3 -m http.server "$PORT" --directory "$FIXTURE" >/tmp/cofold-android-e2e-http.log 2>&1 &
SERVER_PID=$!
trap 'kill "$SERVER_PID" 2>/dev/null || true' EXIT INT TERM

sleep 1
python3 "$FIXTURE/run_e2e.py" --url "http://10.0.2.2:$PORT/fixture.html" \
  --apk "${CRA_ANDROID_APK:-$ROOT/android/app/build/outputs/apk/debug/app-debug.apk}"

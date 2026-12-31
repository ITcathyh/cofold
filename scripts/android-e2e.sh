#!/bin/sh
set -eu

ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
PORT=${CRA_ANDROID_E2E_PORT:-18765}
HOST=${CRA_ANDROID_E2E_HOST:-10.0.2.2}
FIXTURE="$ROOT/android/e2e"

if [ -n "${CRA_ANDROID_DEVICE:-}" ]; then
    export ANDROID_SERIAL="$CRA_ANDROID_DEVICE"
fi

python3 -m http.server "$PORT" --directory "$FIXTURE" >/tmp/cofold-android-e2e-http.log 2>&1 &
SERVER_PID=$!
trap 'kill "$SERVER_PID" 2>/dev/null || true' EXIT INT TERM

sleep 1
python3 "$FIXTURE/run_e2e.py" --url "http://$HOST:$PORT/fixture.html" \
  --package "${CRA_ANDROID_PACKAGE:-dk.kildahl.cra.android}" \
  --apk "${CRA_ANDROID_APK:-$ROOT/android/app/build/outputs/apk/debug/app-debug.apk}"

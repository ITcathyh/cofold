#!/bin/bash
# WebKit media presentations and Now Playing artwork downloads.
set -euo pipefail
cd "$(dirname "$0")/.."
TEST_DIR="$(mktemp -d /tmp/cra-webkit-media-tests.XXXXXX)"
trap 'rm -rf "$TEST_DIR"' EXIT
xcrun swiftc -swift-version 5 -parse-as-library ${CRA_TEST_SWIFTC_FLAGS:-} \
  Packages/CraCore/Sources/CraCore/NowPlayingArtworkRoute.swift \
  Sources/Cra/Services/WebKit/WebKitArtworkDownload.swift \
  Sources/Cra/Services/WebKit/WebKitMediaPresentations.swift \
  Tests/WebKitArtworkDownloadTests.swift Tests/WebKitMediaPresentationsTests.swift -o "$TEST_DIR/webkit-media-tests"
"$TEST_DIR/webkit-media-tests"
[ -z "${CRA_TEST_KEEP:-}" ] || cp "$TEST_DIR/webkit-media-tests" "$CRA_TEST_KEEP/"

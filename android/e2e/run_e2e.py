#!/usr/bin/env python3
"""Black-box Android checks for the shipped Cofold APK.

The script intentionally uses only adb and the platform UI hierarchy. It does not
reach into the app's data files, so each assertion exercises the same product path
as a user tap.
"""

import argparse
import os
import shlex
import subprocess
import sys
import time
import xml.etree.ElementTree as ElementTree
from urllib.parse import urljoin, urlsplit


def run(*args, check=True, capture=True):
    command = ["adb", *args]
    result = subprocess.run(command, check=False, text=True, capture_output=capture)
    if check and result.returncode:
        raise AssertionError(f"command failed: {' '.join(command)}\n{result.stdout}\n{result.stderr}")
    return result


def dump_ui():
    # Android 15's shell cannot read a dump written under /sdcard on the
    # userdebug image used by the build machine. Keep the dump in the shell's
    # temporary directory and read it through `adb shell`, which closes the
    # stream reliably on this emulator.
    dump_path = "/data/local/tmp/cofold-ui.xml"
    last_error = None
    for _ in range(3):
        try:
            run("shell", "rm", "-f", dump_path, check=False)
            run("shell", "uiautomator", "dump", "--compressed", dump_path)
            xml = run("shell", "cat", dump_path).stdout.strip()
            if not xml.startswith("<?xml") and not xml.startswith("<hierarchy"):
                raise AssertionError(f"invalid UI dump: {xml[:120]!r}")
            return ElementTree.fromstring(xml)
        except (AssertionError, ElementTree.ParseError) as error:
            last_error = error
            time.sleep(0.5)
    raise AssertionError(f"unable to read UI dump: {last_error}")


def nodes(root, text=None, description=None, class_name=None, focused=False):
    matches = []
    for node in root.iter("node"):
        actual_text = node.attrib.get("text", "")
        text_lines = [line.strip().casefold() for line in actual_text.splitlines()]
        if text is not None and actual_text.casefold() != text.casefold() and text.casefold() not in text_lines:
            continue
        if description is not None and node.attrib.get("content-desc") != description:
            continue
        if class_name is not None and node.attrib.get("class") != class_name:
            continue
        if focused and node.get("focused") != "true":
            continue
        matches.append(node)
    return matches


def bounds(node):
    return [int(value) for value in node.attrib["bounds"].strip("[]").replace("][", ",").split(",")]


def tap_node(node):
    left, top, right, bottom = bounds(node)
    run("shell", "input", "tap", str((left + right) // 2), str((top + bottom) // 2))


def wait_ui(*texts, description=None, absent=(), field=False, scroll=False):
    # Match the whole screen in one dump. A second dump can outlast the Undo button.
    deadline = time.monotonic() + 30
    while True:
        root = dump_ui()
        if nodes(root, text="Start browsing"):
            raise AssertionError("welcome dialog blocked the first external link")
        missing = [text for text in texts if not nodes(root, text=text)]
        if description and not nodes(root, description=description):
            missing.append(f"content description {description}")
        if field and not nodes(root, class_name="android.widget.EditText", focused=True):
            missing.append("focused input")
        if not missing:
            for text in absent:
                if nodes(root, text=text):
                    raise AssertionError(f"unexpected text: {text}")
            return root
        if time.monotonic() >= deadline:
            raise AssertionError(f"not found: {', '.join(missing)}")
        sheets = nodes(root, class_name="android.widget.ScrollView") if scroll else []
        if sheets:
            left, top, right, bottom = bounds(sheets[0])
            x = str((left + right) // 2)
            margin = (bottom - top) // 4
            run("shell", "input", "swipe", x, str(bottom - margin), x, str(top + margin), "350")
        time.sleep(0.3)


def tap_text(text, *texts, **options):
    root = wait_ui(text, *texts, **options)
    tap_node(nodes(root, text=text)[0])


def tap_description(description, *texts, **options):
    root = wait_ui(*texts, description=description, **options)
    tap_node(nodes(root, description=description)[0])


def type_address(url):
    root = wait_ui(field=True)
    field = nodes(root, class_name="android.widget.EditText", focused=True)[0]
    current_text = field.get("text", "")
    run("shell", "input", "keyevent", "KEYCODE_MOVE_END")
    if current_text:
        run("shell", "input", "keyevent", *("KEYCODE_DEL",) * len(current_text))
    run("shell", "input", "text", shlex.quote(url))
    run("shell", "input", "keyevent", "KEYCODE_ENTER")


def check_library(section, *titles, absent=()):
    tap_description("Menu")
    tap_text("Library", scroll=True)
    tap_text(section, scroll=True)
    wait_ui(section, *titles, absent=absent)
    run("shell", "input", "keyevent", "KEYCODE_BACK")


def check_location(port):
    # WebView requires a secure origin for geolocation. Loopback qualifies.
    local_port = run("reverse", "tcp:0", f"tcp:{port}").stdout.strip()
    try:
        tap_description("Edit address")
        type_address(f"http://127.0.0.1:{local_port}/fixture.html")
        tap_text("Request location", "fixture-ready", "127.0.0.1")
        tap_text("Deny", "Share your location?")
        tap_text("Request location", "location error 1")
        tap_text("Allow", "Share your location?")
        wait_ui("While using the app")
        run("shell", "input", "keyevent", "KEYCODE_BACK")
        wait_ui("location error 1")
        if os.environ.get("CRA_ANDROID_E2E_MOCK_LOCATION") == "1":
            tap_text("Request location")
            tap_text("Allow", "Share your location?")
            tap_text("Approximate", "While using the app")
            tap_text("While using the app")
            run("shell", "cmd", "location", "providers", "set-test-provider-location",
                "fused", "--location", "37.422,-122.084", "--accuracy", "15")
            wait_ui("location received")
            tap_text("Request location")
            tap_text("Deny", "Share your location?")
            wait_ui("location error 1")
    finally:
        run("reverse", "--remove", f"tcp:{local_port}")


def check_identification(url):
    tap_description("Menu")
    tap_text("Settings", scroll=True)
    tap_text("Default search engine", "DuckDuckGo", "Use default")
    tap_text("Bing")
    tap_text("Search after identification", "Bing")
    tap_text("Google")
    tap_description("Close", "Bing", "Google")
    tap_description("Edit address")
    tap_description("Identify an object", field=True)
    tap_description("Close", "Take a photo", "Choose an image")

    tap_description("Edit address")
    type_address(urljoin(url, "identify.html"))
    root = wait_ui("Identify fixture", "Image ready")
    image = nodes(root, text="Sample object") or nodes(root, description="Sample object")
    if not image:
        raise AssertionError("linked image missing")
    left, top, right, bottom = bounds(image[0])
    x, y = str((left + right) // 2), str((top + bottom) // 2)
    run("shell", "input", "swipe", x, y, x, y, "900")
    tap_text("Try another image", "analog clock", "Tap a name to search with Google. Only the name is sent.")
    tap_description("Close", "Choose an image")
    wait_ui("Identify fixture", absent=("Cofold Second",))


def check_external_links(url):
    tap_description("Edit address")
    type_address(urljoin(url, "external.html"))
    tap_text("Open with web fallback", "External links")
    wait_ui("Cofold Second", "Back to fixture")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--url", required=True)
    parser.add_argument("--package", default="dk.kildahl.cra.android")
    parser.add_argument("--apk", default="android/app/build/outputs/apk/debug/app-debug.apk")
    args = parser.parse_args()

    run("wait-for-device")
    run("shell", "input", "keyevent", "KEYCODE_WAKEUP")
    run("shell", "settings", "put", "system", "screen_off_timeout", "2147483647")
    run("push", args.apk, "/data/local/tmp/cofold-e2e.apk")
    run("shell", "pm", "install", "-r", "/data/local/tmp/cofold-e2e.apk")
    run("shell", "pm", "clear", args.package)
    run("shell", "am", "start", "-W", "-n", f"{args.package}/dk.kildahl.cra.android.MainActivity", "-a", "android.intent.action.VIEW", "-d", args.url)
    tap_description("Tabs", "Cofold Fixture", "fixture-ready")
    tap_text("Done", "Tabs", "Today", "Cofold Fixture")

    tap_description("Menu")
    tap_text("New private tab", scroll=True)
    tap_text("Cancel", field=True)
    tap_text("Search or enter address", "Private browsing", absent=("Cofold Fixture",))
    type_address(urljoin(args.url, "second.html"))
    tap_description("Tabs", "Cofold Second", "Back to fixture")
    tap_description("Regular tabs", "Private tabs", "Cofold Second", absent=("Cofold Fixture",))

    tap_description("Close tab", "Tabs", "Today", "Cofold Fixture", absent=("Cofold Second",))
    tap_text("Undo", "No tabs in this space", absent=("Cofold Fixture",))
    tap_description("New space", "Today", "Cofold Fixture")
    wait_ui("Create", field=True)
    run("shell", "input", "text", "Research")
    tap_text("Create", "Research")
    tap_text("Today", "Research", "No tabs in this space", absent=("Cofold Fixture",))
    tap_text("Research", "Cofold Fixture")
    tap_description("Private tabs", "No tabs in this space")
    tap_description("Regular tabs", "Cofold Second")
    tap_text("Done", "No tabs in this space", absent=("Cofold Fixture",))

    tap_text("History", "Cofold", scroll=True)
    wait_ui("History", "Cofold Fixture", description="Search history", absent=("Cofold Second",))
    run("shell", "input", "keyevent", "KEYCODE_BACK")
    tap_text("Search or enter address", "Cofold")
    research_url = args.url + "?space=research"
    type_address(research_url)
    tap_description("Menu", "Cofold Fixture", "fixture-ready")
    tap_description("Reader mode")
    tap_description("Increase font size", "Reader mode")
    tap_description("Exit reader", "Reader mode")
    tap_description("Menu", "Cofold Fixture", "fixture-ready")
    tap_description("Add bookmark")
    check_library("Bookmarks", "Cofold Fixture")

    tap_description("Menu")
    tap_description("Add to reading list")
    check_library("Reading list", "Cofold Fixture")
    check_library("History", "Cofold Fixture", absent=("Cofold Second",))

    def downloaded_files():
        files = run("shell", "find", "/sdcard/Download", "-name", "'cofold-fixture*.txt'", check=False).stdout
        return set(files.splitlines())

    before = downloaded_files()
    tap_text("Download fixture")
    deadline = time.monotonic() + 30
    while True:
        download = downloaded_files() - before
        if any("cofold-download-ok" in run("shell", "cat", shlex.quote(path), check=False).stdout for path in download):
            break
        if time.monotonic() >= deadline:
            raise AssertionError(f"download missing\n{download}")
        time.sleep(0.5)

    tap_text("Open second page")
    tap_description("Back", "Cofold Second", "Back to fixture")
    # A page restored from WebView's back cache may expose only its title. Check
    # the actual address too, since Today and Research have the same page title.
    tap_description("Edit address", "Cofold Fixture", absent=("Cofold Second",))
    tap_text("Cancel", research_url, field=True)
    check_library("History", "Cofold Fixture", "Cofold Second")

    # Both tabs have the same title. Rebinding the first suggestion must switch
    # to the existing Research page and preserve its live DOM.
    origin = urlsplit(args.url).hostname.removeprefix("www.")
    tap_text("Use fixture button")
    tap_description("Edit address", "button-used")
    tap_text(f"Today · {origin}", field=True)
    tap_description("Edit address", "fixture-ready")
    tap_description("Clear address", field=True)
    run("shell", "input", "text", "research")
    tap_text(f"Research · {origin}", field=True, absent=(f"Today · {origin}",))
    wait_ui("button-used", absent=("fixture-ready",))

    tap_description("Menu")
    tap_description("Home", scroll=True)
    tap_text("History", "Cofold", scroll=True)
    tap_text("Cofold Second", "History", description="Search history")
    wait_ui("Cofold Second", "Back to fixture")

    tap_description("Menu")
    tap_text("Settings", scroll=True)
    tap_description("Export browsing data", "Set as default browser", scroll=True)
    run("shell", "input", "keyevent", "KEYCODE_BACK")

    check_location(urlsplit(args.url).port or 80)
    check_identification(args.url)
    check_external_links(args.url)
    print("ANDROID_E2E_PASS")


if __name__ == "__main__":
    try:
        main()
    except Exception as error:
        recent_log = run("logcat", "-d", "-t", "200", check=False).stdout
        if "Renderer process" in recent_log or "SIGTRAP" in recent_log:
            error = f"{error}; Android WebView renderer crashed (see logcat)"
        with open("/tmp/cofold-android-e2e-failure.png", "wb") as screenshot:
            subprocess.run(["adb", "exec-out", "screencap", "-p"], stdout=screenshot, check=False)
        print(f"ANDROID_E2E_FAIL: {error}", file=sys.stderr)
        sys.exit(1)

#!/usr/bin/env python3
"""Black-box Android checks for the shipped Cofold APK.

The script intentionally uses only adb and the platform UI hierarchy. It does not
reach into the app's data files, so each assertion exercises the same product path
as a user tap.
"""

import argparse
import shlex
import subprocess
import sys
import time
import xml.etree.ElementTree as ElementTree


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


def nodes(root, text=None, description=None, class_name=None):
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
        matches.append(node)
    return matches


def tap_node(node):
    left, top, right, bottom = [int(value) for value in node.attrib["bounds"].replace("][", ",").replace("[", "").replace("]", "").split(",")]
    run("shell", "input", "tap", str((left + right) // 2), str((top + bottom) // 2))


def tap_text(text, timeout=10):
    deadline = time.time() + timeout
    while time.time() < deadline:
        matches = nodes(dump_ui(), text=text)
        if matches:
            tap_node(matches[0])
            return
        time.sleep(0.3)
    raise AssertionError(f"text not found: {text}")


def tap_description(description, timeout=10):
    deadline = time.time() + timeout
    while time.time() < deadline:
        matches = nodes(dump_ui(), description=description)
        if matches:
            tap_node(matches[0])
            return
        time.sleep(0.3)
    raise AssertionError(f"content description not found: {description}")


def assert_text(text, timeout=10):
    deadline = time.time() + timeout
    while time.time() < deadline:
        if nodes(dump_ui(), text=text):
            return
        time.sleep(0.3)
    raise AssertionError(f"text not found: {text}")


def assert_text_contains(text, timeout=10):
    deadline = time.time() + timeout
    expected = text.casefold()
    while time.time() < deadline:
        root = dump_ui()
        if any(expected in " ".join(node.attrib.get("text", "").split()).casefold() for node in root.iter("node")):
            return
        time.sleep(0.3)
    raise AssertionError(f"text not found: {text}")


def type_address(url):
    matches = nodes(dump_ui(), class_name="android.widget.EditText")
    if not matches:
        raise AssertionError("address field not found")
    tap_node(matches[0])
    current_text = matches[0].attrib.get("text", "")
    run("shell", "input", "keyevent", "KEYCODE_MOVE_END")
    if current_text:
        run("shell", "input", "keyevent", *("KEYCODE_DEL",) * len(current_text))
    run("shell", "input", "text", shlex.quote(url))
    run("shell", "input", "keyevent", "KEYCODE_ENTER")


def wait_for_page(text):
    assert_text(text, timeout=20)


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
    run("shell", "am", "start", "-W", "-n", f"{args.package}/.MainActivity", "-a", "android.intent.action.VIEW", "-d", args.url)
    tap_text("Start browsing", timeout=15)
    wait_for_page("Cofold Fixture")

    tap_description("Tabs")
    assert_text("Tabs")
    tap_text("Done")

    tap_description("Menu")
    tap_text("New private tab")
    tap_description("Tabs")
    assert_text_contains("Private tab")
    tap_text("Done")

    tap_description("Menu")
    tap_text("Spaces")
    tap_text("New space")
    matches = nodes(dump_ui(), class_name="android.widget.EditText")
    if not matches:
        raise AssertionError("space name field not found")
    tap_node(matches[0])
    run("shell", "input", "text", "Research")
    tap_text("Create")
    assert_text("Research")

    type_address(args.url)
    wait_for_page("Cofold Fixture")

    tap_description("Menu")
    tap_text("Add bookmark")
    tap_description("Menu")
    tap_text("Bookmarks")
    assert_text("Cofold Fixture")
    run("shell", "input", "keyevent", "KEYCODE_BACK")

    tap_description("Menu")
    tap_text("Add to reading list")
    tap_description("Menu")
    tap_text("Reading list")
    assert_text("Cofold Fixture")
    run("shell", "input", "keyevent", "KEYCODE_BACK")

    tap_text("Download fixture")
    time.sleep(3)
    download = run("shell", "find", "/sdcard/Download", "-name", "cofold-fixture.txt", check=False).stdout
    if "cofold-fixture.txt" not in download:
        raise AssertionError(f"download missing\n{download}")

    tap_text("Open second page")
    wait_for_page("Cofold Second")
    tap_description("Back")
    wait_for_page("Cofold Fixture")

    tap_description("Menu")
    tap_text("History")
    assert_text("Cofold Fixture")
    run("shell", "input", "keyevent", "KEYCODE_BACK")

    tap_description("Home")
    tap_description("View browsing history")
    assert_text("Cofold Fixture")
    tap_text("Close")
    type_address(args.url)
    wait_for_page("Cofold Fixture")

    tap_description("Menu")
    tap_text("Settings")
    tap_text("Export browsing data")
    run("shell", "input", "keyevent", "KEYCODE_BACK")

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

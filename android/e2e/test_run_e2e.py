import sys
import shlex
import unittest
from pathlib import Path
from unittest.mock import patch
import xml.etree.ElementTree as ElementTree


sys.path.insert(0, str(Path(__file__).parent))
import run_e2e


class TypeAddressTests(unittest.TestCase):
    def test_type_address_clears_existing_text_and_quotes_url_for_adb(self):
        node = ElementTree.fromstring(
            '<node class="android.widget.EditText" focused="true" text="https://old.example/path" />'
        )
        url = "http://127.0.0.1:18770/fixture.html?foo=bar&baz=qux#fragment"

        with (
            patch.object(run_e2e, "dump_ui", return_value=node),
            patch.object(run_e2e, "run") as run_command,
        ):
            run_e2e.type_address(url)

        commands = [call.args for call in run_command.call_args_list]
        self.assertEqual(commands[0], ("shell", "input", "keyevent", "KEYCODE_MOVE_END"))
        self.assertEqual(commands[1][0:4], ("shell", "input", "keyevent", "KEYCODE_DEL"))
        self.assertEqual(len(commands[1]) - 3, len(node.attrib["text"]))
        self.assertEqual(
            commands[2],
            ("shell", "input", "text", shlex.quote(url)),
        )
        self.assertEqual(commands[3], ("shell", "input", "keyevent", "KEYCODE_ENTER"))

    def test_nodes_matches_an_exact_line_in_a_multiline_label(self):
        root = ElementTree.fromstring(
            '<hierarchy><node text="Cofold Fixture&#10;172.17.0.1" /></hierarchy>'
        )

        self.assertEqual(len(run_e2e.nodes(root, text="Cofold Fixture")), 1)
        self.assertEqual(len(run_e2e.nodes(root, text="Fixture")), 0)


class ScreenTests(unittest.TestCase):
    def test_first_launch_cannot_block_an_external_url(self):
        welcome = ElementTree.fromstring('<node text="Start browsing"/>')
        with patch.object(run_e2e, "dump_ui", return_value=welcome):
            with self.assertRaisesRegex(AssertionError, "welcome dialog"):
                run_e2e.wait_ui("Cofold Fixture")

    def test_private_page_in_regular_tabs_fails_before_tapping(self):
        leaked = ElementTree.fromstring(
            '<hierarchy><node text="Tabs"/><node text="Cofold Second"/>'
            '<node content-desc="Close tab"/></hierarchy>'
        )
        with patch.object(run_e2e, "dump_ui", return_value=leaked):
            with self.assertRaisesRegex(AssertionError, "unexpected text: Cofold Second"):
                run_e2e.tap_description("Close tab", "Tabs", absent=("Cofold Second",))

    def test_undo_uses_the_same_dump_as_the_empty_state(self):
        closed = ElementTree.fromstring(
            '<hierarchy><node text="No tabs in this space"/>'
            '<node text="Undo" bounds="[120,540][200,580]"/></hierarchy>'
        )
        with (
            patch.object(run_e2e, "dump_ui", return_value=closed) as dump,
            patch.object(run_e2e, "run") as command,
        ):
            run_e2e.tap_text("Undo", "No tabs in this space", absent=("Cofold Fixture",))
        dump.assert_called_once()
        command.assert_called_once_with("shell", "input", "tap", "160", "560")

    def test_waits_for_focused_search_field_before_typing(self):
        field = ElementTree.fromstring('<node class="android.widget.EditText" focused="false"/>')
        focused = ElementTree.fromstring('<node class="android.widget.EditText" focused="true"/>')
        with (
            patch.object(run_e2e, "dump_ui", side_effect=[field, focused]) as dump,
            patch.object(run_e2e.time, "sleep"),
        ):
            self.assertIs(run_e2e.wait_ui(field=True), focused)
        self.assertEqual(dump.call_count, 2)

    def test_menu_scroll_and_tap_follow_view_bounds(self):
        menu = ElementTree.fromstring(
            '<node class="android.widget.ScrollView" bounds="[16,80][416,880]"/>'
        )
        settings = ElementTree.fromstring('<node text="Settings" bounds="[36,650][396,750]"/>')
        with (
            patch.object(run_e2e, "dump_ui", side_effect=[menu, settings]),
            patch.object(run_e2e.time, "sleep"),
            patch.object(run_e2e, "run") as command,
        ):
            run_e2e.tap_text("Settings", scroll=True)
        self.assertEqual([call.args for call in command.call_args_list], [
            ("shell", "input", "swipe", "216", "680", "216", "280", "350"),
            ("shell", "input", "tap", "216", "700"),
        ])


if __name__ == "__main__":
    unittest.main()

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
            '<node class="android.widget.EditText" text="https://old.example/path" />'
        )
        url = "http://127.0.0.1:18770/fixture.html?foo=bar&baz=qux#fragment"

        with (
            patch.object(run_e2e, "nodes", return_value=[node]),
            patch.object(run_e2e, "dump_ui"),
            patch.object(run_e2e, "tap_node"),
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


if __name__ == "__main__":
    unittest.main()

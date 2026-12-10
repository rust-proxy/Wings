import unittest
from unittest.mock import Mock, patch

from clash_ui import read_window


class WindowDumpTest(unittest.TestCase):
    @patch("clash_ui.time.sleep")
    def test_recovers_from_incomplete_dumps(self, _sleep):
        success = "UI hierarchy dumped to: window.xml"
        shell = Mock(side_effect=[
            "", "ERROR: null root node",
            "", success, RuntimeError("cat: No such file or directory"),
            "", success, "<hierarchy",
            "", success, "<hierarchy/>",
        ])
        self.assertEqual(read_window(shell).tag, "hierarchy")
        self.assertEqual([call.args[0] for call in shell.call_args_list],
                         ["rm", "uiautomator"] + ["rm", "uiautomator", "cat"] * 3)

    @patch("clash_ui.time.sleep")
    def test_persistent_failure_reports_last_dump_error(self, _sleep):
        shell = Mock(side_effect=["", "ERROR: could not get idle state"] * 5)
        with self.assertRaisesRegex(RuntimeError, "could not get idle state"):
            read_window(shell)
        self.assertNotIn("cat", [call.args[0] for call in shell.call_args_list])

"""Replay boot-time window changes without a connected device."""
import runpy
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

WAIT = Path(__file__).with_name("android-wait-for-window.py")
HOME = "com.google.android.apps.nexuslauncher"
FOCUS = f"mCurrentFocus=Window{{a2b u0 {HOME}/.NexusLauncherActivity}}"
DIALOG = """<hierarchy><node package="android" text="Pixel Launcher isn't responding"/>
<node package="android" text="Wait" bounds="[20,30][60,90]"/></hierarchy>"""


def screen(package):
    return f'<hierarchy><node package="{package}" text="Home"/></hierarchy>'


class EmulatorWindowTest(unittest.TestCase):
    def replay(self, screens, dumps, package=HOME):
        taps = []
        frames = iter(screens)

        def adb(command, **kwargs):
            self.assertEqual(command[0], "adb")
            if command[1] == "pull":
                Path(command[-1]).write_text(next(frames))
            if command[1:4] == ["shell", "input", "tap"]:
                taps.append(command[-2:])

        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / "window.xml"
            with patch.object(sys, "argv", [str(WAIT), str(path), package, ""]), \
                    patch("subprocess.run", side_effect=adb), \
                    patch("subprocess.check_output", side_effect=dumps) as inspect, \
                    patch("time.sleep"), self.assertRaises(SystemExit) as done:
                runpy.run_path(str(WAIT))
            self.assertEqual(done.exception.code, 0)
            self.assertIsNone(next(frames, None))
            self.assertEqual(inspect.call_count, len(dumps))
            return taps, [p.read_text() for p in path.parent.glob("system-ui-*.xml")]

    def test_pending_launcher_anr_is_not_mistaken_for_a_ready_home(self):
        taps, evidence = self.replay(
            [screen(HOME), DIALOG, screen(HOME)],
            [f"{HOME} mNotResponding=true", HOME, FOCUS],
        )
        self.assertEqual(taps, [["40", "60"]])
        self.assertEqual(evidence, [DIALOG])

    def test_missing_or_unfocused_launcher_is_rechecked_without_tapping(self):
        dumps = [subprocess.TimeoutExpired("adb", 10), "", HOME, "mCurrentFocus=null",
                 HOME, "mCurrentFocus=Window{a u0 android/Other}", HOME, FOCUS]
        self.assertEqual(self.replay([screen(HOME)] * 5, dumps), ([], []))

    def test_application_check_never_dismisses_launcher_dialog(self):
        self.assertEqual(self.replay([DIALOG, screen("com.example.app")], [], "com.example.app"), ([], []))


if __name__ == "__main__":
    unittest.main()

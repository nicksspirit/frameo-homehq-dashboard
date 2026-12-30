import re
import subprocess
import time
import unittest
import xml.etree.ElementTree as ET
from os import getpid
from pathlib import Path


ROOT = Path(__file__).resolve().parents[3]
HOMEHQ = "com.amoah.homehq/.MainActivity"
WIFI = "com.android.settings/.Settings$WifiSettingsActivity"
SETTINGS = "com.android.settings/.Settings"
SYSTEM = "com.android.settings/.Settings$SystemDashboardActivity"
OVERLAY = re.compile(
    r"Window #\d+ Window\{[^\n]+HomeHQ (?:return|navigation)\}:\n"
    r"(?:(?!\s*Window #)[^\n]*\n)*?"
    r"[^\n]*mFrame=\[(\d+),(\d+)\]\[(\d+),(\d+)\]"
)


def adb_shell(serial, *args):
    return subprocess.check_output(["adb", "-s", serial, "shell", *map(str, args)], text=True)


def wait_for_activity(serial, expected):
    deadline = time.monotonic() + 4
    actual = "no resumed activity"
    while time.monotonic() < deadline:
        state = adb_shell(serial, "dumpsys", "activity", "activities")
        resumed = re.search(r"mResumedActivity:.*?\bu\d+ (\S+) t(\d+)", state)
        if resumed:
            actual = resumed[1]
            if actual == expected:
                return resumed[2]
        time.sleep(0.2)
    raise AssertionError(f"Expected {expected}, got {actual}")


def window_dump(serial):
    return adb_shell(serial, "dumpsys", "window", "windows")


def open_system_submenu(serial):
    adb_shell(serial, "input", "swipe", 640, 685, 640, 230, 400)
    remote_dump = f"/data/local/tmp/homehq-navigation-{getpid()}.xml"
    try:
        adb_shell(serial, "uiautomator", "dump", remote_dump)
        root = ET.fromstring(adb_shell(serial, "cat", remote_dump))
        for node in root.iter("node"):
            if node.get("text") == "System":
                left, top, right, bottom = map(int, re.findall(r"\d+", node.attrib["bounds"]))
                adb_shell(serial, "input", "tap", (left + right) // 2, (top + bottom) // 2)
                return wait_for_activity(serial, SYSTEM)
    finally:
        adb_shell(serial, "rm", "-f", remote_dump)
    raise AssertionError("Android Settings: System submenu is missing")


def open_settings(serial, row_y, destination):
    # The first tap can dismiss the screensaver. Start from the Today control before opening Settings.
    adb_shell(serial, "input", "tap", 36, 45)
    adb_shell(serial, "input", "tap", 36, 752)
    adb_shell(serial, "input", "swipe", 1100, 630, 1100, 180, 330)
    adb_shell(serial, "input", "tap", 1020, row_y)
    wait_for_activity(serial, destination)


def tap_return_button(serial):
    overlay = OVERLAY.search(window_dump(serial))
    if not overlay:
        raise AssertionError("HomeHQ navigation controls are missing")
    left, top, right, bottom = map(int, overlay.groups())
    adb_shell(serial, "input", "tap", max(left, right - 36), (top + bottom) // 2)
    return wait_for_activity(serial, HOMEHQ)


class SettingsNavigationTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.serial = subprocess.check_output([ROOT / "scripts/adb-device.sh"], text=True).strip()
        if "1280x800" not in adb_shell(cls.serial, "wm", "size"):
            raise unittest.SkipTest("Requires the 1280×800 landscape Frameo layout")

    def setUp(self):
        self.addCleanup(adb_shell, self.serial, "am", "start", "-W", "-n", HOMEHQ)
        adb_shell(self.serial, "am", "start", "-W", "-n", HOMEHQ)
        self.dashboard_task = wait_for_activity(self.serial, HOMEHQ)

    def test_wifi_settings_returns_to_existing_dashboard(self):
        # Arrange
        open_settings(self.serial, 216, WIFI)

        # Act
        resumed_task = tap_return_button(self.serial)

        # Assert
        self.assertEqual(resumed_task, self.dashboard_task)
        self.assertIsNone(OVERLAY.search(window_dump(self.serial)))

    def test_android_settings_returns_to_existing_dashboard(self):
        # Arrange
        open_settings(self.serial, 291, SETTINGS)

        # Act
        resumed_task = tap_return_button(self.serial)

        # Assert
        self.assertEqual(resumed_task, self.dashboard_task)
        self.assertIsNone(OVERLAY.search(window_dump(self.serial)))

    def test_system_submenu_returns_to_existing_dashboard(self):
        # Arrange
        open_settings(self.serial, 291, SETTINGS)
        open_system_submenu(self.serial)

        # Act
        resumed_task = tap_return_button(self.serial)

        # Assert
        self.assertEqual(resumed_task, self.dashboard_task)
        self.assertIsNone(OVERLAY.search(window_dump(self.serial)))

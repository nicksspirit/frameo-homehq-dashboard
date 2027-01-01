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


def wait_for_overlay(serial, present):
    deadline = time.monotonic() + 4
    actual = None
    while time.monotonic() < deadline:
        actual = OVERLAY.search(window_dump(serial))
        if (actual is not None) == present:
            return actual
        time.sleep(0.2)
    state = "present" if actual else "missing"
    raise AssertionError(f"Expected HomeHQ navigation controls to be {'present' if present else 'missing'}, but they are {state}")


def wait_for_dashboard_text(serial, expected):
    remote_dump = f"/data/local/tmp/homehq-dashboard-{getpid()}.xml"
    try:
        deadline = time.monotonic() + 5
        while time.monotonic() < deadline:
            adb_shell(serial, "uiautomator", "dump", remote_dump)
            dump = adb_shell(serial, "cat", remote_dump)
            if expected in dump:
                return
            time.sleep(0.25)
    finally:
        adb_shell(serial, "rm", "-f", remote_dump)
    raise AssertionError(f"Expected dashboard text {expected!r} after returning from Android settings")


def assert_active_destination(serial, expected, page_text):
    # Arrange
    deadline = time.monotonic() + 5
    remote_dump = f"/data/local/tmp/homehq-page-{getpid()}.xml"

    # Act
    try:
        while time.monotonic() < deadline:
            adb_shell(serial, "uiautomator", "dump", remote_dump)
            content = adb_shell(serial, "cat", remote_dump)
            ET.fromstring(content)
            if page_text in content and expected in {"home", "settings"}:
                # Assert
                if expected == "home":
                    if "Today at a glance" in content and "Manage Frameo" not in content:
                        return
                elif "Manage Frameo" in content and "Today at a glance" not in content:
                    return
            time.sleep(0.25)
    finally:
        adb_shell(serial, "rm", "-f", remote_dump)
    raise AssertionError(f"Expected active destination {expected!r} with page content {page_text!r}")


def tap_node(serial, label):
    remote_dump = f"/data/local/tmp/homehq-navigation-{getpid()}.xml"
    try:
        for _ in range(3):
            adb_shell(serial, "uiautomator", "dump", remote_dump)
            root = ET.fromstring(adb_shell(serial, "cat", remote_dump))
            for node in root.iter("node"):
                text = node.get("text", "")
                if label in text or node.get("content-desc") == label:
                    left, top, right, bottom = map(int, re.findall(r"\d+", node.attrib["bounds"]))
                    adb_shell(serial, "input", "tap", (left + right) // 2, (top + bottom) // 2)
                    return
            time.sleep(0.5)
    finally:
        adb_shell(serial, "rm", "-f", remote_dump)
    raise AssertionError(f"Settings control is missing: {label}")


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


def show_settings_top(serial):
    # The first tap can dismiss the screensaver. Start from the Today control before opening Settings.
    adb_shell(serial, "input", "tap", 36, 45)
    adb_shell(serial, "input", "tap", 36, 752)
    adb_shell(serial, "input", "swipe", 1100, 130, 1100, 750, 400)


def open_settings(serial, label, destination):
    show_settings_top(serial)
    tap_node(serial, label)
    wait_for_activity(serial, destination)


def tap_return_button(serial):
    left, top, right, bottom = map(int, wait_for_overlay(serial, True).groups())
    adb_shell(serial, "input", "tap", max(left, right - 36), (top + bottom) // 2)
    resumed_task = wait_for_activity(serial, HOMEHQ)
    wait_for_overlay(serial, False)
    return resumed_task


class SettingsNavigationTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.serial = subprocess.check_output(["bash", "scripts/adb-device.sh"], cwd=ROOT, text=True).strip()
        if "1280x800" not in adb_shell(cls.serial, "wm", "size"):
            raise unittest.SkipTest("Requires the 1280×800 landscape Frameo layout")

    def setUp(self):
        self.addCleanup(adb_shell, self.serial, "am", "start", "-W", "-n", HOMEHQ)
        adb_shell(self.serial, "am", "start", "-W", "-n", HOMEHQ)
        self.dashboard_task = wait_for_activity(self.serial, HOMEHQ)
        wait_for_overlay(self.serial, False)

    def test_wifi_settings_returns_to_existing_dashboard(self):
        # Arrange
        open_settings(self.serial, "Change Wi-Fi", WIFI)

        # Act
        resumed_task = tap_return_button(self.serial)

        # Assert
        self.assertEqual(resumed_task, self.dashboard_task)
        assert_active_destination(self.serial, "settings", "Manage Frameo")

    def test_android_settings_returns_to_existing_dashboard(self):
        # Arrange
        open_settings(self.serial, "Open Android settings", SETTINGS)

        # Act
        resumed_task = tap_return_button(self.serial)

        # Assert
        self.assertEqual(resumed_task, self.dashboard_task)
        assert_active_destination(self.serial, "settings", "Manage Frameo")

    def test_system_submenu_returns_to_existing_dashboard(self):
        # Arrange
        open_settings(self.serial, "Open Android settings", SETTINGS)
        open_system_submenu(self.serial)

        # Act
        resumed_task = tap_return_button(self.serial)

        # Assert
        self.assertEqual(resumed_task, self.dashboard_task)
        assert_active_destination(self.serial, "settings", "Manage Frameo")

    def test_dashboard_reload_keeps_existing_activity_and_restores_settings_page(self):
        # Arrange
        show_settings_top(self.serial)
        tap_node(self.serial, "Reload HomeHQ")

        # Assert
        self.assertEqual(wait_for_activity(self.serial, HOMEHQ), self.dashboard_task)
        assert_active_destination(self.serial, "settings", "Manage Frameo")

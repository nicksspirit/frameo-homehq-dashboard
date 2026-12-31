import json
import os
import shlex
import subprocess
import unittest
import urllib.request
from pathlib import Path


ROOT = Path(__file__).resolve().parents[3]


class WeatherDeviceTest(unittest.TestCase):
    def test_homehq_database_contains_feature_tables(self):
        # Arrange
        serial = subprocess.check_output([ROOT / "scripts/adb-device.sh"], text=True).strip()
        command = shlex.join([
            "run-as", "com.amoah.homehq", "sqlite3", "databases/homehq.db",
            "PRAGMA user_version; SELECT name FROM sqlite_master WHERE type = 'table';",
        ])

        # Act
        result = subprocess.run(["adb", "-s", serial, "shell", command], capture_output=True, text=True)
        if "package not debuggable" in result.stdout + result.stderr:
            self.skipTest("Reading the private database requires a debuggable HomeHQ APK")
        lines = result.stdout.splitlines()

        # Assert
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(lines[:1], ["3"])
        self.assertLessEqual(
            {"photos", "photo_deletions", "weather_preferences", "frame_location"}, set(lines[1:]))

    def test_weather_api_returns_consistent_state(self):
        # Arrange
        token = os.environ.get("HOMEHQ_SESSION_TOKEN")
        if not token:
            self.skipTest("Set HOMEHQ_SESSION_TOKEN for the authenticated weather API test")
        serial = subprocess.check_output([ROOT / "scripts/adb-device.sh"], text=True).strip()
        adb = ["adb", "-s", serial]
        port = subprocess.check_output([*adb, "forward", "tcp:0", "tcp:8765"], text=True).strip()
        self.addCleanup(subprocess.run, [*adb, "forward", "--remove", f"tcp:{port}"], check=True)
        request = urllib.request.Request(
            f"http://127.0.0.1:{port}/api/weather",
            headers={"Host": "127.0.0.1:8765", "X-Home-HQ-Session": token},
        )

        # Act
        with urllib.request.urlopen(request, timeout=10) as response:
            state = json.load(response)

        # Assert
        self.assertLessEqual(
            {"status", "location", "temperatureUnit", "lastSuccess", "failureCategory",
             "diagnostics", "current", "hourly", "clock"}, state.keys())
        self.assertIn(state["temperatureUnit"], ("fahrenheit", "celsius"))
        self.assertIn(state["status"], ("loading", "unavailable", "available"))
        self.assertIsInstance(state["hourly"], list)
        if state["current"] is not None:
            self.assertIsInstance(state["current"], dict)
        if state["status"] == "unavailable":
            self.assertIsNone(state["current"])
            self.assertEqual(state["hourly"], [])


class WeatherProviderSmokeTest(unittest.TestCase):
    @unittest.skipUnless(os.environ.get("HOMEHQ_TEST_LIVE_WEATHER") == "1", "Live weather checks are opt-in")
    def test_weather_provider_endpoints_respond(self):
        for url in (
            "https://api.open-meteo.com/v1/forecast?latitude=40.7128&longitude=-74.006&current=temperature_2m&timezone=auto",
            "https://geocoding-api.open-meteo.com/v1/search?name=New%20York&count=1&language=en&format=json",
        ):
            with self.subTest(url=url):
                # Act
                with urllib.request.urlopen(url, timeout=15) as response:
                    status = response.status

                # Assert
                self.assertEqual(status, 200)

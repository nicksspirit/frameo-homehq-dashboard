#!/usr/bin/env python3
import os
import subprocess
import tempfile
import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[2]
ANDROID_HOME = Path(
    os.environ.get(
        "ANDROID_HOME",
        os.environ.get("HOMEHQ_ANDROID_SDK", "/opt/homebrew/share/android-commandlinetools"),
    )
)
ANDROID_JAR = ANDROID_HOME / "platforms" / "android-34" / "android.jar"
CLOCK_REPOSITORY = ROOT / "src/android/src/com/amoah/homehq/ClockRepository.java"
CONTRACT = ROOT / "tests/fixtures/ClockRepositoryContract.java"


class ClockRepositoryTest(unittest.TestCase):
    def test_android_clock_recovery_contract(self):
        # Arrange
        self.assertTrue(ANDROID_JAR.is_file(), f"Android SDK jar is missing: {ANDROID_JAR}")
        with tempfile.TemporaryDirectory(prefix="homehq-clock-") as output:
            subprocess.run(
                [
                    "javac", "-source", "8", "-target", "8", "-Xlint:-options",
                    "-classpath", str(ANDROID_JAR), "-d", output,
                    str(CLOCK_REPOSITORY), str(CONTRACT),
                ],
                cwd=ROOT,
                check=True,
            )

            # Act
            result = subprocess.run(
                [
                    "java",
                    "-classpath",
                    f"{output}{os.pathsep}{ANDROID_JAR}",
                    "com.amoah.homehq.ClockRepositoryContract",
                ],
                cwd=ROOT,
                capture_output=True,
                text=True,
            )

        # Assert
        self.assertEqual(result.returncode, 0, result.stderr or result.stdout)

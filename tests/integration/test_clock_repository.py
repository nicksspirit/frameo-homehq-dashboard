#!/usr/bin/env python3
import subprocess
import tempfile
import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[2]
CLOCK_REPOSITORY = ROOT / "src/android/src/com/amoah/homehq/clock/ClockRepository.java"
CLOCK_DETAIL_POLICY = ROOT / "src/android/src/com/amoah/homehq/clock/ClockDetailPolicy.java"
CLOCK_STATUS_WORKER = ROOT / "src/android/src/com/amoah/homehq/clock/ClockStatusWorker.java"
CLOCK_REFRESH_TICKET = ROOT / "src/android/src/com/amoah/homehq/clock/ClockRefreshTicket.java"
CONTRACT = ROOT / "tests/fixtures/ClockRepositoryContract.java"


class ClockRepositoryTest(unittest.TestCase):
    def test_android_clock_recovery_contract(self):
        # Arrange
        with tempfile.TemporaryDirectory(prefix="homehq-clock-") as output:
            subprocess.run(
                [
                    "javac", "--release", "17",
                    "-d", output,
                    str(CLOCK_REPOSITORY), str(CLOCK_DETAIL_POLICY), str(CLOCK_STATUS_WORKER),
                    str(CLOCK_REFRESH_TICKET), str(CONTRACT),
                ],
                cwd=ROOT,
                check=True,
            )

            # Act
            result = subprocess.run(
                [
                    "java",
                    "-classpath",
                    output,
                    "com.amoah.homehq.ClockRepositoryContract",
                ],
                cwd=ROOT,
                capture_output=True,
                text=True,
            )

        # Assert
        self.assertEqual(result.returncode, 0, result.stderr or result.stdout)

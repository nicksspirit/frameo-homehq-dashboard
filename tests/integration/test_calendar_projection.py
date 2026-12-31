import pathlib
import subprocess
import tempfile
import unittest


ROOT = pathlib.Path(__file__).resolve().parents[2]
ANDROID = ROOT / "src/android"


class CalendarProjectionTest(unittest.TestCase):
    def test_all_day_and_recurrence_projection_across_timezone_transition(self):
        subprocess.run(["bash", "scripts/fetch-calendar-deps.sh"], cwd=ROOT, check=True)
        dependencies = [ANDROID / ".deps/biweekly-0.6.8.jar", ANDROID / ".deps/vinnie-2.0.2.jar"]
        sources = [
            ANDROID / "src/com/amoah/homehq/calendar/CalendarEvents.java",
            ANDROID / "src/com/amoah/homehq/calendar/CalendarOccurrence.java",
            ROOT / "tests/integration/CalendarProjectionContract.java",
        ]
        with tempfile.TemporaryDirectory(prefix="homehq-calendar-") as output:
            classpath = ":".join(map(str, dependencies))
            subprocess.run(
                ["javac", "-source", "8", "-target", "8", "-Xlint:-options", "-classpath",
                 classpath, "-d", output, *map(str, sources)],
                cwd=ROOT,
                check=True,
            )
            subprocess.run(
                ["java", "-classpath", f"{output}:{classpath}",
                 "com.amoah.homehq.calendar.CalendarProjectionContract"],
                cwd=ROOT,
                check=True,
            )

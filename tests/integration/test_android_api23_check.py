import os
import pathlib
import subprocess
import tempfile
import unittest


ROOT = pathlib.Path(__file__).resolve().parents[2]
SDK = pathlib.Path(
    os.environ.get("ANDROID_HOME")
    or os.environ.get("HOMEHQ_ANDROID_SDK")
    or "/opt/homebrew/share/android-commandlinetools"
)
API_JAR = SDK / "platforms/android-34/android.jar"
API_VERSIONS = SDK / "platforms/android-34/data/api-versions.xml"


class AndroidApi23CheckTest(unittest.TestCase):
    def test_rejects_android_method_added_after_api_23(self):
        with tempfile.TemporaryDirectory(prefix="homehq-api23-") as directory:
            root = pathlib.Path(directory)
            source = root / "NewApiUse.java"
            source.write_text(
                "import android.content.Context;\n"
                "final class NewApiUse { Object executor(Context context) { "
                "return context.getMainExecutor(); } }\n"
            )
            classes = root / "classes"
            classes.mkdir()
            subprocess.run(
                ["javac", "-classpath", str(API_JAR), "-d", str(classes), str(source)],
                check=True,
                cwd=ROOT,
            )
            result = subprocess.run(
                ["python3", "scripts/check-android-api23.py", "--classes", str(classes),
                 "--api-versions", str(API_VERSIONS)],
                capture_output=True,
                text=True,
                cwd=ROOT,
            )

        self.assertNotEqual(result.returncode, 0)
        self.assertIn("getMainExecutor needs API 28", result.stderr)

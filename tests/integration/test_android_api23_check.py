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
    def test_d8_min_api_23_removes_java_record_runtime_references(self):
        with tempfile.TemporaryDirectory(prefix="homehq-api23-record-") as directory:
            root = pathlib.Path(directory)
            source = root / "Snapshot.java"
            source.write_text("record Snapshot(String value) { }\n")
            classes = root / "classes"
            dex = root / "dex"
            classes.mkdir()
            dex.mkdir()
            subprocess.run(
                ["javac", "--release", "17", "-d", str(classes), str(source)],
                check=True,
                cwd=ROOT,
            )
            subprocess.run(
                [str(SDK / "build-tools/36.1.0/d8"), "--min-api", "23", "--lib", str(API_JAR),
                 "--output", str(dex), str(classes / "Snapshot.class")],
                check=True,
                cwd=ROOT,
            )
            result = subprocess.run(
                [str(SDK / "build-tools/36.1.0/dexdump"), "-d", str(dex / "classes.dex")],
                check=True,
                capture_output=True,
                text=True,
                cwd=ROOT,
            )

        self.assertNotIn("java/lang/Record", result.stdout)
        self.assertNotIn("java/lang/runtime/ObjectMethods", result.stdout)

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
                ["javac", "-source", "8", "-target", "8", "-classpath", str(API_JAR),
                 "-d", str(classes), str(source)],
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

    def test_rejects_java_stdlib_method_added_after_api_23_from_dex(self):
        with tempfile.TemporaryDirectory(prefix="homehq-api23-dex-") as directory:
            root = pathlib.Path(directory)
            source = root / "NewJavaApiUse.java"
            source.write_text(
                "final class NewJavaApiUse { Object path() { "
                "return new java.io.File(\".\").toPath(); } }\n"
            )
            classes = root / "classes"
            dex = root / "dex"
            classes.mkdir()
            dex.mkdir()
            subprocess.run(
                ["javac", "-source", "8", "-target", "8", "-classpath", str(API_JAR),
                 "-d", str(classes), str(source)],
                check=True,
                cwd=ROOT,
            )
            subprocess.run(
                [str(SDK / "build-tools/36.1.0/d8"), "--min-api", "23", "--lib", str(API_JAR),
                 "--output", str(dex), *map(str, classes.glob("*.class"))],
                check=True,
                cwd=ROOT,
            )
            result = subprocess.run(
                ["python3", "scripts/check-android-api23.py", "--classes", str(classes),
                 "--dex", str(dex / "classes.dex"), "--dexdump",
                 str(SDK / "build-tools/36.1.0/dexdump"), "--api-versions", str(API_VERSIONS)],
                capture_output=True,
                text=True,
                cwd=ROOT,
            )

        self.assertNotEqual(result.returncode, 0)
        self.assertIn("java/io/File.toPath needs API 26", result.stderr)

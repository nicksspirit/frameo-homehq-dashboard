import os
import pathlib
import subprocess
import tempfile
import unittest


ROOT = pathlib.Path(__file__).resolve().parents[3]
JAVA = ROOT / "src/android/src/com/amoah/homehq"
TEST = pathlib.Path(__file__).parent
JSON_JAR = ROOT / "src/android/.deps/json-20240303.jar"


class PhotoUploadHttpTests(unittest.TestCase):
    def test_staging_and_listener(self):
        sources = [
            JAVA / "core/Result.java",
            JAVA / "core/QueryValueDecoder.java",
            JAVA / "http/HttpRequestParser.java",
            JAVA / "http/DashboardRouteCatalog.java",
            JAVA / "http/PhotoUploadMultipart.java",
            JAVA / "http/PhotoUploadServer.java",
            JAVA / "photos/PhotoUploadFailure.java",
            JAVA / "photos/PhotoUploadPolicy.java",
            TEST / "stubs/DashboardServer.java",
            TEST / "PhotoUploadMultipartTest.java",
            TEST / "PhotoUploadServerTest.java",
        ]
        with tempfile.TemporaryDirectory(prefix="homehq-photo-upload-tests-") as output:
            subprocess.run([
                "javac", "--release", "17", "-classpath", str(JSON_JAR),
                "-d", output, *map(str, sources),
            ], cwd=ROOT, check=True)
            classpath = os.pathsep.join((output, str(JSON_JAR)))
            for name in ("PhotoUploadMultipartTest", "PhotoUploadServerTest"):
                subprocess.run([
                    "java", "-classpath", classpath, "com.amoah.homehq.http." + name,
                ], cwd=ROOT, check=True, timeout=45)


if __name__ == "__main__":
    unittest.main()

import pathlib
import subprocess
import tempfile
import unittest


ROOT = pathlib.Path(__file__).resolve().parents[3]


class JavaCoreTests(unittest.TestCase):
    def test_query_value_decoder_contract(self):
        with tempfile.TemporaryDirectory(prefix="homehq-java-core-") as build_dir:
            # Arrange
            sources = [
                ROOT / "src/android/src/com/amoah/homehq/core/Result.java",
                ROOT / "src/android/src/com/amoah/homehq/core/QueryValueDecoder.java",
                ROOT / "src/android/src/com/amoah/homehq/core/Strings.java",
                pathlib.Path(__file__).with_name("QueryValueDecoderTest.java"),
            ]

            # Act
            subprocess.run(
                ["javac", "-source", "8", "-target", "8", "-d", build_dir,
                 *map(str, sources)],
                check=True,
                cwd=ROOT,
                capture_output=True,
                text=True,
            )
            result = subprocess.run(
                ["java", "-classpath", build_dir, "com.amoah.homehq.core.QueryValueDecoderTest"],
                check=True,
                cwd=ROOT,
                capture_output=True,
                text=True,
            )

            # Assert
            self.assertEqual(result.returncode, 0)


if __name__ == "__main__":
    unittest.main()

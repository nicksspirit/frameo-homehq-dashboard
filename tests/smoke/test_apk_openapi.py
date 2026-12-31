import pathlib
import unittest
import zipfile


ROOT = pathlib.Path(__file__).resolve().parents[2]
APK = ROOT / "src/android/build/homehq.apk"
DOCUMENT = ROOT / "src/android/openapi.json"


class ApkOpenApiTest(unittest.TestCase):
    def test_apk_contains_the_committed_document_and_no_swagger_runtime(self):
        with zipfile.ZipFile(APK) as archive:
            self.assertEqual(archive.read("assets/openapi.json"), DOCUMENT.read_bytes())
            dex_files = [name for name in archive.namelist() if name.endswith(".dex")]
            self.assertTrue(dex_files)
            for name in dex_files:
                contents = archive.read(name).lower()
                self.assertNotIn(b"io/swagger", contents)
                self.assertNotIn(b"swagger/parser", contents)


if __name__ == "__main__":
    unittest.main()

import unittest
import zipfile
from pathlib import Path


ROOT = Path(__file__).resolve().parents[2]


class ApkScriptureTest(unittest.TestCase):
    def test_scripture_is_packaged_outside_the_site(self):
        with zipfile.ZipFile(ROOT / "src/android/build/homehq.apk") as apk:
            self.assertEqual(
                apk.read("assets/scripture/passages.v1.json"),
                (ROOT / "src/scripture/passages.v1.json").read_bytes(),
            )
            self.assertNotIn("assets/site/scripture/passages.v1.json", apk.namelist())

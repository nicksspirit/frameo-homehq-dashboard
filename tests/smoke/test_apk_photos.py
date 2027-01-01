import hashlib
import json
import os
import unittest
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]


class ApkPhotosTest(unittest.TestCase):
    def test_phone_upload_assets_are_bundled(self):
        with zipfile.ZipFile(ROOT / "src/android/build/homehq.apk") as apk:
            for asset in ("index.html", "upload.js", "upload.css"):
                with self.subTest(asset=asset):
                    self.assertEqual(
                        apk.read("assets/site/photo-upload/" + asset),
                        (ROOT / "src/web/public/photo-upload" / asset).read_bytes(),
                    )

    def test_bundled_photos_match_the_source(self):
        # Arrange
        source = Path(os.environ.get("HOMEHQ_PHOTO_SOURCE", ROOT / "data/Photos-1-001"))
        expected = {}
        if source.is_dir():
            for path in sorted(source.iterdir()):
                if path.is_file() and path.suffix.lower() in {".jpg", ".jpeg", ".png"}:
                    data = path.read_bytes()
                    expected.setdefault(hashlib.sha256(data).hexdigest(), (path.name, data))

        with zipfile.ZipFile(ROOT / "src/android/build/homehq.apk") as apk:
            # Act
            manifest = json.loads(apk.read("assets/photos/manifest.json"))

            # Assert
            self.assertCountEqual([photo["id"] for photo in manifest], expected.keys())
            for photo in manifest:
                with self.subTest(photo=photo["id"]):
                    name, data = expected[photo["id"]]
                    self.assertEqual(photo["name"], name)
                    self.assertEqual(apk.read("assets/photos/" + photo["id"]), data)

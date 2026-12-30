import sys
import unittest
from pathlib import Path


sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "scripts"))
import check_versioning as versioning


class VersionRulesTest(unittest.TestCase):
    def test_semantic_version_precedence(self):
        versions = ["0.1.0-alpha.1", "0.1.0-beta.1", "0.1.0", "1.0.0"]
        parsed = [versioning.parse_version(value, "version") for value in versions]
        for earlier, later in zip(parsed, parsed[1:]):
            self.assertLess(versioning.compare_versions(earlier, later), 0)
        self.assertEqual(
            versioning.parse_version("1.0.0+build.1", "version"),
            versioning.parse_version("1.0.0+build.2", "version"),
        )

    def test_rejects_invalid_versions(self):
        for value in ("01.0.0", "1.0.0-beta.01", "1.0", "1.0.0-"):
            with self.subTest(value=value), self.assertRaises(ValueError):
                versioning.parse_version(value, "version")

    def test_android_properties(self):
        self.assertEqual(
            versioning.parse_android_version("versionName=0.1.0-beta.1\nversionCode=5\n", "android"),
            versioning.AndroidVersion("0.1.0-beta.1", 5),
        )
        for text in ("versionName=1.0.0\nversionCode=0", "versionName=1.0.0\nversionName=1.0.1\nversionCode=1"):
            with self.subTest(text=text), self.assertRaises(ValueError):
                versioning.parse_android_version(text, "android")

    def test_excluded_paths_match_directory_boundaries(self):
        self.assertTrue(versioning.is_excluded(".scratch/map.md"))
        self.assertTrue(versioning.is_excluded(".env"))
        self.assertFalse(versioning.is_excluded(".scratch-other/map.md"))
        self.assertFalse(versioning.is_excluded(".env.example"))

    def test_excluded_path_validation(self):
        versioning.check_excluded_paths(["docs/example.md"], "excluded")
        with self.assertRaisesRegex(ValueError, r"excluded: .scratch/map.md"):
            versioning.check_excluded_paths(["docs/example.md", ".scratch/map.md"], "excluded")

    def test_version_changes(self):
        previous_android = "versionName=0.1.0-beta.1\nversionCode=5\n"
        previous_web = '{"version": "0.1.0-beta.1"}'
        android = versioning.AndroidVersion("0.1.0-beta.2", 6)
        versioning.check_previous_versions(android, "0.1.0-beta.2", previous_android, previous_web)
        with self.assertRaisesRegex(ValueError, "versionCode must increase"):
            versioning.check_previous_versions(
                versioning.AndroidVersion("0.1.0-beta.2", 5), "0.1.0-beta.2", previous_android, previous_web
            )
        with self.assertRaisesRegex(ValueError, "Web UI version moved backwards"):
            versioning.check_previous_versions(android, "0.1.0-alpha.1", previous_android, previous_web)
        with self.assertRaisesRegex(ValueError, "Android versionName moved backwards"):
            versioning.check_previous_versions(
                versioning.AndroidVersion("0.1.0-alpha.1", 6),
                "0.1.0-beta.2", previous_android, previous_web,
            )
        with self.assertRaisesRegex(ValueError, "versionCode decreased"):
            versioning.check_previous_versions(
                versioning.AndroidVersion("0.1.0-beta.1", 4),
                "0.1.0-beta.2", previous_android, previous_web,
            )


if __name__ == "__main__":
    unittest.main()

import hashlib
import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[2]
SOURCE = ROOT / "src/scripture/passages.v1.json"
STAGER = ROOT / "scripts/stage-scripture.py"


class ScriptureAssetTest(unittest.TestCase):
    def test_original_passages_keep_their_order_and_text(self):
        document = json.loads(SOURCE.read_bytes())
        original = [
            {"reference": passage["reference"], "text": passage["text"]}
            for passage in document["passages"][:54]
        ]
        encoded = json.dumps(original, ensure_ascii=False, separators=(",", ":")).encode()
        self.assertEqual(len(original), 54)
        self.assertEqual(
            hashlib.sha256(encoded).hexdigest(),
            "b223a13a997d8b69802c43b7bdb80c737c90ae0209c319c14907f34765966b45",
        )
        self.assertEqual(
            [passage["id"] for passage in document["passages"][:54]],
            [f"scripture-{index:03}" for index in range(1, 55)],
        )
        self.assertEqual({passage["translation"] for passage in document["passages"][:54]}, {"NIV"})

    def test_staging_validates_before_writing(self):
        document = json.loads(SOURCE.read_bytes())
        passage = document["passages"][0]
        invalid = [
            b"{",
            b"\xff",
            b'{"schemaVersion":1,"schemaVersion":1,"collectionVersion":"1","passages":[]}',
            json.dumps({**document, "schemaVersion": 2}).encode(),
            json.dumps({**document, "schemaVersion": True}).encode(),
            json.dumps({**document, "collectionVersion": ""}).encode(),
            json.dumps({**document, "passages": []}).encode(),
            json.dumps({**document, "passages": [passage, passage]}).encode(),
            json.dumps({**document, "passages": [passage, {**passage, "id": "scripture-999"}]}).encode(),
            json.dumps({**document, "passages": [{**passage, "text": " "}]}).encode(),
            json.dumps({**document, "passages": [{**passage, "reference": "x" * 121}]}).encode(),
            json.dumps({**document, "passages": [{**passage, "translation": "niv"}]}).encode(),
            json.dumps({**document, "passages": [{**passage, "id": "bad"}]}).encode(),
            b" " * (8 * 1024 * 1024 + 1),
        ]
        with tempfile.TemporaryDirectory() as directory:
            source = Path(directory) / "input.json"
            output = Path(directory) / "assets/scripture/passages.v1.json"
            result = subprocess.run(
                [sys.executable, STAGER, SOURCE, output], capture_output=True, text=True
            )
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertEqual(output.read_bytes(), SOURCE.read_bytes())
            for index, data in enumerate(invalid):
                with self.subTest(index=index):
                    source.write_bytes(data)
                    result = subprocess.run(
                        [sys.executable, STAGER, source, output], capture_output=True, text=True
                    )
                    self.assertNotEqual(result.returncode, 0)
                    self.assertIn("Could not stage Scripture JSON", result.stderr)
                    self.assertEqual(output.read_bytes(), SOURCE.read_bytes())
            source.unlink()
            result = subprocess.run(
                [sys.executable, STAGER, source, output], capture_output=True, text=True
            )
            self.assertNotEqual(result.returncode, 0)

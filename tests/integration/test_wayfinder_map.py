import http.client
import json
import sys
import threading
import unittest
from pathlib import Path


sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "scripts"))
import serve_wayfinder_map as wayfinder


class WayfinderSnapshotTest(unittest.TestCase):
    def test_snapshot_reads_tickets_and_dependency_groups(self):
        snapshot = wayfinder.build_snapshot()
        maps = {item["id"]: item for item in snapshot["maps"]}
        homehq = maps["homehq-v1"]
        tickets = {item["number"]: item for item in homehq["tickets"]}
        issue_paths = (wayfinder.TRACKER_ROOT / "homehq-v1" / "issues").glob("*.md")
        expected_numbers = {
            wayfinder.ISSUE_NUMBER_PATTERN.search(path.name).group(1)
            for path in issue_paths
        }

        self.assertEqual(homehq["title"], "HomeHQ v1 delivery map")
        self.assertEqual(set(tickets), expected_numbers)
        self.assertEqual(tickets["17"]["group"], "resolved")
        self.assertEqual(tickets["19"]["group"], "ready")
        self.assertEqual(tickets["17"]["blockedBy"], ("16",))
        self.assertEqual(tickets["20"]["group"], "ready")
        self.assertEqual(tickets["21"]["group"], "blocked")
        self.assertEqual(tickets["17"]["unresolvedDependencies"], ())

    def test_document_parser_reads_metadata_and_sections(self):
        path = wayfinder.TRACKER_ROOT / "homehq-v1" / "issues" / "16-versioning-and-git-baseline.md"
        document = wayfinder.read_document(path)

        self.assertEqual(document.fields["Status"], "resolved")
        self.assertIn("Semantic Versioning", document.sections["Answer"])


class WayfinderServerTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.server = wayfinder.create_server(0)
        cls.thread = threading.Thread(target=cls.server.serve_forever, daemon=True)
        cls.thread.start()
        cls.port = cls.server.server_address[1]

    @classmethod
    def tearDownClass(cls):
        cls.server.shutdown()
        cls.server.server_close()
        cls.thread.join(timeout=2)

    def request(self, method, path, headers=None):
        connection = http.client.HTTPConnection("127.0.0.1", self.port, timeout=2)
        connection.request(method, path, headers=headers or {})
        response = connection.getresponse()
        body = response.read()
        result = response.status, dict(response.getheaders()), body
        connection.close()
        return result

    def test_interface_and_snapshot_routes(self):
        status, _, html = self.request("GET", "/")
        self.assertEqual(status, 200)
        self.assertIn(b"Wayfinder field map", html)

        status, headers, body = self.request("GET", "/api/wayfinder")
        self.assertEqual(status, 200)
        self.assertIn("etag", {name.lower(): value for name, value in headers.items()})
        self.assertIn("homehq-v1", json.loads(body)["maps"][1]["id"])

    def test_snapshot_etag_supports_polling(self):
        status, headers, _ = self.request("GET", "/api/wayfinder")
        etag = {name.lower(): value for name, value in headers.items()}["etag"]
        status, _, _ = self.request("GET", "/api/wayfinder", {"If-None-Match": etag})

        self.assertEqual(status, 304)

    def test_unknown_routes_and_writes_are_rejected(self):
        self.assertEqual(self.request("GET", "/../.env")[0], 404)
        self.assertEqual(self.request("POST", "/api/wayfinder")[0], 405)


if __name__ == "__main__":
    unittest.main()

import json
import unittest

from java_http_fixture import JavaHttpFixture


class DashboardHttpContractTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.server_context = JavaHttpFixture()
        cls.server = cls.server_context.__enter__()

    @classmethod
    def tearDownClass(cls):
        cls.server_context.__exit__(None, None, None)

    def test_all_json_operations_keep_their_paths_methods_and_success_bodies(self):
        operations = (
            ("GET", "/api/weather", {"weather": "state"}),
            ("POST", "/api/weather/refresh", {"weather": "refreshed"}),
            ("POST", "/api/weather/unit?value=f", {"unit": "f"}),
            ("POST", "/api/weather/location/automatic", {"location": "automatic"}),
            ("GET", "/api/weather/places?query=Oslo", {"query": "Oslo"}),
            ("POST", "/api/weather/location/select?id=place-1", {"selected": "place-1"}),
            ("GET", "/api/calendar", {"calendar": "read", "query": ""}),
            ("POST", "/api/calendar/refresh", {"calendar": "refreshed"}),
            ("GET", "/api/photos", {"photos": [], "key": self.server.image_key}),
            ("POST", "/api/photos/favourite?id=fixture&value=1", {"photos": [], "key": self.server.image_key}),
            ("POST", "/api/photos/delete?id=fixture", {"photos": [], "key": self.server.image_key}),
            ("GET", "/api/settings/brightness", {"brightness": 73}),
            ("POST", "/api/settings/action?action=display&level=low", {"error": ""}),
        )

        for method, path, expected in operations:
            with self.subTest(method=method, path=path):
                status, _, body = self.server.request(method, path, self.server.api_headers())
                self.assertEqual(status, 200)
                self.assertEqual(json.loads(body), expected)

    def test_api_method_mismatches_keep_the_existing_not_found_response(self):
        status, _, body = self.server.request("POST", "/api/weather", self.server.api_headers())

        self.assertEqual(status, 404)
        self.assertEqual(body, b"")

    def test_query_values_are_currently_passed_to_feature_adapters_without_decoding(self):
        status, _, body = self.server.request(
            "GET", "/api/weather/places?query=North%20Bay+Station", self.server.api_headers())

        self.assertEqual(status, 200)
        self.assertEqual(json.loads(body), {"query": "North%20Bay+Station"})

    def test_query_values_are_currently_passed_to_feature_adapters_without_decoding(self):
        status, _, body = self.server.request(
            "GET", "/api/weather/places?query=North%20Bay+Station", self.server.api_headers())

        self.assertEqual(status, 200)
        self.assertEqual(json.loads(body), {"query": "North%20Bay+Station"})

    def test_api_requires_a_valid_session(self):
        status, _, body = self.server.request("GET", "/api/weather")

        self.assertEqual(status, 403)
        self.assertEqual(body, b"")

    def test_api_rejects_a_wrong_session(self):
        status, _, body = self.server.request("GET", "/api/weather", {"X-Home-HQ-Session": "wrong"})

        self.assertEqual(status, 403)
        self.assertEqual(body, b"")

    def test_api_rejects_a_foreign_origin(self):
        headers = self.server.api_headers(Origin="http://example.test")
        status, _, body = self.server.request("GET", "/api/weather", headers)

        self.assertEqual(status, 403)
        self.assertEqual(body, b"")

    def test_api_rejects_cross_site_fetch_metadata(self):
        headers = self.server.api_headers(**{"Sec-Fetch-Site": "cross-site"})
        status, _, body = self.server.request("GET", "/api/weather", headers)

        self.assertEqual(status, 403)
        self.assertEqual(body, b"")

    def test_strict_canonical_host_validation_is_preserved(self):
        status, _, body = self.server.request(
            "GET", "/api/weather", {"Host": f"127.0.0.1:{self.server.port}",
                                     "X-Home-HQ-Session": self.server.session})

        self.assertEqual(status, 403)
        self.assertEqual(body, b"")

    def test_json_action_errors_remain_success_responses_with_action_error_body(self):
        headers = self.server.api_headers()
        status, _, body = self.server.request("POST", "/api/photos/delete?id=missing", headers)

        self.assertEqual(status, 200)
        self.assertEqual(json.loads(body), {"actionError": "Photo not found."})

    def test_favourite_json_serialization_failure_remains_an_empty_bad_request(self):
        status, _, body = self.server.request(
            "POST", "/api/photos/favourite?id=json-failure&value=1", self.server.api_headers())

        self.assertEqual(status, 400)
        self.assertEqual(body, b"")

    def test_delete_json_serialization_failure_remains_an_empty_bad_request(self):
        status, _, body = self.server.request(
            "POST", "/api/photos/delete?id=json-failure", self.server.api_headers())

        self.assertEqual(status, 400)
        self.assertEqual(body, b"")

    def test_settings_action_error_remains_inside_json_response(self):
        status, _, body = self.server.request(
            "POST", "/api/settings/action", self.server.api_headers())

        self.assertEqual(status, 200)
        self.assertEqual(json.loads(body), {"error": "Action is required."})

    def test_invalid_photo_favourite_value_is_an_empty_bad_request(self):
        status, _, body = self.server.request(
            "POST", "/api/photos/favourite?id=fixture&value=yes", self.server.api_headers())

        self.assertEqual(status, 400)
        self.assertEqual(body, b"")

    def test_unknown_api_route_is_an_empty_not_found(self):
        status, _, body = self.server.request("GET", "/api/missing", self.server.api_headers())

        self.assertEqual(status, 404)
        self.assertEqual(body, b"")

    def test_common_response_headers_are_present(self):
        status, headers, body = self.server.request("GET", "/api/weather", self.server.api_headers())

        self.assertEqual(status, 200)
        self.assertEqual(headers["content-type"], "application/json; charset=utf-8")
        self.assertEqual(headers["cache-control"], "no-store")
        self.assertEqual(headers["connection"], "close")
        self.assertEqual(headers["referrer-policy"], "no-referrer")
        self.assertEqual(headers["x-content-type-options"], "nosniff")
        self.assertEqual(int(headers["content-length"]), len(body))

    def test_static_index_and_javascript_assets_are_served(self):
        html_status, html_headers, html = self.server.request("GET", "/")
        script_status, script_headers, script = self.server.request("GET", "/app.js")

        self.assertEqual((html_status, html), (200, b"<main>contract fixture</main>"))
        self.assertEqual(html_headers["content-type"], "text/html")
        self.assertEqual((script_status, script), (200, b"window.fixture = true;"))
        self.assertEqual(script_headers["content-type"], "text/javascript")

    def test_static_asset_traversal_and_missing_paths_are_empty_not_found(self):
        traversal = self.server.request("GET", "/../secret")
        missing = self.server.request("GET", "/missing")

        self.assertEqual((traversal[0], traversal[2]), (404, b""))
        self.assertEqual((missing[0], missing[2]), (404, b""))

    def test_photo_download_requires_its_key_and_returns_fixture_bytes(self):
        path = f"/photo/fixture/preview.jpg?key={self.server.image_key}"
        status, headers, body = self.server.request("GET", path)

        self.assertEqual(status, 200)
        self.assertEqual(headers["content-type"], "image/jpeg")
        self.assertEqual(body, bytes((0xff, 0xd8, 0x11, 0x22, 0xff, 0xd9)))

    def test_photo_download_rejects_a_wrong_key(self):
        status, _, body = self.server.request("GET", "/photo/fixture/preview.jpg?key=wrong")

        self.assertEqual(status, 403)
        self.assertEqual(body, b"")

    def test_photo_download_rejects_cross_site_fetch_metadata(self):
        path = f"/photo/fixture/preview.jpg?key={self.server.image_key}"
        status, _, body = self.server.request("GET", path, {"Sec-Fetch-Site": "cross-site"})

        self.assertEqual(status, 403)
        self.assertEqual(body, b"")


if __name__ == "__main__":
    unittest.main()

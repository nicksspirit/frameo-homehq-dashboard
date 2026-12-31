import json
import pathlib
import unittest

from java_http_fixture import JavaHttpFixture


PHOTO_ID = "a" * 64
API_OPERATIONS = (
    ("GET", "/api/weather"),
    ("POST", "/api/weather/refresh"),
    ("POST", "/api/weather/unit"),
    ("POST", "/api/weather/location/automatic"),
    ("GET", "/api/weather/places"),
    ("POST", "/api/weather/location/select"),
    ("GET", "/api/calendar"),
    ("POST", "/api/calendar/refresh"),
    ("GET", "/api/photos"),
    ("POST", "/api/photos/favourite"),
    ("POST", "/api/photos/delete"),
    ("GET", "/api/settings/brightness"),
    ("POST", "/api/settings/action"),
)


def validate_schema(value, schema, components, location="$response"):
    if "$ref" in schema:
        name = schema["$ref"].rsplit("/", 1)[1]
        return validate_schema(value, components[name], components, location)
    if "oneOf" in schema:
        failures = []
        for candidate in schema["oneOf"]:
            try:
                validate_schema(value, candidate, components, location)
                return
            except AssertionError as failure:
                failures.append(str(failure))
        raise AssertionError(f"{location} did not match any oneOf schema: {failures}")
    if value is None and schema.get("nullable"):
        return
    expected = schema.get("type")
    if expected == "object":
        if not isinstance(value, dict):
            raise AssertionError(f"{location} must be an object")
        for name in schema.get("required", []):
            if name not in value:
                raise AssertionError(f"{location}.{name} is required")
        for name, child in schema.get("properties", {}).items():
            if name in value:
                validate_schema(value[name], child, components, f"{location}.{name}")
    elif expected == "array":
        if not isinstance(value, list):
            raise AssertionError(f"{location} must be an array")
        for index, child in enumerate(value):
            validate_schema(child, schema["items"], components, f"{location}[{index}]")
    elif expected == "string" and not isinstance(value, str):
        raise AssertionError(f"{location} must be a string")
    elif expected == "integer" and (not isinstance(value, int) or isinstance(value, bool)):
        raise AssertionError(f"{location} must be an integer")
    elif expected == "number" and (not isinstance(value, (int, float)) or isinstance(value, bool)):
        raise AssertionError(f"{location} must be a number")
    elif expected == "boolean" and not isinstance(value, bool):
        raise AssertionError(f"{location} must be a boolean")
    if "enum" in schema and value not in schema["enum"]:
        raise AssertionError(f"{location} is outside its enum")


class DashboardHttpContractTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.server_context = JavaHttpFixture()
        cls.server = cls.server_context.__enter__()

    @classmethod
    def tearDownClass(cls):
        cls.server_context.__exit__(None, None, None)

    def test_json_operations_keep_their_paths_methods_and_wire_shapes(self):
        requests = (
            ("GET", "/api/weather", self.weather_shape()),
            ("POST", "/api/weather/refresh", self.weather_shape("loading", "Oslo")),
            ("POST", "/api/weather/unit?value=fahrenheit", self.weather_shape(unit="fahrenheit")),
            ("POST", "/api/weather/location/automatic", self.weather_shape(label="Bergen")),
            ("GET", "/api/weather/places?query=Oslo", self.places_shape("Oslo")),
            ("POST", "/api/weather/location/select?id=place-1", self.weather_shape(label="place-1")),
            ("GET", "/api/calendar", self.calendar_shape(False)),
            ("POST", "/api/calendar/refresh?manual=1", self.calendar_shape(True)),
            ("GET", "/api/photos", self.photo_shape(False)),
            ("POST", f"/api/photos/favourite?id={PHOTO_ID}&value=1", self.photo_shape(True)),
            ("POST", f"/api/photos/delete?id={PHOTO_ID}", {"photos": [], "loading": False, "error": None}),
            ("GET", "/api/settings/brightness", {"brightness": 73}),
            ("POST", "/api/settings/action?action=brightness&level=42", {}),
        )

        for method, path, expected in requests:
            with self.subTest(method=method, path=path):
                status, _, body = self.server.request(method, path, self.server.api_headers())
                self.assertEqual(status, 200)
                self.assertEqual(json.loads(body), expected)

    def test_openapi_operations_match_the_live_route_catalog(self):
        document = json.loads(pathlib.Path("src/android/openapi.json").read_text())
        documented = {
            f"{method.upper()} {path}"
            for path, path_item in document["paths"].items()
            for method in path_item
            if method in {"get", "post", "put", "patch", "delete", "head", "options"}
        }

        expected_catalog = {method + " " + path for method, path in API_OPERATIONS} | {
            "GET /photo/{id}/display.jpg", "GET /photo/{id}/thumb.jpg", "GET /openapi.json"}
        self.assertEqual(set(self.server.catalog), expected_catalog)
        self.assertEqual(documented, set(self.server.catalog))
        self.assertNotIn("GET /", documented)
        self.assertEqual(document["openapi"], "3.1.0")

    def test_openapi_parameters_security_and_error_bodies_match_http_contract(self):
        document = json.loads(pathlib.Path("src/android/openapi.json").read_text())
        paths = document["paths"]
        parameters = paths["/api/calendar"]["get"]["parameters"]
        self.assertEqual({item["name"] for item in parameters}, {"revision", "from", "until", "preview", "previewEnd"})
        self.assertTrue(all(item["in"] == "query" and not item.get("required", False) for item in parameters))
        self.assertEqual(paths["/api/photos/favourite"]["post"]["parameters"][1]["schema"]["enum"], ["0", "1"])
        self.assertEqual(paths["/photo/{id}/display.jpg"]["get"]["parameters"][0]["schema"]["pattern"], "^[a-f0-9]{64}$")
        self.assertIn("PhotoImageToken", paths["/photo/{id}/display.jpg"]["get"]["security"][0])
        self.assertIn("405", paths["/photo/{id}/thumb.jpg"]["get"]["responses"])
        self.assertIn("HomeHQSession", paths["/openapi.json"]["get"]["security"][0])
        empty = paths["/api/weather"]["get"]["responses"]["403"]["content"]["text/plain; charset=utf-8"]["schema"]
        self.assertEqual(empty["$ref"], "#/components/schemas/EmptyError")
        self.assertEqual(document["components"]["schemas"]["EmptyError"]["maxLength"], 0)

    def test_openapi_is_authenticated_and_served_byte_for_byte(self):
        status, _, body = self.server.request("GET", "/openapi.json")
        self.assertEqual((status, body), (403, b""))
        status, _, body = self.server.request("GET", "/openapi.json", self.server.api_headers(
            Origin="https://wrong.example"))
        self.assertEqual((status, body), (403, b""))
        status, headers, body = self.server.request("GET", "/openapi.json", self.server.api_headers(
            Origin="http://127.0.0.1:8765", **{"Sec-Fetch-Site": "same-origin"}))
        self.assertEqual(status, 200)
        self.assertEqual(headers["content-type"], "application/json")
        self.assertEqual(body, pathlib.Path("src/android/openapi.json").read_bytes())

    def test_representative_json_responses_match_generated_schemas(self):
        document = json.loads(pathlib.Path("src/android/openapi.json").read_text())
        components = document["components"]["schemas"]
        cases = (
            ("GET", "/api/weather", "WeatherState"),
            ("GET", "/api/weather/places?query=Oslo", "PlacesResponse"),
            ("GET", "/api/calendar", "CalendarResponse"),
            ("GET", "/api/photos", "PhotosResponse"),
            ("GET", "/api/settings/brightness", "BrightnessResponse"),
            ("POST", "/api/settings/action?action=brightness&level=101", "SettingsActionResponse"),
        )
        for method, path, schema_name in cases:
            with self.subTest(path=path, schema=schema_name):
                status, _, body = self.server.request(method, path, self.server.api_headers())
                self.assertEqual(status, 200)
                validate_schema(json.loads(body), {"$ref": f"#/components/schemas/{schema_name}"}, components)

    def test_every_json_route_returns_not_found_for_the_wrong_method(self):
        for method, path in API_OPERATIONS:
            wrong_method = "POST" if method == "GET" else "GET"
            with self.subTest(method=wrong_method, path=path):
                status, _, body = self.server.request(wrong_method, path, self.server.api_headers())
                self.assertEqual(status, 404)
                self.assertEqual(body, b"")

    def test_query_parser_decodes_once_and_keeps_its_exact_value_rules(self):
        cases = (
            ("percent", "/api/weather/places?query=North%20Bay", "North Bay"),
            ("unicode", "/api/weather/places?query=M%C3%BCnchen", "München"),
            ("ampersand", "/api/weather/places?query=One%26Two", "One&Two"),
            ("double", "/api/weather/places?query=North%2520Bay", "North%20Bay"),
            ("plus-escape", "/api/weather/places?query=one%2Btwo", "one+two"),
            ("equals-escape", "/api/weather/places?query=one%3Dtwo", "one=two"),
            ("literal-plus", "/api/weather/places?query=one+two", "one+two"),
            ("duplicate", "/api/weather/places?query=first&query=last", "last"),
            ("empty", "/api/weather/places?query=", ""),
            ("bare", "/api/weather/places?query", None),
            ("encoded-name", "/api/weather/places?%71uery=Oslo", None),
        )

        for name, path, expected in cases:
            with self.subTest(name=name, path=path):
                status, _, body = self.server.request("GET", path, self.server.api_headers())
                self.assertEqual(status, 200)
                self.assertEqual(json.loads(body), self.places_shape(expected))

    def test_api_accepts_the_canonical_origin_and_same_origin_fetch_metadata(self):
        headers = self.server.api_headers(Origin="http://127.0.0.1:8765", **{"Sec-Fetch-Site": "same-origin"})
        status, _, body = self.server.request("GET", "/api/weather", headers)

        self.assertEqual(status, 200)
        self.assertEqual(json.loads(body), self.weather_shape())

    def test_api_requires_a_valid_session(self):
        status, _, body = self.server.request("GET", "/api/weather")

        self.assertEqual(status, 403)
        self.assertEqual(body, b"")

    def test_api_rejects_a_wrong_session(self):
        status, _, body = self.server.request("GET", "/api/weather", {"X-Home-HQ-Session": "wrong"})

        self.assertEqual(status, 403)
        self.assertEqual(body, b"")

    def test_api_rejects_a_foreign_origin(self):
        status, _, body = self.server.request(
            "GET", "/api/weather", self.server.api_headers(Origin="http://example.test"))

        self.assertEqual(status, 403)
        self.assertEqual(body, b"")

    def test_api_rejects_cross_site_fetch_metadata(self):
        headers = self.server.api_headers(**{"Sec-Fetch-Site": "cross-site"})
        status, _, body = self.server.request("GET", "/api/weather", headers)

        self.assertEqual(status, 403)
        self.assertEqual(body, b"")

    def test_host_check_requires_the_canonical_port(self):
        status, _, body = self.server.request(
            "GET", "/api/weather", {"Host": f"127.0.0.1:{self.server.port}",
                                     "X-Home-HQ-Session": self.server.session})

        self.assertEqual(status, 403)
        self.assertEqual(body, b"")

    def test_missing_host_is_rejected(self):
        request = f"GET /api/weather HTTP/1.1\r\nX-Home-HQ-Session: {self.server.session}\r\n\r\n"
        status, _, body = self.server.raw_request(request)

        self.assertEqual(status, 403)
        self.assertEqual(body, b"")

    def test_duplicate_host_is_a_bad_request(self):
        request = ("GET /api/weather HTTP/1.1\r\nHost: 127.0.0.1:8765\r\n"
                   f"Host: 127.0.0.1:8765\r\nX-Home-HQ-Session: {self.server.session}\r\n\r\n")
        status, _, body = self.server.raw_request(request)

        self.assertEqual(status, 400)
        self.assertEqual(body, b"")

    def test_photo_action_io_failure_stays_a_success_body_with_action_error(self):
        status, _, body = self.server.request(
            "POST", "/api/photos/delete?id=missing", self.server.api_headers())

        self.assertEqual(status, 200)
        self.assertEqual(json.loads(body), {"actionError": "Photo not found."})

    def test_favourite_io_failure_stays_a_success_body_with_action_error(self):
        status, _, body = self.server.request(
            "POST", "/api/photos/favourite?id=missing&value=1", self.server.api_headers())

        self.assertEqual(status, 200)
        self.assertEqual(json.loads(body), {"actionError": "Photo not found."})

    def test_settings_action_error_keeps_its_exact_json_body(self):
        status, _, body = self.server.request(
            "POST", "/api/settings/action?action=brightness&level=101", self.server.api_headers())

        self.assertEqual(status, 200)
        self.assertEqual(json.loads(body), {"error": "Invalid brightness."})

    def test_favourite_json_serialization_failure_is_an_empty_bad_request(self):
        status, _, body = self.server.request(
            "POST", "/api/photos/favourite?id=json-failure&value=1", self.server.api_headers())

        self.assertEqual(status, 400)
        self.assertEqual(body, b"")

    def test_delete_json_serialization_failure_is_an_empty_bad_request(self):
        status, _, body = self.server.request(
            "POST", "/api/photos/delete?id=json-failure", self.server.api_headers())

        self.assertEqual(status, 400)
        self.assertEqual(body, b"")

    def test_favourite_requires_a_valid_value(self):
        for query in ("id=" + PHOTO_ID, "id=" + PHOTO_ID + "&value=yes"):
            with self.subTest(query=query):
                status, _, body = self.server.request(
                    "POST", "/api/photos/favourite?" + query, self.server.api_headers())
                self.assertEqual(status, 400)
                self.assertEqual(body, b"")

    def test_calendar_io_failure_is_an_empty_bad_request(self):
        status, _, body = self.server.request(
            "GET", "/api/calendar?from=io-failure", self.server.api_headers())

        self.assertEqual(status, 400)
        self.assertEqual(body, b"")

    def test_calendar_database_failure_is_an_empty_internal_error(self):
        status, _, body = self.server.request(
            "GET", "/api/calendar?database=1", self.server.api_headers())

        self.assertEqual(status, 500)
        self.assertEqual(body, b"")

    def test_static_index_and_javascript_assets_keep_their_mime_types(self):
        html_status, html_headers, html = self.server.request("GET", "/")
        script_status, script_headers, script = self.server.request("GET", "/app.js")

        self.assertEqual((html_status, html), (200, b"<main>contract fixture</main>"))
        self.assertEqual(html_headers["content-type"], "text/html")
        self.assertEqual((script_status, script), (200, b"window.fixture = true;"))
        self.assertEqual(script_headers["content-type"], "text/javascript")

    def test_text_asset_keeps_the_original_plain_text_mime_type(self):
        status, headers, body = self.server.request("GET", "/app.txt")

        self.assertEqual(status, 200)
        self.assertEqual(headers["content-type"], "text/plain")
        self.assertEqual(body, b"fixture text")

    def test_static_post_returns_method_not_allowed(self):
        status, _, body = self.server.request("POST", "/app.js")

        self.assertEqual(status, 405)
        self.assertEqual(body, b"")

    def test_static_traversal_and_missing_paths_are_not_found(self):
        traversal = self.server.request("GET", "/../secret")
        missing = self.server.request("GET", "/missing")

        self.assertEqual((traversal[0], traversal[2]), (404, b""))
        self.assertEqual((missing[0], missing[2]), (404, b""))

    def test_photo_list_contains_both_keyed_variant_urls_and_each_download_works(self):
        status, headers, body = self.server.request("GET", "/api/photos", self.server.api_headers())
        photo = json.loads(body)["photos"][0]

        self.assertEqual(status, 200)
        self.assertEqual(photo["id"], PHOTO_ID)
        self.assertEqual(photo["url"], f"/photo/{PHOTO_ID}/display.jpg?key={self.server.image_key}")
        self.assertEqual(photo["thumbnailUrl"], f"/photo/{PHOTO_ID}/thumb.jpg?key={self.server.image_key}")
        self.assertEqual(headers["cache-control"], "no-store")
        display = self.server.request("GET", photo["url"])
        thumbnail = self.server.request("GET", photo["thumbnailUrl"])
        self.assertEqual((display[0], display[2]), (200, bytes((0xff, 0xd8, 0x11, 0x22, 0xff, 0xd9))))
        self.assertEqual((thumbnail[0], thumbnail[2]), (200, bytes((0xff, 0xd8, 0x33, 0x44, 0xff, 0xd9))))

    def test_photo_download_rejects_missing_or_substituted_key(self):
        requests = (
            f"/photo/{PHOTO_ID}/display.jpg",
            f"/photo/{PHOTO_ID}/display.jpg?key={self.server.session}",
            f"/photo/{PHOTO_ID}/display.jpg?key=wrong",
        )

        for path in requests:
            with self.subTest(path=path):
                status, _, body = self.server.request("GET", path)
                self.assertEqual(status, 403)
                self.assertEqual(body, b"")

    def test_photo_download_rejects_unknown_id_and_invalid_variant(self):
        requests = (
            f"/photo/{'b' * 64}/display.jpg?key={self.server.image_key}",
            f"/photo/{PHOTO_ID}/original.jpg?key={self.server.image_key}",
        )

        for path in requests:
            with self.subTest(path=path):
                status, _, body = self.server.request("GET", path)
                self.assertEqual(status, 404)
                self.assertEqual(body, b"")

    def test_photo_post_returns_method_not_allowed(self):
        status, _, body = self.server.request("POST", f"/photo/{PHOTO_ID}/display.jpg")

        self.assertEqual(status, 405)
        self.assertEqual(body, b"")

    def test_photo_download_rejects_cross_site_fetch_metadata(self):
        path = f"/photo/{PHOTO_ID}/display.jpg?key={self.server.image_key}"
        status, _, body = self.server.request("GET", path, {"Sec-Fetch-Site": "cross-site"})

        self.assertEqual(status, 403)
        self.assertEqual(body, b"")

    def test_common_headers_are_present_on_json_error_static_and_photo_responses(self):
        photo_path = f"/photo/{PHOTO_ID}/display.jpg?key={self.server.image_key}"
        responses = (
            self.server.request("GET", "/api/weather", self.server.api_headers()),
            self.server.request("GET", "/api/weather"),
            self.server.request("GET", "/api/missing", self.server.api_headers()),
            self.server.request("POST", f"/api/photos/favourite?id={PHOTO_ID}", self.server.api_headers()),
            self.server.request("GET", "/api/calendar?database=1", self.server.api_headers()),
            self.server.request("GET", "/", {}),
            self.server.request("GET", photo_path),
        )

        for status, headers, body in responses:
            with self.subTest(status=status, content_type=headers["content-type"]):
                self.assertEqual(headers["cache-control"], "no-store")
                self.assertEqual(headers["connection"], "close")
                self.assertEqual(headers["referrer-policy"], "no-referrer")
                self.assertEqual(headers["x-content-type-options"], "nosniff")
                self.assertEqual(int(headers["content-length"]), len(body))
        self.assertEqual(responses[0][1]["content-type"], "application/json; charset=utf-8")
        self.assertEqual(responses[1][1]["content-type"], "text/plain; charset=utf-8")
        self.assertEqual(responses[2][1]["content-type"], "text/plain; charset=utf-8")
        self.assertEqual(responses[3][1]["content-type"], "text/plain; charset=utf-8")
        self.assertEqual(responses[4][1]["content-type"], "text/plain; charset=utf-8")
        self.assertEqual(responses[5][1]["content-type"], "text/html")
        self.assertEqual(responses[6][1]["content-type"], "image/jpeg")

    @staticmethod
    def weather_shape(status="available", label="Oslo", unit="celsius"):
        return {
            "status": status,
            "location": {"source": "automatic" if label == "Bergen" else "manual", "label": label,
                         "latitude": 59.9, "longitude": 10.7, "timezone": "Europe/Oslo",
                         "updatedAt": 1743670000},
            "temperatureUnit": unit,
            "lastSuccess": 1743670000, "failureCategory": None, "diagnostics": None,
            "current": {"temperature": 18.5, "weatherCode": 2, "conditionCode": 2, "precipitation": 0},
            "hourly": [{"time": "2025-04-03T12:00", "temperature": 19.0,
                        "weatherCode": 2, "conditionCode": 2}],
            "clock": {"warning": False, "category": None, "lastChecked": 1743670000,
                      "verification": "available", "verificationDetail": "Trusted time checked.",
                      "recoveryReason": None, "automaticTimeEnabled": True,
                      "automaticTimeZoneEnabled": True, "secureSettingsGranted": True,
                      "wifiConnected": True, "timeZoneId": "Europe/Oslo",
                      "detail": "HomeHQ uses the Frameo's Android time and time zone."},
        }

    @staticmethod
    def calendar_shape(manual):
        return {
            "revision": 4, "configured": True, "hasSnapshot": True, "loading": False,
            "checking": manual, "lastChecked": 1743670000, "dueAt": 1743673600, "error": None,
        }

    @staticmethod
    def places_shape(query):
        if query is None:
            return {"places": []}
        return {"places": [{"id": "fixture-place", "label": query, "latitude": 59.9,
                            "longitude": 10.7, "timezone": "Europe/Oslo"}]}

    @staticmethod
    def photo_shape(favourite):
        return {
            "photos": [{"id": PHOTO_ID, "url": f"/photo/{PHOTO_ID}/display.jpg?key=host-image-token",
                        "thumbnailUrl": f"/photo/{PHOTO_ID}/thumb.jpg?key=host-image-token",
                        "date": "2025-04-03", "place": "Oslo", "title": "Fixture photo",
                        "width": 4, "height": 3, "fav": favourite}],
            "loading": False, "error": None,
        }


if __name__ == "__main__":
    unittest.main()

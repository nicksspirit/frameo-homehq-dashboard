import json
import http.client
import pathlib
import subprocess
import tempfile
import unittest
from urllib.parse import urlsplit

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
    ("GET", "/api/scripture"),
    ("GET", "/api/scripture/weekly"),
    ("GET", "/api/photos"),
    ("POST", "/api/photos/favourite"),
    ("POST", "/api/photos/delete"),
    ("GET", "/api/photos/upload-session"),
    ("POST", "/api/photos/upload-session"),
    ("DELETE", "/api/photos/upload-session"),
    ("GET", "/api/settings/brightness"),
    ("POST", "/api/settings/action"),
    ("GET", "/api/todo"),
    ("POST", "/api/todo"),
    ("POST", "/api/todo/complete"),
    ("POST", "/api/todo/delete"),
    ("GET", "/api/shopping"),
    ("POST", "/api/shopping/items"),
    ("POST", "/api/shopping/items/catalog"),
    ("POST", "/api/shopping/items/quantity"),
    ("POST", "/api/shopping/items/check"),
    ("POST", "/api/shopping/clear"),
    ("POST", "/api/shopping/stores"),
    ("POST", "/api/shopping/stores/rename"),
    ("POST", "/api/shopping/stores/remove"),
    ("POST", "/api/shopping/usuals"),
    ("POST", "/api/shopping/usuals/update"),
    ("POST", "/api/shopping/usuals/remove"),
    ("POST", "/api/shopping/usuals/add"),
)


class DashboardHttpContractTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.server_context = JavaHttpFixture()
        cls.server = cls.server_context.__enter__()

    @classmethod
    def tearDownClass(cls):
        cls.server_context.__exit__(None, None, None)

    def test_scripture_pages_and_weekly_contract(self):
        status, _, _ = self.server.request("GET", "/api/scripture")
        self.assertEqual(status, 403)

        def read(path):
            status, headers, body = self.server.request("GET", path, self.server.api_headers())
            self.server.validate_response("GET", path, status, headers, body)
            return status, json.loads(body)

        status, first = read("/api/scripture")
        self.assertEqual(status, 200)
        self.assertEqual((first["collectionVersion"], first["total"], first["offset"], first["limit"],
                          first["nextOffset"]), ("1", 54, 0, 20, 20))
        status, last = read("/api/scripture?offset=40&limit=20")
        self.assertEqual((status, len(last["passages"]), last["nextOffset"]), (200, 14, None))
        status, empty = read("/api/scripture?offset=54")
        self.assertEqual((status, empty["passages"], empty["nextOffset"]), (200, [], None))
        status, weekly = read("/api/scripture/weekly")
        self.assertEqual(status, 200)
        self.assertEqual(weekly["collectionVersion"], "1")
        self.assertIn(weekly["passage"], first["passages"] + last["passages"]
                      + read("/api/scripture?offset=20&limit=20")[1]["passages"])
        self.assertRegex(weekly["weekStart"], r"^\d{4}-\d{2}-\d{2}$")

        for path in ("/api/scripture?offset=-1", "/api/scripture?limit=0", "/api/scripture?limit=101",
                     "/api/scripture?offset=9999999999", "/api/scripture?unknown=1",
                     "/api/scripture/weekly?date=2026-01-01"):
            with self.subTest(path=path):
                status, body = read(path)
                self.assertEqual(status, 400)
                self.assertEqual(body["error"]["code"], "invalid_query")

    def test_scripture_rejects_ambiguous_query_fields(self):
        paths = (
            "/api/scripture?bogus",
            "/api/scripture/weekly?date",
            "/api/scripture?offset=0&offset=1",
            "/api/scripture?limit=1&",
            "/api/scripture?=1",
        )

        for path in paths:
            with self.subTest(path=path):
                status, _, body = self.server.request("GET", path, self.server.api_headers())

                self.assertEqual(status, 400)
                self.assertEqual(json.loads(body)["error"]["code"], "invalid_query")

    def test_scripture_accepts_empty_queries(self):
        for path in ("/api/scripture?", "/api/scripture/weekly?"):
            with self.subTest(path=path):
                status, _, _ = self.server.request("GET", path, self.server.api_headers())

                self.assertEqual(status, 200)

    def test_scripture_selection_matches_original_across_calendar_boundaries(self):
        subprocess.run(["java", "-classpath", self.server.classpath,
                        "com.amoah.homehq.scripture.ScripturePolicyContract"], check=True)

    def test_scripture_invalid_asset_is_a_controlled_error(self):
        with tempfile.TemporaryDirectory() as directory:
            asset = pathlib.Path(directory) / "invalid.json"
            asset.write_text('{"schemaVersion":2,"collectionVersion":"1","passages":[]}', encoding="utf-8")
            with JavaHttpFixture(scripture_asset=asset) as server:
                for path in ("/api/scripture", "/api/scripture/weekly"):
                    status, headers, body = server.request("GET", path, server.api_headers())
                    self.assertEqual(status, 500)
                    self.assertEqual(json.loads(body)["error"]["code"], "scripture_unavailable")
                    server.validate_response("GET", path, status, headers, body)
                status, _, _ = server.request("GET", "/api/weather", server.api_headers())
                self.assertEqual(status, 200)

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
                status, headers, body = self.server.request(method, path, self.server.api_headers())
                self.assertEqual(status, 200)
                self.assertEqual(json.loads(body), expected)
                self.server.validate_response(method, path, status, headers, body)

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

    def test_todo_add_list_complete_and_delete_contract(self):
        status, headers, body = self.server.request(
            "POST", "/api/todo?title=Croissants&date=2026-01-30&createdDate=2026-01-30&createdAt=1769750000000",
            self.server.api_headers())
        self.assertEqual(status, 200)
        task = json.loads(body)["task"]
        self.assertEqual(task["title"], "Croissants")
        self.assertEqual(task["date"], "2026-01-30")
        self.server.validate_response("POST", "/api/todo", status, headers, body)

        status, headers, body = self.server.request(
            "GET", "/api/todo?date=2026-02-02&today=2026-02-02", self.server.api_headers())
        checklist = json.loads(body)
        self.assertEqual(checklist["active"][0]["id"], task["id"])
        self.assertTrue(checklist["active"][0]["overdue"])
        self.assertEqual(checklist["active"][0]["overdueDays"], 3)
        self.server.validate_response("GET", "/api/todo", status, headers, body)

        status, headers, body = self.server.request(
            "POST", f"/api/todo/complete?id={task['id']}&completedDate=2026-02-02&completedAt=1770000000000",
            self.server.api_headers())
        self.assertEqual(status, 200)
        self.assertEqual(json.loads(body)["task"]["completedDate"], "2026-02-02")
        self.server.validate_response("POST", "/api/todo/complete", status, headers, body)
        status, headers, body = self.server.request(
            "POST", f"/api/todo/complete?id={task['id']}&completedDate=2026-02-02&completedAt=1770000000000",
            self.server.api_headers())
        self.assertEqual(status, 409)
        self.assertEqual(json.loads(body), {"error": "already_completed"})
        self.server.validate_response("POST", "/api/todo/complete", status, headers, body)

        status, headers, body = self.server.request(
            "GET", "/api/todo?date=2026-01-31&today=2026-02-28", self.server.api_headers())
        self.assertEqual(json.loads(body)["active"], [])
        self.assertEqual(len(json.loads(body)["completed"]), 1)
        self.server.validate_response("GET", "/api/todo", status, headers, body)

        status, _, body = self.server.request(
            "GET", "/api/todo?date=2026-01-31&today=2026-03-01", self.server.api_headers())
        self.assertEqual(json.loads(body)["completed"], [])

        status, headers, body = self.server.request(
            "POST", f"/api/todo/delete?id={task['id']}", self.server.api_headers())
        self.assertEqual(json.loads(body), {"deleted": True, "id": task["id"]})
        self.server.validate_response("POST", "/api/todo/delete", status, headers, body)

        status, _, body = self.server.request(
            "POST", "/api/todo?title=Active&date=2026-02-02&createdDate=2026-02-02&createdAt=1770000000000",
            self.server.api_headers())
        active_id = json.loads(body)["task"]["id"]
        status, headers, body = self.server.request(
            "POST", f"/api/todo/delete?id={active_id}", self.server.api_headers())
        self.assertEqual(status, 200)
        self.server.validate_response("POST", "/api/todo/delete", status, headers, body)

        with JavaHttpFixture(trusted_now_ms=1772323200000) as expired_server:
            status, _, body = expired_server.request(
                "POST", "/api/todo?title=Expired&date=2026-02-01&createdDate=2026-02-01&createdAt=1770000000000",
                expired_server.api_headers())
            expired_id = json.loads(body)["task"]["id"]
            status, _, body = expired_server.request(
                "POST", f"/api/todo/complete?id={expired_id}&completedDate=2026-02-28&completedAt=1772236800000",
                expired_server.api_headers())
            self.assertEqual(status, 200)
            status, _, body = expired_server.request(
                "GET", "/api/todo?date=2026-02-28&today=2026-02-28", expired_server.api_headers())
            self.assertEqual(json.loads(body)["completed"], [])
            status, headers, body = expired_server.request(
                "POST", f"/api/todo/delete?id={expired_id}", expired_server.api_headers())
            self.assertEqual(status, 404)
            self.assertEqual(json.loads(body), {"error": "not_found"})
            expired_server.validate_response("POST", "/api/todo/delete", status, headers, body)

    def test_todo_errors_have_explicit_status_and_json_contracts(self):
        cases = (
            ("POST", "/api/todo?title=%20&date=2026-02-01&createdDate=2026-02-01&createdAt=1770000000000", 400,
             {"error": "invalid_title"}),
            ("GET", "/api/todo?date=2026-02-30&today=2026-03-01", 400, {"error": "invalid_date"}),
            ("GET", "/api/todo?date=2026-2-02&today=2026-03-01", 400, {"error": "invalid_date"}),
            ("POST", "/api/todo?title=Valid&date=2026-02-01&createdDate=2026-2-01&createdAt=1770000000000",
             400, {"error": "invalid_date"}),
            ("POST", "/api/todo?title=Valid&date=2026-02-01&createdDate=2026-02-01&createdAt=bad", 400,
             {"error": "invalid_time"}),
            ("POST", "/api/todo/complete?id=missing&completedDate=2026-02-02&completedAt=1770000000000", 404,
             {"error": "not_found"}),
            ("POST", "/api/todo/delete?id=missing", 404, {"error": "not_found"}),
            ("POST", "/api/todo/complete?completedDate=2026-02-02&completedAt=1770000000000", 400,
             {"error": "invalid_input"}),
            ("POST", "/api/todo/delete", 400, {"error": "invalid_input"}),
            ("POST", "/api/todo?title=storage-failure&date=2026-02-01&createdDate=2026-02-01&createdAt=1770000000000",
             500, None),
        )
        for method, path, expected_status, expected_body in cases:
            with self.subTest(path=path):
                status, headers, body = self.server.request(method, path, self.server.api_headers())
                self.assertEqual(status, expected_status)
                if expected_body is not None:
                    self.assertEqual(json.loads(body), expected_body)
                else:
                    self.assertEqual(body, b"")
                self.server.validate_response(method, path, status, headers, body)

    def test_shopping_store_usual_quantity_clear_and_recycle_contract(self):
        status, headers, body = self.server.request(
            "POST", "/api/shopping/stores?name=Whole%20Foods", self.server.api_headers())
        self.assertEqual(status, 200)
        store = json.loads(body)["stores"][0]
        self.server.validate_response("POST", "/api/shopping/stores", status, headers, body)

        status, headers, body = self.server.request(
            "POST", f"/api/shopping/items?name=Croissants&category=Bakery&quantity=2&storeId={store['id']}",
            self.server.api_headers())
        item = json.loads(body)["items"][0]
        self.assertEqual((item["name"], item["quantity"], item["storeId"]),
                         ("Croissants", 2, store["id"]))
        self.server.validate_response("POST", "/api/shopping/items", status, headers, body)

        status, _, body = self.server.request(
            "POST", f"/api/shopping/items/quantity?id={item['id']}&quantity=3", self.server.api_headers())
        self.assertEqual(json.loads(body)["items"][0]["quantity"], 3)
        status, _, body = self.server.request(
            "POST", f"/api/shopping/stores/rename?id={store['id']}&name=Whole%20Foods%20Market",
            self.server.api_headers())
        self.assertEqual(json.loads(body)["stores"][0]["name"], "Whole Foods Market")

        status, headers, body = self.server.request(
            "POST", "/api/shopping/usuals?name=Croissants&category=Bakery&preferredStoreId=" + store["id"],
            self.server.api_headers())
        usual = json.loads(body)["usuals"][0]
        self.server.validate_response("POST", "/api/shopping/usuals", status, headers, body)

        status, headers, body = self.server.request(
            "POST", f"/api/shopping/usuals/update?id={usual['id']}&name=Pastries&category=Bakery"
            f"&preferredStoreId={store['id']}", self.server.api_headers())
        self.assertEqual(json.loads(body)["usuals"][0]["name"], "Pastries")
        self.server.validate_response("POST", "/api/shopping/usuals/update", status, headers, body)
        status, _, body = self.server.request(
            "POST", f"/api/shopping/usuals/update?id={usual['id']}&name=Croissants&category=Bakery"
            f"&preferredStoreId={store['id']}", self.server.api_headers())
        self.assertEqual(json.loads(body)["usuals"][0]["name"], "Croissants")
        status, _, body = self.server.request(
            "POST", f"/api/shopping/usuals/add?id={usual['id']}", self.server.api_headers())
        self.assertEqual(json.loads(body)["items"][0]["quantity"], 4)
        self.assertEqual(json.loads(body)["items"][0]["storeId"], store["id"])
        status, headers, body = self.server.request(
            "POST", f"/api/shopping/usuals?name=croissants&category=bakery&preferredStoreId={store['id']}",
            self.server.api_headers())
        self.assertEqual(status, 409)
        self.assertEqual(json.loads(body), {"error": "usual_exists"})
        self.server.validate_response("POST", "/api/shopping/usuals", status, headers, body)

        status, _, body = self.server.request(
            "POST", f"/api/shopping/stores/remove?id={store['id']}", self.server.api_headers())
        snapshot = json.loads(body)
        self.assertIsNone(snapshot["items"][0]["storeId"])
        self.assertIsNone(snapshot["usuals"][0]["preferredStoreId"])
        status, _, body = self.server.request(
            "POST", f"/api/shopping/usuals/remove?id={usual['id']}", self.server.api_headers())
        self.assertEqual(json.loads(body)["usuals"], [])

        status, _, body = self.server.request("POST", "/api/shopping/clear", self.server.api_headers())
        snapshot = json.loads(body)
        self.assertEqual(snapshot["items"], [])
        self.assertEqual(snapshot["recyclable"][0]["name"], "Croissants")
        catalog_id = snapshot["recyclable"][0]["id"]
        status, headers, body = self.server.request(
            "POST", f"/api/shopping/items/catalog?id={catalog_id}&quantity=1", self.server.api_headers())
        self.assertEqual(json.loads(body)["items"][0]["name"], "Croissants")
        self.server.validate_response("POST", "/api/shopping/items/catalog", status, headers, body)
        status, _, body = self.server.request(
            "POST", f"/api/shopping/items/check?id={catalog_id}", self.server.api_headers())
        self.assertEqual(json.loads(body)["items"], [])
        self.assertEqual(len(json.loads(body)["recyclable"]), 1)

    def test_shopping_store_query_preserves_encoded_literal_plus(self):
        status, _, body = self.server.request(
            "POST", "/api/shopping/stores?name=A%2BB%20Market", self.server.api_headers())
        self.assertEqual(status, 200)
        self.assertEqual(json.loads(body)["stores"][0]["name"], "A+B Market")

    def test_shopping_rejects_invalid_quantity_and_unknown_records(self):
        cases = (
            ("POST", "/api/shopping/items?name=Milk&category=Dairy&quantity=0", 400, "invalid_quantity"),
            ("POST", "/api/shopping/items?name=Milk&category=Dairy&storeId=missing", 404, "store_not_found"),
            ("POST", "/api/shopping/items/check?id=missing", 404, "not_found"),
        )
        for method, path, expected_status, expected_error in cases:
            with self.subTest(path=path):
                status, headers, body = self.server.request(method, path, self.server.api_headers())
                self.assertEqual(status, expected_status)
                self.assertEqual(json.loads(body), {"error": expected_error})
                self.server.validate_response(method, path, status, headers, body)

    def test_shopping_add_preserves_quantity_when_overflow_is_rejected(self):
        with JavaHttpFixture() as server:
            status, headers, body = server.request(
                "POST", "/api/shopping/items?name=Flour&category=Pantry&quantity=999", server.api_headers())
            self.assertEqual(status, 200)
            server.validate_response("POST", "/api/shopping/items", status, headers, body)

            status, headers, body = server.request(
                "POST", "/api/shopping/items?name=Flour&category=Pantry&quantity=1", server.api_headers())
            self.assertEqual(status, 400)
            self.assertEqual(json.loads(body), {"error": "invalid_quantity"})
            server.validate_response("POST", "/api/shopping/items", status, headers, body)

            status, headers, body = server.request("GET", "/api/shopping", server.api_headers())
            self.assertEqual(status, 200)
            self.assertEqual(json.loads(body)["items"][0]["quantity"], 999)
            server.validate_response("GET", "/api/shopping", status, headers, body)

    def test_openapi_parameters_security_and_error_bodies_match_http_contract(self):
        document = json.loads(pathlib.Path("src/android/openapi.json").read_text())
        paths = document["paths"]
        parameters = paths["/api/calendar"]["get"]["parameters"]
        self.assertEqual({item["name"] for item in parameters}, {"revision", "from", "until", "preview", "previewEnd"})
        self.assertTrue(all(item["in"] == "query" and not item.get("required", False) for item in parameters))
        self.assertEqual(paths["/api/photos/favourite"]["post"]["parameters"][1]["schema"]["enum"], ["0", "1"])
        self.assertIn("400", paths["/api/photos/favourite"]["post"]["responses"])
        self.assertIn("400", paths["/api/photos/delete"]["post"]["responses"])
        self.assertEqual(paths["/photo/{id}/display.jpg"]["get"]["parameters"][0]["schema"]["pattern"], "^[a-f0-9]{64}$")
        self.assertIn("400", paths["/photo/{id}/display.jpg"]["get"]["responses"])
        self.assertIn("400", paths["/photo/{id}/thumb.jpg"]["get"]["responses"])
        self.assertIn("PhotoImageToken", paths["/photo/{id}/display.jpg"]["get"]["security"][0])
        self.assertIn("405", paths["/photo/{id}/thumb.jpg"]["get"]["responses"])
        self.assertIn("HomeHQSession", paths["/openapi.json"]["get"]["security"][0])
        todo_complete = paths["/api/todo/complete"]["post"]
        self.assertIn("409", todo_complete["responses"])
        self.assertEqual(todo_complete["parameters"][1]["name"], "completedDate")
        self.assertIn("TodoChecklist", document["components"]["schemas"])
        self.assertIn("invalid_input",
                      document["components"]["schemas"]["TodoError"]["properties"]["error"]["enum"])
        self.assertEqual(todo_complete["responses"]["409"]["content"]["application/json; charset=utf-8"]
                         ["schema"]["$ref"], "#/components/schemas/TodoError")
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
        self.server.validate_response("GET", "/openapi.json", status, headers, body)

    def test_dashboard_controls_the_separate_phone_listener(self):
        path = "/api/photos/upload-session"
        status, _, _ = self.server.request("POST", path)
        self.assertEqual(status, 403)
        status, headers, body = self.server.request("POST", path, self.server.api_headers())
        self.assertEqual(status, 200)
        self.server.validate_response("POST", path, status, headers, body)
        session = json.loads(body)
        self.assertTrue(session["active"])
        target = urlsplit(session["url"])
        self.assertNotEqual(self.server.port, target.port)
        self.assertNotIn(self.server.session, session["url"])
        with self.subTest(surface="phone"):
            phone = http.client.HTTPConnection(target.hostname, target.port, timeout=3)
            try:
                phone.request("GET", f"{target.path}?{target.query}")
                self.assertEqual(phone.getresponse().read(), b"Phone upload fixture")
                phone.request("GET", "/api/photos", headers=self.server.api_headers())
                self.assertEqual(phone.getresponse().status, 404)
            finally:
                phone.close()
        status, _, _ = self.server.request("GET", "/photo-upload/upload.js")
        self.assertEqual(status, 404)
        status, headers, body = self.server.request("DELETE", f"{path}?sessionId={session['sessionId']}",
                                                   self.server.api_headers())
        self.assertEqual(status, 200)
        self.assertFalse(json.loads(body)["active"])
        self.server.validate_response("DELETE", path, status, headers, body)

    def test_operation_specific_mutation_failures_match_real_json_schemas(self):
        cases = (
            ("POST", "/api/weather/unit?value=action-error", {"actionError": "Fixture weather action failed."}),
            ("POST", "/api/weather/unit?value=state-error",
             self.weather_repository_action_error()),
            ("POST", "/api/weather/location/select?id=action-error", {"actionError": "Fixture place selection failed."}),
            ("POST", "/api/photos/favourite?id=missing&value=1", {"actionError": "Photo not found."}),
            ("POST", "/api/photos/delete?id=missing", {"actionError": "Photo not found."}),
            ("POST", "/api/settings/action?action=brightness&level=101", {"error": "Invalid brightness."}),
        )
        for method, path, expected in cases:
            with self.subTest(path=path):
                status, headers, body = self.server.request(method, path, self.server.api_headers())
                self.assertEqual(status, 200)
                self.assertEqual(json.loads(body), expected)
                self.server.validate_response(method, path, status, headers, body)

    def test_json_schema_validator_rejects_bad_timestamp_nulls_and_overlapping_union_shapes(self):
        headers = {"content-type": "application/json; charset=utf-8"}
        bad_weather = self.weather_shape()
        bad_weather["current"]["time"] = "2025-04-03T12:00"
        self.server.validate_response("GET", "/api/weather", 200, headers,
                                      json.dumps(bad_weather).encode(), expected_valid=False)
        bad_calendar = self.calendar_shape(False)
        bad_calendar["revision"] = None
        self.server.validate_response("GET", "/api/calendar", 200, headers,
                                      json.dumps(bad_calendar).encode(), expected_valid=False)
        ambiguous_photo_error = {"actionError": "Photo not found.", "photos": [], "loading": False, "error": None}
        self.server.validate_response("POST", "/api/photos/delete", 200, headers,
                                      json.dumps(ambiguous_photo_error).encode(), expected_valid=False)

    def test_every_json_route_returns_not_found_for_the_wrong_method(self):
        for method, path in API_OPERATIONS:
            wrong_method = "PUT"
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
        status, headers, body = self.server.request("GET", "/api/weather")

        self.assertEqual(status, 403)
        self.assertEqual(body, b"")
        self.server.validate_response("GET", "/api/weather", status, headers, body)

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
                status, headers, body = self.server.request(
                    "POST", "/api/photos/favourite?" + query, self.server.api_headers())
                self.assertEqual(status, 400)
                self.assertEqual(body, b"")
                self.server.validate_response("POST", "/api/photos/favourite", status, headers, body)

    def test_calendar_io_failure_is_an_empty_bad_request(self):
        status, headers, body = self.server.request(
            "GET", "/api/calendar?from=io-failure", self.server.api_headers())

        self.assertEqual(status, 400)
        self.assertEqual(body, b"")
        self.server.validate_response("GET", "/api/calendar", status, headers, body)

    def test_calendar_database_failure_is_an_empty_internal_error(self):
        status, headers, body = self.server.request(
            "GET", "/api/calendar?database=1", self.server.api_headers())

        self.assertEqual(status, 500)
        self.assertEqual(body, b"")
        self.server.validate_response("GET", "/api/calendar", status, headers, body)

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

    def test_photo_downloads_reject_invalid_query_encoding(self):
        for variant in ("display.jpg", "thumb.jpg"):
            path = f"/photo/{PHOTO_ID}/{variant}?key=%ZZ"
            operation = f"/photo/{{id}}/{variant}"
            with self.subTest(variant=variant):
                status, headers, body = self.server.request("GET", path)
                self.assertEqual(status, 400)
                self.assertEqual(body, b"")
                self.server.validate_response("GET", operation, status, headers, body)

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
            "current": {"time": 1743670000000, "temperature": 18.5, "weatherCode": 2,
                        "conditionCode": 2, "precipitation": 0},
            "hourly": [{"time": 1743673600000, "temperature": 19.0,
                        "weatherCode": 2, "conditionCode": 2}],
            "clock": {"warning": False, "category": None, "lastChecked": 1743670000,
                      "verification": "available", "verificationDetail": "Trusted time checked.",
                      "recoveryReason": None, "automaticTimeEnabled": True,
                      "automaticTimeZoneEnabled": True, "secureSettingsGranted": True,
                      "wifiConnected": True, "timeZoneId": "Europe/Oslo",
                      "detail": "HomeHQ uses the Frameo's Android time and time zone."},
        }

    @staticmethod
    def weather_repository_action_error():
        return {
            "loading": False, "checking": False, "status": None, "searching": False,
            "updatingLocation": False, "temperatureUnit": "celsius", "lastSuccessAt": 1743670000,
            "lastAttemptAt": 1743670000, "error": None, "unavailable": False,
            "location": {"source": "manual", "label": "Oslo", "latitude": 59.9, "longitude": 10.7,
                         "timezone": "Europe/Oslo", "updatedAt": 1743670000},
            "snapshot": {
                "current": {"time": 1743670000000, "temperature": 18.5, "apparentTemperature": 18.0,
                            "weatherCode": 2, "isDay": True, "windSpeed": 3.0, "windDirection": 180.0},
                "hourly": [{"time": 1743673600000, "temperature": 19.0,
                            "precipitationProbability": 10, "weatherCode": 2, "windSpeed": 3.0}],
                "timezone": "Europe/Oslo", "timezoneAbbreviation": "CEST", "utcOffsetSeconds": 7200,
                "locationLabel": "Oslo", "locationSource": "manual", "fetchedAt": 1743670000,
            },
            "attribution": {"weather": "Weather data by Open-Meteo.com", "weatherUrl": "https://open-meteo.com/",
                            "place": "Place data by GeoNames", "placeUrl": "https://www.geonames.org/"},
            "actionError": "Fixture weather action failed.",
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

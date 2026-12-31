import json
import unittest

from java_http_fixture import JavaHttpFixture


class ApprovedQueryDecodingCharacterizations(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.server_context = JavaHttpFixture()
        cls.server = cls.server_context.__enter__()

    @classmethod
    def tearDownClass(cls):
        cls.server_context.__exit__(None, None, None)

    @unittest.expectedFailure
    def test_percent_encoded_space_is_decoded_once_at_ingress(self):
        status, _, body = self.server.request(
            "GET", "/api/weather/places?query=North%20Bay", self.server.api_headers())

        self.assertEqual(status, 200)
        self.assertEqual(json.loads(body), self.places("North Bay"))

    @unittest.expectedFailure
    def test_percent_encoded_unicode_is_decoded_once_at_ingress(self):
        status, _, body = self.server.request(
            "GET", "/api/weather/places?query=M%C3%BCnchen", self.server.api_headers())

        self.assertEqual(status, 200)
        self.assertEqual(json.loads(body), self.places("München"))

    @unittest.expectedFailure
    def test_percent_encoded_reserved_character_is_decoded_once_at_ingress(self):
        status, _, body = self.server.request(
            "GET", "/api/weather/places?query=One%26Two", self.server.api_headers())

        self.assertEqual(status, 200)
        self.assertEqual(json.loads(body), self.places("One&Two"))

    @unittest.expectedFailure
    def test_double_encoded_space_is_decoded_once_at_ingress(self):
        status, _, body = self.server.request(
            "GET", "/api/weather/places?query=North%2520Bay", self.server.api_headers())

        self.assertEqual(status, 200)
        self.assertEqual(json.loads(body), self.places("North%20Bay"))

    @unittest.expectedFailure
    def test_percent_encoded_plus_is_decoded_once_at_ingress(self):
        status, _, body = self.server.request(
            "GET", "/api/weather/places?query=one%2Btwo", self.server.api_headers())

        self.assertEqual(status, 200)
        self.assertEqual(json.loads(body), self.places("one+two"))

    def test_literal_plus_remains_unchanged_by_percent_decoding(self):
        status, _, body = self.server.request(
            "GET", "/api/weather/places?query=one+two", self.server.api_headers())

        self.assertEqual(status, 200)
        self.assertEqual(json.loads(body), self.places("one+two"))

    @unittest.expectedFailure
    def test_percent_encoded_equals_is_decoded_once_at_ingress(self):
        status, _, body = self.server.request(
            "GET", "/api/weather/places?query=one%3Dtwo", self.server.api_headers())

        self.assertEqual(status, 200)
        self.assertEqual(json.loads(body), self.places("one=two"))

    @staticmethod
    def places(query):
        return {"places": [{"id": "fixture-place", "label": query, "latitude": 59.9,
                            "longitude": 10.7, "timezone": "Europe/Oslo"}]}


if __name__ == "__main__":
    unittest.main()

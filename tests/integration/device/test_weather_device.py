import os
import unittest
import urllib.request


class WeatherProviderSmokeTest(unittest.TestCase):
    @unittest.skipUnless(os.environ.get("HOMEHQ_TEST_LIVE_WEATHER") == "1", "Live weather checks are opt-in")
    def test_weather_provider_endpoints_respond(self):
        for url in (
            "https://api.open-meteo.com/v1/forecast?latitude=40.7128&longitude=-74.006&current=temperature_2m&timezone=auto",
            "https://geocoding-api.open-meteo.com/v1/search?name=New%20York&count=1&language=en&format=json",
        ):
            with self.subTest(url=url):
                # Act
                with urllib.request.urlopen(url, timeout=15) as response:
                    status = response.status

                # Assert
                self.assertEqual(status, 200)

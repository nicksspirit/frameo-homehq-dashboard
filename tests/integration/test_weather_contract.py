#!/usr/bin/env python3
import json
import pathlib
import unittest
import urllib.parse

FIXTURE = pathlib.Path(__file__).resolve().parents[1] / "fixtures/open-meteo-forecast.json"
FORECAST = "https://api.open-meteo.com/v1/forecast"
ALLOWED_CURRENT = {"temperature_2m", "apparent_temperature", "weather_code", "is_day", "wind_speed_10m", "wind_direction_10m"}
ALLOWED_HOURLY = {"temperature_2m", "precipitation_probability", "weather_code", "wind_speed_10m"}


def fail(message):
    raise AssertionError(message)


def query(url):
    return urllib.parse.parse_qs(urllib.parse.urlsplit(url).query, keep_blank_values=True)


def validate_request(url):
    parts = urllib.parse.urlsplit(url)
    if f"{parts.scheme}://{parts.netloc}{parts.path}" != FORECAST:
        fail("weather URL is not the approved Open-Meteo endpoint")
    values = query(url)
    required = {
        "latitude", "longitude", "current", "hourly", "forecast_hours", "timezone",
        "timeformat", "temperature_unit", "wind_speed_unit", "precipitation_unit",
    }
    missing = required - values.keys()
    if missing:
        fail(f"weather request is missing {sorted(missing)}")
    if values["forecast_hours"] != ["12"] or values["timezone"] != ["auto"]:
        fail("weather request must use 12 hours and timezone=auto")
    if values["timeformat"] != ["unixtime"]:
        fail("weather request must use Unix timestamps")
    if values["temperature_unit"] not in (["fahrenheit"], ["celsius"]):
        fail("weather request has an invalid temperature unit")
    if values["wind_speed_unit"] != ["mph"] or values["precipitation_unit"] != ["inch"]:
        fail("weather request must use mph and inches")
    if set(values["current"][0].split(",")) - ALLOWED_CURRENT:
        fail("weather request has an unapproved current variable")
    if set(values["hourly"][0].split(",")) - ALLOWED_HOURLY:
        fail("weather request has an unapproved hourly variable")
    return values


def validate_forecast(data):
    required = {"latitude", "longitude", "timezone", "utc_offset_seconds", "current", "hourly"}
    if not required.issubset(data):
        fail(f"weather fixture is missing {sorted(required - data.keys())}")
    current = data["current"]
    hours = len(data["hourly"].get("time", []))
    if hours < 12:
        fail("weather fixture has fewer than 12 hourly entries")
    for key in ("temperature_2m", "precipitation_probability", "weather_code", "wind_speed_10m"):
        if len(data["hourly"].get(key, [])) < 12:
            fail(f"weather fixture has fewer than 12 {key} entries")
    if not -150 <= current.get("temperature_2m", 999) <= 150:
        fail("weather fixture current temperature is outside the accepted range")
    if not 0 <= current.get("weather_code", 999) <= 99:
        fail("weather fixture current weather code is invalid")
    return hours


class WeatherProviderFixtureTest(unittest.TestCase):
    def test_forecast_fixture_covers_the_required_hours(self):
        # Arrange
        data = json.loads(FIXTURE.read_text())

        # Act
        hours = validate_forecast(data)

        # Assert
        self.assertGreaterEqual(hours, 12)

    def test_request_fixture_uses_the_approved_provider_options(self):
        # Arrange
        url = ("https://api.open-meteo.com/v1/forecast?latitude=40.7128&longitude=-74.0060"
               "&current=temperature_2m,apparent_temperature,weather_code,is_day,wind_speed_10m,wind_direction_10m"
               "&hourly=temperature_2m,precipitation_probability,weather_code,wind_speed_10m"
               "&forecast_hours=12&timezone=auto&timeformat=unixtime&temperature_unit=fahrenheit"
               "&wind_speed_unit=mph&precipitation_unit=inch")

        # Act
        options = validate_request(url)

        # Assert
        self.assertEqual(options["forecast_hours"], ["12"])

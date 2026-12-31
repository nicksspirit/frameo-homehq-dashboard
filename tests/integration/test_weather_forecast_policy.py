import json
import pathlib
import subprocess
import tempfile
import unittest


ROOT = pathlib.Path(__file__).resolve().parents[2]
FIXTURE = ROOT / "tests/fixtures/open-meteo-forecast.json"
ANDROID = ROOT / "src/android"


class WeatherForecastPolicyTest(unittest.TestCase):
    def test_production_forecast_fixture_projects_to_typed_snapshot(self):
        forecast = json.loads(FIXTURE.read_text())
        current = forecast["current"]
        hourly = forecast["hourly"]
        arguments = [
            forecast["timezone"], forecast["timezone_abbreviation"],
            str(forecast["utc_offset_seconds"]), str(current["time"]),
            str(current["temperature_2m"]), str(current["apparent_temperature"]),
            str(current["weather_code"]), str(current["is_day"]),
            str(current["wind_speed_10m"]), str(current["wind_direction_10m"]),
            "unused", "unused",
        ]
        for index in range(12):
            arguments.extend([
                str(hourly["time"][index]), str(hourly["temperature_2m"][index]),
                str(hourly["precipitation_probability"][index]),
                str(hourly["weather_code"][index]), str(hourly["wind_speed_10m"][index]),
            ])
        sources = [
            ANDROID / "src/com/amoah/homehq/core/Result.java",
            ANDROID / "src/com/amoah/homehq/weather/WeatherSnapshot.java",
            ANDROID / "src/com/amoah/homehq/weather/WeatherForecastPolicy.java",
            ROOT / "tests/java/core/WeatherForecastPolicyTest.java",
        ]
        with tempfile.TemporaryDirectory(prefix="homehq-weather-") as output:
            subprocess.run(
                ["javac", "-source", "8", "-target", "8", "-Xlint:-options", "-d", output,
                 *map(str, sources)],
                cwd=ROOT,
                check=True,
            )
            subprocess.run(
                ["java", "-classpath", output, "com.amoah.homehq.weather.WeatherForecastPolicyTest",
                 *arguments],
                cwd=ROOT,
                check=True,
            )

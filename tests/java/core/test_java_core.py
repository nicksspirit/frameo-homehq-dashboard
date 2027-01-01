import os
import pathlib
import subprocess
import tempfile
import unittest


ROOT = pathlib.Path(__file__).resolve().parents[3]
ANDROID_HOME = pathlib.Path(os.environ.get("ANDROID_HOME", "/opt/homebrew/share/android-commandlinetools"))
ANDROID_JAR = ANDROID_HOME / "platforms/android-34/android.jar"
JSON_JAR = ROOT / "src/android/.deps/json-20240303.jar"


class JavaCoreTests(unittest.TestCase):
    def test_java_core_policies(self):
        with tempfile.TemporaryDirectory(prefix="homehq-java-core-") as build_dir:
            # Arrange
            sources = [
                ROOT / "src/android/src/com/amoah/homehq/core/Result.java",
                ROOT / "src/android/src/com/amoah/homehq/core/QueryValueDecoder.java",
                ROOT / "src/android/src/com/amoah/homehq/core/Strings.java",
                ROOT / "src/android/src/com/amoah/homehq/json/JsonObjects.java",
                ROOT / "src/android/src/com/amoah/homehq/core/DashboardUrlPolicy.java",
                ROOT / "src/android/src/com/amoah/homehq/core/NavigationPolicy.java",
                ROOT / "src/android/src/com/amoah/homehq/core/PortalPolicy.java",
                ROOT / "src/android/src/com/amoah/homehq/core/WebViewPolicy.java",
                ROOT / "src/android/src/com/amoah/homehq/core/TouchHoldPolicy.java",
                ROOT / "src/android/src/com/amoah/homehq/clock/ClockRepository.java",
                ROOT / "src/android/src/com/amoah/homehq/clock/ClockRefreshTicket.java",
                ROOT / "src/android/src/com/amoah/homehq/clock/ClockStatusWorker.java",
                ROOT / "src/android/src/com/amoah/homehq/calendar/CalendarRangePolicy.java",
                ROOT / "src/android/src/com/amoah/homehq/calendar/CalendarSyncPolicy.java",
                ROOT / "src/android/src/com/amoah/homehq/calendar/CalendarRequest.java",
                ROOT / "src/android/src/com/amoah/homehq/calendar/CalendarRequestParser.java",
                ROOT / "src/android/src/com/amoah/homehq/photos/PhotoPolicy.java",
                ROOT / "src/android/src/com/amoah/homehq/photos/PhotoUploadPolicy.java",
                ROOT / "src/android/src/com/amoah/homehq/weather/WeatherPolicy.java",
                ROOT / "src/android/src/com/amoah/homehq/weather/WeatherOperation.java",
                ROOT / "src/android/src/com/amoah/homehq/weather/LocationOutcome.java",
                ROOT / "src/android/src/com/amoah/homehq/weather/LocationRepository.java",
                ROOT / "src/android/src/com/amoah/homehq/weather/WeatherOperationPolicy.java",
                ROOT / "src/android/src/com/amoah/homehq/weather/WeatherUnitPolicy.java",
                ROOT / "src/android/src/com/amoah/homehq/weather/WeatherOperationTicket.java",
                ROOT / "src/android/src/com/amoah/homehq/weather/WeatherSnapshot.java",
                ROOT / "src/android/src/com/amoah/homehq/weather/WeatherForecastPolicy.java",
                ROOT / "src/android/src/com/amoah/homehq/weather/WeatherLocationPolicy.java",
                ROOT / "src/android/src/com/amoah/homehq/weather/WeatherStatusProjection.java",
                ROOT / "src/android/src/com/amoah/homehq/settings/SettingsPolicy.java",
                ROOT / "src/android/src/com/amoah/homehq/todo/TodoTask.java",
                ROOT / "src/android/src/com/amoah/homehq/todo/TodoPolicy.java",
                ROOT / "src/android/src/com/amoah/homehq/shopping/ShoppingPolicy.java",
                ROOT / "src/android/src/com/amoah/homehq/http/DashboardRouteCatalog.java",
                pathlib.Path(__file__).with_name("DashboardRouteCatalogTest.java"),
                pathlib.Path(__file__).with_name("QueryValueDecoderTest.java"),
                pathlib.Path(__file__).with_name("SettingsPolicyTest.java"),
                pathlib.Path(__file__).with_name("AppPolicyTest.java"),
                pathlib.Path(__file__).with_name("CalendarPolicyTest.java"),
                pathlib.Path(__file__).with_name("FeaturePolicyTest.java"),
                pathlib.Path(__file__).with_name("TouchHoldPolicyTest.java"),
                pathlib.Path(__file__).with_name("ClockStatusWorkerTest.java"),
                pathlib.Path(__file__).with_name("WeatherForecastPolicyTest.java"),
                pathlib.Path(__file__).with_name("WeatherLifecyclePolicyTest.java"),
                pathlib.Path(__file__).with_name("LocationRepositoryIterationTest.java"),
                pathlib.Path(__file__).with_name("TodoPolicyTest.java"),
                pathlib.Path(__file__).with_name("ShoppingPolicyTest.java"),
            ]

            # Act
            subprocess.run(
                ["javac", "--release", "17", "-classpath",
                 os.pathsep.join((str(ANDROID_JAR), str(JSON_JAR))),
                 "-d", build_dir, *map(str, sources)],
                check=True,
                cwd=ROOT,
                capture_output=True,
                text=True,
            )
            result = subprocess.run(
                ["java", "-classpath", build_dir, "com.amoah.homehq.core.QueryValueDecoderTest"],
                check=True,
                cwd=ROOT,
                capture_output=True,
                text=True,
            )
            settings = subprocess.run(
                ["java", "-classpath", build_dir, "com.amoah.homehq.settings.SettingsPolicyTest"],
                check=True,
                cwd=ROOT,
                capture_output=True,
                text=True,
            )
            app_policies = subprocess.run(
                ["java", "-classpath", build_dir, "com.amoah.homehq.core.AppPolicyTest"],
                check=True,
                cwd=ROOT,
                capture_output=True,
                text=True,
            )
            calendar_policies = subprocess.run(
                ["java", "-classpath", build_dir, "com.amoah.homehq.calendar.CalendarPolicyTest"],
                check=True,
                cwd=ROOT,
                capture_output=True,
                text=True,
            )
            feature_policies = subprocess.run(
                ["java", "-classpath", build_dir, "com.amoah.homehq.photos.FeaturePolicyTest"],
                check=True,
                cwd=ROOT,
                capture_output=True,
                text=True,
            )
            touch_policy = subprocess.run(
                ["java", "-classpath", build_dir, "com.amoah.homehq.core.TouchHoldPolicyTest"],
                check=True,
                cwd=ROOT,
                capture_output=True,
                text=True,
            )
            clock_worker = subprocess.run(
                ["java", "-classpath", build_dir, "com.amoah.homehq.clock.ClockStatusWorkerTest"],
                check=True,
                cwd=ROOT,
                capture_output=True,
                text=True,
            )
            weather_policy = subprocess.run(
                ["java", "-classpath", build_dir, "com.amoah.homehq.weather.WeatherForecastPolicyTest"],
                check=True,
                cwd=ROOT,
                capture_output=True,
                text=True,
            )
            weather_lifecycle = subprocess.run(
                ["java", "-classpath", build_dir,
                 "com.amoah.homehq.weather.WeatherLifecyclePolicyTest"],
                check=True,
                cwd=ROOT,
                capture_output=True,
                text=True,
            )
            location_iteration = subprocess.run(
                ["java", "-classpath", os.pathsep.join((str(build_dir), str(JSON_JAR))),
                 "com.amoah.homehq.weather.LocationRepositoryIterationTest"],
                check=True,
                cwd=ROOT,
                capture_output=True,
                text=True,
            )
            todo_policy = subprocess.run(
                ["java", "-classpath", build_dir, "com.amoah.homehq.todo.TodoPolicyTest"],
                check=True,
                cwd=ROOT,
                capture_output=True,
                text=True,
            )
            shopping_policy = subprocess.run(
                ["java", "-classpath", build_dir, "com.amoah.homehq.shopping.ShoppingPolicyTest"],
                check=True,
                cwd=ROOT,
                capture_output=True,
                text=True,
            )
            route_catalog = subprocess.run(
                ["java", "-classpath", build_dir, "com.amoah.homehq.http.DashboardRouteCatalogTest"],
                check=True,
                cwd=ROOT,
                capture_output=True,
                text=True,
            )

            # Assert
            self.assertEqual(result.returncode, 0)
            self.assertEqual(settings.returncode, 0)
            self.assertEqual(app_policies.returncode, 0)
            self.assertEqual(calendar_policies.returncode, 0)
            self.assertEqual(feature_policies.returncode, 0)
            self.assertEqual(touch_policy.returncode, 0)
            self.assertEqual(clock_worker.returncode, 0)
            self.assertEqual(weather_policy.returncode, 0)
            self.assertEqual(weather_lifecycle.returncode, 0)
            self.assertEqual(location_iteration.returncode, 0)
            self.assertEqual(todo_policy.returncode, 0)
            self.assertEqual(shopping_policy.returncode, 0)
            self.assertEqual(route_catalog.returncode, 0)


if __name__ == "__main__":
    unittest.main()

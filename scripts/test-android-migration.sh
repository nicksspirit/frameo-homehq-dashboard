#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
ANDROID_HOME="${ANDROID_HOME:-${HOMEHQ_ANDROID_SDK:-/opt/homebrew/share/android-commandlinetools}}"
BUILD_TOOLS="${BUILD_TOOLS:-$ANDROID_HOME/build-tools/36.1.0}"
ANDROID_JAR="$ANDROID_HOME/platforms/android-34/android.jar"
TEST_BASE_JAR="$ANDROID_HOME/platforms/android-34/optional/android.test.base.jar"
TEST_RUNNER_JAR="$ANDROID_HOME/platforms/android-34/optional/android.test.runner.jar"
KEYSTORE="${HOMEHQ_KEYSTORE:-$ROOT/.signing/homehq.keystore}"
TEST_TIMEOUT_SECONDS="${HOMEHQ_MIGRATION_TIMEOUT_SECONDS:-60}"
SERIAL="$(FRAMEO_ADB_SERIAL="${FRAMEO_ADB_SERIAL:-}" "$ROOT/scripts/adb-device.sh")"
TEST_BUILD="$ROOT/src/android/build/migration-test"
TEST_APK="$TEST_BUILD/homehq-migration-test.apk"
TEST_PACKAGE="com.amoah.homehq.migrationtest"
TEST_RUNNER="android.test.InstrumentationTestRunner"
TEST_CLASS="com.amoah.homehq.test.DatabaseMigrationTest"

cleanup() {
  local pid
  pid="$(adb -s "$SERIAL" shell pidof "$TEST_PACKAGE" 2>/dev/null | tr -d '\r' || true)"
  if [[ -z "$pid" ]]; then
    pid="$(adb -s "$SERIAL" shell ps -A -o PID,NAME 2>/dev/null \
      | awk -v name="$TEST_PACKAGE" '$2 == name { print $1; exit }' || true)"
  fi
  if [[ -z "$pid" ]]; then
    pid="$(adb -s "$SERIAL" shell ps -A -o PID,ARGS 2>/dev/null \
      | awk -v pkg="$TEST_PACKAGE" '$0 ~ pkg { print $1; exit }' || true)"
  fi
  if [[ -n "$pid" ]]; then
    adb -s "$SERIAL" shell kill "$pid" >/dev/null 2>&1 || true
    for _ in {1..20}; do
      adb -s "$SERIAL" shell kill -0 "$pid" >/dev/null 2>&1 || break
      sleep 0.1
    done
  fi
  adb -s "$SERIAL" shell am force-stop "$TEST_PACKAGE" >/dev/null 2>&1 || true
  adb -s "$SERIAL" uninstall "$TEST_PACKAGE" >/dev/null 2>&1 || true
}
trap cleanup EXIT
trap 'exit 130' INT TERM

rm -rf "$TEST_BUILD"
mkdir -p "$TEST_BUILD/classes" "$TEST_BUILD/gen"
"$BUILD_TOOLS/aapt2" link -o "$TEST_BUILD/base.apk" -I "$ANDROID_JAR" \
  --manifest "$ROOT/tests/android/AndroidManifest.xml" --java "$TEST_BUILD/gen" \
  --min-sdk-version 23 --target-sdk-version 28 --version-code 1 --version-name 1.0 --debug-mode
javac -nowarn --release 17 \
  -classpath "$ANDROID_JAR:$TEST_BASE_JAR:$TEST_RUNNER_JAR:$ROOT/src/android/build/classes" \
  -d "$TEST_BUILD/classes" \
  "$ROOT/src/android/src/com/amoah/homehq/db/HomeHQDatabase.java" \
  "$ROOT/src/android/src/com/amoah/homehq/todo/TodoFailure.java" \
  "$ROOT/src/android/src/com/amoah/homehq/todo/TodoTask.java" \
  "$ROOT/src/android/src/com/amoah/homehq/todo/TodoPolicy.java" \
  "$ROOT/src/android/src/com/amoah/homehq/todo/TodoRepository.java" \
  "$ROOT/src/android/src/com/amoah/homehq/shopping/ShoppingFailure.java" \
  "$ROOT/src/android/src/com/amoah/homehq/shopping/ShoppingPolicy.java" \
  "$ROOT/src/android/src/com/amoah/homehq/shopping/ShoppingJson.java" \
  "$ROOT/src/android/src/com/amoah/homehq/shopping/ShoppingRepository.java" \
  "$ROOT/src/android/src/com/amoah/homehq/photos/PhotoPolicy.java" \
  "$ROOT/src/android/src/com/amoah/homehq/photos/PhotoUploadPolicy.java" \
  "$ROOT/src/android/src/com/amoah/homehq/photos/PhotoUploadFailure.java" \
  "$ROOT/src/android/src/com/amoah/homehq/photos/PhotoRepository.java" \
  "$ROOT/src/android/src/com/amoah/homehq/core/Result.java" \
  "$ROOT/src/android/src/com/amoah/homehq/core/Strings.java" \
  "$ROOT/src/android/src/com/amoah/homehq/weather/WeatherLocationPolicy.java" \
  "$ROOT/src/android/src/com/amoah/homehq/weather/WeatherPolicy.java" \
  "$ROOT/src/android/src/com/amoah/homehq/weather/WeatherOperation.java" \
  "$ROOT/src/android/src/com/amoah/homehq/weather/LocationOutcome.java" \
  "$ROOT/src/android/src/com/amoah/homehq/weather/WeatherOperationPolicy.java" \
  "$ROOT/src/android/src/com/amoah/homehq/weather/WeatherUnitPolicy.java" \
  "$ROOT/src/android/src/com/amoah/homehq/weather/WeatherOperationTicket.java" \
  "$ROOT/src/android/src/com/amoah/homehq/weather/WeatherSnapshot.java" \
  "$ROOT/src/android/src/com/amoah/homehq/weather/WeatherForecastPolicy.java" \
  "$ROOT/src/android/src/com/amoah/homehq/weather/LocationRepository.java" \
  "$ROOT/src/android/src/com/amoah/homehq/weather/WeatherRepository.java" \
  "$ROOT/src/android/src/com/amoah/homehq/calendar/CalendarSource.java" \
  "$ROOT/tests/android/java/com/amoah/homehq/test/DatabaseMigrationTest.java"
"$BUILD_TOOLS/d8" --min-api 23 --lib "$ANDROID_JAR" --lib "$TEST_BASE_JAR" --lib "$TEST_RUNNER_JAR" \
  --output "$TEST_BUILD" \
  $(find "$TEST_BUILD/classes" -name '*.class')
(cd "$TEST_BUILD" && zip -qj base.apk classes.dex)
"$BUILD_TOOLS/zipalign" -f 4 "$TEST_BUILD/base.apk" "$TEST_BUILD/aligned.apk"
"$BUILD_TOOLS/apksigner" sign --ks "$KEYSTORE" --ks-pass pass:android --key-pass pass:android \
  --out "$TEST_APK" "$TEST_BUILD/aligned.apk"

INSTALL_OUTPUT="$(adb -s "$SERIAL" install -r "$TEST_APK")"
printf '%s\n' "$INSTALL_OUTPUT"
if ! grep -Fxq 'Success' <<<"$INSTALL_OUTPUT"; then
  printf '%s\n' 'Isolated migration test package did not install.' >&2
  exit 1
fi

set +e
INSTRUMENTATION_OUTPUT="$(TIMEOUT_SECONDS="$TEST_TIMEOUT_SECONDS" python3 - "$SERIAL" "$TEST_PACKAGE" "$TEST_RUNNER" "$TEST_CLASS" <<'PY'
import os
import subprocess
import sys

serial, package, runner, test_class = sys.argv[1:]
timeout = float(os.environ["TIMEOUT_SECONDS"])
command = [
    "adb", "-s", serial, "shell", "am", "instrument", "-w",
    "-e", "class", test_class, f"{package}/{runner}",
]
try:
    result = subprocess.run(command, text=True, capture_output=True, timeout=timeout)
except subprocess.TimeoutExpired as error:
    output = error.stdout or ""
    if isinstance(output, bytes):
        output = output.decode(errors="replace")
    print(output, end="")
    print(f"TIMEOUT: instrumentation exceeded {timeout:g} seconds", file=sys.stderr)
    raise SystemExit(124)
print(result.stdout, end="")
print(result.stderr, end="", file=sys.stderr)
raise SystemExit(result.returncode)
PY
)"
INSTRUMENTATION_STATUS=$?
set -e
printf '%s\n' "$INSTRUMENTATION_OUTPUT"
if [[ $INSTRUMENTATION_STATUS -ne 0 ]]; then
  printf 'Migration instrumentation command failed with status %s.\n' "$INSTRUMENTATION_STATUS" >&2
  adb -s "$SERIAL" logcat -d -v brief -t 300 \
    | grep -E 'HomeHQMigrationTest|DatabaseMigrationTest|AndroidRuntime|SQLite' >&2 || true
  exit "$INSTRUMENTATION_STATUS"
fi
if ! grep -Eq '^OK \([0-9]+ tests\)$' <<<"$INSTRUMENTATION_OUTPUT"; then
  printf '%s\n' 'Migration instrumentation did not report a passing test.' >&2
  exit 1
fi
if grep -Eq 'shortMsg=|FAILURES!!!|INSTRUMENTATION_FAILED|Process crashed' <<<"$INSTRUMENTATION_OUTPUT"; then
  printf '%s\n' 'Migration instrumentation reported a failure.' >&2
  exit 1
fi
printf '%s\n' 'PASS: isolated Android database migration checks'

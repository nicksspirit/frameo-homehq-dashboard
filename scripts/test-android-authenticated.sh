#!/usr/bin/env bash
set -euo pipefail
umask 077

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
ANDROID_HOME="${ANDROID_HOME:-${HOMEHQ_ANDROID_SDK:-/opt/homebrew/share/android-commandlinetools}}"
BUILD_TOOLS="${BUILD_TOOLS:-$ANDROID_HOME/build-tools/36.1.0}"
ANDROID_JAR="$ANDROID_HOME/platforms/android-34/android.jar"
TEST_BASE_JAR="$ANDROID_HOME/platforms/android-34/optional/android.test.base.jar"
TEST_RUNNER_JAR="$ANDROID_HOME/platforms/android-34/optional/android.test.runner.jar"
KEYSTORE="${HOMEHQ_KEYSTORE:-$ROOT/.signing/homehq.keystore}"
KEYSTORE_PASSWORD="${HOMEHQ_KEYSTORE_PASSWORD:-android}"
KEY_ALIAS="${HOMEHQ_KEY_ALIAS:-androiddebugkey}"
TEST_TIMEOUT_SECONDS="${HOMEHQ_AUTH_TEST_TIMEOUT_SECONDS:-90}"
SERIAL="$(FRAMEO_ADB_SERIAL="${FRAMEO_ADB_SERIAL:-}" "$ROOT/scripts/adb-device.sh")"
TEST_BUILD="$ROOT/src/android/build/frameo-verification"
TEST_APK="$TEST_BUILD/homehq-frameo-verification.apk"
TEST_PACKAGE="com.amoah.homehq.frameoverification"
TEST_RUNNER="android.test.InstrumentationTestRunner"
TEST_CLASS="${HOMEHQ_AUTH_TEST_CLASS:-com.amoah.homehq.test.FrameoAuthenticatedWebViewTest}"
if [[ -n "${HOMEHQ_AUTH_TEST_METHOD:-}" ]]; then
  TEST_CLASS="$TEST_CLASS#${HOMEHQ_AUTH_TEST_METHOD}"
fi
MAIN_ACTIVITY="com.amoah.homehq/.MainActivity"
REMOTE_APK="$TEST_BUILD/installed-homehq.apk"
TEST_SOURCES=("$ROOT/tests/android/java/com/amoah/homehq/test/FrameoAuthenticatedWebViewTest.java")
if [[ "${TEST_CLASS%%#*}" == "com.amoah.homehq.test.FrameoCroissantsOwnerEntryTest" ]]; then
  TEST_SOURCES+=("$ROOT/tests/android/java/com/amoah/homehq/test/FrameoCroissantsOwnerEntryTest.java")
fi
DEVICE_LOCK="${TMPDIR:-/tmp}/homehq-frameo-authenticated-test.lock"
if ! mkdir "$DEVICE_LOCK" 2>/dev/null; then
  printf '%s\n' 'Another HomeHQ Frameo verification is using the device.' >&2
  exit 1
fi

RAW_BRIGHTNESS_BASELINE=""
BRIGHTNESS_MODE_BASELINE=""
restore_device_brightness() {
  if [[ -n "$RAW_BRIGHTNESS_BASELINE" ]]; then
    adb -s "$SERIAL" shell settings put system screen_brightness "$RAW_BRIGHTNESS_BASELINE" >/dev/null 2>&1 || true
  fi
  if [[ -n "$BRIGHTNESS_MODE_BASELINE" ]]; then
    adb -s "$SERIAL" shell settings put system screen_brightness_mode "$BRIGHTNESS_MODE_BASELINE" >/dev/null 2>&1 || true
  fi
}

cleanup() {
  adb -s "$SERIAL" shell am force-stop "$TEST_PACKAGE" >/dev/null 2>&1 || true
  restore_device_brightness
  adb -s "$SERIAL" uninstall "$TEST_PACKAGE" >/dev/null 2>&1 || true
  adb -s "$SERIAL" shell am start -W -n "$MAIN_ACTIVITY" >/dev/null 2>&1 || true
  rm -rf "$TEST_BUILD"
  rmdir "$DEVICE_LOCK" 2>/dev/null || true
}
trap cleanup EXIT
trap 'exit 130' INT TERM

if [[ ! -f "$ROOT/src/android/build/classes/com/amoah/homehq/app/MainActivity.class" ]]; then
  printf '%s\n' 'Dashboard classes are missing. Run poe build-dashboard first.' >&2
  exit 1
fi
if [[ ! -f "$KEYSTORE" ]]; then
  printf '%s\n' 'The configured HomeHQ signing key is missing.' >&2
  exit 1
fi

rm -rf "$TEST_BUILD"
mkdir -p "$TEST_BUILD/classes" "$TEST_BUILD/gen"
"$BUILD_TOOLS/aapt2" link -o "$TEST_BUILD/base.apk" -I "$ANDROID_JAR" \
  --manifest "$ROOT/tests/android/FrameoVerificationManifest.xml" --java "$TEST_BUILD/gen" \
  --min-sdk-version 23 --target-sdk-version 28 --version-code 1 --version-name 1.0 --debug-mode
javac -nowarn --release 17 \
  -classpath "$ANDROID_JAR:$TEST_BASE_JAR:$TEST_RUNNER_JAR:$ROOT/src/android/build/classes" \
  -d "$TEST_BUILD/classes" \
  "${TEST_SOURCES[@]}"
"$BUILD_TOOLS/d8" --min-api 23 --lib "$ANDROID_JAR" --lib "$TEST_BASE_JAR" \
  --lib "$TEST_RUNNER_JAR" --output "$TEST_BUILD" \
  $(find "$TEST_BUILD/classes" -name '*.class')
(cd "$TEST_BUILD" && zip -qj base.apk classes.dex)
"$BUILD_TOOLS/zipalign" -f 4 "$TEST_BUILD/base.apk" "$TEST_BUILD/aligned.apk"
"$BUILD_TOOLS/apksigner" sign --ks "$KEYSTORE" --ks-pass "pass:$KEYSTORE_PASSWORD" \
  --key-pass "pass:$KEYSTORE_PASSWORD" --ks-key-alias "$KEY_ALIAS" \
  --out "$TEST_APK" "$TEST_BUILD/aligned.apk"

INSTALLED_APK="$(adb -s "$SERIAL" shell pm path com.amoah.homehq | tr -d '\r' | sed -n 's/^package://p' | head -n 1)"
if [[ -z "$INSTALLED_APK" ]]; then
  printf '%s\n' 'HomeHQ is not installed on the selected Frameo.' >&2
  exit 1
fi
adb -s "$SERIAL" pull "$INSTALLED_APK" "$REMOTE_APK" >/dev/null
INSTALLED_CERT="$("$BUILD_TOOLS/apksigner" verify --print-certs "$REMOTE_APK" \
  | sed -n 's/^Signer #1 certificate SHA-256 digest: //p')"
TEST_CERT="$("$BUILD_TOOLS/apksigner" verify --print-certs "$TEST_APK" \
  | sed -n 's/^Signer #1 certificate SHA-256 digest: //p')"
if [[ -z "$INSTALLED_CERT" || "$INSTALLED_CERT" != "$TEST_CERT" ]]; then
  printf '%s\n' 'The verification APK signer does not match the installed HomeHQ signer.' >&2
  exit 1
fi

RAW_BRIGHTNESS_BASELINE="$(adb -s "$SERIAL" shell settings get system screen_brightness | tr -d '\r')"
BRIGHTNESS_MODE_BASELINE="$(adb -s "$SERIAL" shell settings get system screen_brightness_mode | tr -d '\r')"
if [[ ! "$RAW_BRIGHTNESS_BASELINE" =~ ^[0-9]+$ || ! "$BRIGHTNESS_MODE_BASELINE" =~ ^[0-9]+$ ]]; then
  printf '%s\n' 'Could not capture the Frameo brightness baseline.' >&2
  exit 1
fi
printf 'Baseline brightness: raw=%s mode=%s\n' "$RAW_BRIGHTNESS_BASELINE" "$BRIGHTNESS_MODE_BASELINE"
SCHEMA_SHA="$(git -C "$ROOT" show HEAD:src/android/openapi.json | shasum -a 256 | awk '{print $1}')"
INSTALL_OUTPUT="$(adb -s "$SERIAL" install -r "$TEST_APK")"
if ! grep -Fxq 'Success' <<<"$INSTALL_OUTPUT"; then
  printf '%s\n' 'The temporary verification APK did not install.' >&2
  exit 1
fi

set +e
INSTRUMENTATION_STATUS="$(TIMEOUT_SECONDS="$TEST_TIMEOUT_SECONDS" python3 - "$SERIAL" "$TEST_PACKAGE" \
  "$TEST_RUNNER" "$TEST_CLASS" "$SCHEMA_SHA" <<'PY'
import os
import subprocess
import sys

serial, package, runner, test_class, schema_sha = sys.argv[1:]
timeout = float(os.environ["TIMEOUT_SECONDS"])
command = [
    "adb", "-s", serial, "shell", "am", "instrument", "-w", "-r",
    "-e", "schema-sha256", schema_sha,
    "-e", "class", test_class,
    f"{package}/{runner}",
]
phase = os.environ.get("HOMEHQ_AUTH_TEST_PHASE")
if phase:
    command.extend(["-e", "phase", phase])
try:
    result = subprocess.run(command, text=True, capture_output=True, timeout=timeout)
except subprocess.TimeoutExpired:
    print(f"TIMEOUT: authenticated Frameo check exceeded {timeout:g} seconds", file=sys.stderr)
    raise SystemExit(124)
if result.returncode == 0 and __import__("re").search(r"OK \([1-9][0-9]* tests?\)", result.stdout):
    method = os.environ.get("HOMEHQ_AUTH_TEST_METHOD")
    phase = os.environ.get("HOMEHQ_AUTH_TEST_PHASE")
    if phase == "shopping-only":
        print("PASS: isolated Shopping fixture, empty state, hidden timer, and Undo")
    elif method:
        print(f"PASS: {method}")
    else:
        print("PASS: read-only authenticated routes, isolated Shopping behavior, and keyed images")
    raise SystemExit(0)
print("FAIL: authenticated Frameo instrumentation did not pass")
for line in result.stdout.splitlines():
    if line.startswith((
        "INSTRUMENTATION_STATUS: class=",
        "INSTRUMENTATION_STATUS: test=",
        "INSTRUMENTATION_STATUS: numtests=",
        "INSTRUMENTATION_STATUS_CODE:",
        "INSTRUMENTATION_FAILED:",
        "shortMsg=",
        "FAILURES!!!",
        "OK (",
    )):
        print(line)
failure = next((line.split("stack=", 1)[1] for line in result.stdout.splitlines()
                if line.startswith("INSTRUMENTATION_STATUS: stack=")), "")
failure_type = __import__("re").match(r"([A-Za-z_$][A-Za-z0-9_$.]*(?:Exception|Error))", failure)
if failure_type:
    print(f"Failure type: {failure_type.group(1)}")
    if failure_type.group(1) in ("java.lang.RuntimeException", "java.lang.SecurityException") and failure:
        print(f"Failure: {failure[:300].replace(chr(10), ' ')}")
    if failure_type.group(1) in ("java.lang.AssertionError", "junit.framework.AssertionFailedError"):
        message = failure.split(": ", 1)[1] if ": " in failure else ""
        if message:
            print(f"Failure: {message[:300].replace(chr(10), ' ')}")
        safe_messages = {
            "Expected OpenAPI digest was not supplied",
            "Expected OpenAPI digest is invalid",
            "weather returned an unexpected status",
            "calendar returned an unexpected status",
            "photos returned an unexpected status",
            "brightness returned an unexpected status",
            "openapi returned an unexpected status",
            "missingSession returned an unexpected status",
            "wrongSession returned an unexpected status",
            "Served OpenAPI does not match the committed artifact",
            "Photo API returned no image to verify",
            "display returned an unexpected status",
            "display did not return JPEG bytes",
            "thumbnail returned an unexpected status",
            "thumbnail did not return JPEG bytes",
            "encodedKey returned an unexpected status",
            "doubleEncodedKey returned an unexpected status",
            "wrongImageKey returned an unexpected status",
            "missingImageKey returned an unexpected status",
            "sessionAsImageKey returned an unexpected status",
            "Synthetic Store was not created",
            "Synthetic item was not created",
            "Synthetic item Store assignment is incorrect",
            "Synthetic item was not visible in Shopping",
            "Synthetic item cleanup failed",
            "Synthetic Store cleanup failed",
            "HomeHQ did not return to Today after Shopping verification",
            "HomeHQ did not return to Today after To-do verification",
            "WebView script did not finish before timeout",
            "WebView script returned no result",
            "HomeHQ WebView was not created",
            "Dedicated verification WebView was not created",
            "Dedicated verification Activity did not start",
            "Dedicated Shopping verification did not finish",
            "Shopping test did not start with an empty isolated fixture",
            "Shopping Undo did not restore the isolated item",
            "Hidden Shopping timer did not pause and resume",
            "HomeHQ did not remain on Today after Shopping verification",
            "Bundled dashboard did not become ready before timeout",
            "Bundled dashboard readiness check returned malformed data",
            "WebView returned malformed verification data",
            "photoCount result field was missing or invalid",
            "schemaMatches result field was missing or invalid",
            "displayJpeg result field was missing or invalid",
            "thumbnailJpeg result field was missing or invalid",
            "weather result field was missing or invalid",
            "calendar result field was missing or invalid",
            "photos result field was missing or invalid",
            "brightness result field was missing or invalid",
            "openapi result field was missing or invalid",
            "missingSession result field was missing or invalid",
            "wrongSession result field was missing or invalid",
            "display result field was missing or invalid",
            "thumbnail result field was missing or invalid",
            "encodedKey result field was missing or invalid",
            "encodedKeyJpeg result field was missing or invalid",
            "doubleEncodedKey result field was missing or invalid",
            "wrongImageKey result field was missing or invalid",
            "missingImageKey result field was missing or invalid",
            "sessionAsImageKey result field was missing or invalid",
        }
        if message in safe_messages or message.startswith((
            "Synthetic Shopping flow failed at ",
            "Shopping device flow failed at ",
        )):
            print(f"Failure: {message}")
        if message.startswith((
            "Croissants verification timed out at stage ",
            "Croissants verification failed at stage ",
            "Croissants/Whole Foods UI verification failed at stage ",
            "HomeHQ did not return to Today at stage ",
        )) or message in (
            "Whole Foods Store was not persisted in SQLite",
            "Croissants item was not persisted in SQLite",
            "Croissants points to a different Store in SQLite",
            "Unexpected Whole Foods Store name in SQLite",
            "Unexpected Croissants name in SQLite",
        ):
            print(f"Failure: {message}")
raise SystemExit(result.returncode or 1)
PY
)"
INSTRUMENTATION_EXIT=$?
set -e
printf '%s\n' "$INSTRUMENTATION_STATUS"
if [[ $INSTRUMENTATION_EXIT -ne 0 ]]; then
  DEVICE_TEST_RESULT="$INSTRUMENTATION_EXIT"
else
  DEVICE_TEST_RESULT=0
fi

adb -s "$SERIAL" shell am force-stop "$TEST_PACKAGE" >/dev/null 2>&1 || true
adb -s "$SERIAL" uninstall "$TEST_PACKAGE" >/dev/null
PACKAGE_PATH="$(adb -s "$SERIAL" shell pm path "$TEST_PACKAGE" 2>/dev/null | tr -d '\r' || true)"
if [[ -n "$PACKAGE_PATH" ]]; then
  printf '%s\n' 'The temporary verification package was not removed.' >&2
  exit 1
fi
PAGE_DUMP="/data/local/tmp/homehq-auth-verification.xml"
PAGE_VISIBLE=false
if [[ -n "${HOMEHQ_AUTH_TEST_METHOD:-}" ]]; then
  adb -s "$SERIAL" shell am force-stop com.amoah.homehq >/dev/null 2>&1 || true
  adb -s "$SERIAL" shell am start -W -n "$MAIN_ACTIVITY" >/dev/null
fi
for _ in {1..20}; do
  adb -s "$SERIAL" shell uiautomator dump "$PAGE_DUMP" >/dev/null 2>&1 || true
  if adb -s "$SERIAL" shell cat "$PAGE_DUMP" 2>/dev/null | grep -q 'Today at a glance'; then
    PAGE_VISIBLE=true
    break
  fi
  sleep 0.5
done
adb -s "$SERIAL" shell rm -f "$PAGE_DUMP" >/dev/null 2>&1 || true
if [[ "$PAGE_VISIBLE" != true ]]; then
  printf '%s\n' 'HomeHQ did not return to its normal Today dashboard.' >&2
  exit 1
fi
DEBUG_SOCKETS="$(adb -s "$SERIAL" shell cat /proc/net/unix 2>/dev/null || true)"
if [[ -z "$DEBUG_SOCKETS" ]]; then
  printf '%s\n' 'Could not verify the WebView debugging socket state.' >&2
  exit 1
fi
if [[ "$DEBUG_SOCKETS" == *webview_devtools_remote* ]]; then
  printf '%s\n' 'A WebView debugging socket remains active after normal launch.' >&2
  exit 1
fi
printf '%s\n' 'PASS: normal Today launch, WebView debugging off, temporary APK removed'
restore_device_brightness
RESTORED_RAW_BRIGHTNESS="$(adb -s "$SERIAL" shell settings get system screen_brightness | tr -d '\r')"
RESTORED_BRIGHTNESS_MODE="$(adb -s "$SERIAL" shell settings get system screen_brightness_mode | tr -d '\r')"
printf 'Restored brightness: raw=%s mode=%s\n' "$RESTORED_RAW_BRIGHTNESS" "$RESTORED_BRIGHTNESS_MODE"
if [[ "$RESTORED_RAW_BRIGHTNESS" != "$RAW_BRIGHTNESS_BASELINE" || "$RESTORED_BRIGHTNESS_MODE" != "$BRIGHTNESS_MODE_BASELINE" ]]; then
  printf '%s\n' 'The Frameo brightness baseline was not restored.' >&2
  exit 1
fi
if [[ $DEVICE_TEST_RESULT -ne 0 ]]; then
  exit "$DEVICE_TEST_RESULT"
fi

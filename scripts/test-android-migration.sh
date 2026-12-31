#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
ANDROID_HOME="${ANDROID_HOME:-${HOMEHQ_ANDROID_SDK:-/opt/homebrew/share/android-commandlinetools}}"
BUILD_TOOLS="${BUILD_TOOLS:-$ANDROID_HOME/build-tools/36.1.0}"
ANDROID_JAR="$ANDROID_HOME/platforms/android-34/android.jar"
KEYSTORE="${HOMEHQ_KEYSTORE:-$ROOT/.signing/homehq.keystore}"
SERIAL="$(FRAMEO_ADB_SERIAL="${FRAMEO_ADB_SERIAL:-}" "$ROOT/scripts/adb-device.sh")"
TEST_BUILD="$ROOT/src/android/build/migration-test"
TEST_APK="$TEST_BUILD/homehq-migration-test.apk"
TEST_PACKAGE="com.amoah.homehq.migrationtest"
TEST_RUNNER="com.amoah.homehq.test.DatabaseMigrationTest"

cleanup() {
  adb -s "$SERIAL" uninstall "$TEST_PACKAGE" >/dev/null 2>&1 || true
}
trap cleanup EXIT

rm -rf "$TEST_BUILD"
mkdir -p "$TEST_BUILD/classes" "$TEST_BUILD/gen"
"$BUILD_TOOLS/aapt2" link -o "$TEST_BUILD/base.apk" -I "$ANDROID_JAR" \
  --manifest "$ROOT/tests/android/AndroidManifest.xml" --java "$TEST_BUILD/gen" \
  --min-sdk-version 23 --target-sdk-version 28 --version-code 1 --version-name 1.0 --debug-mode
javac -nowarn -source 8 -target 8 \
  -classpath "$ANDROID_JAR:$ROOT/src/android/build/classes" \
  -d "$TEST_BUILD/classes" \
  "$ROOT/src/android/src/com/amoah/homehq/db/HomeHQDatabase.java" \
  "$ROOT/src/android/src/com/amoah/homehq/photos/PhotoPolicy.java" \
  "$ROOT/tests/android/java/com/amoah/homehq/test/DatabaseMigrationTest.java"
"$BUILD_TOOLS/d8" --min-api 23 --lib "$ANDROID_JAR" \
  --output "$TEST_BUILD" \
  $(find "$TEST_BUILD/classes" -name '*.class')
(cd "$TEST_BUILD" && zip -qj base.apk classes.dex)
"$BUILD_TOOLS/zipalign" -f 4 "$TEST_BUILD/base.apk" "$TEST_BUILD/aligned.apk"
"$BUILD_TOOLS/apksigner" sign --ks "$KEYSTORE" --ks-pass pass:android --key-pass pass:android \
  --out "$TEST_APK" "$TEST_BUILD/aligned.apk"

adb -s "$SERIAL" install -r "$TEST_APK"
INSTRUMENTATION_OUTPUT="$(adb -s "$SERIAL" shell am instrument -w "$TEST_PACKAGE/$TEST_RUNNER")"
printf '%s\n' "$INSTRUMENTATION_OUTPUT"
if ! grep -Fq 'PASS: isolated Android database migration checks' <<<"$INSTRUMENTATION_OUTPUT"; then
  printf '%s\n' 'Migration instrumentation did not report PASS.' >&2
  exit 1
fi
if grep -Eq 'shortMsg=|FAIL:' <<<"$INSTRUMENTATION_OUTPUT"; then
  printf '%s\n' 'Migration instrumentation reported a failure.' >&2
  exit 1
fi

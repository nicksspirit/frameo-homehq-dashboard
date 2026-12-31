#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SERIAL="$(FRAMEO_ADB_SERIAL="${FRAMEO_ADB_SERIAL:-}" "$ROOT/scripts/adb-device.sh")"
TEST_CLASS="com.amoah.homehq.test.FrameoCroissantsOwnerEntryTest"

run_verification() {
  env HOMEHQ_AUTH_TEST_CLASS="$TEST_CLASS" HOMEHQ_AUTH_TEST_METHOD="$1" \
    bash "$ROOT/scripts/test-android-authenticated.sh"
}

run_verification testExistingCroissantsEntryBeforeRestart
adb -s "$SERIAL" shell am force-stop com.amoah.homehq >/dev/null
adb -s "$SERIAL" shell am start -W -n com.amoah.homehq/.MainActivity >/dev/null
run_verification testExistingCroissantsEntryAfterRestart

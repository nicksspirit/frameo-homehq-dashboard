#!/usr/bin/env bash
set -euo pipefail
sdk="${ANDROID_HOME:-${HOMEHQ_ANDROID_SDK:-/opt/homebrew/share/android-commandlinetools}}"
deps=src/android/.deps
mkdir -p "$deps"
# Keep Android APIs on the editor classpath while the JDK supplies Java and XML APIs.
zip -q -b "$deps" -U "$sdk/platforms/android-34/android.jar" --out "$deps/android-34-jdtls.jar" \
  'android/*' 'androidx/*' 'dalvik/*' 'javax/microedition/*' 'org/json/*' 'org/xmlpull/*' 'org/apache/*'

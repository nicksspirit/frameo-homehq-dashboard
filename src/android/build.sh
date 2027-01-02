#!/usr/bin/env bash
# Builds src/android/build/homehq.apk without Gradle. Needs JDK 17 + Android build-tools 36.1 + platform 34:
#   brew install --cask android-commandlinetools
#   sdkmanager --sdk_root=$ANDROID_HOME "build-tools;36.1.0" "platforms;android-34"
# Ubuntu 24.04 (multiverse), with ANDROID_HOME=/usr/lib/android-sdk:
#   sudo apt install openjdk-17-jdk-headless zip google-android-build-tools-36.0.0-installer \
#     google-android-platform-34-installer
# Install on the tablet: adb install -r src/android/build/homehq.apk
# Optional: DASHBOARD_SITE=<dir> bundles a static site, served at http://127.0.0.1:8765/ (README).
set -euo pipefail
umask 077
cd "$(dirname "$0")"

ANDROID_HOME="${ANDROID_HOME:-${HOMEHQ_ANDROID_SDK:-/opt/homebrew/share/android-commandlinetools}}"
# d8 from build-tools 34 crashes (NullPointerException) on classes from some newer JDKs; then
# point BUILD_TOOLS at a newer version, e.g. BUILD_TOOLS=$ANDROID_HOME/build-tools/36.1.0
BT="${BUILD_TOOLS:-$ANDROID_HOME/build-tools/36.1.0}"
JAR="$ANDROID_HOME/platforms/android-34/android.jar"
KS="${HOMEHQ_KEYSTORE:-$HOME/.android/debug.keystore}"
VERSION_NAME="$(sed -n 's/^versionName=//p' version.properties)"
VERSION_CODE="$(sed -n 's/^versionCode=//p' version.properties)"
DEPS=(.deps/biweekly-0.6.8.jar .deps/vinnie-2.0.2.jar)
bash ../../scripts/fetch-calendar-deps.sh

rm -rf build && mkdir -p build/gen build/classes

mkdir -p build/assets/licenses
cp openapi.json build/assets/openapi.json
for license in biweekly commons-codec google-rfc-2445; do
  unzip -p "${DEPS[0]}" "biweekly/$license.license" > "build/assets/licenses/$license.txt"
done
unzip -p "${DEPS[1]}" LICENSES > build/assets/licenses/vinnie.txt
python3 ../../scripts/stage-calendar-source.py ../../.env build/assets/provisioning/calendar-url
python3 ../../scripts/stage-scripture.py ../scripture/passages.v1.json build/assets/scripture/passages.v1.json
python3 ../../scripts/stage-photos.py "${HOMEHQ_PHOTO_SOURCE:-../../data/Photos-1-001}" build/assets/photos
cp "${DEPS[0]}" build/biweekly-text.jar
# The calendar uses the text reader. Removing the JSON adapters avoids optional Jackson dependencies.
zip -qd build/biweekly-text.jar 'biweekly/io/json/*'
if [ -n "${DASHBOARD_SITE:-}" ]; then
  [ -f "$DASHBOARD_SITE/index.html" ] || { echo "DASHBOARD_SITE has no index.html: $DASHBOARD_SITE" >&2; exit 1; }
  mkdir -p build/assets/site
  cp -R "$DASHBOARD_SITE"/. build/assets/site/
  python3 -c 'import json, pathlib; package = json.loads(pathlib.Path("../web/package.json").read_text()); pathlib.Path("build/assets/site/version.txt").write_text(package["version"] + "\n")'
  echo "Bundling $DASHBOARD_SITE as http://127.0.0.1:8765/"
fi

"$BT/aapt2" compile --dir res -o build/res.zip
# Target 28: Android 15 refuses to install below 24, and Android 14+ warns below 28 on the first
# launch. Targets of 30 and up need manifest changes (package visibility, exported), so stay at 28.
"$BT/aapt2" link -o build/base.apk -I "$JAR" --manifest AndroidManifest.xml -A build/assets build/res.zip \
  --java build/gen --min-sdk-version 23 --target-sdk-version 28 --version-code "$VERSION_CODE" --version-name "$VERSION_NAME"

JAVA_SOURCES=()
while IFS= read -r -d '' source; do JAVA_SOURCES+=("$source"); done < <(find src -name '*.java' -print0)
javac -nowarn --release 17 -classpath "$JAR:${DEPS[0]}:${DEPS[1]}" -d build/classes \
  "${JAVA_SOURCES[@]}" build/gen/com/amoah/homehq/R.java
python3 ../../scripts/check-android-api23.py --classes build/classes

"$BT/d8" --min-api 23 --lib "$JAR" --output build build/biweekly-text.jar "${DEPS[1]}" $(find build/classes -name '*.class')
DEX_ARGS=()
while IFS= read -r -d '' dex; do DEX_ARGS+=(--dex "$dex"); done \
  < <(find build -maxdepth 1 -name 'classes*.dex' -print0)
python3 ../../scripts/check-android-api23.py --classes build/classes --dexdump "$BT/dexdump" \
  "${DEX_ARGS[@]}"
unzip -q "${DEPS[0]}" 'biweekly/*.properties' -d build/java-resources
(cd build && zip -qj base.apk classes*.dex)
(cd build/java-resources && zip -q ../base.apk biweekly/*.properties)
"$BT/zipalign" -f 4 build/base.apk build/aligned.apk

if [ ! -f "$KS" ]; then
  mkdir -p "$(dirname "$KS")"
  keytool -genkeypair -keystore "$KS" -storepass android -keypass android -alias androiddebugkey \
    -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug,O=Android,C=US" >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks "$KS" --ks-pass pass:android --key-pass pass:android --out build/homehq.apk build/aligned.apk
echo "Built src/android/build/homehq.apk"

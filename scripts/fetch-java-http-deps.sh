#!/usr/bin/env bash
set -euo pipefail

dependencies="$(cd "$(dirname "$0")/../src/android" && pwd)/.deps"
mkdir -p "$dependencies"
artifact="org/json/json/20240303/json-20240303.jar"
checksum="3cf6cd6892e32e2b4c1c39e0f52f5248a2f5b37646fdfbb79a66b46b618414ed"
target="$dependencies/json-20240303.jar"

if [ -f "$target" ] && printf '%s  %s\n' "$checksum" "$target" | shasum -a 256 -c --status; then
  exit 0
fi

download="$(mktemp "$dependencies/.download.XXXXXX")"
if curl --fail --silent --show-error --location --max-time 60 \
  "https://repo.maven.apache.org/maven2/$artifact" --output "$download" &&
  printf '%s  %s\n' "$checksum" "$download" | shasum -a 256 -c --status; then
  mv "$download" "$target"
else
  rm -f "$download"
  printf 'Could not verify %s\n' "$artifact" >&2
  exit 1
fi

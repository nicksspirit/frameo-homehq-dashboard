#!/usr/bin/env bash
set -euo pipefail

dependencies="$(cd "$(dirname "$0")/../src/android" && pwd)/.deps"
mkdir -p "$dependencies"

fetch() {
  local artifact="$1"
  local checksum="$2"
  local target="$dependencies/$(basename "$artifact")"
  if [ -f "$target" ] && printf '%s  %s\n' "$checksum" "$target" | shasum -a 256 -c --status; then
    return
  fi

  local download
  download="$(mktemp "$dependencies/.download.XXXXXX")"
  if curl --fail --silent --show-error --location --max-time 60 \
    "https://repo.maven.apache.org/maven2/$artifact" --output "$download" &&
    printf '%s  %s\n' "$checksum" "$download" | shasum -a 256 -c --status; then
    mv "$download" "$target"
  else
    rm -f "$download"
    printf 'Could not verify %s\n' "$artifact" >&2
    return 1
  fi
}

fetch net/sf/biweekly/biweekly/0.6.8/biweekly-0.6.8.jar \
  4077af25a5f932a609fe6a369082c3c383189e8a73b111bcdb3b1e03da635ffb
fetch com/github/mangstadt/vinnie/2.0.2/vinnie-2.0.2.jar \
  f75c47679f85d8bb2a8508338c77fbe4d75520e551c3b93fde5cf93f7c5e59c4

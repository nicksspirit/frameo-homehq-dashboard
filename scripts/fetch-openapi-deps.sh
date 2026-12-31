#!/usr/bin/env bash
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
dependencies="$root/src/android/.deps/openapi"
mkdir -p "$dependencies"
classpath=""

while IFS='|' read -r group artifact version checksum; do
  [ -n "$group" ] || continue
  target="$dependencies/$artifact-$version.jar"
  if [ ! -f "$target" ] || ! printf '%s  %s\n' "$checksum" "$target" | shasum -a 256 -c --status; then
    download="$(mktemp "$dependencies/.download.XXXXXX")"
    path="${group//.//}/$artifact/$version/$artifact-$version.jar"
    if curl --fail --silent --show-error --location --max-time 60 \
        "https://repo.maven.apache.org/maven2/$path" --output "$download" &&
        printf '%s  %s\n' "$checksum" "$download" | shasum -a 256 -c --status; then
      mv "$download" "$target"
    else
      rm -f "$download"
      printf 'Could not verify %s:%s:%s\n' "$group" "$artifact" "$version" >&2
      exit 1
    fi
  fi
  if [ -n "$classpath" ]; then classpath="$classpath:"; fi
  classpath="$classpath$target"
done < "$root/tools/openapi/dependencies.lock"

printf '%s\n' "$classpath" > "$dependencies/classpath"

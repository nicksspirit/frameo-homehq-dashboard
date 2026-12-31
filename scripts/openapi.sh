#!/usr/bin/env bash
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
mode="${1:-check}"
case "$mode" in
  generate|check) ;;
  *) printf 'Usage: %s [generate|check]\n' "$0" >&2; exit 2 ;;
esac

bash "$root/scripts/fetch-openapi-deps.sh"
dependencies="$root/src/android/.deps/openapi"
classpath="$(cat "$dependencies/classpath")"
classes="$(mktemp -d "${TMPDIR:-/tmp}/homehq-openapi-classes.XXXXXX")"
generated="$(mktemp "${TMPDIR:-/tmp}/homehq-openapi.XXXXXX")"
trap 'rm -rf "$classes"; rm -f "$generated"' EXIT

javac --release 17 -classpath "$classpath" -d "$classes" \
  "$root/src/android/src/com/amoah/homehq/core/Result.java" \
  "$root/src/android/src/com/amoah/homehq/http/DashboardRouteCatalog.java" \
  "$root/tools/openapi/OpenApiGenerator.java" \
  "$root/tools/openapi/OpenApiResponseValidator.java"
java -classpath "$classes:$classpath" com.amoah.homehq.http.OpenApiGenerator > "$generated"
java -classpath "$classes:$classpath" com.amoah.homehq.http.OpenApiGenerator --validate "$generated"

document="$root/src/android/openapi.json"
if [ "$mode" = generate ]; then
  cp "$generated" "$document"
  printf 'Generated and validated %s\n' "$document"
else
  java -classpath "$classes:$classpath" com.amoah.homehq.http.OpenApiGenerator --validate "$document"
  if ! cmp -s "$generated" "$document"; then
    printf 'OpenAPI document is stale. Run poe openapi.\n' >&2
    exit 1
  fi
  printf 'OpenAPI document is valid and current.\n'
fi

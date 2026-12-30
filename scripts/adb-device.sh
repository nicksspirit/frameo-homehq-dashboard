#!/usr/bin/env bash
set -euo pipefail

if [[ -n ${FRAMEO_ADB_SERIAL:-} ]]; then
  printf '%s\n' "$FRAMEO_ADB_SERIAL"
  exit 0
fi

devices="$(adb devices | awk 'NR > 1 && $2 == "device" { print $1 }')"
count="$(printf '%s\n' "$devices" | awk 'NF { count++ } END { print count + 0 }')"
if [[ $count -eq 1 ]]; then
  printf '%s\n' "$devices"
  exit 0
fi

if [[ $count -eq 0 ]]; then
  printf '%s\n' 'No connected ADB device found.' >&2
else
  printf '%s\n' 'More than one ADB device is connected. Set FRAMEO_ADB_SERIAL.' >&2
fi
exit 1

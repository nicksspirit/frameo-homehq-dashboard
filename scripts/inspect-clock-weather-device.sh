#!/usr/bin/env bash
set -euo pipefail

serial="$(scripts/adb-device.sh)"
adb -s "$serial" shell 'date; settings get global auto_time; settings get global auto_time_zone; settings get system time_12_24; settings get secure location_mode; settings get secure location_providers_allowed; getprop persist.sys.timezone; getprop ro.build.version.release; getprop ro.build.version.sdk; dumpsys package com.amoah.homehq | grep -E "WRITE_SECURE_SETTINGS|ACCESS_(COARSE|FINE)_LOCATION|granted=true"; dumpsys connectivity | grep -E "Active default network|state: CONNECTED|VALIDATED"'

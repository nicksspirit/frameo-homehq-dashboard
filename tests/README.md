# HomeHQ tests

- Run `poe test` for the host Java HTTP, integration, and browser suites. Install the dashboard dependencies with `poe install`. Java core and Clock policy tests compile on a plain JVM. The browser suite uses Chrome or Chromium. Set `CHROME_PATH` if the suite cannot find the browser.
- Run `poe test-java-core` for the plain-JVM Java core suite. `poe test` includes this suite.
- Run `poe test-photo-upload-ui` for the phone review and send flow, and `poe test-photo-upload-http` for the temporary upload listener. Both suites use synthetic files. The browser suite uses Playwright with Chrome or Chromium and accepts `CHROME_PATH`.
- Run `poe test-java-http-query-decoding` to verify the approved one-time percent-decoding behavior. These cases now pass and preserve literal `+`.
- Run `poe openapi` to regenerate and validate `src/android/openapi.json` from the Java route catalog. Run `poe openapi-check` to reject an invalid or stale document.
- The Java HTTP suite compares generated operations with the server's route catalog, checks authenticated `/openapi.json` bytes, and validates response bodies against the matching operation, status, and media type with the pinned host-only JSON Schema 2020-12 validator.
- `poe build-dashboard` runs `poe openapi-check` and packages the committed schema. Swagger Core and Swagger Parser are pinned, checksum-verified host tools and are excluded from the APK.
- Run `poe test-android-device` with HomeHQ installed on the connected Frameo. It builds the dashboard, runs isolated database migration checks, installs a temporary same-signer instrumentation APK, and checks authenticated routes inside the bundled WebView. It does not replace the installed HomeHQ APK. The schema check fails if the installed app does not serve the committed `openapi.json`. The token and photo keys stay in the WebView and are never written to test output. The harness removes its APK and returns HomeHQ to Today. If ADB lists multiple devices, set `FRAMEO_ADB_SERIAL`.
- Run `poe test-android-authenticated` to run only the authenticated WebView checks. Set `HOMEHQ_TEST_LIVE_WEATHER=1` to include the live Open-Meteo endpoint checks.
- `poe build-dashboard` and `poe install-dashboard` run the APK smoke suite before the package is ready to use. The suite compares the packaged photos with the source photos.
- Run `bash scripts/inspect-clock-weather-device.sh` from the repository root to record the current Frameo settings for manual acceptance.

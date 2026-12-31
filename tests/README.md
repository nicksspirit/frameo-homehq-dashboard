# HomeHQ tests

- Run `poe test` for local integration and browser tests. Install the dashboard dependencies with `poe install`. The clock test uses a JDK and the Android 34 SDK. The browser suite uses Chrome or Chromium. Set `CHROME_PATH` if the suite cannot find the browser.
- `poe test` includes the host black-box Java HTTP contract suite. Run `poe test-java-http-query-decoding` to view the separate expected failures for the approved query-decoding change. Do not include those cases in `poe test` until the query behavior changes.
- Run `poe test-android-device` with HomeHQ installed on the connected Frameo. If ADB lists multiple devices, set `FRAMEO_ADB_SERIAL`. The navigation tests use the 1280 × 800 Frameo layout and leave HomeHQ open.
- Set `HOMEHQ_SESSION_TOKEN` to include the authenticated weather API test. The database smoke test requires a debuggable HomeHQ build. Set `HOMEHQ_TEST_LIVE_WEATHER=1` to include the live Open-Meteo endpoint checks from the host.
- `poe build-dashboard` and `poe install-dashboard` run the APK smoke suite before the package is ready to use. The suite compares the packaged photos with the source photos.
- Run `bash scripts/inspect-clock-weather-device.sh` from the repository root to record the current Frameo settings for manual acceptance.

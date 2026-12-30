# Release versioning

HomeHQ uses Semantic Versioning for its Android app and web UI. The components have independent versions because they can change at different rates.

| Component | Version source | Current beta |
| --- | --- | --- |
| Android app | `src/android/version.properties` | `0.1.0-beta.1` |
| Web UI | `src/web/package.json` | `0.1.0-beta.1` |

The Android `versionCode` is an increasing integer. Set it to a value greater than the previous Android package for every build that must install as an update. The APK version name is the Android app SemVer value.

When the dashboard is bundled into an APK, the build writes the web UI version to `assets/site/version.txt`. This records which web UI version the APK contains.

Use prerelease identifiers such as `0.1.0-beta.1` during beta development. Increment the prerelease number for another beta of the same version. Use `1.0.0` for the first stable release. After `1.0.0`, follow SemVer: increment the patch number for compatible fixes, the minor number for compatible features, and the major number for incompatible changes.

Do not track local family photos, `.env`, signing keys, local agent skills, Android build output, fetched Android dependencies, web dependencies, generated web output, or the archived web workspace in Git. Track source files, documentation, scripts, tests, and dependency lockfiles.

## Git baseline

The initial source baseline is commit `711549a` on `main`. `.scratch/` is local issue tracking and is not part of the baseline or later Git commits. Record durable decisions and requirements in the appropriate `docs/` file.

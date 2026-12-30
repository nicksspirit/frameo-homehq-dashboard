# Release versioning

HomeHQ has independently versioned Android and web UI components. The APK bundles a specific web UI version, so the component versions can differ.

`poe version-check` is the authoritative version check. `poe build` runs it before it builds the web UI. `poe build-dashboard` uses `poe build` before it packages the APK.

The first stable release of each component is `1.0.0`. The check enforces valid SemVer, synchronized web package and lockfile versions, forward-only component versions, and a non-decreasing Android `versionCode` that increases when the Android version changes.

## Release tags

Use annotated Git tags to mark important component releases. Name tags `android/v<semver>` and `webui/v<semver>` so each tag identifies its component version.

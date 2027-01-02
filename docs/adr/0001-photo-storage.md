# Photo metadata and local files

Status: Accepted

## Context

HomeHQ runs on an Android photo frame. The dashboard must show owner-provided photos after installation and restart. The design must prevent duplicate provisioned photos, preserve photo metadata, and avoid storing large image files in SQLite.

## Decision

- Store photo metadata in the native Android SQLite database `homehq.db`.
- Use a SHA-256 checksum as the stable ID for each provisioned photo. A repeated installation must not add duplicate records or reset favourites.
- Store provisioned originals in shared `Pictures/HomeHQ/Default`. Keep display images and thumbnails in app-private storage. Store image bytes outside SQLite.
- Provision the initial photo library from the project photo directory during the APK build. Do not use automatic cloud transfer or direct access to the Frameo photo library.
- Show provisioned HomeHQ photos and HomeHQ uploads in Gallery. Count only HomeHQ uploads toward the limit of 50 uploads.
- Persist up to 10 favourites across restarts. Owners may delete any photo managed by HomeHQ.
- Serve display and thumbnail images through the loopback server. Use a separate, temporary image access token. Do not use the dashboard session token as the image token.
- Move existing originals after the frame grants Pictures access. Preserve the existing photo IDs and metadata. When a user deletes a provisioned photo, remove its files and record the deletion so that the app skips the photo on restart.
- Apply every later database schema change through a schema migration.

## Consequences

- A backup of `homehq.db` does not contain the photo files.
- Photo provisioning must remain idempotent and must preserve the existing favourite state.
- Photo display does not expose the private photo directory or the dashboard session token.
- Image storage and metadata changes require coordinated tests for both the database and the file system.

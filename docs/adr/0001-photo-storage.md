# Photo metadata and local files

Status: Accepted

- Store photo metadata in the native Android SQLite database `homehq.db`.
- Use a SHA-256 checksum as the ID for provisioned photos. A repeated installation does not add duplicate records or reset favourites.
- Keep originals, display images, and thumbnails in app-private files. Keep image bytes out of SQLite.
- Provision the initial library from the project photo directory through the APK build. No automatic cloud transfer or Frameo library access.
- Display images through the loopback server with a separate, temporary image access token.
- Phone upload, shared Pictures storage, and Gallery deletion are separate work. This decision does not change the shared-storage requirement for that feature.
- Later features that use the database must add a schema migration.

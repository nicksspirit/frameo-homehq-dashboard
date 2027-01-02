# Phone photo upload

Status: Accepted

## Context

The owner must be able to send photos from a phone on the same Wi-Fi. The dashboard, existing photos, and device controls are private to the frame. Android 8.1 on the target Frameo supports writes to shared Pictures with storage access.

## Decision

- Start one temporary listener on the active Wi-Fi IPv4 address when the owner opens the upload panel. Keep the authenticated dashboard on loopback. The frame can start or replace, read, and close the upload session through `/api/photos/upload-session`. Close the listener when the owner exits upload, when the Wi-Fi network or address changes, or after 10 minutes.
- Keep the upload panel visible while its code is active. Resume the normal idle timer after expiry or dismissal. The owner can still leave Photos or start the screensaver manually.
- Use a separate random token in the QR URL. The phone listener serves only the upload page, its two assets, status, and batch submission. The route catalog records these paths separately from the dashboard OpenAPI document. Do not log upload tokens.
- Require the token on `GET /upload`, `GET /upload/status`, and `POST /upload/batch`. Status returns the frame's `remainingSeconds`. A batch uses the `photos` multipart field for each file and a 32-character hexadecimal `X-HomeHQ-Batch-Id` header. Success returns `savedNames` in queue order. An error returns a display message in `error` and, when applicable, a zero-based `fileIndex`. Keep the saved result for a retry with the same ID and session.
- Stream one batch at a time. Accept one to 10 JPEG or PNG images, with up to 20 MiB per image. Validate the full batch and check the 50-upload capacity before publication. Count HomeHQ uploads only; provisioned photos do not count. Recheck the session when the database transaction commits.
- Write original bytes with unique receipt-time filenames to shared `Pictures/HomeHQ/Uploads`. Keep display copies and thumbnails private. Record the upload source and file reference in SQLite. Use a recovery record to remove incomplete upload files.
- Update the photo library revision after publication. The frame uses the revision to refresh Gallery and the slideshow. Gallery deletion removes the uploaded original and private previews. Use a recovery record for an interrupted deletion. The provisioned-photo rules are in [Photo metadata and local files](0001-photo-storage.md).

## Consequences

- The frame and phone need to use the same Wi-Fi. The temporary phone surface uses local HTTP and grants upload access to anyone who has the current link.
- Use the Android storage permission flow on legacy devices. If access is unavailable, the frame returns instructions and keeps the listener closed.
- Verify both the phone browser and the Android storage path with synthetic files. The production device check includes Safari on an iPhone and Chrome on an Android phone.

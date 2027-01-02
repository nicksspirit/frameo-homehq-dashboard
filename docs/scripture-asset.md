# Scripture asset

The read-only Scripture collection is in `src/scripture/passages.v1.json`. Each APK build validates this file and copies its exact UTF-8 bytes to `assets/scripture/passages.v1.json`. The asset is outside the dashboard site.

## Format

The root object requires `schemaVersion`, `collectionVersion`, and `passages`. No other fields are allowed.

- `schemaVersion` must be the integer `1`. A format change requires a new schema version and matching build and runtime support.
- `collectionVersion` is a nonblank string of at most 64 characters. Increase it when the collection changes.
- `passages` is an ordered array of 1 to 10,000 objects. The entire UTF-8 file must be at most 8 MiB.
- Each passage requires `id`, `reference`, `translation`, and `text`. No other fields are allowed.
- `id` must match `scripture-[0-9]{3,6}` and be unique. Keep the ID when correcting a passage.
- `reference` must be nonblank and at most 120 characters. The reference and translation pair must be unique.
- `translation` must match `[A-Z0-9]{2,12}`.
- `text` must be nonblank and at most 4,000 characters.

The original 54 passages retain their source order and IDs. Weekly selection uses the ordered collection as its input. Changes to the collection can change the weekly sequence. Before publishing a new collection version, implement and test the migration rules in [Scripture API](adr/0008-scripture-api.md) to preserve the active week.

## Add a passage and rebuild

- Append an object with an unused ID, its reference, translation, and text. Preserve existing IDs and order.
- Increase `collectionVersion`. Review the source and the weekly selection impact.
- Run `poe test` to check the source and `poe build-dashboard` to rebuild and check the APK.
- Run `poe test-package` to check the packaged bytes again.

The build stops if the source is missing or invalid. It does not require a database migration.

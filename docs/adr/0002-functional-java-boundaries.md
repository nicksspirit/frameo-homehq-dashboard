# Separate functional cores from Android shells

Status: Accepted

## Context

The HomeHQ Android app combines business decisions, state transitions, and Android I/O. The app must keep these behaviors while the Java source moves into vertical slices:

- Java 17 source compatibility.
- Android API 23 runtime compatibility.
- Stable HTTP paths, methods, authentication, headers, and response shapes.
- No loss of photos, favourites, deletion records, Weather Snapshot state, or Frame Location.

## Decision

Use Functional Core, Imperative Shell for all Android Java source.

- Pure cores own parsing decisions, state transitions, view models, and reconciliation plans.
- Android activities, services, repositories, and HTTP handlers translate I/O into typed inputs and execute the returned plans.
- Refactor by vertical feature slices. Each slice must keep the app usable.

### Core and shell boundaries

- Pure cores must not depend on Android, the operating system, I/O, the ambient clock, or the ambient timezone.
- Pure cores use immutable Java values, enums, and typed outcomes. Java records may represent immutable values; compile them with Java 17 and rely on D8 record desugaring for API 23.
- Test each pure core on a plain JVM without mocks or an emulator.
- Keep JSON, SQL, cursors, HTTP query strings, and provider responses at shell boundaries.
- Decode each HTTP query value once before feature code receives the value.
- Use `core` for shared pure values and utilities.
- Use `http` for transport, request parsing, routing, authentication, and response generation.
- Use feature packages for Calendar, Weather, Photos, and Settings.
- Use `app` for Android composition and lifecycle.

### Lifecycle

- Constructors must validate and assign dependencies only. Constructors must not start work.
- Put socket, database, file, and worker startup in guarded `start()` methods.
- Resource owners must implement `AutoCloseable`.
- Shutdown must stop new work, finish or cancel owned work, and close owned resources.

### Contract

- Preserve the existing HTTP behavior. The only approved behavior change is one-time percent-decoding of query values at HTTP ingress.
- Preserve literal `+`, the last duplicate query value, empty values, and ignored bare keys.
- Do not add an API version prefix, request-body migration, or error-envelope cleanup during this refactor.
- Do not add an OpenAPI library or another build-time library to the Android runtime.

### Persistence

- Each feature has one primary persistence mechanism.
- Keep Calendar snapshots and scheduling state in `AtomicFile`.
- Keep Photos, favourites, deletion records, Weather Snapshot state, and Frame Location in `homehq.db`.
- Move photo deletion records from `SharedPreferences` with a non-destructive migration.
- Keep schema creation and migration in `SQLiteOpenHelper.onCreate` and `onUpgrade`. Do not change schema in `onOpen`.

### Photo storage

- Store photo metadata in `homehq.db`.
- Use a SHA-256 checksum as the stable photo ID. Repeated provisioning must not add duplicates or reset favourites.
- Store original images, display images, and thumbnails in app-private files. Keep image bytes outside SQLite.
- Provision bundled photos during the APK build. Do not access the Frameo library or transfer photos from a cloud service.
- Serve images with a separate, temporary image access token. Do not reuse the dashboard session token.
- Apply later schema changes through a database migration.

## Consequences

- Start the refactor with host black-box HTTP tests. The device suite does not protect the complete HTTP contract.
- Move through HTTP and shared types, individual feature repositories, and then `MainActivity` policies.
- Run host, package, and applicable Frameo checks for each slice.
- Use `poe test-java-core` and `poe test-java-http` for focused host suites.
- Use `poe test-android-device` for device integration checks.
- Include the host suites and the existing browser and integration tests in `poe test`.
- Compile Android Java with `--release 17` and keep Android API 23 compatibility checks in the build for every slice. D8 must run with `--min-api 23`; generated DEX must not reference `java.lang.Record` or any Java library API newer than API 23.

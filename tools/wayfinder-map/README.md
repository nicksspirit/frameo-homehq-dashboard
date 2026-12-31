# Wayfinder field map

Run `poe wayfinder-map` to open a local visual for the maps in `.scratch/`.

The server binds to `127.0.0.1` and reads the tracker files on each poll. The interface updates when a map, ticket, status, dependency, or body changes. The browser polls every 2.5 seconds.

## Routes

- `/` serves the interface.
- `/api/wayfinder` returns the current maps and tickets.
- `/health` returns a plain health check.

The server rejects unknown paths and state changing requests. It is a local planning view and is not part of the HomeHQ APK.

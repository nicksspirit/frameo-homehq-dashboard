# Generate OpenAPI from the Java route catalog

Status: Accepted

## Context

The HomeHQ loopback server has API routes, query inputs, authentication rules, response schemas, and error behavior. A separate hand-written API document can disagree with the server. The server must retain its small Android runtime and must not load documentation tooling in the APK.

## Decision

Use one Java route catalog as the source of truth for server dispatch and API documentation. Each route must declare:

- HTTP method and path.
- Query parameters.
- Handler.
- Success and error response schemas.
- Security requirements.

### Generation and validation

- Generate a deterministic OpenAPI 3.1 document at `src/android/openapi.json`.
- Use Swagger Core 2.2.x for OpenAPI model construction and JSON serialization.
- Use Swagger Parser 2.1.x for parsing and validation.
- Record exact dependency versions and checksums in the dependency-fetching script.
- Use Swagger Core and Swagger Parser as pinned host-side build tools only.
- Do not compile or package Swagger Core or Swagger Parser in the APK.
- Run `poe openapi` to generate, write, and validate the document.
- Run `poe openapi-check` to validate the document and fail when regeneration differs from the committed file.
- Run the freshness check in `poe build-dashboard` and package the committed document in the APK.

### Served contract

- Serve the packaged document at `GET /openapi.json`.
- Apply the same session authentication and origin checks to `GET /openapi.json` as the `/api/` routes.
- Use the canonical loopback origin `http://127.0.0.1:8765` and the canonical host `127.0.0.1:8765`.
- Require the `X-Home-HQ-Session` header for protected dashboard operations.
- Describe the 13 existing JSON operations:
  - `GET /api/weather`
  - `POST /api/weather/refresh`
  - `POST /api/weather/unit`
  - `POST /api/weather/location/automatic`
  - `GET /api/weather/places`
  - `POST /api/weather/location/select`
  - `GET /api/calendar`
  - `POST /api/calendar/refresh`
  - `GET /api/photos`
  - `POST /api/photos/favourite`
  - `POST /api/photos/delete`
  - `GET /api/settings/brightness`
  - `POST /api/settings/action`
- Describe keyed photo downloads for `display.jpg` and `thumb.jpg`. Photo downloads use a separate image access token, not the dashboard session token.
- Exclude static HTML, JavaScript, CSS, and icon assets from the API schema.
- Document the current contract, including empty HTTP error bodies and successful JSON responses that contain `actionError` or `error`.
- Permit only one intentional behavior correction during this work: percent-decode each HTTP query value once at HTTP ingress. Preserve literal `+`.
- Require an explicit owner decision for later contract changes.

## Alternatives considered

- A hand-written document or generator avoids host dependencies but duplicates routing and schema rules.
- An annotation-scanning web framework adds an Android runtime dependency and replaces a working server.

The route catalog with host-only Swagger tooling preserves the small server and makes schema drift a build failure.

## Consequences

- The route catalog must drive dispatch and documentation together.
- Host tests must compare server operations with the route catalog.
- Representative success and error responses must validate against the generated schemas.
- A stale or invalid OpenAPI document must fail the build.
- The APK contains the generated document and no Swagger tooling.

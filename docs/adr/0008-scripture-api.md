# Serve weekly Scripture from the bundled collection

Status: Accepted

## Context

The dashboard previously selected a weekly passage from a frontend collection. Both dashboard views need the same selection, and the frame needs to serve the collection without internet access.

## Decision

The loopback server reads and validates the private APK asset described in [Scripture asset](../scripture-asset.md). The server keeps the validated collection in memory for its lifetime. The server does not expose the asset as a static file.

- `GET /api/scripture` lists passages in source order. The optional decimal `offset` defaults to 0. The optional decimal `limit` defaults to 20 and must be from 1 through 100. Each value accepts up to nine digits. An offset at or beyond the end returns an empty list.
- The list response contains `collectionVersion`, `total`, `offset`, `limit`, `nextOffset` and `passages`. The server sets `nextOffset` to null at the end.
- `GET /api/scripture/weekly` returns `collectionVersion`, `weekStart` and `passage`. The frame's local calendar determines the Monday date. All days in that week return the same passage.
- Each passage contains `id`, `reference`, `translation` and `text`.
- Both routes require the existing dashboard session and origin checks. Invalid query parameters return HTTP 400 with `error.code` set to `invalid_query`. A missing or invalid collection returns HTTP 500 with `error.code` set to `scripture_unavailable`. Both JSON errors include `error.message`. Authorization and transport errors retain the existing empty response behavior.

## Weekly selection and revisions

Version 1 uses the original seeded shuffle of the 54 source entries and the number of local calendar weeks since the Monday before the Unix epoch. The unchanged collection repeats every 54 weeks. The Java policy accepts an explicit instant and timezone so tests can verify local midnight, daylight saving changes and dates across year boundaries.

The first revised collection must include a migration rule before release. Preserve the active week's passage by retaining its stable ID and the previous selection at the revision's activation week. Append new passages to the future rotation at a documented transition. Preserve existing IDs and record the activation rule with the collection version. Test the previous and new versions across the transition and after restart. A changed collection can change later selections and cannot promise indefinite non-repetition.

## Consequences

The server is the single source of weekly selection. Both views can share the same response and work offline while the loopback service is available. The generated OpenAPI document describes the routes and response schemas.

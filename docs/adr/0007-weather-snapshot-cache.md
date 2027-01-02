# Weather Snapshot cache and publication

Status: Accepted

## Context

Issue 24 required HomeHQ to remove conditions on update failure. Issue 31 permits a validated Weather Snapshot to remain current for up to 30 minutes, including after restart when age can be established. The owner also reported weather remaining unavailable after a frame reboot.

## Decision

- Measure cache age from successful validation, not from the provider observation time. A response can contain an older observation. Cache age does not establish observation age.
- Show a snapshot as current only when its age is at least zero and less than 30 minutes. At exactly 30 minutes, remove it from all current projections. Check age on every read and notify the display at expiry.
- Retain a valid snapshot during refresh or failure until expiry. Show the failure in Weather Details. Do not extend the age on failure, read, restore, or Temperature Unit change.
- Persist the validated snapshot, Frame Location identity, temperature representation, schema version, validation time and clock evidence in one transaction in `homehq.db`. Reject missing, corrupt, unsupported or mismatched records. Keep attempt and failure status separate.
- Use elapsed realtime for age within a verified boot, including process restarts. Wall clock changes do not change this age. If boot identity cannot be verified, use the cross-boot rule.
- After reboot, show the cache only if trusted time establishes that its age is within the limit. Store a bounded trusted validation time and obtain a bounded trusted current time. The minimum possible age must be at least zero and the maximum possible age must be less than 30 minutes. Reject missing or conflicting evidence. A plausible device date or automatic time setting alone is insufficient. Fetch a new forecast when evidence is unavailable.
- Serialize reads and state transitions for restoration, refresh completion, location changes, unit changes, expiry and close. Each read returns one coherent projection. Use a generation and location identity to reject obsolete successes and failures. Commit durable changes before publishing success.
- A committed Frame Location change invalidates the old snapshot and pending requests atomically. A failed save leaves the old location and snapshot unchanged. A Temperature Unit change must preserve the correct temperature representation. Convert canonical values or reject incompatible responses.
- Accept validated corrections with equal provider observation timestamps. Reject a regressing observation for the same location when timestamps are comparable. Local ordering cannot establish that the provider has the newest available observation.
- Retry when the app resumes or connectivity returns. Keep expiry independent of request completion. Investigate the reported reboot failure and verify recovery without another reboot.

## Consequences

- A still-valid snapshot can remain visible after a failed refresh. This replaces the failure behavior in issue 24.
- A reboot without trustworthy time evidence can leave weather unavailable until a fresh forecast succeeds. The implementation must verify available time evidence on Frameo.
- Integration checks must cover expiry boundaries, clock changes, restart, corrupt storage, location and unit changes, obsolete completions and persistence failure. Frameo checks must cover delayed connectivity and clock readiness, retry and recovery.

## Implementation note

After a cross-boot restore, carry the accepted maximum age forward using elapsed realtime in the new boot. Recheck the age bound on every read and at the earliest possible expiry. A later wall clock adjustment must not extend the lifetime. If trusted time is unavailable at validation, mark the record ineligible for cross-boot restoration.

# 0005. HomeHQ Java formatting

## Decision

HomeHQ uses palantir-java-format for the Android Java sources and the committed black-box Java test sources. Formatting runs before commits for affected files. The formatter is fetched by a SHA-256-pinned Maven Central lock and invoked through Poe tasks.

The project keeps its no-Gradle build. The team does not add Gradle or Spotless for formatting.

## Status

Proposed. The first tool install waits for the upstream JDK 27 fix or for an owner-approved supported JDK runtime.

## Context

The Android build is shell-and-CLI based. Existing external tools use checked-in lock files and verified downloads. The team wants repeatable commands and integration checks rather than broad unit-test infrastructure.

palantir-java-format 2.103.0 is the newest public release. Published releases fail on the host JDK 27 with the known `JCCompilationUnit.endPositions` fault. Upstream PR 1786 contains the fix and remains unmerged.

## Consequences

- A formatting failure blocks the affected commit until the author runs the format command.
- The first formatting commit can be large and must not mix feature changes.
- The formatter version is a source-tree decision and is recorded in this ADR.
- The hook scope is Java only. Web assets keep their current checks.

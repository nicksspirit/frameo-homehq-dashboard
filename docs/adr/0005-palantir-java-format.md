# 0005. HomeHQ Java formatting

## Decision

HomeHQ uses palantir-java-format for the Android Java sources and the committed black-box Java test sources. Formatting runs before commits for affected files. The formatter is fetched by a SHA-256-pinned Maven Central lock and invoked through Poe tasks.

The project keeps its no-Gradle build. The team does not add Gradle or Spotless for formatting.

## Status

Proposed. The owner selected a portable JDK 21 on Windows for the formatter path. Tool installation, hook verification, and the initial formatting baseline remain pending.

## Context

The Android build is shell-and-CLI based. Existing external tools use checked-in lock files and verified downloads. The team wants repeatable commands and integration checks rather than broad unit-test infrastructure.

The earlier JDK 27 trial of palantir-java-format 2.103.0 failed with the known `JCCompilationUnit.endPositions` fault. Upstream PR 1786 contains the fix in the recorded investigation.

## Windows formatter runtime

Use a portable JDK 21 archive for the planned palantir-java-format 2.103.0 CLI pin. The formatter supports JDK 21. The local formatter trial used JDK 17, so verify JDK 21 with the actual runner before closing the runtime issue.

The planned runner interface is `JAVA_FORMAT_JAVA`, set for the current process to the full path of `bin/java.exe` in the extracted JDK. Keep the normal Android build Java environment unchanged. See [Java formatting](../agents/java-formatting.md) for the installation and verification sequence.

Record the tested JDK version, formatter version, and initial formatting commit here when the work is complete.

## Consequences

- A formatting failure blocks the affected commit until the author runs the format command.
- The first formatting commit can be large and must not mix feature changes.
- The formatter version is a source-tree decision and is recorded in this ADR.
- The hook scope is Java only. Web assets keep their current checks.

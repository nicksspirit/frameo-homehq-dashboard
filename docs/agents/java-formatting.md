# Java formatting

## Commands

- Run `poe format-java` after implementation.
- Run `poe format-java-check` before a release.
- Run `poe install-hooks` once per clone.

## Pre-commits

- The hook formats only affected Java sources.
- If it rewrites a file, it stages that file.
- If formatting fails, fix the source and commit again.

## Scope and exclusions

- Format Java files under `src/android/src` and `tests/java`.
- Do not format `src/android/build`, including generated `R.java`.
- Keep the formatter dependency lock in `tools/format/dependencies.lock`.

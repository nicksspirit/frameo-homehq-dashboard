# Java formatting

## Commands

The planned Poe commands require the formatter installation described in [ADR 0005](../adr/0005-palantir-java-format.md). Check `poe_tasks.toml` for availability before use.

- `poe format-java` formats the Java source files.
- `poe format-java-check` checks formatting without changing files.
- `poe install-hooks` installs the repository pre-commit hook for the clone.

## Windows JDK 21 setup

1. Select a Windows JDK 21 ZIP for the host architecture from [Eclipse Temurin releases](https://adoptium.net/temurin/releases/?version=21). Follow the [archive installation guide](https://adoptium.net/installation/archives/).
2. Download the matching SHA-256 checksum. Use `Get-FileHash -Algorithm SHA256` on the ZIP and compare the result with the published checksum. Follow the [GPG verification guide](https://adoptium.net/installation/gpg-verification/) to verify the release signature.
3. Extract the ZIP to a local tools directory. Set `JAVA_FORMAT_JAVA` in the current PowerShell process to the full path of the extracted `bin\java.exe`. The Git hook inherits this process environment when Git starts from that shell.

   ```powershell
   $env:JAVA_FORMAT_JAVA = 'C:\Tools\jdk-21\bin\java.exe'
   & $env:JAVA_FORMAT_JAVA -version
   ```

   Confirm that the output reports JDK 21. Adjust the example path to the extracted directory.
4. After the runner is available, run `poe format-java-check`. Verify that it uses the selected executable and the SHA-256-pinned formatter dependencies. Run `poe format-java` on the clean baseline and review the formatting diff.
5. Run `poe install-hooks` and verify the hook with a synthetic Java commit in an isolated repository. Run `poe test`, `poe openapi-check`, and `poe check-android-api23` after formatting.

The environment variable is the planned formatter interface. The current trial used JDK 17. Record the JDK 21 runner result and baseline commit when available. The Milestone 4 issues depend on the runner, runtime check, hook test, and baseline verification.

## Pre-commits

- The planned hook formats and stages affected Java sources.
- If formatting fails, the hook must stop the commit.

## Scope and exclusions

- Format Java files under `src/android/src` and `tests/java`.
- Do not format `src/android/build`, including generated `R.java`.
- Keep the formatter dependency lock in `tools/format/dependencies.lock`.

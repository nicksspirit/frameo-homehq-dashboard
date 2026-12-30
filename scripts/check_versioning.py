import json
import re
import subprocess
import sys
from dataclasses import dataclass
from pathlib import Path
from collections.abc import Iterable


ROOT = Path(__file__).resolve().parents[1]
SEMVER_PATTERN = re.compile(
    r"^(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)"
    r"(?:-([0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*))?"
    r"(?:\+([0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*))?$"
)
EXCLUDED_PATH_PREFIXES = (
    ".env",
    ".signing/",
    ".agents/",
    ".scratch/",
    ".reference/",
    ".local/",
    "data/Photos-1-001/",
    "src/android/build/",
    "src/android/.deps/",
    "src/web/node_modules/",
    "src/web/dist/",
    "src/web.zip",
)


@dataclass(frozen=True)
class Version:
    core: tuple[int, int, int]
    prerelease: tuple[int | str, ...]


@dataclass(frozen=True)
class AndroidVersion:
    name: str
    code: int


def parse_version(value: str, source: str) -> Version:
    """Validate and parse a component's Semantic Version for comparison."""
    match = SEMVER_PATTERN.fullmatch(value)
    if match is None:
        raise ValueError(f"{source}: invalid Semantic Version: {value}")

    major, minor, patch = map(int, match.group(1, 2, 3))
    prerelease = match.group(4)
    identifiers: tuple[int | str, ...] = ()
    if prerelease is not None:
        parts = prerelease.split(".")
        if any(part.isdigit() and len(part) > 1 and part.startswith("0") for part in parts):
            raise ValueError(f"{source}: numeric prerelease identifiers cannot start with zero")
        identifiers = tuple(int(part) if part.isdigit() else part for part in parts)
    return Version((major, minor, patch), identifiers)


def compare_versions(left: Version, right: Version) -> int:
    """Compare component versions using Semantic Version precedence."""
    left_core, left_pre = left.core, left.prerelease
    right_core, right_pre = right.core, right.prerelease
    if left_core != right_core:
        return (left_core > right_core) - (left_core < right_core)
    if not left_pre or not right_pre:
        return (bool(left_pre) < bool(right_pre)) - (bool(left_pre) > bool(right_pre))

    for left_part, right_part in zip(left_pre, right_pre):
        if left_part == right_part:
            continue
        match (left_part, right_part):
            case (int(), str()):
                return -1
            case (str(), int()):
                return 1
            case (int() as a, int() as b):
                return (a > b) - (a < b)
            case (str() as a, str() as b):
                return (a > b) - (a < b)
    return (len(left_pre) > len(right_pre)) - (len(left_pre) < len(right_pre))


def parse_android_version(text: str, source: str) -> AndroidVersion:
    """Validate Android's version name and install update code."""
    values: dict[str, str] = {}
    for line in text.splitlines():
        if not line:
            continue
        key, separator, value = line.partition("=")
        if not separator or key in values:
            raise ValueError(f"{source}: expected unique key=value lines")
        values[key] = value
    if set(values) != {"versionName", "versionCode"}:
        raise ValueError(f"{source}: expected versionName and versionCode")
    if not values["versionCode"].isdigit() or int(values["versionCode"]) < 1:
        raise ValueError(f"{source}: versionCode must be a positive integer")
    parse_version(values["versionName"], f"{source} versionName")
    return AndroidVersion(values["versionName"], int(values["versionCode"]))


def git_output(*arguments: str) -> str:
    """Read repository data needed by the version and exclusion checks."""
    result = subprocess.run(
        ["git", *arguments],
        cwd=ROOT,
        check=True,
        capture_output=True,
        text=True,
    )
    return result.stdout.strip()


def is_excluded(path: str) -> bool:
    """Identify a path reserved for local or generated data."""
    return any(
        path == prefix or prefix.endswith("/") and path.startswith(prefix)
        for prefix in EXCLUDED_PATH_PREFIXES
    )


def check_excluded_paths(paths: Iterable[str], message: str, limit: int | None = None) -> None:
    """Reject excluded paths found in the Git index or history."""
    excluded = [path for path in paths if path and is_excluded(path)]
    if excluded:
        raise ValueError(f"{message}: {', '.join(excluded[:limit])}")


def check_ignored_paths() -> None:
    """Check Git tracking, history, and ignore rules for excluded data."""
    tracked = git_output("ls-files", "-z").split("\0")
    check_excluded_paths(tracked, "Git tracks excluded local or generated paths")

    history_paths = [
        line.split(" ", 1)[1]
        for line in git_output("rev-list", "--all", "--objects").splitlines()
        if " " in line
    ]
    check_excluded_paths(history_paths, "Git history contains excluded paths", limit=5)

    for prefix in EXCLUDED_PATH_PREFIXES:
        path = prefix + "version-check" if prefix.endswith("/") else prefix
        result = subprocess.run(
            ["git", "check-ignore", "--quiet", "--no-index", path],
            cwd=ROOT,
        )
        if result.returncode != 0:
            raise ValueError(f".gitignore does not exclude {path}")


def check_previous_versions(android: AndroidVersion, web: str, previous_android_text: str, previous_web_text: str) -> None:
    """Ensure component versions and Android's code advance from HEAD."""
    previous_android_values = parse_android_version(previous_android_text, "HEAD Android version")
    previous_android = parse_version(
        previous_android_values.name, "HEAD Android versionName"
    )
    current_android = parse_version(android.name, "Android versionName")
    previous_code = previous_android_values.code
    current_code = android.code
    if current_code < previous_code:
        raise ValueError("src/android/version.properties: versionCode decreased")
    if compare_versions(current_android, previous_android) < 0:
        raise ValueError("Android versionName moved backwards")
    if current_android != previous_android and current_code <= previous_code:
        raise ValueError("Android versionCode must increase when versionName changes")

    previous_web = json.loads(previous_web_text)["version"]
    if compare_versions(
        parse_version(web, "Web UI version"),
        parse_version(previous_web, "HEAD Web UI version"),
    ) < 0:
        raise ValueError("Web UI version moved backwards")


def main() -> None:
    """Run the repository version and exclusion checks."""
    android_path = ROOT / "src/android/version.properties"
    android = parse_android_version(android_path.read_text(), "src/android/version.properties")
    package = json.loads((ROOT / "src/web/package.json").read_text())
    web = package.get("version", "")
    parse_version(web, "src/web/package.json version")

    lock = json.loads((ROOT / "src/web/package-lock.json").read_text())
    lock_versions = (lock.get("version"), lock.get("packages", {}).get("", {}).get("version"))
    if lock_versions != (web, web):
        raise ValueError("src/web/package-lock.json version fields must match package.json")

    try:
        previous_android = git_output("show", "HEAD:src/android/version.properties")
        previous_web = git_output("show", "HEAD:src/web/package.json")
    except subprocess.CalledProcessError:
        pass
    else:
        check_previous_versions(android, web, previous_android, previous_web)
    check_ignored_paths()
    print(f"Android {android.name} (versionCode {android.code}); web UI {web}")


if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError, KeyError, json.JSONDecodeError, subprocess.CalledProcessError) as error:
        print(f"Version check failed: {error}", file=sys.stderr)
        raise SystemExit(1)

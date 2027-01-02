#!/usr/bin/env python3
"""Run the browser tests against a temporary dashboard build."""

from __future__ import annotations

import os
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

WEB = Path(__file__).resolve().parents[1]


def chrome_binary() -> str | None:
    candidates = [
        os.environ.get("CHROME_PATH"),
        "C:/Program Files/Google/Chrome/Application/chrome.exe",
        "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome",
        "/Applications/Chromium.app/Contents/MacOS/Chromium",
        "/usr/bin/google-chrome",
        "/usr/bin/google-chrome-stable",
        "/usr/bin/chromium",
        "/usr/bin/chromium-browser",
        shutil.which("google-chrome"),
        shutil.which("chromium"),
        shutil.which("chromium-browser"),
    ]
    return next((path for path in candidates if path and Path(path).is_file()), None)


def run(command: list[str], *, env: dict[str, str] | None = None) -> None:
    subprocess.run(command, cwd=WEB, env=env, check=True)


def main() -> int:
    binary = chrome_binary()
    if binary is None:
        print("Chrome or Chromium is required. Set CHROME_PATH to the browser binary.", file=sys.stderr)
        return 2

    try:
        npm = shutil.which("npm") or "npm"
        vite = WEB / "node_modules" / ".bin" / ("vite.cmd" if os.name == "nt" else "vite")
        run([npm, "run", "check"])
        with tempfile.TemporaryDirectory(prefix="homehq-clock-weather-ui-") as temporary:
            site = Path(temporary) / "site"
            run([str(vite), "build", "--mode", "web-test", "--outDir", str(site), "--emptyOutDir"])
            environment = os.environ.copy()
            environment["CHROME_PATH"] = binary
            environment["HOMEHQ_DASHBOARD_DIST"] = str(site)
            test_command = [
                "node", "--experimental-strip-types", "--test", "--test-concurrency=1",
            ]
            pattern = environment.get("HOMEHQ_BROWSER_TEST_PATTERN")
            if pattern:
                test_command.extend(["--test-name-pattern", pattern])
            test_command.extend(["tests/css-production.test.mjs", "tests/weather-ui.test.mjs", "tests/scripture-ui.test.mjs"])
            run(test_command, env=environment)
    except subprocess.CalledProcessError as failure:
        return failure.returncode or 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

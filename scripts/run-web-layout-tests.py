#!/usr/bin/env python3
"""Build a temporary dashboard and run the 1280x800 layout checks."""

from __future__ import annotations

import os
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

WEB = Path(__file__).resolve().parents[1] / "src" / "web"


def chrome_binary() -> str | None:
    candidates = [
        os.environ.get("CHROME_PATH"),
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


def main() -> int:
    binary = chrome_binary()
    if binary is None:
        print("Chrome or Chromium is required. Set CHROME_PATH to the browser binary.", file=sys.stderr)
        return 2

    try:
        with tempfile.TemporaryDirectory(prefix="homehq-layout-") as temporary:
            site = Path(temporary) / "site"
            subprocess.run(
                [str(WEB / "node_modules" / ".bin" / "vite"), "build", "--mode", "web-test",
                 "--outDir", str(site), "--emptyOutDir"],
                cwd=WEB,
                check=True,
            )
            environment = os.environ.copy()
            environment["CHROME_PATH"] = binary
            environment["HOMEHQ_DASHBOARD_DIST"] = str(site)
            return subprocess.run(
                ["node", "--experimental-strip-types", "--test", "--test-concurrency=1", "tests/layout.test.mjs"],
                cwd=WEB,
                env=environment,
                check=False,
            ).returncode
    except subprocess.CalledProcessError as failure:
        return failure.returncode or 1


if __name__ == "__main__":
    raise SystemExit(main())

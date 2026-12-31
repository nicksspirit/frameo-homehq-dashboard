from __future__ import annotations

import re
import sys
from pathlib import Path


def main() -> int:
    output = Path("src/web/dist")
    css_files = list(output.rglob("*.css"))
    if not css_files:
        print("No production CSS found in src/web/dist", file=sys.stderr)
        return 1

    forbidden = re.compile(r"#[0-9a-fA-F]{4}(?:[0-9a-fA-F]{4})?\b")
    violations = [f"{path}: {match.group(0)}" for path in css_files for match in forbidden.finditer(path.read_text())]
    if violations:
        print("Unsupported 4/8-digit CSS colours found:", file=sys.stderr)
        print("\n".join(violations), file=sys.stderr)
        return 1
    print(f"Checked {len(css_files)} production CSS file(s); no 4/8-digit hex colours found.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

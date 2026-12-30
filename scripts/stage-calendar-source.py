import os
import re
import sys
from pathlib import Path
from urllib.parse import urlsplit, urlunsplit


VARIABLE = "ICLOUD_PUBLIC_CAL_URL"


def dotenv_value(path):
    if not path.is_file():
        return ""
    value = ""
    declaration = re.compile(rf"^\s*(?:export\s+)?{VARIABLE}\s*=\s*(.*)$")
    for line in path.read_text(encoding="utf-8").splitlines():
        match = declaration.fullmatch(line)
        if not match:
            continue
        value = match[1].strip()
        if value.startswith(("'", '"')):
            quote = value[0]
            end = value.find(quote, 1)
            if end == -1 or not re.fullmatch(r"\s*(?:#.*)?", value[end + 1:]):
                raise ValueError
            value = value[1:end]
        else:
            value = re.split(r"\s+#", value, maxsplit=1)[0].strip()
    return value


def https_url(value):
    url = urlsplit(value)
    host = url.hostname or ""
    if (
        url.scheme not in {"webcal", "https"}
        or not (host == "icloud.com" or host.endswith(".icloud.com"))
        or url.port not in {None, 443}
        or url.username is not None
        or url.password is not None
        or re.search(r"[\s\x00-\x1f#]", value)
    ):
        raise ValueError
    return urlunsplit(("https", url.netloc, url.path, url.query, ""))


def main():
    dotenv, seed = map(Path, sys.argv[1:])
    value = os.environ.get(VARIABLE)
    if value is None:
        value = dotenv_value(dotenv)
    if not value:
        return
    value = https_url(value.strip())
    seed.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
    with os.fdopen(os.open(seed, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600), "w") as output:
        output.write(value)


if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError):
        sys.exit(f"Could not stage {VARIABLE}. Use a valid public iCloud calendar link.")

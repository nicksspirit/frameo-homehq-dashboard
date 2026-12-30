import hashlib
import json
import shutil
import sys
from pathlib import Path

source, destination = map(Path, sys.argv[1:])
destination.mkdir(parents=True, exist_ok=True)
photos = []
if source.is_dir():
    paths = sorted(path for path in source.iterdir()
                   if path.is_file() and path.suffix.lower() in {".jpg", ".jpeg", ".png"})
    if len(paths) > 50:
        raise SystemExit("The photo library supports at most 50 photos.")
    for path in paths:
        if path.stat().st_size > 20 * 1024 * 1024:
            raise SystemExit(f"Photo exceeds 20 MiB: {path.name}")
        checksum = hashlib.sha256(path.read_bytes()).hexdigest()
        if any(photo["id"] == checksum for photo in photos):
            continue
        shutil.copyfile(path, destination / checksum)
        photos.append({"id": checksum, "name": path.name})
(destination / "manifest.json").write_text(json.dumps(photos), encoding="utf-8")
print(f"Staged {len(photos)} photos")

#!/usr/bin/env python3
import argparse
import os
import pathlib
import re
import subprocess
import sys
import xml.etree.ElementTree as ET


REFERENCE = re.compile(
    r"= (Class|Methodref|InterfaceMethodref|Fieldref|InterfaceFieldref)\s+"
    r"[^/]*// (android/[A-Za-z0-9_/$]+)(?:\.([^:(]+)(:[^ ]+))?"
)


def main():
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("HOMEHQ_ANDROID_SDK") \
        or "/opt/homebrew/share/android-commandlinetools"
    parser = argparse.ArgumentParser()
    parser.add_argument("--classes", required=True, type=pathlib.Path)
    parser.add_argument("--api-versions", type=pathlib.Path,
                        default=pathlib.Path(sdk) / "platforms/android-34/data/api-versions.xml")
    parser.add_argument("--min-api", type=int, default=23)
    args = parser.parse_args()

    api = {}
    for element in ET.parse(args.api_versions).getroot().findall("class"):
        name = element.attrib["name"]
        members = {}
        for member in element:
            if member.tag in ("method", "field"):
                members[(member.tag, member.attrib["name"])] = int(
                    member.attrib.get("since", element.attrib.get("since", "1")))
        api[name] = (int(element.attrib.get("since", "1")), members)

    classes = list(args.classes.rglob("*.class"))
    if not classes:
        raise SystemExit(f"No class files found under {args.classes}")
    classpath = str(args.classes)
    failures = []
    for path in classes:
        name = ".".join(path.relative_to(args.classes).with_suffix("").parts)
        output = subprocess.run(
            ["javap", "-verbose", "-classpath", classpath, name],
            check=True, capture_output=True, text=True,
        ).stdout
        for line in output.splitlines():
            match = REFERENCE.search(line)
            if not match:
                continue
            kind, owner, member, descriptor = match.groups()
            definition = api.get(owner)
            if definition is None:
                failures.append(f"{name}: missing API metadata for {owner}")
                continue
            class_since, members = definition
            since = class_since
            if member:
                name = member if "Fieldref" in kind else member + descriptor[1:]
                key = ("field" if "Fieldref" in kind else "method", name)
                since = members.get(key, class_since)
            if since > args.min_api:
                failures.append(f"{name}: {owner}{'.' + member if member else ''} needs API {since}")
    if failures:
        print("Android API compatibility check failed:", file=sys.stderr)
        print("\n".join(sorted(set(failures))), file=sys.stderr)
        return 1
    print(f"Checked {len(classes)} class files against Android API {args.min_api} metadata.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

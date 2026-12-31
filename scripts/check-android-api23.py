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
DEX_CLASS_REFERENCE = re.compile(r"L((?:java|javax)/[^;]+);")
DEX_MEMBER_REFERENCE = re.compile(
    r"L((?:java|javax)/[^;]+);\.([^:;]+):([^ ]+)"
)


def main():
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("HOMEHQ_ANDROID_SDK") \
        or "/opt/homebrew/share/android-commandlinetools"
    parser = argparse.ArgumentParser()
    parser.add_argument("--classes", required=True, type=pathlib.Path)
    parser.add_argument("--api-versions", type=pathlib.Path,
                        default=pathlib.Path(sdk) / "platforms/android-34/data/api-versions.xml")
    parser.add_argument("--min-api", type=int, default=23)
    parser.add_argument("--dex", action="append", type=pathlib.Path, default=[])
    parser.add_argument("--dexdump", type=pathlib.Path,
                        default=pathlib.Path(sdk) / "build-tools/36.1.0/dexdump")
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
    dex_references = set()
    dex_members = set()
    for dex in args.dex:
        output = subprocess.run(
            [str(args.dexdump), "-d", str(dex)], check=True, capture_output=True,
            encoding="utf-8", errors="replace",
        ).stdout
        for line in output.splitlines():
            dex_references.update(owner.split("<", 1)[0]
                                  for owner in DEX_CLASS_REFERENCE.findall(line))
            member = DEX_MEMBER_REFERENCE.search(line)
            if member:
                owner, name, descriptor = member.groups()
                dex_members.add((owner.split("<", 1)[0], name, descriptor))
    for owner in sorted(dex_references):
        definition = api.get(owner)
        if definition is None:
            failures.append(f"DEX: missing API metadata for {owner}")
            continue
        class_since, members = definition
        if class_since > args.min_api:
            failures.append(f"DEX: {owner} needs API {class_since}")
    for owner, member, descriptor in sorted(dex_members):
        definition = api.get(owner)
        if definition is None:
            continue
        _, members = definition
        key = ("method", member + descriptor) if descriptor.startswith("(") \
            else ("field", member)
        since = members.get(key)
        if since is not None and since > args.min_api:
            failures.append(f"DEX: {owner}.{member} needs API {since}")
    if failures:
        print("Android API compatibility check failed:", file=sys.stderr)
        print("\n".join(sorted(set(failures))), file=sys.stderr)
        return 1
    print(f"Checked {len(classes)} class files and {len(args.dex)} DEX files against API {args.min_api} metadata.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

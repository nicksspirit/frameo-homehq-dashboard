import json
import re
import sys
from pathlib import Path


MAX_BYTES = 8 * 1024 * 1024
ID_PATTERN = re.compile(r"scripture-[0-9]{3,6}")
TRANSLATION_PATTERN = re.compile(r"[A-Z0-9]{2,12}")


def unique_fields(pairs):
    fields = {}
    for key, value in pairs:
        if key in fields:
            raise ValueError(f"Duplicate JSON field: {key}")
        fields[key] = value
    return fields


def bounded_text(value, limit):
    return (
        isinstance(value, str)
        and 0 < len(value) <= limit
        and bool(value.strip())
        and "\0" not in value
        and not any(0xD800 <= ord(character) <= 0xDFFF for character in value)
    )


def reject_constant(value):
    raise ValueError(f"Invalid JSON constant: {value}")


def validate_scripture(data):
    if len(data) > MAX_BYTES:
        raise ValueError("Scripture JSON exceeds 8 MiB")
    document = json.loads(
        data.decode("utf-8"), object_pairs_hook=unique_fields, parse_constant=reject_constant
    )
    if not isinstance(document, dict) or set(document) != {"schemaVersion", "collectionVersion", "passages"}:
        raise ValueError("Expected schemaVersion, collectionVersion and passages")
    if type(document["schemaVersion"]) is not int or document["schemaVersion"] != 1:
        raise ValueError("Unsupported Scripture schemaVersion")
    if not bounded_text(document["collectionVersion"], 64):
        raise ValueError("Invalid Scripture collectionVersion")
    passages = document["passages"]
    if not isinstance(passages, list) or not 1 <= len(passages) <= 10000:
        raise ValueError("Expected 1 to 10000 Scripture passages")
    ids, references = set(), set()
    for index, passage in enumerate(passages):
        if not isinstance(passage, dict) or set(passage) != {"id", "reference", "translation", "text"}:
            raise ValueError(f"Passage {index}: expected id, reference, translation and text")
        identifier, reference, translation, text = (
            passage["id"], passage["reference"], passage["translation"], passage["text"]
        )
        if not isinstance(identifier, str) or not ID_PATTERN.fullmatch(identifier):
            raise ValueError(f"Passage {index}: invalid id")
        if not bounded_text(reference, 120):
            raise ValueError(f"Passage {index}: invalid reference")
        if not isinstance(translation, str) or not TRANSLATION_PATTERN.fullmatch(translation):
            raise ValueError(f"Passage {index}: invalid translation")
        if not bounded_text(text, 4000):
            raise ValueError(f"Passage {index}: invalid text")
        if identifier in ids or (reference, translation) in references:
            raise ValueError(f"Passage {index}: duplicate id or reference/translation")
        ids.add(identifier)
        references.add((reference, translation))
    return document


def main():
    source, destination = map(Path, sys.argv[1:])
    data = source.read_bytes()
    validate_scripture(data)
    destination.parent.mkdir(parents=True, exist_ok=True)
    destination.write_bytes(data)


if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError) as error:
        sys.exit(f"Could not stage Scripture JSON: {error}")

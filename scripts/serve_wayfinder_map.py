#!/usr/bin/env python3
import argparse
import hashlib
import json
import re
import webbrowser
from dataclasses import dataclass
from http import HTTPStatus
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import urlsplit


ROOT = Path(__file__).resolve().parents[1]
DEFAULT_TRACKER_ROOT = ROOT / ".scratch"
DEFAULT_ASSET_ROOT = ROOT / "tools" / "wayfinder-map"
FIELD_PATTERN = re.compile(r"^(Label|Type|Status|Assignee|Blocked by):\s*(.*)$")
ISSUE_NUMBER_PATTERN = re.compile(r"(\d+)")


@dataclass(frozen=True)
class MarkdownDocument:
    """Hold the parsed display content from one Markdown file."""

    path: Path
    title: str
    fields: dict[str, str]
    sections: dict[str, str]
    markdown: str


@dataclass(frozen=True)
class Ticket:
    """Hold one issue and the data used to place it on the route."""

    number: str
    slug: str
    title: str
    status: str
    ticket_type: str
    label: str
    assignee: str | None
    blocked_by: tuple[str, ...]
    summary: str
    path: str
    markdown: str


def read_document(path: Path) -> MarkdownDocument:
    """Read a Markdown file into its title, metadata, sections, and source text."""
    markdown = path.read_text(encoding="utf-8")
    title = next((line[2:].strip() for line in markdown.splitlines() if line.startswith("# ")), path.stem)
    fields: dict[str, str] = {}
    sections: dict[str, list[str]] = {}
    current_section: str | None = None

    for line in markdown.splitlines():
        if line.startswith("## "):
            current_section = line[3:].strip()
            sections[current_section] = []
            continue
        if current_section is None:
            field = FIELD_PATTERN.match(line)
            if field:
                fields[field.group(1)] = field.group(2).strip()
        else:
            sections[current_section].append(line)

    return MarkdownDocument(
        path=path,
        title=title,
        fields=fields,
        sections={name: "\n".join(lines).strip() for name, lines in sections.items()},
        markdown=markdown,
    )


def plain_summary(markdown: str) -> str:
    """Return the first paragraph of a ticket section as plain text."""
    paragraph: list[str] = []
    for line in markdown.splitlines():
        stripped = line.strip()
        if not stripped and paragraph:
            break
        if stripped.startswith(("#", "|", "```")):
            if paragraph:
                break
            continue
        if stripped:
            paragraph.append(re.sub(r"[`*_]", "", stripped))
    return " ".join(paragraph)


def parse_ticket(path: Path) -> Ticket:
    """Convert one issue file into display and dependency metadata."""
    document = read_document(path)
    number_match = ISSUE_NUMBER_PATTERN.search(path.name)
    number = number_match.group(1) if number_match else path.stem
    body = document.sections.get("Question") or document.sections.get("Work") or ""
    blocked_by = tuple(
        issue.strip().zfill(2)
        for issue in document.fields.get("Blocked by", "").split(",")
        if issue.strip()
    )
    return Ticket(
        number=number,
        slug=path.stem,
        title=document.title,
        status=document.fields.get("Status", "unclaimed"),
        ticket_type=document.fields.get("Type", "task"),
        label=document.fields.get("Label", f"wayfinder:{document.fields.get('Type', 'task')}"),
        assignee=document.fields.get("Assignee"),
        blocked_by=blocked_by,
        summary=plain_summary(body),
        path=str(path.relative_to(ROOT)),
        markdown=document.markdown,
    )


def parse_map(path: Path, root: Path = ROOT) -> dict[str, object]:
    """Build the map view model from the map file and sibling issue files."""
    document = read_document(path)
    tickets = [parse_ticket(issue_path) for issue_path in sorted((path.parent / "issues").glob("*.md"))]
    resolved = {ticket.number for ticket in tickets if ticket.status == "resolved"}
    ticket_models: list[dict[str, object]] = []

    for ticket in tickets:
        unresolved_dependencies = tuple(number for number in ticket.blocked_by if number not in resolved)
        if ticket.status == "resolved":
            group = "resolved"
        elif ticket.status == "claimed":
            group = "claimed"
        elif unresolved_dependencies:
            group = "blocked"
        else:
            group = "ready"

        ticket_models.append(
            {
                "number": ticket.number,
                "slug": ticket.slug,
                "title": ticket.title,
                "status": ticket.status,
                "type": ticket.ticket_type,
                "label": ticket.label,
                "assignee": ticket.assignee,
                "blockedBy": ticket.blocked_by,
                "unresolvedDependencies": unresolved_dependencies,
                "dependenciesLabel": (
                    f"Blocked by {', '.join(ticket.blocked_by)}" if ticket.blocked_by else "No blockers"
                ),
                "summary": ticket.summary,
                "path": ticket.path,
                "markdown": ticket.markdown,
                "group": group,
            }
        )

    groups = ("ready", "claimed", "blocked", "resolved")
    counts = {group: sum(item["group"] == group for item in ticket_models) for group in groups}
    return {
        "id": path.parent.name,
        "title": document.title,
        "path": str(path.relative_to(root)),
        "destination": document.sections.get("Destination", ""),
        "notes": document.sections.get("Notes", ""),
        "decisions": document.sections.get("Decisions so far", ""),
        "notYetSpecified": document.sections.get("Not yet specified", ""),
        "outOfScope": document.sections.get("Out of scope", ""),
        "markdown": document.markdown,
        "counts": counts,
        "tickets": ticket_models,
    }


def build_snapshot(tracker_root: Path = DEFAULT_TRACKER_ROOT) -> dict[str, object]:
    """Read all wayfinder maps from the local issue tracker."""
    maps_root = tracker_root if tracker_root.name == ".scratch" else tracker_root / ".scratch"
    if not maps_root.is_dir():
        raise FileNotFoundError(f"Tracker directory not found: {maps_root}")
    maps = [parse_map(path, maps_root.parent) for path in sorted(maps_root.glob("*/map.md"))]
    if not maps:
        raise FileNotFoundError(f"No wayfinder maps found in {maps_root}")
    return {"maps": maps}


def snapshot_json(tracker_root: Path = DEFAULT_TRACKER_ROOT) -> bytes:
    """Serialize the current map snapshot with a stable, compact wire format."""
    return json.dumps(build_snapshot(tracker_root), ensure_ascii=False, separators=(",", ":")).encode("utf-8")


class WayfinderRequestHandler(BaseHTTPRequestHandler):
    """Serve the fixed map interface and read only tracker snapshot."""

    server_version = "WayfinderMap/1.0"
    tracker_root = DEFAULT_TRACKER_ROOT
    asset_root = DEFAULT_ASSET_ROOT

    def do_GET(self) -> None:
        """Serve the local interface, its assets, or the current tracker snapshot."""
        path = urlsplit(self.path).path
        if path == "/api/wayfinder":
            self.send_snapshot()
            return
        if path == "/health":
            self.send_text("ok\n", "text/plain; charset=utf-8")
            return
        asset = {
            "/": self.asset_root / "index.html",
            "/index.html": self.asset_root / "index.html",
            "/app.js": self.asset_root / "app.js",
            "/styles.css": self.asset_root / "styles.css",
        }.get(path)
        if asset is None:
            self.send_error(HTTPStatus.NOT_FOUND)
            return
        try:
            content = asset.read_bytes()
        except OSError:
            self.send_error(HTTPStatus.NOT_FOUND)
            return
        media_type = {
            ".html": "text/html; charset=utf-8",
            ".js": "text/javascript; charset=utf-8",
            ".css": "text/css; charset=utf-8",
        }[asset.suffix]
        self.send_response(HTTPStatus.OK)
        self.send_common_headers()
        self.send_header("Content-Type", media_type)
        self.send_header("Cache-Control", "no-cache")
        self.send_header("Content-Length", str(len(content)))
        self.end_headers()
        self.wfile.write(content)

    def do_POST(self) -> None:
        """Reject state-changing requests because the map is read only."""
        self.send_error(HTTPStatus.METHOD_NOT_ALLOWED)

    def send_snapshot(self) -> None:
        """Send the current map data when its content has changed."""
        try:
            content = snapshot_json(self.tracker_root)
        except (OSError, ValueError, KeyError) as error:
            self.send_json_error(str(error))
            return
        etag = f'"{hashlib.sha256(content).hexdigest()}"'
        if self.headers.get("If-None-Match") == etag:
            self.send_response(HTTPStatus.NOT_MODIFIED)
            self.send_common_headers()
            self.send_header("ETag", etag)
            self.end_headers()
            return
        self.send_response(HTTPStatus.OK)
        self.send_common_headers()
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Cache-Control", "no-store")
        self.send_header("ETag", etag)
        self.send_header("Content-Length", str(len(content)))
        self.end_headers()
        self.wfile.write(content)

    def send_json_error(self, message: str) -> None:
        """Send a read failure without exposing unrelated filesystem data."""
        content = json.dumps({"error": message}).encode("utf-8")
        self.send_response(HTTPStatus.INTERNAL_SERVER_ERROR)
        self.send_common_headers()
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(content)))
        self.end_headers()
        self.wfile.write(content)

    def send_text(self, content: str, media_type: str) -> None:
        """Send a small plain response for local health checks."""
        encoded = content.encode("utf-8")
        self.send_response(HTTPStatus.OK)
        self.send_common_headers()
        self.send_header("Content-Type", media_type)
        self.send_header("Content-Length", str(len(encoded)))
        self.end_headers()
        self.wfile.write(encoded)

    def send_common_headers(self) -> None:
        """Apply restrictive headers for this local read only application."""
        self.send_header("X-Content-Type-Options", "nosniff")
        self.send_header("Referrer-Policy", "no-referrer")
        self.send_header(
            "Content-Security-Policy",
            "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:; "
            "connect-src 'self'; base-uri 'none'; frame-ancestors 'none'; form-action 'none'",
        )

    def log_message(self, format: str, *args: object) -> None:
        """Print concise request logs without query strings."""
        print(f"[wayfinder-map] {self.address_string()} {format % args}")


def create_handler(
    tracker_root: Path = DEFAULT_TRACKER_ROOT,
    asset_root: Path = DEFAULT_ASSET_ROOT,
) -> type[WayfinderRequestHandler]:
    """Create a request handler bound to one tracker and asset directory."""

    class BoundWayfinderRequestHandler(WayfinderRequestHandler):
        pass

    BoundWayfinderRequestHandler.tracker_root = tracker_root
    BoundWayfinderRequestHandler.asset_root = asset_root
    return BoundWayfinderRequestHandler


def create_server(
    port: int = 8766,
    tracker_root: Path = DEFAULT_TRACKER_ROOT,
    asset_root: Path = DEFAULT_ASSET_ROOT,
) -> ThreadingHTTPServer:
    """Create a server that is reachable only from this computer."""
    handler = create_handler(tracker_root, asset_root)
    return ThreadingHTTPServer(("127.0.0.1", port), handler)


def main() -> None:
    """Run the local map server until the owner stops it."""
    parser = argparse.ArgumentParser(description="Serve the local wayfinder map interface")
    parser.add_argument("--port", type=int, default=8766)
    parser.add_argument("--open", action="store_true", help="Open the interface in the default browser")
    args = parser.parse_args()
    server = create_server(args.port)
    host, port = server.server_address
    url = f"http://{host}:{port}/"
    print(f"Wayfinder map: {url}")
    print("Press Ctrl+C to stop.")
    if args.open:
        webbrowser.open(url)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\nStopping wayfinder map.")
    finally:
        server.server_close()


if __name__ == "__main__":
    main()

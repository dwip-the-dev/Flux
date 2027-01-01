#!/usr/bin/env python3
"""Validate and publish the admin announcement from ONE source file.

The single source of truth is `.github/workflows/announcement.json`. Every
place that serves the notice is generated from it:

* `fluxStream/announcement.json`        — fetched by the Android app and FluxStream
  (raw GitHub).
* `fluxWeb/shared/announcement.json`     — served by the FluxWeb server
  (`GET /api/announcement`).

Run as `python3 scripts/format_announcement.py` from the repo root (the
Publish announcement workflow does this). It validates the shape and writes
every mirror, exiting non-zero on a bad payload so the workflow fails instead
of pushing a broken feed.
"""

from __future__ import annotations

import json
import pathlib
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
SOURCE = ROOT / ".github" / "workflows" / "announcement.json"
MIRRORS = (
    ROOT / "fluxStream" / "announcement.json",
    ROOT / "fluxWeb" / "shared" / "announcement.json",
)

ALLOWED = {
    "id", "title", "message", "publishedAt", "expiresAt",
    "minimumVersion", "important", "actionUrl", "audience",
}
AUDIENCES = {"all", "ci", "release"}
REQUIRED = ("id", "title", "message")


def main() -> int:
    if not SOURCE.exists():
        print(f"Missing source announcement: {SOURCE}", file=sys.stderr)
        return 1
    try:
        data = json.loads(SOURCE.read_text(encoding="utf-8"))
    except json.JSONDecodeError as exc:
        print(f"Announcement JSON is invalid: {exc}", file=sys.stderr)
        return 1
    if not isinstance(data, dict):
        print("Announcement must be a JSON object", file=sys.stderr)
        return 1
    for key in REQUIRED:
        if not isinstance(data.get(key), str) or not data[key].strip():
            print(f"Announcement is missing required text field '{key}'", file=sys.stderr)
            return 1
    if not isinstance(data.get("important", False), bool):
        print("'important' must be a boolean", file=sys.stderr)
        return 1
    audience = data.get("audience", "all")
    if not isinstance(audience, str) or audience.strip().lower() not in AUDIENCES:
        print("'audience' must be one of: all, ci, release", file=sys.stderr)
        return 1
    data["audience"] = audience.strip().lower()
    cleaned = {k: v for k, v in data.items() if k in ALLOWED}
    formatted = json.dumps(cleaned, indent=2, ensure_ascii=False) + "\n"
    # Keep the canonical file normalized too.
    SOURCE.write_text(formatted, encoding="utf-8")
    for path in MIRRORS:
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(formatted, encoding="utf-8")
    print(f"Published announcement '{cleaned['id']}' to {len(MIRRORS)} mirrors")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

#!/usr/bin/env python3
"""Normalize the admin announcement file before it is published.

The announcement is authored in two places that must stay in sync:

* `fluxStream/announcement.json` — fetched by the Android app and FluxWeb
  (from raw GitHub, cached by the app).
* `fluxWeb/shared/announcement.json` — served by the FluxWeb server.

Run as `python3 scripts/format_announcement.py` from the repo root. It copies
one to the other and validates the shape, exiting non-zero on a bad payload so
the publish workflow fails instead of pushing a broken feed.
"""

from __future__ import annotations

import json
import pathlib
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
APP_FEED = ROOT / "fluxStream" / "announcement.json"
WEB_FEED = ROOT / "fluxWeb" / "shared" / "announcement.json"

ALLOWED = {
    "id", "title", "message", "publishedAt", "expiresAt",
    "minimumVersion", "important", "actionUrl", "audience",
}
AUDIENCES = {"all", "ci", "release"}
REQUIRED = ("id", "title", "message")


def main() -> int:
    app_raw = APP_FEED.read_text(encoding="utf-8") if APP_FEED.exists() else ""
    web_raw = WEB_FEED.read_text(encoding="utf-8") if WEB_FEED.exists() else ""
    # The app feed is the authoring source of truth when both exist.
    source = app_raw.strip() or web_raw.strip()
    if not source:
        print("No announcement file found", file=sys.stderr)
        return 1
    try:
        data = json.loads(source)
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
    if data.get("important") and not isinstance(data.get("important"), bool):
        print("'important' must be a boolean", file=sys.stderr)
        return 1
    audience = data.get("audience", "all")
    if not isinstance(audience, str) or audience.strip().lower() not in AUDIENCES:
        print("'audience' must be one of: all, ci, release", file=sys.stderr)
        return 1
    data["audience"] = audience.strip().lower()
    cleaned = {k: v for k, v in data.items() if k in ALLOWED}
    formatted = json.dumps(cleaned, indent=2, ensure_ascii=False) + "\n"
    for path in (APP_FEED, WEB_FEED):
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(formatted, encoding="utf-8")
    print(f"Synced announcement '{cleaned['id']}' to both feeds")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

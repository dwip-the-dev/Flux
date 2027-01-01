#!/usr/bin/env python3
"""Local preview host for the Flux browser hub (design review only).

Serves ../fluxStream/index.html + assets and mocks the phone APIs
(/api/home, /api/title, /api/search, /api/now, /api/request, /img)
with generated SVG artwork so the UI can be judged without the app.

Usage: python3 fluxStream/preview_server.py [port]
Then open http://localhost:<port>/
"""
import hashlib
import json
import mimetypes
import os
import sys
import urllib.parse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

HERE = os.path.dirname(os.path.abspath(__file__))
HERE_REAL = os.path.realpath(HERE)
TOKEN = "preview-token"

ALLOWED_EXTENSIONS = {
    ".html", ".htm", ".css", ".js", ".mjs", ".json", ".txt",
    ".svg", ".png", ".jpg", ".jpeg", ".gif", ".ico", ".webp",
}

MIME_TYPES = {
    ".html": "text/html; charset=utf-8",
    ".htm": "text/html; charset=utf-8",
    ".css": "text/css; charset=utf-8",
    ".js": "text/javascript; charset=utf-8",
    ".mjs": "text/javascript; charset=utf-8",
    ".json": "application/json; charset=utf-8",
    ".txt": "text/plain; charset=utf-8",
    ".svg": "image/svg+xml",
    ".png": "image/png",
    ".jpg": "image/jpeg",
    ".jpeg": "image/jpeg",
    ".gif": "image/gif",
    ".ico": "image/x-icon",
    ".webp": "image/webp",
}


def resolve_static_path(url_path):
    """Resolve a URL path to a real file under HERE, or None if unsafe/missing."""
    if not url_path:
        return None
    decoded = urllib.parse.unquote(url_path)
    # strip query/fragment already removed by caller, but be safe
    decoded = decoded.split("?", 1)[0].split("#", 1)[0]
    if "\x00" in decoded:
        return None
    decoded = decoded.replace("\\", "/")
    if "\x00" in decoded:
        return None
    if decoded in ("", "/"):
        decoded = "/index.html"
    if decoded.startswith("/fluxStream/"):
        decoded = decoded[len("/fluxStream"):]
    elif decoded == "/fluxStream":
        decoded = "/index.html"
    rel = decoded.lstrip("/")
    if not rel:
        rel = "index.html"
    parts = rel.split("/")
    if any(part in ("", ".", "..") for part in parts):
        return None
    if any(part.startswith(".") for part in parts):
        return None
    ext = os.path.splitext(parts[-1])[1].lower()
    if ext not in ALLOWED_EXTENSIONS:
        return None
    full = os.path.realpath(os.path.join(HERE_REAL, *parts))
    try:
        if os.path.commonpath([HERE_REAL, full]) != HERE_REAL:
            return None
    except ValueError:
        return None
    if not os.path.isfile(full):
        return None
    return full, rel


TITLES = [
    # (id, type, title, year, rating, genres, overview)
    ("tt0000001", "series", "Severance Vale", "2025", "8.4", ["Thriller", "Sci-Fi"], "Employees surgically split their memories between work and life — until the two halves start comparing notes."),
    ("tt0000002", "movie", "The Last Projectionist", "2024", "7.9", ["Drama"], "A dying single-screen cinema, one final reel, and the projectionist who refuses to let the light go out."),
    ("tt0000003", "series", "Monsoon District", "2025", "8.1", ["Crime", "Drama"], "A detective returns to the flooded city of her childhood to solve the one case she never closed."),
    ("tt0000004", "movie", "Paper Planets", "2023", "7.4", ["Animation", "Family"], "Two siblings build a cardboard rocket and accidentally launch the whole street into orbit."),
    ("tt0000005", "movie", "Winter Cartographer", "2024", "8.0", ["Adventure"], "Mapping a coastline that redraws itself every spring, a lone cartographer charts the impossible."),
    ("tt0000006", "series", "Static", "2025", "7.7", ["Horror", "Mystery"], "A pirate radio station broadcasts the numbers. Everyone who writes them down disappears."),
    ("tt0000007", "movie", "The Salt Road", "2022", "8.2", ["Drama", "History"], "Three generations of a salt-trading family walk the desert road one last time."),
    ("tt0000008", "series", "Kitchen League", "2024", "7.8", ["Comedy"], "Rival street-food stalls battle for the Golden Ladle in a city league run by chaos."),
    ("tt0000009", "movie", "Perihelion", "2025", "8.6", ["Sci-Fi", "Thriller"], "A solar observation crew watches something orbit the sun that was never launched by anyone."),
    ("tt0000010", "series", "The Archivists", "2023", "8.3", ["Fantasy", "Drama"], "Guardians of a library that stores memories as physical books discover a volume with their own names written in it."),
    ("tt0000011", "movie", "Highwater", "2024", "7.6", ["Thriller"], "When the levee fails at dawn, a town has six hours to decide who gets to the bridge."),
    ("tt0000012", "series", "Small Mercies", "2025", "8.8", ["Drama"], "A hospice nurse and her patients trade last wishes in a seaside town that time forgot."),
    ("tt0000013", "movie", "Neon Cartel", "2023", "7.2", ["Action", "Crime"], "A courier with one rule — never open the package — breaks it at kilometre zero."),
    ("tt0000014", "series", "Low Orbit", "2024", "8.5", ["Sci-Fi"], "Six strangers share one space station, one dwindling oxygen supply, and no way home yet."),
    ("tt0000015", "movie", "The Beekeeper's Daughter", "2025", "7.9", ["Drama", "Romance"], "A beekeeper rebuilds her mother's orchard and falls for the man who came to buy it."),
    ("tt0000016", "series", "Ghost Frequency", "2022", "7.5", ["Mystery"], "A late-night DJ takes a call from someone claiming to be calling from 1987."),
    ("tt0000017", "movie", "Atlas & Ivy", "2024", "8.1", ["Comedy", "Romance"], "A cartographer and a botanist keep meeting in every city on earth — by accident, allegedly."),
    ("tt0000018", "series", "Iron Harvest", "2025", "8.7", ["War", "Drama"], "Two farming families on opposite sides of a river, one harvest that decides everything."),
    ("tt0000019", "movie", "The Ninth Lighthouse", "2024", "8.4", ["Horror", "Mystery"], "Nine lighthouses, nine keepers, and a fog that counts backwards."),
    ("tt0000020", "series", "Paper Empire", "2025", "8.1", ["Crime", "Drama"], "A forgery ring so good the bank prints its fakes at the mint."),
    ("tt0000021", "movie", "Hold the Line", "2023", "7.8", ["Action"], "A night-train conductor discovers the cargo manifest is a lie."),
    ("tt0000022", "series", "The Glass Orchard", "2025", "8.9", ["Fantasy", "Drama"], "Every tree in the orchard remembers a different version of the family."),
    ("tt0000023", "movie", "Velvet Static", "2024", "7.6", ["Romance", "Drama"], "Two late-night radio hosts fall for each other over the airwaves."),
    ("tt0000024", "series", "Deep Current", "2025", "8.2", ["Sci-Fi", "Thriller"], "A submarine crew finds a signal from below the trench floor — and it answers back."),
    ("tt0000025", "movie", "The Clockmaker's Son", "2022", "8.0", ["Drama"], "Every clock in town stops at the same second. Only one family notices why."),
    ("tt0000026", "series", "Amber District", "2024", "7.7", ["Mystery"], "A missing person returns after eleven years with no memory of where — or when — she was."),
]


def hue(seed: str) -> int:
    return int(hashlib.sha256(seed.encode()).hexdigest()[:2], 16) * 360 // 256


def svg_art(seed: str, w: int, h: int, label: str) -> bytes:
    h1 = hue(seed)
    h2 = (h1 + 70) % 360
    text = label.replace("&", "&amp;").replace("<", "&lt;")[:28]
    # No burned-in title text: the UI renders the title itself (double-title bug).
    svg = (
        f"<svg xmlns='http://www.w3.org/2000/svg' width='{w}' height='{h}' viewBox='0 0 {w} {h}'>"
        f"<defs><linearGradient id='g' x1='0' y1='0' x2='1' y2='1'>"
        f"<stop offset='0' stop-color='hsl({h1},55%,32%)'/><stop offset='1' stop-color='hsl({h2},60%,16%)'/>"
        f"</linearGradient></defs>"
        f"<rect width='{w}' height='{h}' fill='url(#g)'/>"
        f"<circle cx='{w * 0.78}' cy='{h * 0.22}' r='{h * 0.42}' fill='hsl({h2},70%,55%)' opacity='0.35'/>"
        f"<circle cx='{w * 0.18}' cy='{h * 0.78}' r='{h * 0.3}' fill='hsl({h1},65%,50%)' opacity='0.28'/>"
        f"</svg>"
    )
    return svg.encode()


def item_json(t, kind="card"):
    tid, typ, title, year, rating, genres, overview = t
    if kind == "card":
        poster = f"/mockimg/{tid}/400/600"
        backdrop = f"/mockimg/{tid}b/960/540"
    else:
        poster = f"/mockimg/{tid}/400/600"
        backdrop = f"/mockimg/{tid}b/1600/900"
    return {
        "id": tid, "type": typ, "title": title, "year": year, "rating": rating,
        "genres": genres, "overview": overview, "poster": poster,
        "backdrop": backdrop, "logo": f"/mocklogo/{tid}",
    }


def detail_json(t):
    tid, typ, title, year, rating, genres, overview = t
    d = item_json(t, kind="detail")
    d.update({
        "runtime": "1h 58m" if typ == "movie" else "3 Seasons",
        "ageRating": "PG-13",
        "cast": [
            {"name": "Asha Raman", "role": "Lead", "photo": f"/mockimg/{tid}c1/200/200"},
            {"name": "Diego Fuentes", "role": "Support", "photo": None},
            {"name": "Mei-Lin Cho", "role": "Support", "photo": f"/mockimg/{tid}c3/200/200"},
            {"name": "Tomás Rivera", "role": "Guest", "photo": None},
        ],
        "directors": ["Jordan Ellis"],
        "writers": ["Priya Nair", "Sam Okafor"],
    })
    if typ == "series":
        eps = []
        for s in (1, 2):
            for e in range(1, 9):
                eps.append({
                    "season": s, "episode": e,
                    "title": f"{title}: Chapter {e}",
                    "overview": "A turning point nobody saw coming, and a door left open at the end.",
                    "thumbnail": f"/mockimg/{tid}s{s}e{e}/480/270",
                    "released": f"2025-0{min(s + e, 9)}-15",
                })
        d["episodes"] = eps
    else:
        d["episodes"] = []
    return d


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def send_bytes(self, code, body, ctype):
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store, no-cache, must-revalidate, max-age=0")
        self.send_header("Pragma", "no-cache")
        self.send_header("Expires", "0")
        self.end_headers()
        if getattr(self, "_head_only", False):
            return
        self.wfile.write(body)

    def send_json(self, obj, code=200):
        self.send_bytes(code, json.dumps(obj).encode(), "application/json")

    def do_POST(self):
        length = int(self.headers.get("Content-Length") or 0)
        if length:
            self.rfile.read(length)
        if self.path.startswith("/api/request"):
            self.send_json({"ok": True})
        else:
            self.send_json({"error": "not found"}, 404)

    def do_HEAD(self):
        self._head_only = True
        try:
            self.do_GET()
        finally:
            self._head_only = False

    def do_GET(self):
        parsed = urllib.parse.urlparse(self.path)
        path = parsed.path
        qs = urllib.parse.parse_qs(parsed.query)

        resolved = resolve_static_path(path)
        if resolved is not None:
            full, rel = resolved
            ext = os.path.splitext(full)[1].lower()
            if ext in (".html", ".js", ".css", ".json", ".txt", ".svg"):
                body = open(full, encoding="utf-8").read()
                body = body.replace("__TOKEN__", TOKEN)
                self.send_bytes(200, body.encode("utf-8"), MIME_TYPES.get(ext, "text/plain; charset=utf-8"))
            else:
                body = open(full, "rb").read()
                self.send_bytes(200, body, MIME_TYPES.get(ext, "application/octet-stream"))
            return
        if path == "/api/home":
            movies = [item_json(t) for t in TITLES if t[1] == "movie"]
            series = [item_json(t) for t in TITLES if t[1] == "series"]
            rows = [
                {"title": "Trending Movies", "items": movies},
                {"title": "Trending Series", "items": series},
                {"title": "Top Rated Movies", "items": list(reversed(movies))},
                {"title": "Top Rated Series", "items": list(reversed(series))},
            ]
            self.send_json({"rows": rows})
            return
        if path == "/api/title":
            tid = (qs.get("id") or [""])[0]
            found = next((t for t in TITLES if t[0] == tid), TITLES[0])
            self.send_json(detail_json(found))
            return
        if path == "/api/search":
            q = ((qs.get("q") or [""])[0]).lower()
            items = [item_json(t) for t in TITLES if q in t[2].lower()] if q else []
            self.send_json({"items": items})
            return
        if path == "/api/now":
            self.send_json({
                "playing": True, "title": "Severance Vale · S2 E5",
                "progress": 0.42, "positionMs": 2520000, "durationMs": 6000000,
                "backdrop": "/mockimg/tt0000001b/1600/900", "poster": "/mockimg/tt0000001/400/600",
            })
            return
        if path.startswith("/mocklogo/"):
            tid = path.rsplit("/", 1)[-1]
            found = next((t for t in TITLES if t[0] == tid), TITLES[0])
            label = found[2].replace("&", "&amp;").replace("<", "&lt;")
            # Condensed heavy type like the app's title artwork (transparent bg).
            fs = 92 if len(label) < 16 else (64 if len(label) < 26 else 48)
            svg = (
                "<svg xmlns='http://www.w3.org/2000/svg' width='900' height='240' viewBox='0 0 900 240'>"
                f"<text x='450' y='150' text-anchor='middle' font-family='Arial Narrow, Arial, sans-serif' "
                f"font-size='{fs}' font-weight='900' letter-spacing='2' fill='white' "
                f"paint-order='stroke' stroke='rgba(0,0,0,0.35)' stroke-width='6'>{label.upper()}</text>"
                "</svg>"
            )
            self.send_bytes(200, svg.encode(), "image/svg+xml")
            return
        if path.startswith("/mockimg/"):
            parts = path.split("/")
            seed = parts[2] if len(parts) > 2 else "x"
            try:
                w = int(parts[3]); h = int(parts[4])
            except Exception:
                w, h = 640, 360
            label = next((t[2] for t in TITLES if t[0] in seed), "Flux")
            self.send_bytes(200, svg_art(seed, w, h, label), "image/svg+xml")
            return
        self.send_json({"error": "not found"}, 404)


class ReusableThreadingHTTPServer(ThreadingHTTPServer):
    allow_reuse_address = True
    daemon_threads = True


if __name__ == "__main__":
    port = int(sys.argv[1]) if len(sys.argv) > 1 else 8765
    httpd = None
    for candidate in range(port, port + 50):
        try:
            httpd = ReusableThreadingHTTPServer(("0.0.0.0", candidate), Handler)
            break
        except OSError:
            print(f"port {candidate} in use, trying {candidate + 1}...")
    if httpd is None:
        raise SystemExit("no free port found")
    print(f"Flux hub preview on http://localhost:{httpd.server_port}/")
    try:
        httpd.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        httpd.server_close()

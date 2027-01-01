#!/usr/bin/env python3
"""Smoke tests for the FluxStream preview server.

Run: python3 fluxStream/smoke_test.py
Exits 0 on success, non-zero on failure.
"""
import os
import sys
import threading
import time
import unittest
import urllib.error
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import preview_server  # noqa: E402

KEY_IDS = [
    "homeView", "hero", "heroTitle", "heroImg", "rows", "homeStatus",
    "searchInput", "searchGrid", "detailsView", "pairModal", "liveError",
    "logoBtn", "navHome",
]


class PreviewServerSmoke(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.httpd = preview_server.ReusableThreadingHTTPServer(
            ("127.0.0.1", 0), preview_server.Handler
        )
        cls.port = cls.httpd.server_port
        cls.base = "http://127.0.0.1:%d" % cls.port
        cls.thread = threading.Thread(target=cls.httpd.serve_forever, daemon=True)
        cls.thread.start()
        # give server a moment
        time.sleep(0.2)

    @classmethod
    def tearDownClass(cls):
        cls.httpd.shutdown()
        cls.httpd.server_close()
        cls.thread.join(timeout=2)

    def _get(self, path):
        with urllib.request.urlopen(self.base + path, timeout=5) as r:
            body = r.read()
            return r.status, r.headers, body

    def test_index_serves(self):
        status, headers, body = self._get("/")
        self.assertEqual(status, 200)
        self.assertIn("text/html", headers.get("Content-Type", ""))
        text = body.decode("utf-8", "replace")
        for ident in KEY_IDS:
            self.assertIn('id="%s"' % ident, text, "missing id %s" % ident)
        self.assertIn("Cache-Control", headers)

    def test_style_css_serves(self):
        status, headers, body = self._get("/fluxStream/style.css")
        self.assertEqual(status, 200)
        self.assertIn("text/css", headers.get("Content-Type", ""))
        self.assertTrue(len(body) > 0)
        self.assertIn("Cache-Control", headers)

    def test_app_js_serves(self):
        status, headers, body = self._get("/app.js")
        self.assertEqual(status, 200)
        ctype = headers.get("Content-Type", "")
        self.assertTrue("javascript" in ctype, ctype)
        self.assertTrue(len(body) > 0)

    def test_version_json(self):
        status, headers, body = self._get("/fluxStream/version.json")
        self.assertEqual(status, 200)
        self.assertIn("application/json", headers.get("Content-Type", ""))

    def test_no_directory_traversal(self):
        for bad in ("/../preview_server.py", "/%2e%2e/preview_server.py",
                    "/fluxStream/../../etc/passwd"):
            try:
                status, headers, body = self._get(bad)
            except urllib.error.HTTPError as e:
                self.assertIn(e.code, (400, 403, 404), (bad, e.code))
                continue
            self.assertNotEqual(status, 200, "traversal succeeded: " + bad)
            self.assertNotIn(b"preview_server", body)

    def test_unknown_returns_404(self):
        with self.assertRaises(urllib.error.HTTPError) as ctx:
            self._get("/does-not-exist.xyz")
        self.assertEqual(ctx.exception.code, 404)

    def test_port_fallback(self):
        occupied = preview_server.ReusableThreadingHTTPServer(("127.0.0.1", 0), preview_server.Handler)
        occ_port = occupied.server_port
        t = threading.Thread(target=occupied.serve_forever, daemon=True)
        t.start()
        time.sleep(0.1)
        httpd = None
        for cand in range(occ_port, occ_port + 10):
            try:
                httpd = preview_server.ReusableThreadingHTTPServer(("127.0.0.1", cand), preview_server.Handler)
                break
            except OSError:
                continue
        self.assertIsNotNone(httpd)
        self.assertNotEqual(httpd.server_port, occ_port)
        httpd.server_close()
        occupied.shutdown()
        occupied.server_close()
        t.join(timeout=2)


def main():
    suite = unittest.defaultTestLoader.loadTestsFromTestCase(PreviewServerSmoke)
    result = unittest.TextTestRunner(verbosity=2).run(suite)
    return 0 if result.wasSuccessful() else 1


if __name__ == "__main__":
    raise SystemExit(main())

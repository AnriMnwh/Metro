#!/usr/bin/env python3
"""A fake SteamGridDB API v2 for debug-build checks (docs/ONLINE.md). Standard library only.

Metro's debug build reads its SteamGridDB base URL from `filesDir/debug-sgdb-base`; scripts/perf/online.sh writes
`http://127.0.0.1:8765` there and runs `adb reverse tcp:8765 tcp:8765`, so the device reaches this server on the Mac
(the debug network security config allows cleartext to 127.0.0.1 only).

Endpoints (all need `Authorization: Bearer <key>`; the key "badkeybadkeybadkey" gets 401):
  GET /search/autocomplete/<term>   one game whose name is the decoded term, so Metro's exact-title match succeeds
  GET /grids/game/<id>?dimensions=  three static grids; `url` and `thumb` point back at /img/...
  GET /img/<id>-<n>.png             a generated PNG (920x430, colour from id and n), no key needed

Every request is appended to the log as one tab-separated line: time, method, path, auth (yes/no), status.

Usage: scripts/dev/fake-sgdb.py [--port 8765] [--log FILE]
"""
import argparse
import hashlib
import json
import struct
import sys
import time
import zlib
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import unquote, urlsplit

BAD_KEY = "badkeybadkeybadkey"
W, H = 920, 430


def game_id(term: str) -> int:
    return int(hashlib.sha1(term.encode()).hexdigest()[:7], 16) + 1


def png(seed: str) -> bytes:
    """A W x H RGB PNG: a solid colour from the seed with a lighter diagonal band, so choices look different."""
    d = hashlib.sha1(seed.encode()).digest()
    base = (40 + d[0] % 160, 40 + d[1] % 160, 40 + d[2] % 160)
    band = tuple(min(255, c + 70) for c in base)
    rows = []
    for y in range(H):
        row = bytearray(b"\x00")
        for x in range(W):
            row += bytes(band if 0 <= (x - y * 2) % 600 < 120 else base)
        rows.append(bytes(row))
    raw = zlib.compress(b"".join(rows), 6)

    def chunk(tag: bytes, data: bytes) -> bytes:
        return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF)

    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", W, H, 8, 2, 0, 0, 0))
            + chunk(b"IDAT", raw) + chunk(b"IEND", b""))


class Handler(BaseHTTPRequestHandler):
    server_version = "fake-sgdb/1"
    log_path = None
    images = {}

    def log_message(self, fmt, *args):  # quiet stderr; the request log below is the record
        pass

    def record(self, status: int, auth: bool):
        line = f"{time.strftime('%H:%M:%S')}\t{self.command}\t{self.path}\t{'yes' if auth else 'no'}\t{status}\n"
        with open(self.log_path, "a") as f:
            f.write(line)

    def send(self, status: int, body: bytes, ctype: str, auth: bool):
        self.send_response(status)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)
        self.record(status, auth)

    def json(self, status: int, obj, auth: bool):
        self.send(status, json.dumps(obj).encode(), "application/json", auth)

    def do_GET(self):
        parts = urlsplit(self.path)
        path = parts.path
        authz = self.headers.get("Authorization", "")
        auth = authz.startswith("Bearer ") and len(authz) > 7
        host = f"http://127.0.0.1:{self.server.server_address[1]}"

        if path.startswith("/img/") and path.endswith(".png"):
            name = path[len("/img/"):-len(".png")]
            body = self.images.get(name)
            if body is None:
                body = self.images[name] = png(name)
            return self.send(200, body, "image/png", auth)

        if not auth:
            return self.json(401, {"success": False, "errors": ["no key"]}, auth)
        if authz[7:] == BAD_KEY:
            return self.json(401, {"success": False, "errors": ["bad key"]}, auth)

        if path.startswith("/search/autocomplete/"):
            term = unquote(path[len("/search/autocomplete/"):])
            data = [{"id": game_id(term), "name": term, "types": ["steam"], "verified": True}]
            return self.json(200, {"success": True, "data": data}, auth)

        if path.startswith("/grids/game/"):
            gid = path[len("/grids/game/"):].strip("/")
            if not gid.isdigit():
                return self.json(404, {"success": False}, auth)
            data = [{"id": int(gid) * 10 + n, "score": 10 - n, "style": "alternate", "width": W, "height": H,
                     "mime": "image/png", "url": f"{host}/img/{gid}-{n}.png", "thumb": f"{host}/img/{gid}-{n}.png"}
                    for n in range(3)]
            return self.json(200, {"success": True, "data": data}, auth)

        return self.json(404, {"success": False}, auth)


def main():
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("--port", type=int, default=8765)
    ap.add_argument("--log", default="fake-sgdb.log")
    a = ap.parse_args()
    Handler.log_path = a.log
    srv = ThreadingHTTPServer(("127.0.0.1", a.port), Handler)
    print(f"fake-sgdb on http://127.0.0.1:{a.port}, log {a.log}", file=sys.stderr, flush=True)
    try:
        srv.serve_forever()
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()

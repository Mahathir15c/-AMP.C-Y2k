#!/usr/bin/env python3
"""Reference AMP.C add-on: serves a folder of your own music. Standard library only.

    python3 reference_server.py ~/Music --port 8787 [--key SECRET]
"""
import argparse, hashlib, json, mimetypes, os, re, sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse, parse_qs, unquote

EXT = {".flac": "flac", ".mp3": "mp3", ".ogg": "ogg", ".opus": "opus", ".m4a": "aac", ".wav": "wav"}


def scan(root):
    tracks = {}
    for d, _, files in os.walk(root):
        for f in files:
            ext = os.path.splitext(f)[1].lower()
            if ext in EXT:
                path = os.path.join(d, f)
                tid = hashlib.sha1(os.path.relpath(path, root).encode()).hexdigest()[:12]
                name = os.path.splitext(f)[0]
                artist, _, title = name.partition(" - ")
                if not title:
                    artist, title = "", name
                tracks[tid] = {"path": path, "fmt": EXT[ext],
                               "meta": {"id": tid, "title": title.strip(), "artists": [artist.strip()] if artist else [],
                                        "album": os.path.basename(d), "duration": 0}}
    return tracks


def make_handler(root, key):
    tracks = scan(root)

    class H(BaseHTTPRequestHandler):
        def log_message(self, *a):
            pass

        def send_json(self, obj, code=200):
            body = json.dumps(obj).encode()
            self.send_response(code)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)

        def base(self):
            return "http://" + self.headers.get("Host", "localhost")

        def authorized(self):
            return not key or self.headers.get("X-API-Key") == key

        def do_GET(self):
            u = urlparse(self.path)
            q = parse_qs(u.query)
            if u.path == "/manifest.json":
                m = {"api": 1, "id": "org.example.referenceserver", "name": "Reference Files", "version": "1.0.0",
                     "description": "Serves a folder of your own music",
                     "protocol": "ampc-http", "capabilities": ["search", "stream", "metadata", "playlists"],
                     "qualities": [{"id": "original", "label": "Original file", "format": "flac"}],
                     "auth": {"type": "api_key", "header": "X-API-Key", "label": "Access key"} if key else {"type": "none"}}
                return self.send_json(m)
            if u.path.startswith("/audio/"):
                return self.audio(u.path[7:])
            if not self.authorized():
                return self.send_json({"error": "bad key"}, 401)
            if u.path == "/search":
                text = (q.get("q", [""])[0]).lower()
                limit = min(int(q.get("limit", ["20"])[0] or 20), 50)
                hits = [t["meta"] for t in tracks.values() if text in (t["meta"]["title"] + " " + " ".join(t["meta"]["artists"])).lower()]
                return self.send_json({"tracks": hits[:limit]})
            # playlists = the sub-folders of the music folder
            if u.path == "/playlists":
                names = sorted({os.path.relpath(t["path"], root).split(os.sep)[0] for t in tracks.values() if os.sep in os.path.relpath(t["path"], root)})
                return self.send_json({"playlists": [{"id": n, "title": n} for n in names]})
            m = re.match(r"^/playlists/(.+)$", u.path)
            if m:
                from urllib.parse import unquote
                n = unquote(m.group(1))
                return self.send_json({"tracks": [t["meta"] for t in tracks.values() if os.path.relpath(t["path"], root).split(os.sep)[0] == n][:50]})
            m = re.match(r"^/track/([0-9a-f]+)$", u.path)
            if m and m.group(1) in tracks:
                return self.send_json({"track": tracks[m.group(1)]["meta"], "qualities": ["original"]})
            m = re.match(r"^/stream/([0-9a-f]+)$", u.path)
            if m and m.group(1) in tracks:
                t = tracks[m.group(1)]
                return self.send_json({"url": self.base() + "/audio/" + m.group(1), "format": t["fmt"]})
            self.send_json({"error": "not found"}, 404)

        def audio(self, tid):
            t = tracks.get(unquote(tid))
            if not t:
                return self.send_json({"error": "not found"}, 404)
            size = os.path.getsize(t["path"])
            start, end = 0, size - 1
            rng = re.match(r"bytes=(\d*)-(\d*)", self.headers.get("Range", ""))
            if rng:
                if rng.group(1):
                    start = int(rng.group(1))
                    if rng.group(2):
                        end = min(int(rng.group(2)), size - 1)
                elif rng.group(2):
                    start = max(0, size - int(rng.group(2)))
            if start > end:
                self.send_response(416)
                self.send_header("Content-Range", "bytes */%d" % size)
                self.end_headers()
                return
            self.send_response(206 if rng else 200)
            self.send_header("Content-Type", mimetypes.guess_type(t["path"])[0] or "audio/" + t["fmt"])
            self.send_header("Accept-Ranges", "bytes")
            self.send_header("Content-Length", str(end - start + 1))
            if rng:
                self.send_header("Content-Range", "bytes %d-%d/%d" % (start, end, size))
            self.end_headers()
            with open(t["path"], "rb") as f:
                f.seek(start)
                left = end - start + 1
                while left > 0:
                    chunk = f.read(min(65536, left))
                    if not chunk:
                        break
                    try:
                        self.wfile.write(chunk)
                    except BrokenPipeError:
                        return
                    left -= len(chunk)

    return H, len(tracks)


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("folder")
    ap.add_argument("--port", type=int, default=8787)
    ap.add_argument("--key", default="")
    a = ap.parse_args()
    handler, n = make_handler(a.folder, a.key)
    print("Serving %d tracks on port %d" % (n, a.port), file=sys.stderr)
    ThreadingHTTPServer(("0.0.0.0", a.port), handler).serve_forever()

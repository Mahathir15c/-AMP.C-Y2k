#!/usr/bin/env python3
"""Checks an add-on URL against AMP.C Add-on API 1. Exit code 0 = everything passed."""
import json, re, sys, time
from urllib.parse import quote
from urllib.request import Request, urlopen

KNOWN = {"search", "stream", "metadata", "artwork", "playlists"}
fails = 0


def get(url, headers):
    t = time.time()
    with urlopen(Request(url, headers=headers), timeout=12) as r:
        return json.loads(r.read(2 << 20).decode("utf-8")), int((time.time() - t) * 1000)


def check(ok, text):
    global fails
    print(("PASS  " if ok else "FAIL  ") + text)
    fails += 0 if ok else 1
    return ok


def main():
    if len(sys.argv) < 2:
        sys.exit("usage: check_addon.py <url> [--key KEY]")
    base = sys.argv[1].rstrip("/")
    if base.endswith("manifest.json"):
        base = base[: -len("manifest.json")].rstrip("/")
    headers = {}
    if "--key" in sys.argv:
        headers["X-API-Key"] = sys.argv[sys.argv.index("--key") + 1]
    m, ms = get(base + "/manifest.json", {})
    check(m.get("api") == 1, "manifest api is 1 (%d ms)" % ms)
    check(bool(m.get("id")) and bool(m.get("name")), "manifest has id and name: %s" % m.get("name"))
    caps = set(m.get("capabilities", []))
    check(bool(caps) and caps <= KNOWN, "capabilities are known: %s" % sorted(caps))
    for q in m.get("qualities", []):
        check(bool(re.fullmatch(r"[A-Za-z0-9._-]{1,32}", q.get("id", ""))), "quality id ok: %s" % q.get("id"))
    check(str(m.get("protocol", "ampc-http")).split("/")[0] == "ampc-http", "protocol is ampc-http (other protocols use a built-in adapter)")
    check(isinstance(m.get("minApp", 0), int), "minApp is a number")
    check(all(isinstance(h, str) for h in m.get("permissions", {}).get("hosts", [])), "permissions.hosts is a list of host names")
    check(m.get("auth", {}).get("type", "none") in ("none", "api_key", "basic", "bearer"), "auth type is supported")
    track = None
    if "search" in caps:
        s, ms = get(base + "/search?q=a&limit=3", headers)
        tr = s.get("tracks", [])
        check(isinstance(tr, list), "search returns tracks (%d results, %d ms)" % (len(tr), ms))
        for t in tr:
            check(bool(t.get("id")) and bool(t.get("title")), "track has id and title: %s" % t.get("title"))
        track = tr[0] if tr else None
    if "stream" in caps and track:
        q = (m.get("qualities") or [{"id": "default"}])[0]["id"]
        s, ms = get(base + "/stream/%s?quality=%s" % (quote(str(track["id"])), quote(q)), headers)
        check(str(s.get("url", "")).startswith(("http://", "https://")), "stream returns a url (%d ms)" % ms)
        if s.get("url"):
            r = urlopen(Request(s["url"], headers={"Range": "bytes=0-99", **s.get("headers", {})}), timeout=12)
            check(r.status == 206, "audio url supports Range requests (HTTP %d)" % r.status)
    if "playlists" in caps:
        p, ms = get(base + "/playlists", headers)
        check(isinstance(p.get("playlists", []), list), "playlists returns a list (%d ms)" % ms)
    if "stream" in caps and track and s.get("url"):
        from urllib.parse import urlparse
        allowed = [base.split("//", 1)[-1].split("/")[0].split(":")[0]] + list(m.get("permissions", {}).get("hosts", []))
        host = urlparse(s["url"]).hostname or ""
        ok = any(host == a or (a.startswith("*.") and (host == a[2:] or host.endswith(a[1:]))) for a in allowed)
        check(ok, "audio host %s is the add-on's own host or declared in permissions.hosts" % host)
    print("\n%s" % ("ALL CHECKS PASSED" if not fails else "%d CHECK(S) FAILED" % fails))
    sys.exit(1 if fails else 0)


try:
    main()
except SystemExit:
    raise
except Exception as e:
    print("FAIL  %s" % (("the add-on answered " + str(e.code) + (" (sign-in needed: use --key)" if e.code == 401 else "")) if hasattr(e, "code") else e))
    sys.exit(1)

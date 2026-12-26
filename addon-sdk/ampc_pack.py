#!/usr/bin/env python3
"""Validates an AMP.C JavaScript extension folder and writes the script's SHA-256 into its manifest.json.

usage: python3 ampc_pack.py <extension folder>            # checks and updates manifest.json
       python3 ampc_pack.py <extension folder> --check    # only checks (exit 1 on any problem)
Needs `node` (>= 18) only for the optional syntax check; every other check is plain Python.
"""
import hashlib, json, os, re, shutil, subprocess, sys

CAPS = {"search": "search", "stream": "getStream", "lyrics": "getLyrics", "playlists": "getPlaylists", "metadata": "getTrack"}
MODULES = {"axios", "qs"}

def main():
    if len(sys.argv) < 2:
        sys.exit(__doc__)
    folder, check = sys.argv[1], "--check" in sys.argv
    mp = os.path.join(folder, "manifest.json")
    m = json.load(open(mp, encoding="utf-8"))
    problems = []
    for k in ("id", "name", "version", "capabilities"):
        if not m.get(k):
            problems.append(f"manifest: missing {k}")
    if m.get("api") != 1: problems.append('manifest: "api" must be 1')
    if m.get("protocol") != "ampc-js": problems.append('manifest: "protocol" must be "ampc-js"')
    if m.get("runtime") != 1: problems.append('manifest: "runtime" must be 1')
    main_name = m.get("main", "main.js")
    if not re.fullmatch(r"[A-Za-z0-9._-]{1,60}(/[A-Za-z0-9._-]{1,60}){0,3}", main_name) or ".." in main_name:
        problems.append("manifest: invalid main path")
    sp = os.path.join(folder, main_name)
    if not os.path.isfile(sp):
        sys.exit(f"script not found: {sp}")
    data = open(sp, "rb").read()
    if len(data) > 1 << 20: problems.append("script is larger than 1 MB")
    src = data.decode("utf-8")
    for mod in sorted(set(re.findall(r"\brequire\s*\(\s*[\"']([^\"']+)[\"']\s*\)", src)) - MODULES):
        problems.append(f"script requires '{mod}', which AMP.C does not provide (available: {sorted(MODULES)})")
    for cap in m.get("capabilities", []):
        fn = CAPS.get(cap)
        if fn and not re.search(r"\b" + fn + r"\s*[(:]", src):
            problems.append(f'capability "{cap}" declared but {fn}() not found in the script')
    hosts = m.get("permissions", {}).get("hosts", [])
    if "*" in hosts: problems.append('"*" is only for MusicFree-format plugins; list the hosts you need')
    node = shutil.which("node")
    if node:
        r = subprocess.run([node, "--check", sp], capture_output=True, text=True)
        if r.returncode: problems.append("syntax: " + r.stderr.strip().splitlines()[-1])
    digest = hashlib.sha256(data).hexdigest()
    if check:
        if m.get("sha256") != digest: problems.append("manifest sha256 does not match the script (run without --check)")
    else:
        m["sha256"] = digest
        json.dump(m, open(mp, "w", encoding="utf-8"), indent=2, ensure_ascii=False)
        open(mp, "a").write("\n")
    for p in problems: print("PROBLEM:", p)
    print(("OK " if not problems else "FAILED ") + f"{m.get('id')} {m.get('version')} sha256={digest[:16]}...")
    sys.exit(1 if problems else 0)

main()

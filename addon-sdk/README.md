# AMP.C Add-on SDK

* `ADDON_API.md`: the AMP.C Add-on API (version 1): manifest, permissions, search, stream, playlists.
* `JS_EXTENSIONS.md`: write an extension in JavaScript that runs inside AMP.C (manifest, API, sandbox limits, compatibility matrix).
* `ampc_pack.py`: validates a JS extension folder and writes its SHA-256.
* `examples/internet-archive/`: a working JS extension (public archive.org API, no account).
* `ADAPTER_GUIDE.md`: how the add-on host works and how to add a protocol adapter.
* `REGISTRY.md` and `registry.example.json`: the repository format.
* `reference_server.py`: a working add-on serving a folder of your own music. Standard library only.
* `check_addon.py`: checks any add-on URL against the protocol.
* `manifest.example.json`: a manifest to start from.

Quick start:

    python3 reference_server.py ~/Music --port 8787
    python3 check_addon.py http://127.0.0.1:8787

Then paste `http://<your-phone-reachable-address>:8787` into AMP.C.

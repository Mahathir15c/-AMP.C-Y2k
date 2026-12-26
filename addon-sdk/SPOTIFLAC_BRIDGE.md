# AMP.C OG48 SpotiFLAC download bridge

OG48 adds a deliberately restricted bridge for SpotiFLAC JavaScript `.sflx` download providers.

## Supported contract

A package must contain root-level `manifest.json` and `index.js`. A download provider declares:

```json
{
  "name": "example-provider",
  "displayName": "Example Provider",
  "version": "1.0.0",
  "type": ["download_provider"],
  "permissions": {
    "network": ["api.example.com", "*.cdn.example.com"],
    "storage": true,
    "file": true
  },
  "qualityOptions": [
    {"id": "best", "label": "Best FLAC", "format": "flac", "kind": "lossless"}
  ]
}
```

The JS module registers an object with a `download(trackID, quality, outputPath, onProgress, options)` method. AMP.C calls it with a per-extension relative output path. The extension can use:

```js
const result = file.download(downloadUrl, outputPath, {
  headers: {"User-Agent": "Example Provider/1.0"}
});
```

`file.download()` is synchronous in this compatibility layer and returns `{path, bytes, contentType}`. The returned path is virtual and confined to AMP.C's private per-extension directory. It cannot access arbitrary Android files.

When the provider returns successfully, AMP.C verifies that the output file exists inside that private directory and plays it through the existing stream player and foreground media service.

## Safety rules
- `permissions.file: true` is mandatory for download providers.
- Every download URL and redirect must pass the extension's declared network-host checks.
- User-supplied headers are filtered; host, connection and content-length headers cannot be overridden.
- Downloads are limited to 512 MiB and 15 minutes, and are written to a `.part` file before publication.
- No external storage or broad storage permission is used.

## Not yet supported
This is a first-pass bridge, not full SpotiFLAC runtime parity. Progress callbacks, Range resume, chunked downloads, FFmpeg/post-processing, signed-session gateway APIs, provider retry modes, and advanced quality fallback are not implemented. Some upstream extensions may therefore remain incompatible. Providers must not be used to bypass DRM, subscriptions, or other access restrictions.

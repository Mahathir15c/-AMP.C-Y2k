# AMP.C Add-on API, version 1

An add-on is a small **web service** that answers a few HTTPS requests with JSON. AMP.C contains no add-on
code: it only talks to the URL the user pastes. Nothing is downloaded or executed, so an add-on can be written in any
language and hosted anywhere (a home server, a VPS, a Raspberry Pi).

> **Responsible use.** An add-on must only serve audio that its operator is allowed to stream to the person using it
> (their own files, public-domain or Creative Commons music, or a service the user is licensed to use through the
> service's official terms). AMP.C ships with no add-ons and does not endorse any.

The user pastes the add-on URL, for example `https://music.example.com/addon` or the full
`https://music.example.com/addon/manifest.json`. All paths below are relative to that base URL.

## Transport rules

* HTTPS is required. Plain HTTP is accepted only for private addresses (`localhost`, `*.local`, `*.lan`, `10.x`,
  `192.168.x`, `172.16-31.x`, `100.64-127.x`) so a server at home works.
* Answers are `application/json` (UTF-8), at most 2 MB. Time limit: 12 seconds.
* Errors use normal HTTP codes: `401` (sign-in needed or wrong), `404` (unknown id), `429` (slow down), `5xx`.
* The add-on must allow the app to call it with no browser cookies; sign-in uses a header (see Authentication).

## 1. `GET /manifest.json` (public, no sign-in)

```json
{
  "api": 1,
  "id": "org.example.myfiles",
  "name": "My Files",
  "version": "1.0.0",
  "description": "Music from my own server",
  "icon": "https://music.example.com/icon.png",
  "website": "https://music.example.com",
  "terms": "https://music.example.com/terms",
  "capabilities": ["search", "stream", "metadata", "artwork", "playlists"],
  "protocol": "ampc-http",
  "minApp": 71,
  "permissions": {"hosts": ["*.cdn.example.com"]},
  "formats": ["flac", "mp3"],
  "qualities": [
    {"id": "original", "label": "Original", "format": "flac", "bitrate": 1411, "sampleRate": 44100, "bitDepth": 16},
    {"id": "320", "label": "MP3 320k", "format": "mp3", "bitrate": 320}
  ],
  "auth": {"type": "api_key", "header": "X-API-Key", "label": "Your access key", "stream": false}
}
```

| Field | Required | Meaning |
|---|---|---|
| `api` | yes | Must be `1`. |
| `id` | yes | Unique reverse-domain id, up to 100 characters. |
| `name` | yes | Shown to the user, up to 100 characters. |
| `capabilities` | yes | Any of `search`, `stream`, `metadata`, `artwork`, `playlists`. At least one. |
| `formats` | no | Lower-case codec names. Filled from `qualities` when omitted. |
| `qualities` | for `stream` | Up to 12 entries. `id` is `A-Z a-z 0-9 . _ -` (1-32 chars). `bitrate` is kbps. |
| `auth.type` | no | `none` (default), `api_key`, `basic`, `bearer`. |
| `auth.stream` | no | `true` when the same sign-in header must also be sent to the audio URL. |
| `protocol` | no | Which adapter speaks to this add-on. Default `ampc-http` (this document). `ampc-http/1` is accepted. |
| `minApp` | no | Lowest AMP.C version code that can run the add-on. Older apps show it as not compatible. |
| `permissions.hosts` | no | Extra hosts the add-on may stream audio from, for example `["*.cdn.example.com"]`. See Permissions. |

AMP.C shows the name, version, capabilities, formats and qualities it finds, so nothing has to be typed in by the user.

## 2. Authentication

The user enters the credential once; AMP.C stores it encrypted with the phone's Keystore and sends it on every call.

| `auth.type` | Header sent |
|---|---|
| `api_key` | `<auth.header>: <key>` (default header `X-API-Key`) |
| `basic` | `Authorization: Basic base64(user:password)` |
| `bearer` | `Authorization: Bearer <token>` |

OAuth sign-in is planned for API 2.

## 3. `GET /search?q=<text>&limit=<n>` (capability `search`)

```json
{"tracks": [
  {"id": "a1b2", "title": "Song", "artists": ["Artist"], "album": "Album", "duration": 215, "artwork": "https://.../cover.jpg"}
]}
```

`id` is any string. `duration` is in seconds. At most 50 tracks are read.

## 4. `GET /track/{id}` (capability `metadata`)

Returns the same fields as one search entry, as `{"track": {...}}`, optionally with
`"qualities": ["original", "320"]` to say which quality ids exist for this track.

## 5. `GET /stream/{id}?quality=<quality id>` (capability `stream`)

```json
{"url": "https://music.example.com/audio/a1b2.flac", "format": "flac", "bitrate": 1411, "sampleRate": 44100, "bitDepth": 16,
 "headers": {"Authorization": "Bearer abc"}}
```

* `url` must be `http(s)`, the same rules as above. The audio must support HTTP `Range` requests so seeking works.
* `headers` is optional (up to 8 simple headers) for audio servers that need their own token.
* `format`, `bitrate`, `sampleRate`, `bitDepth` describe what is really sent; AMP.C shows them to the user. Leave a field
  out when it is unknown. AMP.C never invents values.

## 6. `GET /playlists` and `GET /playlists/{id}` (capability `playlists`)

```json
{"playlists": [{"id": "p1", "title": "Morning", "count": 12}]}
```

`/playlists/{id}` answers with `{"tracks": [ ...same entries as search... ]}` (at most 50 are read).

## Permissions

An add-on may always be called at its own address. Audio is played only from the add-on's own host or from a host it lists in
`permissions.hosts` (`*.example.com` also matches `example.com`). Anything else is blocked and reported to the user. An add-on on a
public address can never point AMP.C at a private-network address. Redirects are not followed when talking to an add-on. The user
sees the permission list before saving. If you stream from a CDN, declare it.

## Protocols, compatibility and errors

`ampc-http` is one protocol. AMP.C reaches other services through *adapters* (see `ADAPTER_GUIDE.md`), for example Subsonic.
An add-on whose protocol or `minApp` this AMP.C cannot run is shown as not compatible and is never started. Use normal HTTP
codes for errors (`401`, `404`, `429`, `5xx`); AMP.C turns them into plain messages and pauses an add-on for five minutes after
three failures in a row.

## Testing and publishing

* `python3 check_addon.py <url> [--key KEY]` runs the same checks as the app's **Test** button.
* `python3 reference_server.py ~/Music` is a complete working add-on in about 150 lines. Copy it.
* To publish, host the service and share the URL. Users paste it under **Stream > Add-ons > Add an add-on**, or you list it in a repository (`REGISTRY.md`).

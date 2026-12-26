# AMP.C repository format

A repository is one JSON file (any https address) that lists add-ons. It only lists addresses: AMP.C inspects each add-on and
asks the user to confirm before saving it.

```json
{
  "format": "ampc-registry",
  "version": 1,
  "name": "My add-on list",
  "addons": [
    {
      "id": "org.example.myfiles",
      "name": "My Files",
      "description": "Music from my own server",
      "url": "https://music.example.com/addon",
      "protocol": "ampc-http",
      "minApp": 71
    }
  ]
}
```

| Field | Meaning |
|---|---|
| `format` | Must be `ampc-registry`. A list in another format is reported as not compatible. |
| `addons[].url` | The add-on address (the same address a user would paste). |
| `addons[].protocol` | Adapter needed. Default `ampc-http`. Entries needing an adapter this AMP.C lacks are shown as not compatible. |
| `addons[].minApp` | Lowest AMP.C version code. |

Users add a repository under **Stream > Add-ons > Repositories**.

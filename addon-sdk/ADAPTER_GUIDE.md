# AMP.C add-on host: architecture and adapter guide

AMP.C does not contain any music service. It contains a **host** that can talk to add-ons through **protocol adapters**.

```
 you type a search / press play
            |
        AddonHub  ── unified search (parallel), playback routing, tests
            |  checks: compatibility · sign-in · health · permissions
            v
     AdapterRegistry ── picks the adapter by the add-on's "protocol"
            |
   ┌────────┴─────────┐
 AmpcHttpAdapter   SubsonicAdapter   <your adapter>
   (Add-on API)     (Navidrome …)
            |
 a search result / a playable address  ──►  stream Player screen (lyrics, seek, controls)
```

Other parts: `AddonStore` (saved add-ons, credentials encrypted with the Keystore), `AddonRepo` (repository lists),
`AddonDiscovery` (add-on apps installed on the phone), `AddonPerm` (what an add-on may do), `AddonHealth` (pauses failing
add-ons), `AddonError` (typed errors).

## What an adapter does, and does not do

An adapter turns a *search* into tracks and a *track* into a playable HTTP(S) address, and may list playlists. It never decodes,
downloads or stores audio, and it must respect the service's sign-in, DRM and licence: an adapter for a service that requires a
subscription must use the user's own sign-in through that service's official interface. Adapters that exist to get around a
service's access controls do not belong in AMP.C.

## Three ways to bring a new source to AMP.C

1. **Implement the AMP.C Add-on API** (`ADDON_API.md`) in a small web service. No change to the app. Any language, any host,
   including a service running on the phone itself.
2. **Companion app on the phone.** Write an Android app that runs a local add-on server (for example on `http://127.0.0.1:8787`)
   and declare a service so AMP.C finds it automatically:

   ```xml
   <service android:name=".AddonService" android:exported="false">
     <intent-filter><action android:name="com.aura.player.ADDON"/></intent-filter>
     <meta-data android:name="ampc.addon.url" android:value="http://127.0.0.1:8787"/>
   </service>
   ```
   It appears under **Stream > Add-ons > Found on this phone**; the user reviews and saves it. This is how a new *protocol* can
   be supported without changing AMP.C: the companion app translates that protocol to the Add-on API.
3. **A built-in adapter** (a new protocol inside AMP.C): subclass `AddonAdapter`, then add one line to
   `AdapterRegistry.ADAPTERS`.

```java
final class MyAdapter extends AddonAdapter {
    String id() { return "my-protocol"; }
    String label() { return "My service"; }
    JSONObject detect(String base) throws Exception { /* null when the address is not this protocol, else a manifest */ }
    List<AddonJson.Track> search(AddonStore.Addon a, String q, int limit) throws Exception { ... }
    AddonJson.Stream resolve(AddonStore.Addon a, AddonJson.Track t, AddonJson.Quality q) throws Exception { ... }
}
```

`detect` returns a manifest-shaped JSON (same fields as `ADDON_API.md`, with `"protocol": "my-protocol"`), so the host can show
name, abilities, sign-in type and permissions before the user saves anything. `SubsonicAdapter.java` is a complete example of an
adapter for a protocol that has no manifest of its own.

## Compatibility

Every manifest is checked before it can be saved or used: the protocol must have an adapter in this AMP.C, `minApp` must not be
newer than the app, `api` must be 1. Anything else is shown as *not compatible* with the reason. AMP.C does not try to run
software written for other apps; a compatibility layer means someone writes an adapter or an add-on for the protocols above.

## Errors

`AddonError` has a kind: `NETWORK`, `AUTH`, `RATE`, `NOT_FOUND`, `PROTOCOL`, `INCOMPATIBLE`, `PERMISSION`, `UNSUPPORTED`. Throw them from
an adapter and the host shows a clear message. Three failures in a row (except sign-in, compatibility and permission problems,
which need the user) pause the add-on for five minutes so it cannot slow down every search.

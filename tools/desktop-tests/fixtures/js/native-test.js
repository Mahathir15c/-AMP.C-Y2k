// An AMP.C-format extension used by the desktop tests: every behaviour the tests need is switched by the search text.
const axios = require("axios");
module.exports = {
  async init() { console.info("init ran"); },
  async search(q, limit) {
    if (q === "throw") throw new Error("boom from extension");
    if (q === "loop") { for (;;) {} }
    if (q === "memory") { const a = []; for (;;) a.push(new Array(100000).fill(1)); }
    if (q === "deep") { const f = n => f(n + 1) + 1; return [{ id: "x", title: String(f(0)) }]; }
    if (q === "evil") { await axios.get("http://127.0.0.1:%PORT%/ok"); await axios.get("http://localhost:%PORT%/ok"); }
    if (q === "secret") { console.log("calling with key " + ampc.config.get("api_key")); return [{ id: "s", title: String(ampc.config.get("api_key")).length + "" }]; }
    if (q === "store") { ampc.storage.set("k", "v1"); return [{ id: "k", title: ampc.storage.get("k") }]; }
    if (q === "timer") { await ampc.sleep(30); return [{ id: "t", title: "after timer" }]; }
    if (q === "local") return [{ id: "1", title: "Local song", artists: ["A", "B"], album: "Al", duration: 61, artwork: "https://example.org/a.jpg", extra: { n: 7 } }];
    const r = await axios.get("http://127.0.0.1:%PORT%/ok");
    return r.data.tracks;
  },
  async getStream(t, quality) { return { url: "http://127.0.0.1:%PORT%/audio/" + t.id + "?q=" + quality + "&extra=" + (t.extra ? t.extra.n : ""), format: "mp3", bitrate: 128 }; },
  async getLyrics(t) { return t.id === "1" ? { synced: "[00:01.00]hello\n[00:02.50]world" } : "plain words only"; }
};

// A MusicFree-format plugin written for the AMP.C tests (own code, own mock API). It follows the public plugin contract:
// module.exports = {platform, version, author, search(query, page, type), getMediaSource(item, quality), getLyric(item)}.
const axios = require("axios");
module.exports = {
  platform: "Mock Source",
  version: "0.2.1",
  author: "AMP.C tests",
  description: "Plugin used by the desktop tests",
  async search(query, page, type) {
    const r = await axios.get("http://127.0.0.1:%PORT%/mf/search", { params: { q: query, page } });
    return { isEnd: true, data: r.data.items.map(i => ({ id: i.id, title: i.name, artist: i.by, album: i.disc, artwork: i.cover, duration: i.sec, secret: "keep-me" })) };
  },
  async getMediaSource(item, quality) {
    if (item.secret !== "keep-me") throw new Error("item was not passed back intact");
    const r = await axios.get("http://127.0.0.1:%PORT%/mf/url", { params: { id: item.id, quality } });
    return { url: r.data.url, headers: { Referer: "http://127.0.0.1" }, userAgent: "mock-agent/1" };
  },
  async getLyric(item) {
    const r = await axios.get("http://127.0.0.1:%PORT%/mf/lrc", { params: { id: item.id } });
    return r.data.lrc ? { rawLrc: r.data.lrc } : null;
  }
};

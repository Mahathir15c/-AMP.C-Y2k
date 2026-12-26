/*
 * AMP.C extension: Internet Archive (archive.org) audio. Public API, no account, no key.
 * Only items that carry a Creative Commons or public-domain licence URL are searched, so everything it plays may be
 * streamed. Each result is one archive.org item; playing it streams the item's first audio file in the chosen format.
 * It supplies no lyrics, and the Archive gives no per-song duration in search results, so none is shown.
 */
const axios = require('axios');
const ORIGIN = 'https://archive.org';
const FORMATS = {
  mp3: ['VBR MP3', '128Kbps MP3', '64Kbps MP3', '192Kbps MP3', '256Kbps MP3', '320Kbps MP3'],
  flac: ['Flac', '24bit Flac'],
  ogg: ['Ogg Vorbis']
};
const LICENCE = '(licenseurl:(*creativecommons.org*) OR licenseurl:(*publicdomain*))';

function first(v) { return Array.isArray(v) ? v[0] : v; }

module.exports = {
  async search(query, limit) {
    const q = '(' + String(query).replace(/[()"\\]/g, ' ') + ') AND mediatype:audio AND ' + LICENCE;
    const r = await axios.get(ORIGIN + '/advancedsearch.php', {
      params: { q, 'fl[]': ['identifier', 'title', 'creator', 'collection'], rows: Math.min(limit || 20, 50), page: 1, output: 'json', sort: 'downloads desc' }
    });
    const docs = (r.data && r.data.response && r.data.response.docs) || [];
    return docs.filter(d => d.identifier && d.title).map(d => ({
      id: d.identifier,
      title: String(first(d.title)),
      artists: d.creator ? [].concat(d.creator).map(String) : [],
      album: '',
      artwork: ORIGIN + '/services/img/' + encodeURIComponent(d.identifier)
    }));
  },

  async getStream(track, quality) {
    const r = await axios.get(ORIGIN + '/metadata/' + encodeURIComponent(track.id));
    const files = (r.data && r.data.files) || [];
    const order = [quality, 'mp3', 'ogg', 'flac'].filter((x, i, a) => x && FORMATS[x] && a.indexOf(x) === i);
    for (const q of order) {
      const f = files.find(x => FORMATS[q].indexOf(x.format) >= 0 && x.source !== 'metadata');
      if (f) {
        const out = { url: ORIGIN + '/download/' + encodeURIComponent(track.id) + '/' + f.name.split('/').map(encodeURIComponent).join('/'), format: q };
        const kbps = parseInt(f.format, 10);
        if (q === 'mp3' && /Kbps/.test(f.format) && kbps) out.bitrate = kbps;
        return out;
      }
    }
    throw new Error('this item has no audio file in a supported format');
  }
};

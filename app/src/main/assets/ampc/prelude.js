/* AMP.C 14 extension prelude. Runs first in every extension runtime (QuickJS, no host objects except __host). */
(function (g) {
  'use strict';
  var H = g.__host;
  delete g.__host;   // extensions get the documented APIs below, not the raw bridge
  function hide(o, k, v) { Object.defineProperty(o, k, { value: v, enumerable: false, writable: true, configurable: true }); }
  function slice(a, n) { return Array.prototype.slice.call(a, n); }
  function str(x) { if (typeof x === 'string') return x; try { var j = JSON.stringify(x); return j === undefined ? String(x) : j; } catch (e) { return String(x); } }
  function fmt(a) { return slice(a, 0).map(str).join(' '); }
  function log(level) { return function () { H('log', level + '\n' + fmt(arguments)); }; }
  g.console = { log: log('info'), info: log('info'), warn: log('warn'), error: log('error'), debug: log('debug') };

  // ---- timers: virtual clock; a timer never runs before its turn, and the host sleeps (capped) to honour the delay
  var timers = [], seq = 0, clock = 0;
  g.setTimeout = function (fn, ms) { var id = ++seq; timers.push({ id: id, at: clock + Math.max(0, +ms || 0), fn: fn, args: slice(arguments, 2) }); return id; };
  g.clearTimeout = function (id) { timers = timers.filter(function (t) { return t.id !== id; }); };
  g.setInterval = function () { throw new Error('setInterval is not available in AMP.C extensions'); };
  hide(g, '__pump', function () {
    if (!timers.length) return false;
    timers.sort(function (a, b) { return a.at - b.at || a.id - b.id; });
    var t = timers.shift(), wait = Math.min(Math.max(0, t.at - clock), 5000);
    if (wait > 0) H('sleep', String(wait));
    clock = Math.max(clock, t.at);
    t.fn.apply(null, t.args);
    return true;
  });

  // ---- base64
  var B64 = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/';
  g.btoa = function (s) {
    s = String(s); var o = '', i = 0, a, b, c;
    for (; i < s.length; i += 3) {
      a = s.charCodeAt(i); b = s.charCodeAt(i + 1); c = s.charCodeAt(i + 2);
      if (a > 255 || b > 255 || c > 255) throw new Error('btoa: character out of range');
      o += B64[a >> 2] + B64[((a & 3) << 4) | (b >> 4 || 0)] + (i + 1 < s.length ? B64[((b & 15) << 2) | (c >> 6 || 0)] : '=') + (i + 2 < s.length ? B64[c & 63] : '=');
    }
    return o;
  };
  g.atob = function (s) {
    s = String(s).replace(/[=\s]+$/g, ''); var o = '', bits = 0, n = 0, i, v;
    for (i = 0; i < s.length; i++) {
      v = B64.indexOf(s[i]); if (v < 0) throw new Error('atob: invalid character');
      bits = (bits << 6) | v; n += 6;
      if (n >= 8) { n -= 8; o += String.fromCharCode((bits >> n) & 255); }
    }
    return o;
  };

  // ---- qs (stringify / parse, flat and one-level arrays)
  var qs = {
    stringify: function (o) {
      return Object.keys(o || {}).filter(function (k) { return o[k] !== undefined && o[k] !== null; }).map(function (k) {
        var v = o[k];
        return Array.isArray(v) ? v.map(function (x) { return encodeURIComponent(k) + '=' + encodeURIComponent(x); }).join('&') : encodeURIComponent(k) + '=' + encodeURIComponent(typeof v === 'object' ? JSON.stringify(v) : v);
      }).join('&');
    },
    parse: function (s) {
      var o = {}; String(s || '').replace(/^\?/, '').split('&').forEach(function (p) {
        if (!p) return; var i = p.indexOf('='), k = decodeURIComponent((i < 0 ? p : p.slice(0, i)).replace(/\+/g, ' ')), v = i < 0 ? '' : decodeURIComponent(p.slice(i + 1).replace(/\+/g, ' '));
        if (k in o) o[k] = [].concat(o[k], v); else o[k] = v;
      }); return o;
    }
  };

  // ---- fetch: the host checks the address against the extension's declared hosts
  function response(r, url) {
    var lower = {}; Object.keys(r.headers || {}).forEach(function (k) { lower[k.toLowerCase()] = r.headers[k]; });
    return {
      ok: r.status >= 200 && r.status < 300, status: r.status, statusText: r.statusText || '', url: url,
      headers: { get: function (n) { var v = lower[String(n).toLowerCase()]; return v === undefined ? null : v; } },
      text: function () { return Promise.resolve(r.body); },
      json: function () { return new Promise(function (ok) { ok(JSON.parse(r.body)); }); },
      arrayBuffer: function () { var a=(function(){ var s=g.atob(r.bodyBase64||g.btoa(r.body||'')), a=new Uint8Array(s.length), i; for(i=0;i<s.length;i++)a[i]=s.charCodeAt(i)&255; return a; })(); return g.__format==='spotiflac' ? a : Promise.resolve(a); }
    };
  }
  function rawHttp(url, o) {
    o = o || {};
    var body = o.body === undefined || o.body === null ? null : (typeof o.body === 'string' ? o.body : (typeof o.body === 'object' && !(o.body instanceof Uint8Array) ? JSON.stringify(o.body) : String(o.body)));
    return JSON.parse(H('http', JSON.stringify({ url: String(url), method: String(o.method || 'GET').toUpperCase(), headers: o.headers || {}, body: body, timeout: o.timeout || 0, binary: !!o.binary })));
  }
  g.fetch = function (url, o) {
    o = o || {}; var req = merge(o, { binary: true });
    var res = response(rawHttp(url, req), String(url));
    return g.__format === 'spotiflac' ? res : Promise.resolve(res);
  };

  // ---- axios subset: request/get/post/put/delete/head, create, defaults, params, baseURL, validateStatus, JSON bodies
  function merge(a, b) { var o = {}, k; for (k in a) o[k] = a[k]; for (k in (b || {})) o[k] = k === 'headers' ? merge(a.headers, b.headers) : b[k]; return o; }
  function makeAxios(defaults) {
    function request(cfg) {
      return new Promise(function (resolve, reject) {
        cfg = merge(inst.defaults, cfg);
        var url = String(cfg.url || ''), headers = {}, data = cfg.data, h;
        if (cfg.baseURL && !/^[a-z][a-z0-9+.-]*:/i.test(url)) url = cfg.baseURL.replace(/\/+$/, '') + '/' + url.replace(/^\/+/, '');
        var q = cfg.params ? qs.stringify(cfg.params) : '';
        if (q) url += (url.indexOf('?') < 0 ? '?' : '&') + q;
        for (h in (cfg.headers || {})) if (cfg.headers[h] !== undefined && cfg.headers[h] !== null) headers[h] = String(cfg.headers[h]);
        if (data !== undefined && data !== null && typeof data !== 'string') {
          var ct = Object.keys(headers).filter(function (k) { return k.toLowerCase() === 'content-type'; })[0];
          if (ct && /x-www-form-urlencoded/.test(headers[ct])) data = qs.stringify(data);
          else { data = JSON.stringify(data); if (!ct) headers['Content-Type'] = 'application/json'; }
        }
        var r = rawHttp(url, { method: cfg.method || 'get', headers: headers, body: data, timeout: cfg.timeout, binary: cfg.responseType === 'arraybuffer' });
        var out = r.body;
        if (cfg.responseType === 'arraybuffer') { var bin = g.atob(r.bodyBase64 || g.btoa(r.body || '')); out = new Uint8Array(bin.length); for (var bi=0;bi<bin.length;bi++) out[bi]=bin.charCodeAt(bi)&255; }
        if (cfg.responseType !== 'text' && cfg.responseType !== 'arraybuffer') { try { out = JSON.parse(r.body); } catch (e) { out = r.body; } }
        var res = { data: out, status: r.status, statusText: r.statusText || '', headers: r.headers || {}, config: cfg, request: {} };
        var valid = cfg.validateStatus || function (s) { return s >= 200 && s < 300; };
        if (valid(r.status)) { resolve(res); return; }
        var err = new Error('Request failed with status code ' + r.status);
        err.isAxiosError = true; err.response = res; err.config = cfg; reject(err);
      });
    }
    function inst(cfg, cfg2) { return typeof cfg === 'string' ? request(merge(cfg2 || {}, { url: cfg })) : request(cfg); }
    inst.defaults = merge({ headers: {}, method: 'get', timeout: 0 }, defaults);
    inst.request = request;
    ['get', 'delete', 'head', 'options'].forEach(function (m) { inst[m] = function (url, cfg) { return request(merge(cfg || {}, { url: url, method: m })); }; });
    ['post', 'put', 'patch'].forEach(function (m) { inst[m] = function (url, data, cfg) { return request(merge(cfg || {}, { url: url, data: data, method: m })); }; });
    inst.create = function (d) { return makeAxios(merge(inst.defaults, d)); };
    inst.isAxiosError = function (e) { return !!(e && e.isAxiosError); };
    inst.all = function (p) { return Promise.all(p); };
    return inst;
  }
  var axios = makeAxios({});
  axios.default = axios;
  // ======================================================================================================
  // SpotiFLAC / Mornye compatibility surface (OG51). Everything below goes through the permission-checked host:
  // no Node, no raw file system, no process. Paths are virtual and confined to the extension's private folder.
  // ======================================================================================================
  function parse(s) { try { return JSON.parse(s); } catch (e) { return null; } }
  function b64ToBytes(b) { var s = g.atob(b || ''), a = new Uint8Array(s.length), i; for (i = 0; i < s.length; i++) a[i] = s.charCodeAt(i) & 255; return a; }
  function bytesToB64(x) { var s = '', i; for (i = 0; i < (x && x.length || 0); i++) s += String.fromCharCode(Number(x[i]) & 255); return g.btoa(s); }
  function utf8Encode(str) {
    str = String(str); var out = [], i, c, d;
    for (i = 0; i < str.length; i++) {
      c = str.charCodeAt(i);
      if (c >= 0xD800 && c < 0xDC00 && i + 1 < str.length && (d = str.charCodeAt(i + 1)) >= 0xDC00 && d < 0xE000) { c = 0x10000 + ((c - 0xD800) << 10) + (d - 0xDC00); i++; }
      if (c < 0x80) out.push(c);
      else if (c < 0x800) out.push(0xC0 | (c >> 6), 0x80 | (c & 63));
      else if (c < 0x10000) out.push(0xE0 | (c >> 12), 0x80 | ((c >> 6) & 63), 0x80 | (c & 63));
      else out.push(0xF0 | (c >> 18), 0x80 | ((c >> 12) & 63), 0x80 | ((c >> 6) & 63), 0x80 | (c & 63));
    }
    return new Uint8Array(out);
  }
  function utf8Decode(b) {
    var s = '', i = 0, c, c2, c3, c4, cp;
    while (i < b.length) {
      c = b[i++];
      if (c < 0x80) s += String.fromCharCode(c);
      else if (c >= 0xC0 && c < 0xE0 && i < b.length) { c2 = b[i++]; s += String.fromCharCode(((c & 31) << 6) | (c2 & 63)); }
      else if (c >= 0xE0 && c < 0xF0 && i + 1 < b.length) { c2 = b[i++]; c3 = b[i++]; s += String.fromCharCode(((c & 15) << 12) | ((c2 & 63) << 6) | (c3 & 63)); }
      else if (c >= 0xF0 && i + 2 < b.length) { c2 = b[i++]; c3 = b[i++]; c4 = b[i++]; cp = (((c & 7) << 18) | ((c2 & 63) << 12) | ((c3 & 63) << 6) | (c4 & 63)) - 0x10000; s += String.fromCharCode(0xD800 + (cp >> 10), 0xDC00 + (cp & 1023)); }
      else s += '\uFFFD';
    }
    return s;
  }
  if (typeof g.TextEncoder === 'undefined') g.TextEncoder = function () { this.encoding = 'utf-8'; }, g.TextEncoder.prototype.encode = function (s) { return utf8Encode(s === undefined ? '' : s); };
  if (typeof g.TextDecoder === 'undefined') g.TextDecoder = function () { this.encoding = 'utf-8'; }, g.TextDecoder.prototype.decode = function (b) { return b ? utf8Decode(b instanceof ArrayBuffer ? new Uint8Array(b) : b) : ''; };
  if (typeof g.queueMicrotask === 'undefined') g.queueMicrotask = function (fn) { Promise.resolve().then(fn); };
  if (typeof g.structuredClone === 'undefined') g.structuredClone = function (v) { return v === undefined ? v : JSON.parse(JSON.stringify(v)); };
  if (typeof g.Intl === 'undefined') {
    g.Intl = {
      DateTimeFormat: function () {
        var tz = H('sys.timezone', '') || 'UTC';
        return { resolvedOptions: function () { return { timeZone: tz, locale: 'en-US', calendar: 'gregory', numberingSystem: 'latn' }; }, format: function (d) { return new Date(d === undefined ? Date.now() : d).toISOString(); } };
      },
      NumberFormat: function () { return { format: function (n) { return String(n); }, resolvedOptions: function () { return { locale: 'en-US' }; } }; }
    };
  }

  // ---- URLSearchParams / URL (QuickJS has neither)
  function formEnc(s) { return encodeURIComponent(String(s)).replace(/%20/g, '+').replace(/[!'()~]/g, function (c) { return '%' + c.charCodeAt(0).toString(16).toUpperCase(); }); }
  function formDec(s) { s = String(s).replace(/\+/g, ' '); try { return decodeURIComponent(s); } catch (e) { return s.replace(/%([0-9a-f]{2})/gi, function (m, h) { return String.fromCharCode(parseInt(h, 16)); }); } }
  function USP(init, owner) {
    var list = [], self = this;
    hide(this, '_l', list); hide(this, '_o', owner || null);
    if (init && typeof init === 'object' && typeof init[Symbol.iterator] === 'function' && !(init instanceof USP)) {
      Array.from(init).forEach(function (p) { list.push([String(p[0]), String(p[1])]); });
    } else if (init instanceof USP) {
      init._l.forEach(function (p) { list.push([p[0], p[1]]); });
    } else if (init && typeof init === 'object') {
      Object.keys(init).forEach(function (k) { list.push([k, String(init[k])]); });
    } else if (init) {
      String(init).replace(/^\?/, '').split('&').forEach(function (p) { if (!p) return; var i = p.indexOf('='); list.push([formDec(i < 0 ? p : p.slice(0, i)), formDec(i < 0 ? '' : p.slice(i + 1))]); });
    }
  }
  USP.prototype._u = function () { if (this._o) this._o._setSearch(this.toString()); };
  USP.prototype.append = function (k, v) { this._l.push([String(k), String(v)]); this._u(); };
  USP.prototype['delete'] = function (k) { k = String(k); for (var i = this._l.length - 1; i >= 0; i--) if (this._l[i][0] === k) this._l.splice(i, 1); this._u(); };
  USP.prototype.get = function (k) { k = String(k); for (var i = 0; i < this._l.length; i++) if (this._l[i][0] === k) return this._l[i][1]; return null; };
  USP.prototype.getAll = function (k) { k = String(k); return this._l.filter(function (p) { return p[0] === k; }).map(function (p) { return p[1]; }); };
  USP.prototype.has = function (k) { return this.get(k) !== null; };
  USP.prototype.set = function (k, v) { k = String(k); v = String(v); var f = false, out = []; this._l.forEach(function (p) { if (p[0] === k) { if (!f) { f = true; out.push([k, v]); } } else out.push(p); }); if (!f) out.push([k, v]); this._l.length = 0; out.forEach(function (p) { this._l.push(p); }, this); this._u(); };
  USP.prototype.sort = function () { this._l.sort(function (a, b) { return a[0] < b[0] ? -1 : a[0] > b[0] ? 1 : 0; }); this._u(); };
  USP.prototype.forEach = function (fn, t) { this._l.slice().forEach(function (p) { fn.call(t, p[1], p[0], this); }, this); };
  USP.prototype.keys = function () { return this._l.map(function (p) { return p[0]; })[Symbol.iterator](); };
  USP.prototype.values = function () { return this._l.map(function (p) { return p[1]; })[Symbol.iterator](); };
  USP.prototype.entries = function () { return this._l.map(function (p) { return [p[0], p[1]]; })[Symbol.iterator](); };
  USP.prototype[Symbol.iterator] = USP.prototype.entries;
  USP.prototype.toString = function () { return this._l.map(function (p) { return formEnc(p[0]) + '=' + formEnc(p[1]); }).join('&'); };
  Object.defineProperty(USP.prototype, 'size', { get: function () { return this._l.length; } });
  var DEFPORT = { 'http:': '80', 'https:': '443', 'ws:': '80', 'wss:': '443', 'ftp:': '21' };
  function pathClean(p) {
    var out = [], parts = p.split('/'), i;
    for (i = 0; i < parts.length; i++) {
      if (parts[i] === '..') { if (out.length > 1) out.pop(); if (i === parts.length - 1) out.push(''); }
      else if (parts[i] === '.') { if (i === parts.length - 1) out.push(''); }
      else out.push(parts[i]);
    }
    return out.join('/');
  }
  function encPath(s) { return encodeURI(s).replace(/%25([0-9A-Fa-f]{2})/g, '%$1').replace(/[?#]/g, function (c) { return c === '?' ? '%3F' : '%23'; }); }
  function URLc(input, base) {
    var m, s = String(input).replace(/^[\s\u0000-\u0020]+|[\s\u0000-\u0020]+$/g, '').replace(/[\t\r\n]/g, '');
    var RX = /^([a-zA-Z][a-zA-Z0-9+.-]*:)(?:\/\/(?:([^\/?#@]*)@)?(\[[^\]]*\]|[^\/?#:]*)(?::(\d*))?)?([^?#]*)(\?[^#]*)?(#.*)?$/;
    m = RX.exec(s);
    if (!m && base !== undefined) {
      var b = base instanceof URLc ? base : new URLc(base);
      if (s.slice(0, 2) === '//') return URLc.call(this, b.protocol + s, undefined);
      var path, search = '', hash = '', hi = s.indexOf('#'), si;
      if (hi >= 0) { hash = s.slice(hi); s = s.slice(0, hi); }
      si = s.indexOf('?'); if (si >= 0) { search = s.slice(si); s = s.slice(0, si); }
      if (s === '') { path = b.pathname; if (si < 0) search = b.search; }
      else if (s.charAt(0) === '/') path = s;
      else path = b.pathname.replace(/[^\/]*$/, '') + s;
      return URLc.call(this, b.protocol + '//' + (b.username ? b.username + (b.password ? ':' + b.password : '') + '@' : '') + b.host + path + search + hash, undefined);
    }
    if (!m) throw new TypeError('Invalid URL: ' + input);
    var proto = m[1].toLowerCase(), special = !!DEFPORT[proto], host = (m[3] || '').toLowerCase();
    if (special && !host && proto !== 'file:') throw new TypeError('Invalid URL: ' + input);
    var user = '', pass = '';
    if (m[2]) { var ci = m[2].indexOf(':'); user = ci < 0 ? m[2] : m[2].slice(0, ci); pass = ci < 0 ? '' : m[2].slice(ci + 1); }
    var port = m[4] || ''; if (port === DEFPORT[proto]) port = '';
    var pathname = m[5] || (special ? '/' : ''); if (special) { if (pathname.charAt(0) !== '/') pathname = '/' + pathname; pathname = pathClean(encPath(pathname)); } else pathname = encPath(pathname);
    var search2 = m[6] && m[6] !== '?' ? encodeURI(m[6]).replace(/%25([0-9A-Fa-f]{2})/g, '%$1') : '', hash2 = m[7] && m[7] !== '#' ? encodeURI(m[7]).replace(/%25([0-9A-Fa-f]{2})/g, '%$1') : '';
    var self = this;
    this.protocol = proto; this.username = user; this.password = pass; this.hostname = host; this.port = port; this.pathname = pathname; this.search = search2; this.hash = hash2;
    hide(this, '_sp', new USP(search2, this));
    hide(this, '_setSearch', function (q) { self.search = q ? '?' + q : ''; });
  }
  Object.defineProperty(URLc.prototype, 'searchParams', { get: function () { var s = this.search; if (this._sp.toString() !== s.replace(/^\?/, '')) { Object.defineProperty(this, '_sp', { value: new USP(s, this), writable: true, configurable: true, enumerable: false }); } return this._sp; } });
  Object.defineProperty(URLc.prototype, 'host', { get: function () { return this.hostname + (this.port ? ':' + this.port : ''); } });
  Object.defineProperty(URLc.prototype, 'origin', { get: function () { return DEFPORT[this.protocol] ? this.protocol + '//' + this.host : 'null'; } });
  Object.defineProperty(URLc.prototype, 'href', { get: function () { return this.protocol + (this.hostname || this.protocol === 'file:' ? '//' : '') + (this.username ? this.username + (this.password ? ':' + this.password : '') + '@' : '') + this.host + this.pathname + this.search + this.hash; } });
  URLc.prototype.toString = function () { return this.href; };
  URLc.prototype.toJSON = function () { return this.href; };
  if (typeof g.URL === 'undefined') g.URL = URLc;
  if (typeof g.URLSearchParams === 'undefined') g.URLSearchParams = USP;

  // ---- http: same permission-checked bridge; cookies are kept per extension; a network failure is an answer, not a crash
  function bodyOf(o, headers) {
    var b = o.body;
    if (b === undefined || b === null) return null;
    if (typeof b === 'string') return b;
    if (b instanceof USP) { if (!headerKey(headers, 'content-type')) headers['Content-Type'] = 'application/x-www-form-urlencoded'; return b.toString(); }
    if (typeof b === 'object' && !(b instanceof Uint8Array)) { if (!headerKey(headers, 'content-type')) headers['Content-Type'] = 'application/json'; return JSON.stringify(b); }
    return String(b);
  }
  function headerKey(h, name) { var k; for (k in h) if (k.toLowerCase() === name) return k; return null; }
  function sfResponse(r) {
    var d = r.body; try { d = JSON.parse(r.body); } catch (e) {}
    return { status: r.status, statusCode: r.status, statusText: r.statusText || '', body: r.body, data: d, headers: r.headers || {}, error: r.status >= 400 ? ('HTTP ' + r.status) : null,
      arrayBuffer: function () { return b64ToBytes(r.bodyBase64 || g.btoa(r.body || '')); } };
  }
  function sfHttp(url, o) {
    o = o || {};
    var headers = {}, k; for (k in (o.headers || {})) if (o.headers[k] !== undefined && o.headers[k] !== null) headers[k] = String(o.headers[k]);
    try {
      return sfResponse(rawHttp(url, { method: o.method || 'GET', headers: headers, body: bodyOf(o, headers), timeout: o.timeout, binary: true }));
    } catch (e) {
      var msg = String(e && e.message || e);
      if (msg.indexOf('blocked:') >= 0) throw e;
      return { status: 0, statusCode: 0, statusText: '', body: '', data: null, headers: {}, error: msg, arrayBuffer: function () { return new Uint8Array(0); } };
    }
  }
  g.http = {
    request: function (url, o) { return sfHttp(url, o); },
    get: function (url, headers) { return sfHttp(url, { method: 'GET', headers: headers || {} }); },
    post: function (url, body, headers) { return sfHttp(url, { method: 'POST', body: body, headers: headers || {} }); },
    put: function (url, body, headers) { return sfHttp(url, { method: 'PUT', body: body, headers: headers || {} }); },
    delete: function (url, headers) { return sfHttp(url, { method: 'DELETE', headers: headers || {} }); },
    clearCookies: function () { H('http.clearCookies', ''); return true; }
  };
  g.log = g.console;

  // ---- file: private per-extension folder. Results follow the SpotiFLAC shape: {success, path, error, error_type}
  function fileResult(s) { var r = parse(s) || { success: false, error: 'bad host answer' }; return r; }
  function progressTail(o, r) { if (o && typeof o.onProgress === 'function' && r && r.success) { try { o.onProgress(r.bytes || 0, r.bytes || 0, r.segments || 1, r.segments || 1); } catch (e) {} } return r; }
  g.file = {
    download: function (url, outputPath, options) {
      options = options || {};
      return progressTail(options, fileResult(H('file.download', JSON.stringify({ url: String(url), path: String(outputPath || 'audio.bin'), headers: options.headers || {}, timeout: options.timeout || 20000 }))));
    },
    downloadSegments: function (segments, outputPath, options) {
      options = options || {};
      var list = (segments || []).map(function (s) { return typeof s === 'string' ? s : (s && (s.url || s.uri || s.href)) || ''; });
      return progressTail(options, fileResult(H('file.downloadSegments', JSON.stringify({ segments: list, path: String(outputPath || 'audio.bin'), headers: options.headers || {}, timeout: options.timeout || 20000 }))));
    },
    exists: function (p) { return H('file.exists', String(p)) === '1'; },
    delete: function (p) { return fileResult(H('file.delete', String(p))); },
    getSize: function (p) { return fileResult(H('file.size', String(p))); },
    readBytes: function (p, o) { o = o || {}; return fileResult(H('file.readBytes', JSON.stringify({ path: String(p), offset: o.offset || 0, length: Math.min(o.length || 4096, 65536), encoding: o.encoding === 'base64' ? 'base64' : 'hex' }))); }
  };
  g.ffmpeg = {
    // No FFmpeg ships with AMP.C. Stream-copy requests are honoured when the input already plays as it is (TS/fMP4/AAC/MP3/FLAC/Opus).
    convert: function (input, output, options) { return fileResult(H('ffmpeg.copy', JSON.stringify({ input: String(input), output: String(output), options: options || {} }))); },
    mov: function () { return { success: false, error: 'FFmpeg is not available in AMP.C', error_type: 'unsupported' }; }
  };
  g.gobackend = {
    getLocalTime: function () { var d = new Date(); return { hour: d.getHours(), minute: d.getMinutes(), weekday: d.getDay(), timezone: H('sys.timezone', '') || 'UTC', iso: d.toISOString() }; },
    sanitizeFilename: function (s) { return String(s || '').replace(/[\\/:*?"<>|\u0000-\u001f]/g, '_').replace(/\s+/g, ' ').trim().slice(0, 120) || 'track'; },
    checkISRCExists: function () { return { exists: false }; },
    getAudioQuality: function (p) { return fileResult(H('file.quality', String(p))); },
    getLyricsLRC: function () { return null; }
  };
  // credentials: sealed with the Android Keystore, per extension
  g.credentials = {
    get: function (k) { var v = H('cred.get', String(k)); return v === undefined || v === null ? null : parse(v); },
    store: function (k, v) { H('cred.set', JSON.stringify([String(k), JSON.stringify(v === undefined ? null : v)])); return true; },
    remove: function (k) { H('cred.remove', String(k)); return true; }
  };
  g.utils = {
    randomUserAgent: function () { return 'Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36'; },
    appUserAgent: function () { return 'AMP.C/' + (H('app.info', 'version') || '14'); },
    appVersion: function () { return H('app.info', 'version') || '14'; },
    sleep: function (ms) { H('sleep', String(Math.max(0, Math.min(5000, +ms || 0)))); return true; },
    isDownloadCancelled: function () { return H('cancelled', '') === '1'; },
    isRequestCancelled: function () { return H('cancelled', '') === '1'; },
    getResolutionRemainingMs: function () { return Number(H('deadline', '')) || 0; },
    sha256: function (x) { return H('hash', JSON.stringify(['SHA-256', typeof x === 'string' ? 's' : 'b', typeof x === 'string' ? x : bytesToB64(x)])); },
    sha1: function (x) { return H('hash', JSON.stringify(['SHA-1', typeof x === 'string' ? 's' : 'b', typeof x === 'string' ? x : bytesToB64(x)])); },
    md5: function (x) { return H('hash', JSON.stringify(['MD5', typeof x === 'string' ? 's' : 'b', typeof x === 'string' ? x : bytesToB64(x)])); },
    base64Encode: function (x) { return typeof x === 'string' ? bytesToB64(utf8Encode(x)) : bytesToB64(x); },
    base64Decode: function (s) { return utf8Decode(b64ToBytes(String(s).replace(/-/g, '+').replace(/_/g, '/'))); },
    hmacSHA1: function (key, message) { function enc(x) { return typeof x === 'string' ? bytesToB64(utf8Encode(x)) : bytesToB64(x); } return b64ToBytes(H('crypto.hmacSHA1', JSON.stringify([enc(key), enc(message)]))); }
  };

  // ---- require: only modules AMP.C really provides; anything else is a clear error, never a silent stub
  var mods = { axios: axios, qs: qs };
  hide(g, '__require', function (n) {
    if (Object.prototype.hasOwnProperty.call(mods, n)) return mods[n];
    throw new Error("module '" + n + "' is not available in AMP.C (available: axios, qs)");
  });

  // ---- the extension API (documented in addon-sdk/JS_EXTENSIONS.md)
  g.ampc = {
    api: 1,
    storage: {
      get: function (k) { var v = H('storage.get', String(k)); return v === undefined ? null : v; },
      set: function (k, v) { H('storage.set', JSON.stringify([String(k), String(v)])); },
      remove: function (k) { H('storage.remove', String(k)); }
    },
    config: { get: function (k) { var v = H('config.get', String(k)); return v === undefined ? null : v; } },
    sleep: function (ms) { return new Promise(function (ok) { g.setTimeout(ok, ms); }); }
  };
  // SpotiFLAC extensions store JSON values (objects, arrays, numbers); AMP.C-format extensions store plain strings.
  g.storage = {
    get: function (k, def) {
      var v = H('storage.get', String(k));
      if (g.__format !== 'spotiflac') return v === undefined ? null : v;
      if (v === undefined || v === null) return def === undefined ? null : def;
      try { return JSON.parse(v); } catch (e) { return v; }
    },
    set: function (k, v) { H('storage.set', JSON.stringify([String(k), g.__format === 'spotiflac' ? JSON.stringify(v === undefined ? null : v) : String(v)])); return true; },
    remove: function (k) { H('storage.remove', String(k)); return true; }
  };
  g.ampc.config.all = function () { return parse(H('config.all', '')) || {}; };

  // ---- one calling convention for the host, whatever the extension's format
  function qualityKey(id) { return id === 'low' || id === 'standard' || id === 'high' || id === 'super' ? id : 'standard'; }
  function mfItem(t) {
    var raw = t && t.extra && typeof t.extra === 'object' ? t.extra : {};
    return merge({ id: t.id, title: t.title, artist: t.artists, album: t.album, artwork: t.artwork, duration: t.duration }, raw);
  }
  function mfTrack(m) {
    return { id: String(m.id), title: m.title, artists: m.artist ? [String(m.artist)] : [], album: m.album, artwork: m.artwork, duration: Math.round(+m.duration || 0), extra: m };
  }
  function lyricsOut(l) {
    if (!l) return null;
    if (typeof l === 'string') l = { rawLrc: l };
    var raw = l.rawLrc || (typeof l.lrc === 'string' && !/^https?:/.test(l.lrc) ? l.lrc : '') || l.synced || '', plain = l.plain || '';
    return /\[\d+:\d+(\.\d+)?\]/.test(raw) ? { synced: raw, plain: plain } : { synced: '', plain: plain || raw };
  }
  var KEEP = ['id', 'name', 'artists', 'album_name', 'album_artist', 'isrc', 'upc', 'duration_ms', 'release_date', 'track_number', 'disc_number', 'total_tracks', 'provider_id', 'explicit', 'cover_url', 'composer', 'label', 'genre', 'copyright'];
  function sfExtra(t) {
    var o = {}, i, k;
    for (i = 0; i < KEEP.length; i++) { k = KEEP[i]; if (t[k] !== undefined && t[k] !== null && typeof t[k] !== 'function') o[k] = t[k]; }
    return o;
  }
  function sfArtists(t) {
    if (typeof t.artists === 'string') return t.artists;
    if (Array.isArray(t.artists)) return t.artists.map(function (x) { return x && x.name ? x.name : String(x); }).join(', ');
    return t.artist ? String(t.artist) : '';
  }
  function sfTrack(t) {
    var art = sfArtists(t);
    return { id: String(t.id), title: t.name || t.title || String(t.id), artist: art, artists: art ? [art] : [], album: t.album_name || t.album || '',
      duration: Math.round(Number(t.duration_ms || (Number(t.duration || 0) * 1000) || 0) / 1000), artwork: t.cover_url || t.images || t.artwork || '', extra: sfExtra(t) };
  }
  function sfOpts(x) {
    var o = x || {}, r = {};
    r.track_name = o.name; r.artist_name = o.artists; r.album_name = o.album_name; r.album_artist = o.album_artist; r.isrc = o.isrc;
    r.duration_ms = o.duration_ms; r.cover_url = o.cover_url; r.release_date = o.release_date; r.track_number = o.track_number; r.disc_number = o.disc_number;
    r.provider_id = o.provider_id; r.itemId = o.id;
    return r;
  }
  function viaSpotiFlac(m, a, ext) {
    if (m === 'init') {
      var cfg = g.ampc.config.all();
      return Promise.resolve(typeof ext.initialize === 'function' ? ext.initialize(cfg) : (typeof ext.init === 'function' ? ext.init(cfg) : null));
    }
    if (m === 'search') {
      var lim = a[1] || 20, p;
      if (typeof ext.searchTracks === 'function') p = Promise.resolve(ext.searchTracks(a[0], lim));
      else if (typeof ext.customSearch === 'function') p = Promise.resolve(ext.customSearch(a[0], { filter: 'track', limit: lim, offset: 0 }));
      else throw new Error('this package has no searchTracks() or customSearch()');
      return p.then(function (r) {
        if (r && r.success === false) throw new Error(r.error_message || r.error || 'search failed');
        var rows = (r && (r.tracks || r.results || r.items)) || (Array.isArray(r) ? r : []);
        rows = rows.filter(function (t) { return t && (!t.item_type || t.item_type === 'track') && t.id !== undefined; });
        return { tracks: rows.slice(0, lim).map(sfTrack) };
      });
    }
    if (m === 'checkAvailability') {
      // a[0] = the song as AMP.C holds it ({title, artists, extra}); answers whether this provider can supply it
      if (typeof ext.checkAvailability !== 'function') return Promise.resolve({ available: false, reason: 'no_check' });
      var t = a[0] || {}, x = t.extra || {};
      return Promise.resolve(ext.checkAvailability(x.isrc || '', t.title || x.name || '', t.artists || x.artists || '', { duration_ms: (t.duration || 0) * 1000 || x.duration_ms || 0, spotify_id: x.provider_id === 'spotify-web' ? x.id : undefined, track: x }));
    }
    if (m === 'getLyrics') {
      if (typeof ext.getLyrics !== 'function') return Promise.resolve(null);
      return Promise.resolve(ext.getLyrics(a[0]));
    }
    if (m === 'getStream') {
      var fn = ext.getStream || ext.resolveStream;
      if (typeof fn !== 'function') throw new Error('This .sflx package provides file downloads, not a direct stream URL');
      return Promise.resolve(fn.call(ext, a[0], a[1])).then(function (r) { return r && r.url ? r : (r && r.stream ? r.stream : r); });
    }
    if (m === 'download') {
      if (typeof ext.download !== 'function') throw new Error('This .sflx package has no download() provider');
      var o = a[3] || {}, opts = sfOpts(o.track);
      if (o.preparedContext) opts.preparedContext = o.preparedContext;
      opts.output_dir = o.output_dir || '';
      return Promise.resolve(ext.download(a[0], a[1], a[2], function () {}, opts));
    }
    throw new Error('unsupported SpotiFLAC operation: ' + m);
  }
  function viaMusicFree(m, a, ext) {
    if (m === 'search') {
      if (typeof ext.search !== 'function') throw new Error('plugin has no search()');
      return Promise.resolve(ext.search(a[0], 1, 'music')).then(function (r) { return { tracks: ((r && r.data) || []).slice(0, a[1] || 20).map(mfTrack) }; });
    }
    if (m === 'getStream') {
      if (typeof ext.getMediaSource !== 'function') throw new Error('plugin has no getMediaSource()');
      return Promise.resolve(ext.getMediaSource(mfItem(a[0]), qualityKey(a[1]))).then(function (r) {
        if (!r || !r.url) throw new Error('the plugin returned no playable address');
        var h = merge(r.headers || {}, r.userAgent ? { 'User-Agent': r.userAgent } : {});
        return { url: r.url, headers: h };
      });
    }
    if (m === 'getLyrics') {
      if (typeof ext.getLyric !== 'function') return Promise.resolve(null);
      return Promise.resolve(ext.getLyric(mfItem(a[0]))).then(lyricsOut);
    }
    throw new Error('plugin cannot do ' + m);
  }
  hide(g, '__ampc', {
    call: function (method, argsJson) {
      var ext = g.__ext, a = JSON.parse(argsJson);
      return new Promise(function (ok) {
        var p;
        if (g.__format === 'musicfree') p = viaMusicFree(method, a, ext);
        else if (g.__format === 'spotiflac') p = viaSpotiFlac(method, a, ext);
        else {
          if (typeof ext[method] !== 'function') throw new Error('the extension has no ' + method + '()');
          p = Promise.resolve(ext[method].apply(ext, a)).then(function (r) {
            if (method === 'getLyrics') return lyricsOut(r);
            return Array.isArray(r) && /^(search|getPlaylistTracks)$/.test(method) ? { tracks: r } : r;
          });
        }
        ok(p.then(function (r) { return JSON.stringify(r === undefined ? null : r); }));
      });
    }
  });
})(globalThis);

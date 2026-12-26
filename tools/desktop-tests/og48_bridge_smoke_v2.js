const fs = require("fs");
const vm = require("vm");
const calls = [];
const ctx = {
  __host: (name, data) => {
    calls.push({name, data});
    if (name === "file.download") return JSON.stringify({path:"tracks/test.flac",bytes:1024,contentType:"audio/flac"});
    if (name === "log" || name === "sleep") return null;
    throw new Error("unexpected host call: " + name);
  },
  console
};
vm.createContext(ctx);
vm.runInContext(fs.readFileSync("app/src/main/assets/ampc/prelude.js", "utf8"), ctx);
vm.runInContext(`
  globalThis.__format = "spotiflac";
  (function () {
    var module = {exports:{}}, exports = module.exports;
    globalThis.__sflxExt = null;
    globalThis.registerExtension = function (x) { globalThis.__sflxExt = x; };
    (function (require, module, exports) {
      registerExtension({
        download: function (id, quality, outputPath) {
          return file.download("https://cdn.example/audio.flac", outputPath, {
            headers: {"Authorization":"Bearer test"}
          });
        }
      });
    })(function () { throw new Error("unexpected require"); }, module, exports);
    globalThis.__ext = globalThis.__sflxExt;
  })();
`, ctx);
vm.runInContext("__ampc.call('download', JSON.stringify(['track-1','best','tracks/test.flac']))", ctx)
  .then(raw => {
    const result = JSON.parse(raw);
    if (result.path !== "tracks/test.flac") throw new Error("wrong file result");
    if (calls.length !== 1 || calls[0].name !== "file.download") throw new Error("host file bridge not called");
    console.log("OG48 FILE DOWNLOAD BRIDGE SMOKE TEST PASSED");
  })
  .catch(err => { console.error(err); process.exit(1); });

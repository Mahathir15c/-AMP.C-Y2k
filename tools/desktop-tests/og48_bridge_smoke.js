const fs=require('fs'),vm=require('vm');
const calls=[];
const ctx={__host:(name,data)=>{calls.push({name,data}); if(name==='file.download') return JSON.stringify({path:'tracks/test.flac',bytes:1024}); if(name==='log'||name==='sleep') return null; throw new Error(name);}, console};
vm.createContext(ctx);
vm.runInContext(fs.readFileSync('app/src/main/assets/ampc/prelude.js','utf8'),ctx);
vm.runInContext("globalThis.__format='spotiflac'; (function(){var module={exports:{}};var exports=module.exports;globalThis.__sflxExt=null;globalThis.registerExtension=function(x){globalThis.__sflxExt=x}; (function(require,module,exports){registerExtension({download:function(id,q,path){return file.download('https://cdn.example/audio.flac',path,{headers:{Authorization:'Bearer test'}})}})})(function(){throw Error('no modules')},module,exports);globalThis.__ext=globalThis.__sflxExt;})()",ctx);
vm.runInContext("__ampc.call('download', JSON.stringify(['track-1','best','tracks/test.flac']))",ctx).then(r=>{
 const result=JSON.parse(r); if(result.path!=='tracks/test.flac') throw new Error('bad download result');
 if(calls.length!==1||calls[0].name!=='file.download') throw new Error('file bridge not invoked');
 console.log('OG48 JS download bridge smoke test PASS');
}).catch(e=>{console.error(e);process.exit(1)});

package com.aura.player;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 14.0: one installed JavaScript extension, loaded lazily into its own {@link JsEngine}. The extension is evaluated as a
 * CommonJS module; its exports are called through the prelude's __ampc.call, which gives the host one calling
 * convention for every extension format. After a timeout or an out-of-memory the engine is thrown away and rebuilt on the
 * next call, so a misbehaving extension cannot keep a poisoned runtime.
 */
final class JsRuntime {
    static final long LOAD_MS = 10000, CALL_MS = 25000, DOWNLOAD_MS = 20L * 60 * 1000;

    final JsHost host;
    private final String prelude, script, format, name;
    private JsEngine eng;
    /** An inspection run only loads the script: it never calls initialize(), so storage/network use at start-up cannot fail the check. */
    boolean inspectOnly;

    JsRuntime(String prelude, String script, String format, String name, JsHost host) {
        this.prelude = prelude;
        this.script = script;
        this.format = format;
        this.name = name;
        this.host = host;
    }

    private JsEngine engine() throws JsEngine.JsException {
        if (eng != null) {
            return eng;
        }
        JsEngine e = new JsEngine(host, prelude);
        try {
            e.run("globalThis.__format=" + JSONObject.quote(format) + ";", "format", 1000);
            e.run("(function(){var module={exports:{}};var exports=module.exports;globalThis.__sflxExt=null;"
                    + "globalThis.registerExtension=function(x){if(!x||typeof x!=='object')throw new Error('registerExtension expects an object');globalThis.__sflxExt=x;};"
                    + "(function(require,module,exports){" + script + "\n})(__require,module,exports);"
                    + "globalThis.__ext=(globalThis.__format==='spotiflac'?(globalThis.__sflxExt||{}):module.exports);})()", name + ".js", LOAD_MS);
            e.run("typeof __ext==='object'&&__ext!==null?'ok':(function(){throw new Error('the extension exports nothing')})()", "check", 1000);
            if (!inspectOnly) {
                e.run("(typeof __ext.init==='function'||typeof __ext.initialize==='function')?__ampc.call('init','[]'):'null'", "init", LOAD_MS);
            }
        } catch (JsEngine.JsException ex) {
            e.close();
            throw ex;
        }
        eng = e;
        return e;
    }

    /** Names of the exported functions and the top-level metadata, as JSON. Used when an extension is inspected. */
    synchronized JSONObject describe() throws AddonError {
        try {
            return new JSONObject(engine().run("JSON.stringify((function(){var o={},k;for(k in __ext){var v=__ext[k];"
                    + "o[k]=typeof v==='function'?'function':(typeof v==='string'||typeof v==='number'||typeof v==='boolean'||Array.isArray(v)?v:typeof v);}return o;})())", "describe", 2000));
        } catch (Exception e) {
            throw map(e);
        }
    }

    /** Calls an exported method (search, getStream, getLyrics, ...) and returns its JSON result, or null. */
    synchronized JSONObject call(String method, JSONArray args) throws AddonError {
        try {
            long ms = method.equals("download") ? DOWNLOAD_MS : CALL_MS;
            host.cancelled = false;
            host.deadlineAt = System.currentTimeMillis() + ms;
            String r = engine().run("__ampc.call(" + JSONObject.quote(method) + "," + JSONObject.quote(args.toString()) + ")", method, ms);
            return r == null || r.equals("null") ? null : new JSONObject(r);
        } catch (Exception e) {
            if (e instanceof JsEngine.JsException && (((JsEngine.JsException) e).timeout() || String.valueOf(e.getMessage()).contains("out of memory"))) {
                close();
            }
            throw map(e);
        }
    }

    private AddonError map(Exception e) {
        String msg = host.redact(e.getMessage() == null ? "error" : e.getMessage());
        host.log("error", msg);
        if (e instanceof AddonError) {
            return (AddonError) e;
        }
        if (e instanceof JsEngine.JsException && ((JsEngine.JsException) e).timeout()) {
            return new AddonError(AddonError.Kind.NETWORK, name + " took too long and was stopped");
        }
        if (msg.contains("blocked:")) {
            return new AddonError(AddonError.Kind.PERMISSION, name + ": " + msg.substring(msg.indexOf("blocked:")));
        }
        if (msg.contains("network error")) {
            return new AddonError(AddonError.Kind.NETWORK, name + ": " + msg);
        }
        if (msg.contains("status code 401") || msg.contains("status code 403")) {
            return new AddonError(AddonError.Kind.AUTH, name + " needs a sign-in or a key (" + msg + ")");
        }
        if (msg.contains("status code 429")) {
            return new AddonError(AddonError.Kind.RATE, name + ": too many requests");
        }
        return new AddonError(AddonError.Kind.PROTOCOL, name + " failed: " + msg);
    }

    /** Stops a running download at its next chunk (the song changed or the user pressed stop). Not synchronized on purpose. */
    void cancel() {
        host.cancelled = true;
    }

    synchronized void close() {
        if (eng != null) {
            eng.close();
            eng = null;
        }
    }
}

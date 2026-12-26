package com.aura.player;

/**
 * 14.0: one isolated QuickJS runtime (native/ampcjs). The JS side has only the ECMAScript built-ins plus __host(), which
 * lands in {@link Host}; there is no file, process or Java access. Memory, stack and wall-clock time are capped.
 * Calls are serialized per engine. Pure Java apart from the JNI library, so it is tested on the desktop JVM too.
 */
final class JsEngine {
    /** Script error, or a limit hit. {@link #timeout()} tells the two apart. */
    static final class JsException extends Exception {
        JsException(String m) {
            super(m);
        }

        boolean timeout() {
            return getMessage() != null && getMessage().startsWith("TIMEOUT:");
        }
    }

    /** Answers the calls JS makes through __host(name, data). May throw: the message becomes a JS error. */
    interface Host {
        String host(String name, String data) throws Exception;
    }

    static final boolean LOADED;
    static final long MEMORY = 64L << 20, STACK = 256L << 10;   // well inside the 1 MB stack of an ordinary Java thread

    static {
        boolean ok;
        try {
            String p = System.getProperty("ampc.jslib");   // desktop tests load the library by path
            if (p != null) {
                System.load(p);
            } else {
                System.loadLibrary("ampcjs");
            }
            ok = true;
        } catch (Throwable t) {
            ok = false;
        }
        LOADED = ok;
    }

    private long h;
    private final Host host;

    JsEngine(Host host, String prelude) throws JsException {
        if (!LOADED) {
            throw new JsException("The JavaScript runtime library is not available on this device");
        }
        this.host = host;
        h = nCreate(MEMORY, STACK);
        if (h == 0) {
            throw new JsException("Could not start the JavaScript runtime");
        }
        try {
            run(prelude, "prelude.js", 5000);
        } catch (JsException e) {
            close();
            throw e;
        }
    }

    /** Runs a script; when it evaluates to a promise, waits for it. Returns the result as a string. */
    synchronized String run(String src, String name, long timeoutMs) throws JsException {
        if (h == 0) {
            throw new JsException("The extension runtime is closed");
        }
        return nRun(h, src, name, timeoutMs, this);
    }

    /** Called from native code. */
    String host(String name, String data) throws Exception {
        return host.host(name, data);
    }

    synchronized void close() {
        if (h != 0) {
            nDestroy(h);
            h = 0;
        }
    }

    private static native long nCreate(long memLimit, long stack);

    private static native void nDestroy(long h);

    private static native String nRun(long h, String src, String name, long timeoutMs, JsEngine host) throws JsException;
}

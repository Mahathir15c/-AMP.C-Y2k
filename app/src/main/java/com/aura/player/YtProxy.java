package com.aura.player;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 14.9: a tiny loopback-only HTTP server that sits between Android's MediaPlayer and YouTube's CDN (googlevideo.com).
 * <p>
 * Why: YouTube's CDN throttles or stalls a player that asks for the whole file in one request, or that does not send
 * the User-Agent of the client that obtained the address. MediaPlayer does both, which showed up as endless
 * "BUFFERING STREAM". This proxy answers MediaPlayer's normal Range requests (so seeking works) and fetches the audio
 * from the CDN in small ranged pieces with the right User-Agent, which is what YouTube's own apps do.
 * <p>
 * Safety: it listens on 127.0.0.1 only, serves only addresses registered by {@link YtQuickAdapter}, and only
 * registers https addresses on *.googlevideo.com. No Android classes, so the desktop tests can compile it.
 */
final class YtProxy {
    private static final int CHUNK = 2 << 20;
    private static final Pattern RANGE = Pattern.compile("bytes=(\\d*)-(\\d*)");

    private static final class Src {
        String url, ua, mime;
        long len;
    }

    private static final Map<String, Src> MAP = new LinkedHashMap<>();
    private static ServerSocket server;

    private YtProxy() {
    }

    /** Registers one CDN address and returns the loopback address MediaPlayer should open instead. */
    static synchronized String register(String url, String ua, long len, String mime) throws Exception {
        URL u = new URL(url);
        String host = u.getHost().toLowerCase(java.util.Locale.US);
        if (!"https".equals(u.getProtocol()) || !(host.endsWith(".googlevideo.com") || host.endsWith(".youtube.com"))) {
            throw new AddonError(AddonError.Kind.PERMISSION, "Blocked: not a YouTube media address");
        }
        start();
        Src s = new Src();
        s.url = url;
        s.ua = ua;
        s.len = len;
        s.mime = mime.indexOf(';') > 0 ? mime.substring(0, mime.indexOf(';')).trim() : mime;
        String id = Long.toHexString(new java.security.SecureRandom().nextLong()) + Long.toHexString(System.nanoTime());
        MAP.put(id, s);
        while (MAP.size() > 16) {
            MAP.remove(MAP.keySet().iterator().next());
        }
        return "http://127.0.0.1:" + server.getLocalPort() + "/s/" + id;
    }

    /** True for an address this proxy issued (the add-on permission check lets those through; the upstream host was checked in register). */
    static synchronized boolean owns(String url) {
        return server != null && url != null && url.startsWith("http://127.0.0.1:" + server.getLocalPort() + "/s/");
    }

    private static void start() throws IOException {
        if (server != null && !server.isClosed()) {
            return;
        }
        server = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"));
        final ServerSocket ss = server;
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                while (!ss.isClosed()) {
                    try {
                        final Socket c = ss.accept();
                        Thread h = new Thread(new Runnable() {
                            @Override
                            public void run() {
                                handle(c);
                            }
                        }, "yt-proxy-conn");
                        h.setDaemon(true);
                        h.start();
                    } catch (IOException e) {
                        return;
                    }
                }
            }
        }, "yt-proxy");
        t.setDaemon(true);
        t.start();
    }

    private static void handle(Socket c) {
        try {
            c.setSoTimeout(30000);
            InputStream in = new BufferedInputStream(c.getInputStream());
            OutputStream out = c.getOutputStream();
            StringBuilder head = new StringBuilder();
            int prev = 0, n;
            while ((n = in.read()) >= 0 && head.length() < 8192) {
                head.append((char) n);
                if (head.length() >= 4 && head.substring(head.length() - 4).equals("\r\n\r\n")) {
                    break;
                }
                prev = n;
            }
            String[] lines = head.toString().split("\r\n");
            String[] first = lines.length > 0 ? lines[0].split(" ") : new String[0];
            if (first.length < 2 || !first[1].startsWith("/s/")) {
                respond(out, "404 Not Found", 0);
                return;
            }
            Src src;
            synchronized (YtProxy.class) {
                src = MAP.get(first[1].substring(3));
            }
            if (src == null) {
                respond(out, "404 Not Found", 0);
                return;
            }
            boolean headOnly = first[0].equals("HEAD");
            long start = 0, end = src.len - 1;
            boolean ranged = false;
            for (String l : lines) {
                if (l.toLowerCase(java.util.Locale.US).startsWith("range:")) {
                    Matcher m = RANGE.matcher(l);
                    if (m.find()) {
                        ranged = true;
                        if (m.group(1).length() > 0) {
                            start = Long.parseLong(m.group(1));
                            if (m.group(2).length() > 0) {
                                end = Math.min(end, Long.parseLong(m.group(2)));
                            }
                        } else if (m.group(2).length() > 0) {   // suffix range: the last N bytes
                            start = Math.max(0, src.len - Long.parseLong(m.group(2)));
                        }
                    }
                }
            }
            if (start >= src.len || start > end) {
                respond(out, "416 Range Not Satisfiable", 0);
                return;
            }
            StringBuilder r = new StringBuilder(ranged ? "HTTP/1.1 206 Partial Content\r\n" : "HTTP/1.1 200 OK\r\n");
            r.append("Content-Type: ").append(src.mime).append("\r\nAccept-Ranges: bytes\r\nContent-Length: ").append(end - start + 1).append("\r\n");
            if (ranged) {
                r.append("Content-Range: bytes ").append(start).append('-').append(end).append('/').append(src.len).append("\r\n");
            }
            r.append("Connection: close\r\n\r\n");
            out.write(r.toString().getBytes("ISO-8859-1"));
            if (headOnly) {
                out.flush();
                return;
            }
            long pos = start;
            while (pos <= end) {
                long ce = Math.min(end, pos + CHUNK - 1);
                long got = fetch(src, pos, ce, out);
                if (got <= 0) {
                    break;
                }
                pos += got;
            }
            out.flush();
        } catch (Exception ignored) {
            // MediaPlayer closes connections when it seeks; that is normal
        } finally {
            try {
                c.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static void respond(OutputStream out, String status, long len) throws IOException {
        out.write(("HTTP/1.1 " + status + "\r\nContent-Length: " + len + "\r\nConnection: close\r\n\r\n").getBytes("ISO-8859-1"));
        out.flush();
    }

    /** Fetches bytes a..b from the CDN and copies them to the player. Returns how many were written (0 on failure). */
    private static long fetch(Src s, long a, long b, OutputStream out) throws IOException {
        IOException last = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            HttpURLConnection h = null;
            long written = 0;
            try {
                h = (HttpURLConnection) new URL(s.url + (s.url.indexOf('?') >= 0 ? "&" : "?") + "range=" + a + "-" + b).openConnection();
                h.setConnectTimeout(12000);
                h.setReadTimeout(15000);
                h.setRequestProperty("User-Agent", s.ua);
                h.setRequestProperty("Accept", "*/*");
                int code = h.getResponseCode();
                if (code != 200 && code != 206) {
                    last = new IOException("CDN answered " + code);
                    continue;
                }
                InputStream in = h.getInputStream();
                byte[] buf = new byte[16384];
                int n;
                long want = b - a + 1;
                while (written < want && (n = in.read(buf, 0, (int) Math.min(buf.length, want - written))) > 0) {
                    out.write(buf, 0, n);
                    written += n;
                }
                return written;
            } catch (IOException e) {
                last = e;
                if (written > 0) {
                    return written;   // part of the piece already reached the player: carry on from there
                }
            } finally {
                if (h != null) {
                    h.disconnect();
                }
            }
        }
        if (last != null) {
            throw last;
        }
        return 0;
    }
}

package com.aura.player;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * 10.1 in-app updater: HTTP layer (plain HttpURLConnection, no Android classes, so it is tested against a local server).
 * Every request and every redirect hop must pass {@link #policy}; the default only allows HTTPS to GitHub hosts.
 * The downloader resumes with Range requests and never keeps more than the expected number of bytes.
 */
final class UpdNet {
    private UpdNet() {
    }

    interface HostPolicy {
        boolean ok(URL u);
    }

    interface Progress {
        void on(long done, long total);
    }

    static volatile HostPolicy policy = new HostPolicy() {
        @Override
        public boolean ok(URL u) {
            return UpdLogic.allowedUrl(u);
        }
    };
    static volatile String userAgent = "AMP.C-updater";

    static final class Resp {
        int status;
        String body = "", etag = "", remaining = "", reset = "", retryAfter = "";
    }

    static final class Cancel {
        volatile boolean flag;
    }

    static final class CancelledException extends IOException {
        CancelledException() {
            super("cancelled");
        }
    }

    private static HttpURLConnection open(URL u, int timeoutMs) throws IOException {
        if (!policy.ok(u)) {
            throw new IOException("blocked URL: " + u.getHost());
        }
        HttpURLConnection c = (HttpURLConnection) u.openConnection();
        c.setInstanceFollowRedirects(false);
        c.setConnectTimeout(timeoutMs);
        c.setReadTimeout(timeoutMs);
        c.setRequestProperty("User-Agent", userAgent);
        c.setRequestProperty("Accept-Encoding", "identity");
        return c;
    }

    private static URL redirect(HttpURLConnection c, URL from) throws IOException {
        String loc = c.getHeaderField("Location");
        if (loc == null) {
            throw new IOException("redirect without Location");
        }
        URL to = new URL(from, loc);
        if (!policy.ok(to)) {
            throw new IOException("redirect to a blocked URL: " + to.getHost());
        }
        return to;
    }

    /** GET a small text / JSON resource (conditional with an ETag when given). At most 5 redirects, body capped at 1 MB. */
    static Resp getText(String url, String etag, boolean json, int timeoutMs) throws IOException {
        URL u = new URL(url);
        for (int hop = 0; hop < 6; hop++) {
            HttpURLConnection c = open(u, timeoutMs);
            try {
                if (json) {
                    c.setRequestProperty("Accept", "application/vnd.github+json");
                    c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
                }
                if (etag != null && !etag.isEmpty()) {
                    c.setRequestProperty("If-None-Match", etag);
                }
                int st = c.getResponseCode();
                if (st == 301 || st == 302 || st == 303 || st == 307 || st == 308) {
                    u = redirect(c, u);
                    continue;
                }
                Resp r = new Resp();
                r.status = st;
                r.etag = nz(c.getHeaderField("ETag"));
                r.remaining = nz(c.getHeaderField("X-RateLimit-Remaining"));
                r.reset = nz(c.getHeaderField("X-RateLimit-Reset"));
                r.retryAfter = nz(c.getHeaderField("Retry-After"));
                InputStream in = st >= 400 ? c.getErrorStream() : (st == 304 ? null : c.getInputStream());
                if (in != null) {
                    ByteArrayOutputStream bo = new ByteArrayOutputStream();
                    byte[] b = new byte[8192];
                    int n;
                    while ((n = in.read(b)) > 0) {
                        bo.write(b, 0, n);
                        if (bo.size() > 1_048_576) {
                            throw new IOException("response too large");
                        }
                    }
                    in.close();
                    r.body = new String(bo.toByteArray(), StandardCharsets.UTF_8);
                }
                return r;
            } finally {
                c.disconnect();
            }
        }
        throw new IOException("too many redirects");
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    /**
     * Downloads {@code url} into {@code part}, resuming from its current length. Returns the final length.
     * Throws {@link CancelledException} when {@code cancel} is set (the partial file is kept so the download can resume),
     * IOException on network errors (partial file kept) or when the server returns more / different data than expected
     * (partial file deleted).
     */
    static long download(String url, File part, long expectedSize, Cancel cancel, Progress progress, int timeoutMs) throws IOException {
        URL u = new URL(url);
        for (int hop = 0; hop < 6; hop++) {
            long have = part.exists() ? part.length() : 0;
            if (expectedSize > 0 && have > expectedSize) {
                part.delete();
                have = 0;
            }
            if (expectedSize > 0 && have == expectedSize) {
                return have;
            }
            HttpURLConnection c = open(u, timeoutMs);
            try {
                if (have > 0) {
                    c.setRequestProperty("Range", "bytes=" + have + "-");
                }
                int st = c.getResponseCode();
                if (st == 301 || st == 302 || st == 303 || st == 307 || st == 308) {
                    u = redirect(c, u);
                    continue;
                }
                if (st == 416) {                       // our partial file does not fit the resource: start over once
                    part.delete();
                    if (have == 0) {
                        throw new IOException("HTTP 416");
                    }
                    continue;
                }
                if (st != 200 && st != 206) {
                    throw new IOException("HTTP " + st);
                }
                boolean append = st == 206 && have > 0;
                if (append) {
                    String cr = c.getHeaderField("Content-Range");
                    if (cr == null || !cr.startsWith("bytes " + have + "-")) {
                        part.delete();
                        throw new IOException("server answered a resume request with the wrong range");
                    }
                } else {
                    have = 0;                           // 200: the server sent the whole file
                }
                long len = c.getContentLengthLong();
                long total = expectedSize > 0 ? expectedSize : (len >= 0 ? have + len : -1);
                if (expectedSize > 0 && len >= 0 && have + len != expectedSize) {
                    part.delete();
                    throw new IOException("server announced " + (have + len) + " bytes, expected " + expectedSize);
                }
                long done = have;
                try (InputStream in = c.getInputStream(); RandomAccessFile raf = new RandomAccessFile(part, "rw")) {
                    raf.setLength(have);
                    raf.seek(have);
                    byte[] b = new byte[65536];
                    int n;
                    long lastReport = 0;
                    while ((n = in.read(b)) > 0) {
                        if (cancel != null && cancel.flag) {
                            throw new CancelledException();
                        }
                        done += n;
                        if (expectedSize > 0 && done > expectedSize) {
                            raf.close();
                            part.delete();
                            throw new IOException("server sent more data than expected");
                        }
                        raf.write(b, 0, n);
                        long now = System.nanoTime();
                        if (progress != null && (now - lastReport > 150_000_000L || done == total)) {
                            lastReport = now;
                            progress.on(done, total);
                        }
                    }
                    raf.getFD().sync();
                }
                if (cancel != null && cancel.flag) {
                    throw new CancelledException();
                }
                if (expectedSize > 0 && done != expectedSize) {
                    throw new IOException("connection closed after " + done + " of " + expectedSize + " bytes");
                }
                if (progress != null) {
                    progress.on(done, total);
                }
                return done;
            } finally {
                c.disconnect();
            }
        }
        throw new IOException("too many redirects");
    }

    static void deleteQuietly(File f) {
        try {
            if (f != null && f.exists()) {
                f.delete();
            }
        } catch (Throwable t) {
        }
    }

    static void writeFile(File f, byte[] data) throws IOException {
        try (FileOutputStream o = new FileOutputStream(f)) {
            o.write(data);
        }
    }
}

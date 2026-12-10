package com.aura.player;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.net.URL;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 10.1 in-app updater: platform-independent logic (no Android classes, so it is unit-tested on the desktop).
 * Release parsing, version comparison by versionCode, trusted-checksum lookup, host allow-list, rate-limit back-off,
 * SHA-256 of a file and the APK acceptance rules (package name, versionCode, signing certificate).
 */
final class UpdLogic {
    private UpdLogic() {
    }

    static final String REPO = "Mahathir15c/-AMP.C-Y2k";
    static final String API_LATEST = "https://api.github.com/repos/" + REPO + "/releases/latest";
    static final String RELEASES_PAGE = "https://github.com/" + REPO + "/releases";

    static final class Asset {
        String name = "", url = "", digest = "", contentType = "";
        long size = -1;
    }

    static final class Release {
        String tag = "", name = "", body = "", published = "", htmlUrl = "";
        boolean draft, prerelease;
        long versionCode = -1;      // from a "versionCode: N" line in the release notes, -1 when absent
        final List<Asset> assets = new ArrayList<>();

        /** "v10.1" -> "10.1" */
        String versionName() {
            String t = tag.trim();
            if (t.startsWith("v") || t.startsWith("V")) {
                t = t.substring(1);
            }
            return t;
        }
    }

    // ------------------------------------------------------------------ minimal JSON reader (RFC 8259 subset: everything GitHub sends)
    static Object json(String s) throws IOException {
        int[] p = {0};
        Object o = val(s, p);
        ws(s, p);
        if (p[0] != s.length()) {
            throw new IOException("JSON: trailing data");
        }
        return o;
    }

    private static void ws(String s, int[] p) {
        while (p[0] < s.length() && " \t\r\n".indexOf(s.charAt(p[0])) >= 0) {
            p[0]++;
        }
    }

    private static Object val(String s, int[] p) throws IOException {
        ws(s, p);
        if (p[0] >= s.length()) {
            throw new IOException("JSON: unexpected end");
        }
        char c = s.charAt(p[0]);
        if (c == '{') {
            p[0]++;
            Map<String, Object> m = new LinkedHashMap<>();
            ws(s, p);
            if (p[0] < s.length() && s.charAt(p[0]) == '}') {
                p[0]++;
                return m;
            }
            while (true) {
                ws(s, p);
                String k = str(s, p);
                ws(s, p);
                expect(s, p, ':');
                m.put(k, val(s, p));
                ws(s, p);
                if (p[0] < s.length() && s.charAt(p[0]) == ',') {
                    p[0]++;
                    continue;
                }
                expect(s, p, '}');
                return m;
            }
        }
        if (c == '[') {
            p[0]++;
            List<Object> l = new ArrayList<>();
            ws(s, p);
            if (p[0] < s.length() && s.charAt(p[0]) == ']') {
                p[0]++;
                return l;
            }
            while (true) {
                l.add(val(s, p));
                ws(s, p);
                if (p[0] < s.length() && s.charAt(p[0]) == ',') {
                    p[0]++;
                    continue;
                }
                expect(s, p, ']');
                return l;
            }
        }
        if (c == '"') {
            return str(s, p);
        }
        if (s.startsWith("true", p[0])) {
            p[0] += 4;
            return Boolean.TRUE;
        }
        if (s.startsWith("false", p[0])) {
            p[0] += 5;
            return Boolean.FALSE;
        }
        if (s.startsWith("null", p[0])) {
            p[0] += 4;
            return null;
        }
        int st = p[0];
        while (p[0] < s.length() && "+-0123456789.eE".indexOf(s.charAt(p[0])) >= 0) {
            p[0]++;
        }
        if (st == p[0]) {
            throw new IOException("JSON: unexpected character at " + st);
        }
        String n = s.substring(st, p[0]);
        try {
            return n.indexOf('.') >= 0 || n.indexOf('e') >= 0 || n.indexOf('E') >= 0 ? (Object) Double.valueOf(n) : (Object) Long.valueOf(n);
        } catch (NumberFormatException e) {
            throw new IOException("JSON: bad number " + n);
        }
    }

    private static void expect(String s, int[] p, char c) throws IOException {
        if (p[0] >= s.length() || s.charAt(p[0]) != c) {
            throw new IOException("JSON: expected '" + c + "' at " + p[0]);
        }
        p[0]++;
    }

    private static String str(String s, int[] p) throws IOException {
        expect(s, p, '"');
        StringBuilder sb = new StringBuilder();
        while (true) {
            if (p[0] >= s.length()) {
                throw new IOException("JSON: unterminated string");
            }
            char c = s.charAt(p[0]++);
            if (c == '"') {
                return sb.toString();
            }
            if (c != '\\') {
                sb.append(c);
                continue;
            }
            if (p[0] >= s.length()) {
                throw new IOException("JSON: bad escape");
            }
            char e = s.charAt(p[0]++);
            switch (e) {
                case 'n': sb.append('\n'); break;
                case 't': sb.append('\t'); break;
                case 'r': sb.append('\r'); break;
                case 'b': sb.append('\b'); break;
                case 'f': sb.append('\f'); break;
                case '/': case '\\': case '"': sb.append(e); break;
                case 'u':
                    if (p[0] + 4 > s.length()) {
                        throw new IOException("JSON: bad unicode escape");
                    }
                    try {
                        sb.append((char) Integer.parseInt(s.substring(p[0], p[0] + 4), 16));
                    } catch (NumberFormatException ex) {
                        throw new IOException("JSON: bad unicode escape");
                    }
                    p[0] += 4;
                    break;
                default:
                    throw new IOException("JSON: bad escape \\" + e);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static String sv(Object o, String k) {
        Object v = o instanceof Map ? ((Map<String, Object>) o).get(k) : null;
        return v == null ? "" : String.valueOf(v);
    }

    // ------------------------------------------------------------------ release
    /** Parses the body of GET /repos/{owner}/{repo}/releases/latest. */
    @SuppressWarnings("unchecked")
    static Release parseRelease(String text) throws IOException {
        Object o = json(text);
        if (!(o instanceof Map)) {
            throw new IOException("not a release object");
        }
        Map<String, Object> m = (Map<String, Object>) o;
        Release r = new Release();
        r.tag = sv(m, "tag_name");
        r.name = sv(m, "name");
        r.body = sv(m, "body");
        r.published = sv(m, "published_at");
        r.htmlUrl = sv(m, "html_url");
        r.draft = Boolean.TRUE.equals(m.get("draft"));
        r.prerelease = Boolean.TRUE.equals(m.get("prerelease"));
        if (r.tag.isEmpty()) {
            throw new IOException("release has no tag_name");
        }
        Object as = m.get("assets");
        if (as instanceof List) {
            for (Object a : (List<Object>) as) {
                Asset x = new Asset();
                x.name = sv(a, "name");
                x.url = sv(a, "browser_download_url");
                x.digest = sv(a, "digest");
                x.contentType = sv(a, "content_type");
                String sz = sv(a, "size");
                try {
                    x.size = sz.isEmpty() ? -1 : Long.parseLong(sz);
                } catch (NumberFormatException e) {
                    x.size = -1;
                }
                if (!x.name.isEmpty() && !x.url.isEmpty()) {
                    r.assets.add(x);
                }
            }
        }
        Matcher vm = Pattern.compile("(?im)^[\\s>*_`-]*version\\s*code\\s*[:=]\\s*`?(\\d{1,9})").matcher(r.body);
        if (vm.find()) {
            r.versionCode = Long.parseLong(vm.group(1));
        }
        return r;
    }

    /** The APK to install: a single .apk asset named like AMP.C-*.apk (preferred) or any .apk. Null when there is none. */
    static Asset pickApk(Release r) {
        Asset any = null;
        for (Asset a : r.assets) {
            String n = a.name.toLowerCase(Locale.ROOT);
            if (!n.endsWith(".apk")) {
                continue;
            }
            if (n.startsWith("amp.c-") || n.startsWith("amp_c-")) {
                return a;
            }
            if (any == null) {
                any = a;
            }
        }
        return any;
    }

    /** Name of the sidecar checksum asset for an APK ("AMP.C-10_1.apk.sha256"), or an "SHA256SUMS" style file. */
    /** 10.4: file names with every run of non-alphanumerics folded to "_" (GitHub / phones turn "AMP.C-10_3.apk.sha256" into "AMP_C-10_3_apk.sha256"). */
    static String norm(String s) {
        return (s == null ? "" : s).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_");
    }

    static Asset pickChecksumAsset(Release r, Asset apk) {
        Asset sums = null;
        String an = norm(apk.name);
        for (Asset a : r.assets) {
            String n = a.name.toLowerCase(Locale.ROOT);
            if (n.equals(apk.name.toLowerCase(Locale.ROOT) + ".sha256") || n.equals(apk.name.toLowerCase(Locale.ROOT) + ".sha256sum")) {
                return a;
            }
            String nn = norm(a.name);
            if (nn.equals(an + "_sha256") || nn.equals(an + "_sha256sum") || nn.equals(an + "_sha_256")) {
                return a;   // 10.4: renamed sidecar
            }
            if (n.equals("sha256sums") || n.equals("sha256sums.txt") || n.equals("checksums.txt")) {
                sums = a;
            }
        }
        return sums;
    }

    private static final Pattern HEX64 = Pattern.compile("(?<![0-9a-fA-F])([0-9a-fA-F]{64})(?![0-9a-fA-F])");

    /**
     * Expected SHA-256 for {@code apkName}. Sources in order: the text of the checksum asset ("hex  name" lines or a bare hex),
     * the asset's own GitHub "digest" ("sha256:hex"), a "SHA-256: hex" line in the release notes. Null when none is published.
     */
    static String expectedSha256(Release r, Asset apk, String checksumAssetText) {
        return expectedSha256(r, apk, checksumAssetText, false);
    }

    /** @param sidecar true when the text comes from this APK's own "<apk>.sha256" file (10.4: then one hash line is trusted even if the file name inside was renamed). */
    static String expectedSha256(Release r, Asset apk, String checksumAssetText, boolean sidecar) {
        if (checksumAssetText != null) {
            String single = null;
            int lines = 0;
            for (String line : checksumAssetText.split("\\r?\\n")) {
                String t = line.trim();
                if (t.isEmpty()) {
                    continue;
                }
                lines++;
                Matcher m = HEX64.matcher(t);
                if (m.find()) {
                    String hex = m.group(1).toLowerCase(Locale.ROOT);
                    String rest = (t.substring(0, m.start()) + t.substring(m.end())).replace("*", "").trim();
                    if (rest.isEmpty()) {
                        single = hex;
                    } else if (rest.equals(apk.name) || rest.endsWith("/" + apk.name) || norm(rest).equals(norm(apk.name))) {
                        return hex;
                    } else if (sidecar && lines == 1) {
                        single = hex;   // 10.4: one hash line whose file name was renamed; the hash is still checked against the downloaded file
                    }
                }
            }
            if (single != null && lines == 1) {
                return single;
            }
        }
        if (apk.digest != null && apk.digest.toLowerCase(Locale.ROOT).startsWith("sha256:")) {
            String h = apk.digest.substring(7).trim().toLowerCase(Locale.ROOT);
            if (h.matches("[0-9a-f]{64}")) {
                return h;
            }
        }
        Matcher m = Pattern.compile("(?im)sha-?256\\s*[:=]\\s*`?([0-9a-f]{64})").matcher(r.body);
        if (m.find()) {
            return m.group(1).toLowerCase(Locale.ROOT);
        }
        return null;
    }

    // ------------------------------------------------------------------ versions
    static int[] parts(String v) {
        String[] p = (v == null ? "" : v).replaceAll("[^0-9.]", ".").split("\\.");
        List<Integer> l = new ArrayList<>();
        for (String s : p) {
            if (!s.isEmpty()) {
                try {
                    l.add(Integer.parseInt(s));
                } catch (NumberFormatException e) {
                    l.add(0);
                }
            }
        }
        int[] r = new int[l.size()];
        for (int i = 0; i < r.length; i++) {
            r[i] = l.get(i);
        }
        return r;
    }

    /** Dotted version-name comparison (only used when the release does not publish a versionCode). */
    static int compareNames(String a, String b) {
        int[] x = parts(a), y = parts(b);
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int u = i < x.length ? x[i] : 0, v = i < y.length ? y[i] : 0;
            if (u != v) {
                return u < v ? -1 : 1;
            }
        }
        return 0;
    }

    /** True only when the release is a stable, non-draft release that is newer than the installed build. versionCode wins over names. */
    static boolean isNewer(long installedCode, String installedName, Release r) {
        if (r == null || r.draft || r.prerelease) {
            return false;
        }
        if (r.versionCode > 0) {
            return r.versionCode > installedCode;
        }
        return compareNames(installedName, r.versionName()) < 0;
    }

    // ------------------------------------------------------------------ network policy
    /** HTTPS only, and only GitHub hosts (API, web, release-asset CDN). */
    static boolean allowedUrl(URL u) {
        if (u == null || !"https".equalsIgnoreCase(u.getProtocol()) || u.getUserInfo() != null) {
            return false;
        }
        int port = u.getPort();
        if (port != -1 && port != 443) {
            return false;
        }
        String h = u.getHost() == null ? "" : u.getHost().toLowerCase(Locale.ROOT);
        return h.equals("api.github.com") || h.equals("github.com") || h.endsWith(".githubusercontent.com");
    }

    /** Milliseconds to stay quiet after a rate-limited / refused answer; 0 when the status needs no back-off. */
    static long backoffMs(int status, String remaining, String resetEpochSec, String retryAfterSec, long nowMs) {
        if (status != 403 && status != 429) {
            return 0;
        }
        long ms = 15L * 60_000L;
        try {
            if (retryAfterSec != null && !retryAfterSec.isEmpty()) {
                ms = Long.parseLong(retryAfterSec.trim()) * 1000L;
            } else if ("0".equals(remaining) && resetEpochSec != null && !resetEpochSec.isEmpty()) {
                ms = Long.parseLong(resetEpochSec.trim()) * 1000L - nowMs;
            }
        } catch (NumberFormatException e) {
        }
        return Math.max(60_000L, Math.min(ms, 24L * 3600_000L));
    }

    /** Automatic checks run at most every {@code intervalMs} and never during a back-off. */
    static boolean shouldCheck(long nowMs, long lastCheckMs, long intervalMs, long backoffUntilMs) {
        if (nowMs < backoffUntilMs) {
            return false;
        }
        if (lastCheckMs > nowMs) {
            return true;       // clock went backwards
        }
        return nowMs - lastCheckMs >= intervalMs;
    }

    // ------------------------------------------------------------------ files
    static String sha256Hex(File f) throws IOException {
        try (FileInputStream in = new FileInputStream(f)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] b = new byte[65536];
            int n;
            while ((n = in.read(b)) > 0) {
                md.update(b, 0, n);
            }
            return hex(md.digest());
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    static String hex(byte[] d) {
        StringBuilder sb = new StringBuilder();
        for (byte x : d) {
            sb.append(String.format(Locale.US, "%02x", x & 0xff));
        }
        return sb.toString();
    }

    /** First bytes of an APK / ZIP: "PK\3\4". */
    static boolean looksLikeZip(File f) {
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] b = new byte[4];
            return in.read(b) == 4 && b[0] == 'P' && b[1] == 'K' && b[2] == 3 && b[3] == 4;
        } catch (IOException e) {
            return false;
        }
    }

    // ------------------------------------------------------------------ acceptance rules for a downloaded APK
    /**
     * Returns null when the APK may be installed, otherwise a user-readable reason.
     * Certificates are lower-case hex SHA-256 digests of the signing certificates.
     */
    static String checkApk(String installedPkg, long installedCode, Set<String> installedCerts,
                           String apkPkg, long apkCode, Set<String> apkCerts) {
        if (apkPkg == null) {
            return "The file is not a valid APK.";
        }
        if (!apkPkg.equals(installedPkg)) {
            return "The APK is for a different app (" + apkPkg + "), not " + installedPkg + ".";
        }
        if (apkCode <= installedCode) {
            return "The APK is not newer than the installed version (versionCode " + apkCode + " vs " + installedCode + ").";
        }
        if (apkCerts == null || apkCerts.isEmpty()) {
            return "The APK is not signed.";
        }
        if (installedCerts == null || installedCerts.isEmpty() || !installedCerts.equals(apkCerts)) {
            return "The APK is signed with a different certificate than the installed AMP.C, so Android would refuse the update.";
        }
        return null;
    }

    static String fmtSize(long b) {
        if (b < 0) {
            return "size unknown";
        }
        if (b >= 1048576L) {
            return String.format(Locale.US, "%.1f MB", b / 1048576.0);
        }
        return String.format(Locale.US, "%d KB", Math.max(1, b / 1024));
    }

    /** Release notes as plain text: markdown marks removed, the machine lines (versionCode / SHA-256) hidden. */
    static String plainNotes(String body) {
        if (body == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (String line : body.split("\\r?\\n")) {
            String l = line.replaceAll("^\\s*#{1,6}\\s*", "").replace("**", "").replace("`", "").replaceAll("^\\s*[-*]\\s+", "• ");
            String low = l.toLowerCase(Locale.ROOT).trim();
            if (low.matches("version\\s*code\\s*[:=].*") || low.matches("sha-?256\\s*[:=].*")) {
                continue;
            }
            sb.append(l).append('\n');
        }
        return sb.toString().replaceAll("\\n{3,}", "\n\n").trim();
    }
}

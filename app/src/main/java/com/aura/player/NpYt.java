package com.aura.player;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPInputStream;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.downloader.Downloader;
import org.schabi.newpipe.extractor.downloader.Request;
import org.schabi.newpipe.extractor.downloader.Response;
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException;
import org.schabi.newpipe.extractor.search.SearchExtractor;
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory;
import org.schabi.newpipe.extractor.stream.AudioStream;
import org.schabi.newpipe.extractor.stream.DeliveryMethod;
import org.schabi.newpipe.extractor.stream.StreamInfo;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;
import org.schabi.newpipe.extractor.InfoItem;
import org.schabi.newpipe.extractor.Image;

/**
 * og62: YouTube / YouTube Music through NewPipeExtractor (open source, GPL-3.0, https://github.com/TeamNewPipe/NewPipeExtractor).
 * It is the same library the NewPipe app uses and is kept current by its maintainers: it deciphers protected stream addresses,
 * removes the throttling parameter and picks a working client, which is exactly what the hand-written InnerTube calls in
 * {@link YtQuickAdapter} could not do any more (YouTube now answers those with addresses that stall or return 403).
 */
final class NpYt {
    private NpYt() {
    }

    static final String UA_WEB = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0";
    private static boolean inited;

    /** A resolved audio stream. */
    static final class Pick {
        String url, mime, ua;
        long len;
        int bitrate, sampleRate;
    }

    private static synchronized void init() {
        if (!inited) {
            NewPipe.init(new Dl());
            inited = true;
        }
    }

    /** Minimal HttpURLConnection downloader for the extractor (no extra HTTP library needed). */
    private static final class Dl extends Downloader {
        @Override
        public Response execute(Request request) throws IOException, ReCaptchaException {
            HttpURLConnection h = (HttpURLConnection) new URL(request.url()).openConnection();
            try {
                h.setConnectTimeout(15000);
                h.setReadTimeout(20000);
                h.setInstanceFollowRedirects(true);
                String method = request.httpMethod();
                h.setRequestMethod(method);
                boolean hasUa = false, hasEnc = false;
                for (Map.Entry<String, List<String>> e : request.headers().entrySet()) {
                    String k = e.getKey();
                    if ("user-agent".equalsIgnoreCase(k)) {
                        hasUa = true;
                    }
                    if ("accept-encoding".equalsIgnoreCase(k)) {
                        hasEnc = true;
                    }
                    StringBuilder v = new StringBuilder();
                    for (String x : e.getValue()) {
                        if (v.length() > 0) {
                            v.append(", ");
                        }
                        v.append(x);
                    }
                    h.setRequestProperty(k, v.toString());
                }
                if (!hasUa) {
                    h.setRequestProperty("User-Agent", UA_WEB);
                }
                if (!hasEnc) {
                    h.setRequestProperty("Accept-Encoding", "gzip");
                }
                byte[] data = request.dataToSend();
                if (data != null) {
                    h.setDoOutput(true);
                    h.getOutputStream().write(data);
                }
                int code = h.getResponseCode();
                if (code == 429) {
                    throw new ReCaptchaException("YouTube asks for a captcha / too many requests", request.url());
                }
                InputStream in = code >= 400 ? h.getErrorStream() : h.getInputStream();
                String body = "";
                if (in != null) {
                    if ("gzip".equalsIgnoreCase(h.getContentEncoding())) {
                        in = new GZIPInputStream(in);
                    }
                    ByteArrayOutputStream b = new ByteArrayOutputStream();
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        b.write(buf, 0, n);
                        if (b.size() > 24 << 20) {
                            break;
                        }
                    }
                    in.close();
                    body = new String(b.toByteArray(), "UTF-8");
                }
                return new Response(code, h.getResponseMessage(), h.getHeaderFields(), body, h.getURL().toString());
            } finally {
                h.disconnect();
            }
        }
    }

    static String videoId(String url) {
        if (url == null) {
            return null;
        }
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("[?&]v=([A-Za-z0-9_-]{6,})").matcher(url);
        if (m.find()) {
            return m.group(1);
        }
        m = java.util.regex.Pattern.compile("youtu\\.be/([A-Za-z0-9_-]{6,})").matcher(url);
        return m.find() ? m.group(1) : null;
    }

    /** YouTube Music "songs" search. Throws on any failure so the caller can fall back. */
    static List<AddonJson.Track> search(String q, int limit) throws Exception {
        init();
        List<String> filter = new ArrayList<>();
        filter.add(YoutubeSearchQueryHandlerFactory.MUSIC_SONGS);
        SearchExtractor ex = ServiceList.YouTube.getSearchExtractor(q, filter, "");
        ex.fetchPage();
        List<AddonJson.Track> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (InfoItem it : ex.getInitialPage().getItems()) {
            if (out.size() >= limit) {
                break;
            }
            if (!(it instanceof StreamInfoItem)) {
                continue;
            }
            StreamInfoItem s = (StreamInfoItem) it;
            String id = videoId(s.getUrl());
            if (id == null || !seen.add(id) || s.getName() == null || s.getName().trim().length() == 0) {
                continue;
            }
            AddonJson.Track t = new AddonJson.Track();
            t.id = id;
            t.title = s.getName().trim();
            t.artists = s.getUploaderName() == null ? "" : s.getUploaderName().replace(" - Topic", "").trim();
            t.duration = (int) Math.max(0, s.getDuration());
            t.artwork = "";
            List<Image> th = s.getThumbnails();
            if (th != null && !th.isEmpty()) {
                t.artwork = th.get(th.size() - 1).getUrl();
            }
            out.add(t);
        }
        return out;
    }

    /** The CDN address is tied to the client that created it (c=IOS, c=ANDROID...), so the same identity is sent when it is fetched. */
    static String uaFor(String url) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("[?&]c=([A-Z_]+)").matcher(url);
        String c = m.find() ? m.group(1) : "WEB";
        switch (c) {
            case "IOS": return "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)";
            case "ANDROID": return "com.google.android.youtube/20.10.38 (Linux; U; Android 11) gzip";
            case "ANDROID_VR": return "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip";
            case "TVHTML5": case "TVHTML5_SIMPLY_EMBEDDED_PLAYER": return "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version";
            default: return UA_WEB;
        }
    }

    /** Resolves every progressive audio stream of the video and returns them best-first according to the listener's quality mode. */
    static List<Pick> resolve(String videoId, String mode, boolean preferAac) throws Exception {
        init();
        StreamInfo info = StreamInfo.getInfo("https://www.youtube.com/watch?v=" + videoId);
        List<Pick> all = new ArrayList<>();
        final List<Long> scores = new ArrayList<>();
        for (AudioStream a : info.getAudioStreams()) {
            if (a.getDeliveryMethod() != DeliveryMethod.PROGRESSIVE_HTTP || !a.isUrl()) {
                continue;
            }
            String url = a.getContent();
            if (url == null || !url.startsWith("https://")) {
                continue;
            }
            Pick p = new Pick();
            p.url = url;
            String mime = a.getFormat() == null ? "audio/webm" : a.getFormat().getMimeType();
            p.mime = mime;
            int br = a.getAverageBitrate() > 0 ? a.getAverageBitrate() * 1000 : Math.max(0, a.getBitrate());
            p.bitrate = br;
            p.ua = uaFor(url);
            try {
                if (a.getItagItem() != null) {
                    p.len = a.getItagItem().getContentLength();
                    p.sampleRate = a.getItagItem().getSampleRate();
                }
            } catch (Throwable ignored) {
            }
            if (p.len <= 0) {
                java.util.regex.Matcher cm = java.util.regex.Pattern.compile("[?&]clen=(\\d+)").matcher(url);
                if (cm.find()) {
                    p.len = Long.parseLong(cm.group(1));
                }
            }
            boolean aac = mime.contains("mp4");
            long score;
            if ("aac".equals(mode)) {
                score = aac ? 1000000000L + br : br;
            } else if ("medium".equals(mode)) {
                score = br <= 140000 ? 500000000L + br : -br;
            } else if ("low".equals(mode)) {
                score = br <= 70000 ? 500000000L + br : -br;
            } else {
                score = br;
            }
            if (preferAac && aac) {
                score += 2000000000L;
            }
            int at = 0;
            while (at < scores.size() && scores.get(at) >= score) {
                at++;
            }
            scores.add(at, score);
            all.add(at, p);
        }
        if (all.isEmpty()) {
            throw new AddonError(AddonError.Kind.NOT_FOUND, "YouTube returned no playable audio for this song");
        }
        return all;
    }

    /** True when the CDN really serves the first bytes of this address (a dead address is never handed to the player). */
    static boolean probe(String url, String ua) {
        HttpURLConnection h = null;
        try {
            h = (HttpURLConnection) new URL(url + (url.indexOf('?') >= 0 ? "&" : "?") + "range=0-1023").openConnection();
            h.setConnectTimeout(8000);
            h.setReadTimeout(8000);
            h.setRequestProperty("User-Agent", ua);
            h.setRequestProperty("Accept", "*/*");
            int code = h.getResponseCode();
            if (code != 200 && code != 206) {
                return false;
            }
            InputStream in = h.getInputStream();
            byte[] b = new byte[512];
            int n = in.read(b);
            in.close();
            return n > 0;
        } catch (Exception e) {
            return false;
        } finally {
            if (h != null) {
                h.disconnect();
            }
        }
    }
}

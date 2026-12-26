package com.aura.player;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.KeyStore;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** OG72: Gemini connection, key storage, app state snapshot / apply. The screen is {@link AiUi}. */
final class AiArchitect {
    private AiArchitect() {
    }

    private static final String API = "https://generativelanguage.googleapis.com/v1beta/";
    static final String[] DEFAULT_MODELS = {"gemini-3.5-flash-lite", "gemini-3.1-flash-lite", "gemini-3.8-flash", "gemini-3.6-flash"};

    static SharedPreferences sp() {
        return Main.I.getSharedPreferences("ai", Context.MODE_PRIVATE);     // separate file: not part of settings export
    }

    // ------------------------------------------------------------ key, encrypted with an Android Keystore key
    private static SecretKey secret() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (!ks.containsAlias("ampc_ai")) {
            KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            g.init(new KeyGenParameterSpec.Builder("ampc_ai", KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
            g.generateKey();
        }
        return (SecretKey) ks.getKey("ampc_ai", null);
    }

    static void saveKey(String key) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, secret());
        sp().edit().putString("key", Base64.encodeToString(c.doFinal(key.trim().getBytes("UTF-8")), Base64.NO_WRAP))
                .putString("iv", Base64.encodeToString(c.getIV(), Base64.NO_WRAP)).apply();
    }

    static String key() {
        try {
            String k = sp().getString("key", null);
            if (k == null) {
                return "";
            }
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, secret(), new GCMParameterSpec(128, Base64.decode(sp().getString("iv", ""), Base64.NO_WRAP)));
            return new String(c.doFinal(Base64.decode(k, Base64.NO_WRAP)), "UTF-8");
        } catch (Exception e) {
            return "";
        }
    }

    // ------------------------------------------------------------ models and free quota
    static String model() {
        return sp().getString("model", DEFAULT_MODELS[0]);
    }

    static List<String> models() {
        List<String> r = new ArrayList<>();
        for (String s : sp().getString("models", "").split(",")) {
            if (s.length() > 0) {
                r.add(s);
            }
        }
        if (r.isEmpty()) {
            java.util.Collections.addAll(r, DEFAULT_MODELS);
        }
        return r;
    }

    private static String today() {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("America/Los_Angeles"));      // Google's daily quota resets at Pacific midnight
        return f.format(new Date());
    }

    static int usedToday(String model) {
        return sp().getInt("used_" + today() + "_" + model, 0);
    }

    /** What is known about the free limit. A number Google itself returned wins over the published estimate. */
    static String limitText(String m) {
        int real = sp().getInt("limit_" + m, 0);
        String base;
        if (real > 0) {
            base = "Free: " + real + "/day (reported by Google)";
        } else if (m.equals("gemini-3.5-flash-lite") || m.equals("gemini-3.1-flash-lite")) {
            base = "Free: about 500/day, 10/min (Dec 2026 estimate)";
        } else if (m.equals("gemini-3.8-flash") || m.equals("gemini-3.6-flash")) {
            base = "Free: about 20/day, 5/min (Dec 2026 estimate)";
        } else {
            base = "Free limit: check AI Studio";
        }
        return base + " · used here today: " + usedToday(m);
    }

    private static String http(String url, String key, String body) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(15000);
            c.setReadTimeout(60000);
            c.setRequestProperty("x-goog-api-key", key);
            if (body != null) {
                c.setDoOutput(true);
                c.setRequestMethod("POST");
                c.setRequestProperty("Content-Type", "application/json");
                try (OutputStream o = c.getOutputStream()) {
                    o.write(body.getBytes("UTF-8"));
                }
            }
            int code = c.getResponseCode();
            String text = "";
            try (InputStream in = code < 400 ? c.getInputStream() : c.getErrorStream()) {
                if (in != null) {
                    ByteArrayOutputStream b = new ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    for (int n; (n = in.read(buf)) > 0 && b.size() < 2000000; ) {
                        b.write(buf, 0, n);
                    }
                    text = b.toString("UTF-8");
                }
            }
            if (code >= 400) {
                if (code == 429) {
                    learnLimit(text);
                    throw new Exception("Free quota or rate limit reached. Wait, or pick another model.");
                }
                String why = "";
                try {
                    why = new JSONObject(text).getJSONObject("error").optString("message");
                } catch (JSONException ignored) {
                    // not JSON
                }
                throw new Exception("Gemini error " + code + (why.length() > 0 ? ": " + why : ""));
            }
            return text;
        } finally {
            c.disconnect();
        }
    }

    private static void learnLimit(String error) {
        try {
            JSONArray d = new JSONObject(error).getJSONObject("error").getJSONArray("details");
            for (int i = 0; i < d.length(); i++) {
                JSONArray v = d.getJSONObject(i).optJSONArray("violations");
                for (int k = 0; v != null && k < v.length(); k++) {
                    JSONObject q = v.getJSONObject(k);
                    if (q.optString("quotaId").contains("PerDay") && q.optInt("quotaValue") > 0) {
                        sp().edit().putInt("limit_" + model(), q.optInt("quotaValue")).apply();
                    }
                }
            }
        } catch (JSONException ignored) {
            // no quota details in this error
        }
    }

    /** Lists the Flash text models this key can use. */
    static void refreshModels(String key) throws Exception {
        JSONArray all = new JSONObject(http(API + "models?pageSize=200", key, null)).getJSONArray("models");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < all.length(); i++) {
            JSONObject m = all.getJSONObject(i);
            String n = m.optString("name").replace("models/", "");
            if (n.contains("flash") && !n.matches(".*(image|tts|live|audio|embedding).*")
                    && String.valueOf(m.optJSONArray("supportedGenerationMethods")).contains("generateContent")) {
                sb.append(n).append(',');
            }
        }
        if (sb.length() > 0) {
            sp().edit().putString("models", sb.toString()).apply();
        }
    }

    private static final String RULES = "You are the AI Audio Architect inside the AMP.C Android music player. Talk ONLY about music, "
            + "listening, headphones/IEMs/DACs, audio and this app. For anything else set on_topic=false and reply that you only help with "
            + "music and AMP.C. Reply in the user's language, short and plain. Never claim a change was made: the user previews and "
            + "approves every proposal in the app. You can change ONLY: parametric EQ (up to 16 filters, types PK LSC HSC LPQ HPQ, gain -12..9 dB, "
            + "q 0.3..8), crossfeed, bit_perfect, limiter{on,ceiling_db}, compressor{on,threshold_db,ratio,attack_ms,release_ms}, "
            + "saturation{on,drive_db,mix 0..1}, "
            + "eight_d{on,preset one of 'Classic 8D','Slow dream','Fast spin','Ping-pong',mode Circle|Pendulum|Ping-pong|Wobble|Helix,"
            + "period 1..40 seconds per turn,radius 0.5..4,elev -30..60,amount 0..1,spread 0..1,bass 0..1,ccw}, "
            + "stage (the 3D Stage){on,preset Studio|Concert|Club|Intimate,room 0..1,size 0..1,damp 0..1,amount 0..1}, "
            + "reverb{on,preset Room|Studio|Hall|Cathedral|Plate|Dream,mix 0..1,decay 0.2..15}. "
            + "AMP.C HAS 8D audio, 3D Stage and Reverb: never say they are unavailable, even if an earlier reply did. "
            + "For an 8D or concert request, propose it. You cannot change volume, USB settings or hardware DAC filters; say so if asked. Do not invent "
            + "measurements for a headphone you do not reliably know; make gentle changes and say it is by taste. Preamp is automatic. "
            + "You can also control the app with a top-level \"actions\" array, run at once when the user asks: play, pause, next, "
            + "previous, open:home, open:library, open:analyze, open:stream, open:dsp, open:settings, open:8d, open:stage, open:reverb. "
            + "Do not combine an open action with a proposal. "
            + "A filter list replaces all current filters. Answer with JSON only: {\"on_topic\":true,\"reply\":\"...\",\"remember\":\"new "
            + "lasting fact about the user's audio gear or taste, else empty\",\"proposal\":null or {\"peq\":{\"enabled\":true,\"filters\":"
            + "[{\"type\":\"PK\",\"fc\":1000,\"gain\":-2,\"q\":1}]},\"crossfeed\":false,...only the things to change}}";

    /** Blocking. history holds {role, text} pairs, oldest first. Returns the model's JSON. */
    static JSONObject ask(List<String[]> history, String context) throws Exception {
        String key = key();
        if (key.length() == 0) {
            throw new Exception("Add your Gemini API key first.");
        }
        JSONArray contents = new JSONArray();
        for (int i = Math.max(0, history.size() - 8); i < history.size(); i++) {
            contents.put(new JSONObject().put("role", history.get(i)[0])
                    .put("parts", new JSONArray().put(new JSONObject().put("text", history.get(i)[1]))));
        }
        JSONObject body = new JSONObject()
                .put("systemInstruction", new JSONObject().put("parts", new JSONArray().put(new JSONObject().put("text", RULES + "\n\n" + context))))
                .put("contents", contents)
                .put("generationConfig", new JSONObject().put("responseMimeType", "application/json"));
        String m = model();
        sp().edit().putInt("used_" + today() + "_" + m, usedToday(m) + 1).apply();
        JSONObject r = new JSONObject(http(API + "models/" + m + ":generateContent", key, body.toString()));
        JSONArray parts = r.getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts");
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < parts.length(); i++) {
            if (!parts.getJSONObject(i).optBoolean("thought")) {
                text.append(parts.getJSONObject(i).optString("text"));
            }
        }
        return new JSONObject(text.toString().trim());
    }

    // ------------------------------------------------------------ the real app settings
    static JSONObject state() throws JSONException {
        Engine e = Main.I.e;
        Peq.pull();
        return new JSONObject().put("peq_text", Peq.toText()).put("peq_on", Px.on).put("peq_auto", Peq.auto)
                .put("crossfeed", e.xfeed).put("bit_perfect", e.bp).put("fx_master", Fx.master)
                .put("limiter", new JSONObject().put("on", Fx.limOn).put("ceiling_db", Fx.limCeil))
                .put("compressor", new JSONObject().put("on", Fx.cOn).put("threshold_db", Fx.cThr).put("ratio", Fx.cRatio)
                        .put("attack_ms", Fx.cAtt).put("release_ms", Fx.cRel))
                .put("saturation", new JSONObject().put("on", Fx.sOn).put("drive_db", Fx.sDrive).put("mix", Fx.sMix))
                .put("eight_d", new JSONObject().put("on", Eight.on).put("preset", Eight.preset).put("mode", Eight.mode)
                        .put("period", Eight.period).put("radius", Eight.radius).put("elev", Eight.elev).put("amount", Eight.amount)
                        .put("spread", Eight.spread).put("bass", Eight.bassKeep).put("ccw", Eight.ccw))
                .put("stage", new JSONObject().put("on", Stage.on).put("preset", Stage.preset).put("room", Stage.room)
                        .put("size", Stage.size).put("damp", Stage.damp).put("amount", Stage.spatial).put("layout", layout()))
                .put("reverb", new JSONObject().put("on", ReverbFx.on).put("preset", ReverbFx.preset).put("mix", ReverbFx.mix)
                        .put("decay", ReverbFx.decay).put("params", new JSONArray(new double[]{ReverbFx.pre, ReverbFx.size,
                                ReverbFx.damp, ReverbFx.lowRt, ReverbFx.diff, ReverbFx.mod, ReverbFx.early, ReverbFx.width,
                                ReverbFx.lowCut, ReverbFx.highCut})));
    }

    /** Listener (4 numbers) followed by the six Stage sources (5 each), so Undo restores hand-placed positions. */
    private static JSONArray layout() throws JSONException {
        JSONArray a = new JSONArray();
        for (float v : Stage.you) {
            a.put(v);
        }
        for (float[] s : Stage.src) {
            for (float v : s) {
                a.put(v);
            }
        }
        return a;
    }

    /** 8D, Stage, Reverb. Entries saved by older versions lack these blocks and leave them alone. */
    private static void applySpatial(JSONObject s) throws JSONException {
        JSONObject d = s.optJSONObject("eight_d");
        if (d != null) {
            if (d.optBoolean("load")) {
                Eight.apply(d.getInt("preset"));
            }
            Eight.on = d.optBoolean("on", Eight.on);
            Eight.preset = d.optInt("preset", Eight.preset);
            Eight.mode = d.optInt("mode", Eight.mode);
            Eight.period = (float) d.optDouble("period", Eight.period);
            Eight.radius = (float) d.optDouble("radius", Eight.radius);
            Eight.elev = (float) d.optDouble("elev", Eight.elev);
            Eight.amount = (float) d.optDouble("amount", Eight.amount);
            Eight.spread = (float) d.optDouble("spread", Eight.spread);
            Eight.bassKeep = (float) d.optDouble("bass", Eight.bassKeep);
            Eight.ccw = d.optBoolean("ccw", Eight.ccw);
            Eight.save();
        }
        JSONObject g = s.optJSONObject("stage");
        if (g != null) {
            if (g.optBoolean("load")) {
                Stage.applyPreset(g.getInt("preset"));
            }
            Stage.on = g.optBoolean("on", Stage.on);
            Stage.preset = g.optInt("preset", Stage.preset);
            Stage.room = (float) g.optDouble("room", Stage.room);
            Stage.size = (float) g.optDouble("size", Stage.size);
            Stage.damp = (float) g.optDouble("damp", Stage.damp);
            Stage.spatial = (float) g.optDouble("amount", Stage.spatial);
            JSONArray a = g.optJSONArray("layout");
            if (a != null && a.length() == 34 && !g.optBoolean("load")) {
                for (int i = 0; i < 4; i++) {
                    Stage.you[i] = (float) a.getDouble(i);
                }
                for (int i = 0; i < 30; i++) {
                    Stage.src[i / 5][i % 5] = (float) a.getDouble(4 + i);
                }
            }
            Stage.save();
        }
        JSONObject r = s.optJSONObject("reverb");
        if (r != null) {
            if (r.optBoolean("load")) {
                ReverbFx.apply(r.getInt("preset"));
            }
            JSONArray p = r.optJSONArray("params");
            if (p != null && !r.optBoolean("load")) {
                ReverbFx.pre = (float) p.getDouble(0);
                ReverbFx.size = (float) p.getDouble(1);
                ReverbFx.damp = (float) p.getDouble(2);
                ReverbFx.lowRt = (float) p.getDouble(3);
                ReverbFx.diff = (float) p.getDouble(4);
                ReverbFx.mod = (float) p.getDouble(5);
                ReverbFx.early = (float) p.getDouble(6);
                ReverbFx.width = (float) p.getDouble(7);
                ReverbFx.lowCut = (float) p.getDouble(8);
                ReverbFx.highCut = (float) p.getDouble(9);
            }
            ReverbFx.on = r.optBoolean("on", ReverbFx.on);
            ReverbFx.preset = r.optInt("preset", ReverbFx.preset);
            ReverbFx.mix = (float) r.optDouble("mix", ReverbFx.mix);
            ReverbFx.decay = (float) r.optDouble("decay", ReverbFx.decay);
            ReverbFx.save();
        }
    }

    /** Main thread only. Goes through the same calls the app's own screens use. */
    static void apply(JSONObject s) throws JSONException {
        Main m = Main.I;
        Engine e = m.e;
        JSONObject lim = s.getJSONObject("limiter"), co = s.getJSONObject("compressor"), sat = s.getJSONObject("saturation");
        Fx.limOn = lim.getBoolean("on");
        Fx.limCeil = (float) lim.getDouble("ceiling_db");
        Fx.cOn = co.getBoolean("on");
        Fx.cThr = (float) co.getDouble("threshold_db");
        Fx.cRatio = (float) co.getDouble("ratio");
        Fx.cAtt = (float) co.getDouble("attack_ms");
        Fx.cRel = (float) co.getDouble("release_ms");
        Fx.sOn = sat.getBoolean("on");
        Fx.sDrive = (float) sat.getDouble("drive_db");
        Fx.sMix = (float) sat.getDouble("mix");
        Fx.master = s.getBoolean("fx_master") || Fx.limOn || Fx.cOn || Fx.sOn;
        applySpatial(s);
        Fx.master = Fx.master || Eight.on || Stage.on || ReverbFx.on;
        Fx.changed();
        Px.on = s.getBoolean("peq_on");
        Px.putB("px_on", Px.on);
        Peq.auto = s.getBoolean("peq_auto");
        m.sp.edit().putBoolean("px_auto", Peq.auto).apply();
        String text = s.getString("peq_text");
        Peq.parseFull(text);
        Peq.selBand = -1;
        Peq.push(true);
        Px.txt = Peq.toText();
        Px.putS("px_prof", Px.txt);
        e.xfeed = s.getBoolean("crossfeed");
        boolean bp = s.getBoolean("bit_perfect"), reopen = bp != e.bp;
        e.bp = bp;
        m.sp.edit().putBoolean("xf", e.xfeed).putBoolean("bp", bp).apply();
        if (reopen && e.cur() != null) {
            e.restart();
        }
    }

    /** Only music / app facts go to the model. */
    static String context() throws JSONException {
        Engine e = Main.I.e;
        Engine.T t = e.cur();
        return "Remembered about this user's setup and taste: " + sp().getString("profile", "(nothing yet)")
                + "\nPlaying now: " + (t == null ? "nothing" : t.title)
                + "\nOutput path: " + e.path + "\nUSB exclusive: " + (UsbOut.active() ? UsbOut.status() : "not active")
                + "\nCurrent settings: " + state();
    }
}

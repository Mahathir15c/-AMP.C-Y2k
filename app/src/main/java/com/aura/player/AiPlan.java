package com.aura.player;

import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * OG72: the settings the AI may change, as one JSON "state". A model proposal is only ever merged through {@link #merge}, which
 * ignores unknown keys and clamps every number. Volume, USB level and USB exclusive are deliberately not in here.
 */
final class AiPlan {
    private AiPlan() {
    }

    static final int MAX_FILTERS = 16;
    // Same order as Eight.PRESETS / MODES, Stage.PRESETS and ReverbFx.PRESETS (copied so this class stays testable without Android).
    private static final String[] EIGHT = {"Classic 8D", "Slow dream", "Fast spin", "Ping-pong"};
    private static final String[] MODES = {"Circle", "Pendulum", "Ping-pong", "Wobble", "Helix"};
    private static final String[] STAGE = {"Studio", "Concert", "Club", "Intimate"};
    private static final String[] REVERB = {"Room", "Studio", "Hall", "Cathedral", "Plate", "Dream"};
    private static final String TYPES = " PK LSC HSC LPQ HPQ ";

    static double clamp(JSONObject o, String key, double lo, double hi, double fallback) {
        double v = o.optDouble(key, fallback);
        return Double.isNaN(v) ? fallback : Math.max(lo, Math.min(hi, v));
    }

    /** AutoEQ style text (the app's own PEQ format) from the model's filter list. */
    static String peqText(JSONArray filters) {
        StringBuilder sb = new StringBuilder("Preamp: 0.00 dB");
        int n = 0;
        for (int i = 0; i < filters.length() && n < MAX_FILTERS; i++) {
            JSONObject f = filters.optJSONObject(i);
            if (f == null) {
                continue;
            }
            String type = f.optString("type", "PK").toUpperCase(Locale.US);
            double fc = clamp(f, "fc", 20, 20000, -1);
            if (!TYPES.contains(" " + type + " ") || fc < 20) {
                continue;
            }
            sb.append(String.format(Locale.US, "\nFilter %d: ON %s Fc %.1f Hz Gain %.2f dB Q %.3f", ++n, type, fc,
                    clamp(f, "gain", -12, 9, 0), clamp(f, "q", 0.3, 8, 0.707)));
        }
        return sb.toString();
    }

    private static void block(JSONObject target, JSONObject proposal, String name, String[] keys, double[][] range) throws JSONException {
        JSONObject in = proposal.optJSONObject(name), out = target.optJSONObject(name);
        if (in == null || out == null) {
            return;
        }
        if (in.has("on")) {
            out.put("on", in.optBoolean("on", out.optBoolean("on")));
        }
        for (int i = 0; i < keys.length; i++) {
            if (in.has(keys[i])) {
                out.put(keys[i], clamp(in, keys[i], range[i][0], range[i][1], out.optDouble(keys[i], range[i][0])));
            }
        }
    }

    /** The current state with the proposal laid over it. */
    static JSONObject merge(JSONObject current, JSONObject p) throws JSONException {
        JSONObject t = new JSONObject(current.toString());
        JSONObject peq = p.optJSONObject("peq");
        if (peq != null) {
            JSONArray f = peq.optJSONArray("filters");
            if (f != null) {
                t.put("peq_text", peqText(f));
                t.put("peq_auto", true);       // automatic preamp: boosts cannot clip
                t.put("peq_on", true);
            }
            if (peq.has("enabled")) {
                t.put("peq_on", peq.optBoolean("enabled", true));
            }
        }
        for (String k : new String[]{"crossfeed", "bit_perfect"}) {
            if (p.has(k) && !p.isNull(k)) {
                t.put(k, p.optBoolean(k, t.optBoolean(k)));
            }
        }
        block(t, p, "limiter", new String[]{"ceiling_db"}, new double[][]{{-12, 0}});
        block(t, p, "compressor", new String[]{"threshold_db", "ratio", "attack_ms", "release_ms"},
                new double[][]{{-40, 0}, {1, 6}, {1, 100}, {20, 500}});
        block(t, p, "saturation", new String[]{"drive_db", "mix"}, new double[][]{{0, 12}, {0, 1}});
        spatial(t, p, "eight_d", EIGHT, new String[]{"period", "radius", "elev", "amount", "spread", "bass"},
                new double[][]{{1, 40}, {0.5, 4}, {-30, 60}, {0, 1}, {0, 1}, {0, 1}});
        spatial(t, p, "stage", STAGE, new String[]{"room", "size", "damp", "amount"},
                new double[][]{{0, 1}, {0, 1}, {0, 1}, {0, 1}});
        spatial(t, p, "reverb", REVERB, new String[]{"mix", "decay"}, new double[][]{{0, 1}, {0.2, 15}});
        boolean sounds = t.optBoolean("peq_on") || on(t, "limiter") || on(t, "compressor") || on(t, "saturation") || t.optBoolean("crossfeed")
                || on(t, "eight_d") || on(t, "stage") || on(t, "reverb");
        boolean asked = peq != null || p.has("limiter") || p.has("compressor") || p.has("saturation") || p.has("crossfeed")
                || p.has("eight_d") || p.has("stage") || p.has("reverb");
        if (asked && sounds && !p.has("bit_perfect")) {
            t.put("bit_perfect", false);       // otherwise the proposed processing would be bypassed and do nothing
        }
        return t;
    }

    /** 8D, Stage and Reverb. Naming a preset loads it first; numbers given with it are laid over it. */
    private static void spatial(JSONObject target, JSONObject proposal, String name, String[] presets, String[] keys,
            double[][] range) throws JSONException {
        JSONObject in = proposal.optJSONObject(name), out = target.optJSONObject(name);
        if (in == null || out == null) {
            return;
        }
        for (int i = 0; i < presets.length; i++) {
            if (presets[i].equalsIgnoreCase(in.optString("preset"))) {
                out.put("preset", i).put("load", true).put("on", true);
                out.remove("mode");
                out.remove("ccw");
                out.remove("layout");
                out.remove("params");
                for (String k : keys) {
                    out.remove(k);
                }
            }
        }
        if (in.has("ccw")) {
            out.put("ccw", in.optBoolean("ccw"));
        }
        if (in.has("mode")) {
            for (int i = 0; i < MODES.length; i++) {
                if (MODES[i].equalsIgnoreCase(in.optString("mode"))) {
                    out.put("mode", i);
                }
            }
        }
        block(target, proposal, name, keys, range);
    }

    private static String spatialDiff(JSONObject a, JSONObject b, String name, String label, String[] presets) {
        JSONObject x = a.optJSONObject(name), y = b.optJSONObject(name);
        if (x == null || y == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        if (x.optBoolean("on") != y.optBoolean("on")) {
            sb.append(y.optBoolean("on") ? ", ON" : ", OFF");
        }
        if (y.optBoolean("load")) {
            sb.append(", preset ").append(presets[y.optInt("preset")]);
        }
        for (String k : new String[]{"mode", "ccw", "period", "radius", "elev", "amount", "spread", "bass", "room", "size", "damp", "mix", "decay"}) {
            if (y.has(k) && Math.abs(x.optDouble(k, 0) - y.optDouble(k, 0)) > 0.001) {
                sb.append(", ").append(k).append(' ').append(k.equals("mode") ? MODES[y.optInt(k)] : String.valueOf(y.opt(k)));
            } else if (k.equals("ccw") && x.optBoolean(k) != y.optBoolean(k)) {
                sb.append(y.optBoolean(k) ? ", counter-clockwise" : ", clockwise");
            }
        }
        return sb.length() == 0 ? "" : label + ": " + sb.substring(2) + "\n";
    }

    private static boolean on(JSONObject s, String name) {
        JSONObject o = s.optJSONObject(name);
        return o != null && o.optBoolean("on");
    }

    /** Readable list of what differs, for the approval card. */
    static String diff(JSONObject a, JSONObject b) {
        StringBuilder sb = new StringBuilder();
        if (!a.optString("peq_text").equals(b.optString("peq_text"))) {
            String[] lines = b.optString("peq_text").split("\n");
            sb.append("Parametric EQ: ").append(lines.length - 1).append(" filters (replaces the current ones)\n");
            for (int i = 1; i < lines.length; i++) {
                sb.append("  ").append(lines[i].replaceFirst("Filter \\d+: (ON|OFF) ", "")).append('\n');
            }
        }
        for (String k : new String[]{"peq_on", "crossfeed", "bit_perfect"}) {
            if (a.optBoolean(k) != b.optBoolean(k)) {
                sb.append(k.equals("peq_on") ? "Parametric EQ" : k.equals("crossfeed") ? "Crossfeed" : "Bit-perfect mode")
                        .append(": ").append(b.optBoolean(k) ? "ON" : "OFF").append('\n');
            }
        }
        for (String k : new String[]{"limiter", "compressor", "saturation"}) {
            JSONObject x = a.optJSONObject(k), y = b.optJSONObject(k);
            if (x != null && y != null && !x.toString().equals(y.toString())) {
                sb.append(Character.toUpperCase(k.charAt(0))).append(k.substring(1)).append(": ")
                        .append(y.toString().replaceAll("[{}\"]", "").replace(",", ", ")).append('\n');
            }
        }
        sb.append(spatialDiff(a, b, "eight_d", "8D Audio", EIGHT));
        sb.append(spatialDiff(a, b, "stage", "3D Stage", STAGE));
        sb.append(spatialDiff(a, b, "reverb", "Reverb", REVERB));
        return sb.toString().trim();
    }
}

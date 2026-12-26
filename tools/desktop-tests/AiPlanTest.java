package com.aura.player;

import org.json.JSONObject;

public class AiPlanTest {
    static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
        System.out.println("ok " + what);
    }

    public static void main(String[] args) throws Exception {
        JSONObject now = new JSONObject("{\"peq_text\":\"Preamp: 0.00 dB\",\"peq_on\":false,\"bit_perfect\":true,\"crossfeed\":false,"
                + "\"limiter\":{\"on\":false,\"ceiling_db\":-1},\"compressor\":{\"on\":false,\"ratio\":3},\"saturation\":{\"on\":false,\"mix\":0.5}}");
        StringBuilder f = new StringBuilder();
        for (int i = 0; i < 30; i++) {
            f.append(i > 0 ? "," : "").append("{\"type\":\"PK\",\"fc\":1000,\"gain\":99,\"q\":-5}");
        }
        JSONObject t = AiPlan.merge(now, new JSONObject("{\"volume\":100,\"usbx\":true,\"peq\":{\"filters\":[" + f + "]},\"compressor\":{\"on\":true,\"ratio\":50}}"));
        String[] lines = t.getString("peq_text").split("\n");
        check(lines.length == 17, "at most 16 filters");
        check(lines[1].contains("Gain 9.00") && lines[1].contains("Q 0.300"), "gain and Q clamped");
        check(t.getJSONObject("compressor").getDouble("ratio") == 6, "ratio clamped");
        check(!t.has("volume") && !t.has("usbx"), "unknown keys ignored");
        check(t.getBoolean("peq_on") && !t.getBoolean("bit_perfect"), "processing turns bit-perfect off, visibly");
        check(AiPlan.diff(now, t).contains("Bit-perfect mode: OFF"), "diff shows it");
        JSONObject fx = new JSONObject(now.toString()).put("eight_d", new JSONObject("{\"on\":false,\"preset\":0,\"mode\":0,\"period\":8}"))
                .put("stage", new JSONObject("{\"on\":false,\"preset\":0,\"room\":0.2,\"layout\":[1,2]}"));
        JSONObject e = AiPlan.merge(fx, new JSONObject("{\"eight_d\":{\"on\":true,\"period\":999,\"mode\":\"helix\"}}"));
        check(e.getJSONObject("eight_d").getBoolean("on") && !e.getBoolean("bit_perfect"), "8D turns on, bit-perfect off");
        check(e.getJSONObject("eight_d").getDouble("period") == 40 && e.getJSONObject("eight_d").getInt("mode") == 4, "8D clamped, mode by name");
        check(AiPlan.diff(fx, e).contains("8D Audio: ON"), "diff shows 8D");
        JSONObject c = AiPlan.merge(fx, new JSONObject("{\"stage\":{\"preset\":\"Concert\"}}")).getJSONObject("stage");
        check(c.getBoolean("load") && c.getBoolean("on") && c.getInt("preset") == 1 && !c.has("room") && !c.has("layout"), "Stage preset loads");
        check(AiPlan.diff(now, AiPlan.merge(now, new JSONObject())).length() == 0, "empty proposal changes nothing");
    }
}

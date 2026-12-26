package com.aura.player;

import org.json.JSONObject;

public class TidalJsonTest {
    static void eq(Object a, Object b) {
        if (!a.equals(b)) {
            throw new AssertionError(a + " != " + b);
        }
    }

    public static void main(String[] args) throws Exception {
        String inc = "\"included\":[{\"type\":\"artists\",\"id\":\"9\",\"attributes\":{\"name\":\"Justice\"}},"
                + "{\"type\":\"tracks\",\"id\":\"2\",\"attributes\":{\"title\":\"B\",\"version\":null}},"
                + "{\"type\":\"tracks\",\"id\":\"1\",\"attributes\":{\"title\":\"A\",\"version\":\"Live\"},"
                + "\"relationships\":{\"artists\":{\"data\":[{\"type\":\"artists\",\"id\":\"9\"}]}}}]";
        String ids = "[{\"type\":\"tracks\",\"id\":\"1\"},{\"type\":\"videos\",\"id\":\"7\"},{\"type\":\"tracks\",\"id\":\"2\"}]";
        JSONObject s = new JSONObject("{\"data\":[{\"relationships\":{\"tracks\":{\"data\":" + ids + "}}}]," + inc + "}");
        eq(TidalJson.search(s).size(), 2);
        eq(TidalJson.search(s).get(0).title, "A (Live)");
        eq(TidalJson.search(s).get(0).sub, "Justice");
        eq(TidalJson.search(s).get(1).title, "B");
        eq(TidalJson.playlistItems(new JSONObject("{\"data\":" + ids + "," + inc + ",\"links\":{\"next\":\"/x\"}}")).size(), 2);
        eq(TidalJson.playlists(new JSONObject("{\"data\":[{\"id\":\"p\",\"attributes\":{\"name\":\"Mix\",\"numberOfItems\":3}}]}")).get(0).sub, "3 tracks");
        eq(TidalJson.search(new JSONObject("{}")).size(), 0);
        eq(TidalJson.next(new JSONObject("{}")), "");
        System.out.println("TIDAL JSON TESTS PASSED");
    }
}

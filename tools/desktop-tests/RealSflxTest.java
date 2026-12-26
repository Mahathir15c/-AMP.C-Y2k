package com.aura.player;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import org.json.JSONArray;
import org.json.JSONObject;

/** Loads every real .sflx package found in -Dsflx.dir through the real package validator and QuickJS runtime (no network). */
public class RealSflxTest {
    static final Map<String, String> mem = new TreeMap<>();
    public static void main(String[] a) throws Exception {
        File dir = new File(System.getProperty("sflx.dir"));
        File root = Files.createTempDirectory("sflx").toFile();
        JsStore.dir = new File(root, "files");
        JsStore.prelude = new String(Files.readAllBytes(new File(System.getProperty("ampc.prelude")).toPath()), StandardCharsets.UTF_8);
        JsStore.prefs = JsTestStore.prefs(mem);
        JsStore.vault = JsTestStore.vault();
        JsPackage.source = (url, max) -> Files.readAllBytes(new File(dir, url.substring(url.lastIndexOf('/') + 1)).toPath());
        File[] fs = dir.listFiles((d, n) -> n.endsWith(".sflx"));
        Arrays.sort(fs);
        int ok = 0, bad = 0;
        for (File f : fs) {
            String url = "https://real.test/" + f.getName();
            try {
                JsPackage.Pkg p = JsPackage.inspect(url);
                AddonStore.Addon ad = new AddonStore.Addon();
                ad.base = url; ad.m = p.m; ad.manifestJson = p.manifestJson;
                JsStore.saveScript(url, p.script);
                if (p.m.unsupported.length() > 0) { System.out.println("UNSUP " + f.getName() + " -> " + p.m.unsupported + " settings=" + p.m.config.size() + " hosts=" + p.m.hosts.size()); ok++; continue; }
                JsRuntime rt = JsStore.runtime(ad);
                JSONObject d = rt.describe();
                List<String> fn = new ArrayList<>();
                for (String k : d.keySet()) if ("function".equals(d.optString(k))) fn.add(k);
                Collections.sort(fn);
                System.out.println("OK    " + f.getName() + " caps=" + p.m.caps + " fns=" + fn);
                ok++;
            } catch (Throwable t) {
                System.out.println("FAIL  " + f.getName() + " -> " + t);
                bad++;
            }
        }
        System.out.println(ok + " loaded, " + bad + " failed");
    }
}

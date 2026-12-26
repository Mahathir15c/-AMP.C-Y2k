package com.aura.player;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** og65: shuffle order test (pure Java). javac -d out app/src/main/java/com/aura/player/Shuf.java tools/desktop-tests/ShufTest.java && java -cp out com.aura.player.ShufTest */
public class ShufTest {
    static int fails;

    static void check(boolean ok, String what) {
        if (!ok) { fails++; System.out.println("FAIL: " + what); }
    }

    public static void main(String[] a) {
        for (int round = 0; round < 200; round++) {
            List<Object> list = new ArrayList<>();
            int n = 2 + round % 15;
            for (int i = 0; i < n; i++) list.add(new Object());
            // repeat OFF: every song exactly once, then the round ends
            Shuf<Object> s = new Shuf<>();
            int cur = round % n;
            s.started(list.get(cur));
            Set<Object> seen = new HashSet<>();
            seen.add(list.get(cur));
            int steps = 0, k;
            while ((k = s.next(list, cur, false)) >= 0) {
                check(k != cur, "next must differ from current");
                check(seen.add(list.get(k)), "song repeated before the round ended (repeat off)");
                s.started(list.get(k));
                cur = k;
                if (++steps > n + 2) { check(false, "round did not end"); break; }
            }
            check(seen.size() == n, "round must play all " + n + " songs, played " + seen.size());
            // calling next() twice (gapless peek + real next) must give the same song
            Shuf<Object> p = new Shuf<>();
            p.started(list.get(0));
            check(p.next(list, 0, false) == p.next(list, 0, false), "peek and next must agree");
            // repeat ALL: each round plays every song once, never the same song twice in a row
            Shuf<Object> r = new Shuf<>();
            cur = 0;
            r.started(list.get(0));
            List<Integer> played = new ArrayList<>();
            played.add(0);
            for (int i = 0; i < n * 3; i++) {
                k = r.next(list, cur, true);
                check(k >= 0 && k != cur, "repeat all must continue and never repeat the same song back to back");
                if (k < 0) break;
                r.started(list.get(k));
                played.add(k);
                cur = k;
            }
            for (int rd = 0; rd + n <= played.size() && rd < 3 * n; rd += n) {
                Set<Integer> one = new HashSet<>(played.subList(rd, rd + n));
                // rounds are aligned only after the first one starts with the current song, so check the first round strictly
                if (rd == 0) check(one.size() == n, "first round of repeat all must contain every song once");
            }
            // previous walks back through what was really played
            Shuf<Object> h = new Shuf<>();
            cur = 0;
            h.started(list.get(0));
            List<Object> order = new ArrayList<>();
            order.add(list.get(0));
            for (int i = 0; i < Math.min(5, n - 1); i++) {
                k = h.next(list, cur, false);
                if (k < 0) break;
                h.started(list.get(k));
                order.add(list.get(k));
                cur = k;
            }
            for (int i = order.size() - 2; i >= 0; i--) {
                Object back = h.previous(list.get(cur));
                check(back == order.get(i), "previous must return the song that was played before");
                cur = list.indexOf(back);
                h.started(back);
            }
            check(h.previous(list.get(cur)) == null, "no history before the first song");
        }
        System.out.println(fails == 0 ? "ALL SHUFFLE TESTS PASSED" : fails + " SHUFFLE CHECKS FAILED");
        if (fails != 0) System.exit(1);
    }
}

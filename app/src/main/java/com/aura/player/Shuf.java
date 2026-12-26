package com.aura.player;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * og65 shuffle order shared by the library player and the Stream player.
 * Before: "next" picked a random song every time with no memory, so songs repeated before others had played, shuffle never ended when repeat was
 * off, and Previous just went to the song before this one in the list. Now:
 *  - every song plays once before any song repeats (a song is "done" when it starts);
 *  - with repeat OFF the shuffle ends after the last song, with repeat ALL it starts a new round (never the same song twice in a row);
 *  - the next song is chosen once and kept, so the gapless pre-load and the real "next" agree;
 *  - Previous walks back through the songs that were really played (history), not through the list order.
 */
final class Shuf<E> {
    private final Random rnd = new Random();
    private final Set<E> done = Collections.newSetFromMap(new IdentityHashMap<E, Boolean>());
    private final ArrayList<E> hist = new ArrayList<>();
    private E pick, pickFor;
    private boolean was, back;

    /** Index in list of the song to play after the one at cur, or -1 when the shuffle round is over (repeat off). repeatAll = repeat mode 1. */
    synchronized int next(List<E> list, int cur, boolean repeatAll) {
        int size = list.size();
        if (size == 0) {
            return -1;
        }
        E curE = cur >= 0 && cur < size ? list.get(cur) : null;
        if (!was) {   // shuffle was just switched on: a new round that starts with the song that is playing
            was = true;
            done.clear();
            pick = null;
            if (curE != null) {
                done.add(curE);
            }
        }
        if (pick != null && pickFor == curE && !done.contains(pick)) {
            int k = indexOfSame(list, pick);
            if (k >= 0) {
                return k;
            }
        }
        ArrayList<Integer> cand = new ArrayList<>();
        for (int k = 0; k < size; k++) {
            E e = list.get(k);
            if (e != curE && !done.contains(e)) {
                cand.add(k);
            }
        }
        if (cand.isEmpty()) {
            if (!repeatAll) {
                return -1;
            }
            done.clear();   // repeat all: new round
            if (curE != null) {
                done.add(curE);
            }
            for (int k = 0; k < size; k++) {
                if (list.get(k) != curE) {
                    cand.add(k);
                }
            }
            if (cand.isEmpty()) {
                return -1;   // a one-song queue
            }
        }
        int k = cand.get(rnd.nextInt(cand.size()));
        pick = list.get(k);
        pickFor = curE;
        return k;
    }

    /** Call when shuffle is off so the next time it is switched on a new round starts. */
    synchronized void off() {
        was = false;
        pick = null;
    }

    /** Call whenever a song starts playing (by next, previous, a tap in the queue, anything). */
    synchronized void started(E e) {
        if (e == null) {
            return;
        }
        done.add(e);
        pick = null;
        if (back) {
            back = false;   // the song was reached by Previous: it is already the last entry of the history
        } else if (hist.isEmpty() || hist.get(hist.size() - 1) != e) {
            hist.add(e);
            if (hist.size() > 300) {
                hist.remove(0);
            }
        }
    }

    /** The song that was played before the current one (history), or null. Marks the next started() as a step back. */
    synchronized E previous(E current) {
        int n = hist.size();
        if (n >= 2 && hist.get(n - 1) == current) {
            E p = hist.get(n - 2);
            hist.remove(n - 1);
            back = true;
            return p;
        }
        return null;
    }

    /** previous() could not play the song (it was removed from the queue): forget the step back. */
    synchronized void cancelBack() {
        back = false;
    }

    synchronized void clear() {
        done.clear();
        hist.clear();
        pick = null;
        pickFor = null;
        was = false;
    }

    private static <E> int indexOfSame(List<E> list, E e) {
        for (int i = 0, n = list.size(); i < n; i++) {
            if (list.get(i) == e) {
                return i;
            }
        }
        return -1;
    }
}

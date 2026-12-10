package com.aura.player;

import android.os.SystemClock;
import android.view.HapticFeedbackConstants;
import android.view.View;

/**
 * 10.4: haptic feedback. Soft, short system haptics (the phone's own vibration effects, so they feel smooth and follow the
 * system "Touch feedback" setting). Switch it off in Settings > Appearance & performance > Haptic feedback.
 * Never blocks, never throws, rate-limited so a fast drag cannot buzz.
 */
final class Hp {
    private Hp() {
    }

    static volatile boolean enabled = true;
    private static long last;

    private static boolean gate(long minGapMs) {
        long now = SystemClock.uptimeMillis();
        if (!enabled || now - last < minGapMs) {
            return false;
        }
        last = now;
        return true;
    }

    private static void go(View v, int type, long gap) {
        try {
            if (v == null || !gate(gap)) {
                return;
            }
            v.performHapticFeedback(type);
        } catch (Throwable ignored) {
        }
    }

    /** Any button, row, tab. */
    static void tap(View v) {
        go(v, HapticFeedbackConstants.SEGMENT_TICK, 40);
    }

    /** Play / pause and other "it happened" actions. */
    static void confirm(View v) {
        go(v, HapticFeedbackConstants.CONFIRM, 60);
    }

    /** Switches. */
    static void toggle(View v, boolean on) {
        go(v, on ? HapticFeedbackConstants.TOGGLE_ON : HapticFeedbackConstants.TOGGLE_OFF, 60);
    }

    /** A slider / seek bar passing a step while dragging. */
    static void tick(View v) {
        go(v, HapticFeedbackConstants.SEGMENT_FREQUENT_TICK, 45);
    }

    /** Finger lifted after a drag. */
    static void release(View v) {
        go(v, HapticFeedbackConstants.GESTURE_END, 60);
    }
}

package com.aura.player;

import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.animation.Interpolator;
import android.view.animation.OvershootInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 10.3 motion engine. Every transition in the app (tab change, screen push / pop, predictive back, bottom-nav pill, segmented controls,
 * switches, press feedback, dialogs, toasts, mini player, Now Playing art) goes through this class so that all of them share the same
 * curves and the same on/off rule: Settings -> Appearance -> "Reduce motion" turns all of it off. Durations get a small per-theme
 * personality factor (Noir a little snappier, Aqua / Egypt a little softer). Nothing here touches audio, DSP, DAC or any saved setting.
 *
 * All animations are ViewPropertyAnimator / ValueAnimator based (render-thread friendly) and every helper is wrapped so that a failure
 * can never crash the UI: worst case a view simply appears without animating.
 */
final class Mo {
    private Mo() {
    }

    /** Fast start, long soft landing (ease-out quint): tab slides, fades, pill head. */
    static final Interpolator OUT = new PathInterpolator(0.22f, 1.0f, 0.36f, 1.0f);
    /** iOS navigation-push curve: screens slide in / out with it. */
    static final Interpolator PUSH = new PathInterpolator(0.32f, 0.72f, 0.0f, 1.0f);
    /** Slower start for the trailing edge of the sliding pill, which gives the liquid stretch. */
    static final Interpolator TRAIL = new PathInterpolator(0.40f, 0.10f, 0.25f, 1.0f);
    /** Press release: small bounce. */
    static final Interpolator SPRING = new OvershootInterpolator(2.4f);
    /** Larger bounce for icons that get selected. */
    static final Interpolator POP = new OvershootInterpolator(3.2f);

    private static final Handler H = new Handler(Looper.getMainLooper());
    private static final int KEY_ART = 0x7f7f0a01;
    private static final int KEY_TINT = 0x7f7f0a02;

    /** Set before an Activity.recreate() that is caused by a theme / 3D change, so that the new UI fades in instead of snapping. */
    static boolean themeFade;

    static boolean on() {
        return !Ui.reduceMotion;
    }

    /** Duration with the per-theme feel. 0 Green 1.00, 1 Noir 0.88, 2 Aqua 1.08, 3 Egypt 1.12. */
    static long d(long ms) {
        float k = Th.t == 1 ? 0.88f : Th.t == 2 ? 1.08f : Th.t == 3 ? 1.12f : 1.0f;
        return Math.max(1L, Math.round(ms * k));
    }

    static int mix(int a, int b, float t) {
        if (t <= 0.0f) {
            return a;
        }
        if (t >= 1.0f) {
            return b;
        }
        int aa = (a >>> 24) & 255;
        int ar = (a >> 16) & 255;
        int ag = (a >> 8) & 255;
        int ab = a & 255;
        int ba = (b >>> 24) & 255;
        int br = (b >> 16) & 255;
        int bg = (b >> 8) & 255;
        int bb = b & 255;
        int oa = Math.round(aa + (ba - aa) * t);
        int or = Math.round(ar + (br - ar) * t);
        int og = Math.round(ag + (bg - ag) * t);
        int ob = Math.round(ab + (bb - ab) * t);
        return (oa << 24) | (or << 16) | (og << 8) | ob;
    }

    // ------------------------------------------------------------------------------------------------------------------------------
    // Sliding pill (bottom navigation and every segmented control)
    // ------------------------------------------------------------------------------------------------------------------------------

    /**
     * A row whose selected child sits on a glossy pill that SLIDES to the newly selected child (leading edge first, trailing edge a
     * moment later, so the pill stretches like liquid). The pill is drawn under the children, so labels and icons stay on top.
     */
    static class Pill extends LinearLayout {
        private Drawable pill;
        private int sel = -1;
        private float cl;
        private float cr;
        private float ct;
        private float cb;
        private boolean has;
        private ValueAnimator va;
        private Drag drag;
        private boolean dragging;
        private float downX, downY;
        private int hover = -1;

        Pill(Context c) {
            super(c);
        }

        /** 12.9: opt-in finger drag (bottom navigation only). */
        interface Drag {
            void hover(int idx);
            void drop(int idx);
        }

        void setDrag(Drag d) {
            this.drag = d;
        }

        @Override
        public boolean onInterceptTouchEvent(android.view.MotionEvent e) {
            if (this.drag == null) {
                return false;
            }
            int action = e.getActionMasked();
            if (action == android.view.MotionEvent.ACTION_DOWN) {
                this.downX = e.getX();
                this.downY = e.getY();
                this.dragging = false;
            } else if (action == android.view.MotionEvent.ACTION_MOVE) {
                float dx = Math.abs(e.getX() - this.downX);
                if (dx > android.view.ViewConfiguration.get(getContext()).getScaledTouchSlop() && dx > Math.abs(e.getY() - this.downY)) {
                    this.dragging = true;
                    this.hover = this.sel;
                    if (this.va != null) {
                        this.va.cancel();
                        this.va = null;
                    }
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
            }
            return this.dragging;
        }

        @Override
        public boolean onTouchEvent(android.view.MotionEvent e) {
            if (!this.dragging) {
                return this.drag != null || super.onTouchEvent(e);
            }
            int action = e.getActionMasked();
            View first = getChildAt(0), last = getChildAt(getChildCount() - 1);
            if (action == android.view.MotionEvent.ACTION_MOVE) {
                // the pill stays centred under the finger, within the first and last tab
                float w = this.cr - this.cl;
                float x = Math.max(first.getLeft() + w / 2, Math.min(last.getRight() - w / 2, e.getX()));
                this.cl = x - w / 2;
                this.cr = x + w / 2;
                invalidate();
                int i = under(x);
                if (i != this.hover) {
                    this.hover = i;
                    performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
                    this.drag.hover(i);
                }
            } else if (action == android.view.MotionEvent.ACTION_UP) {
                this.dragging = false;
                this.drag.drop(under((this.cl + this.cr) / 2));
            } else if (action == android.view.MotionEvent.ACTION_CANCEL) {
                this.dragging = false;
                select(this.sel, true);
            }
            return true;
        }

        private int under(float x) {
            for (int i = 0; i < getChildCount(); i++) {
                if (x < getChildAt(i).getRight()) {
                    return i;
                }
            }
            return getChildCount() - 1;
        }

        void setPillDrawable(Drawable d) {
            this.pill = d;
        }

        int selected() {
            return this.sel;
        }

        void select(int idx, boolean anim) {
            this.sel = idx;
            if (this.va != null) {
                this.va.cancel();
                this.va = null;
            }
            View c = (idx >= 0 && idx < getChildCount()) ? getChildAt(idx) : null;
            if (c == null) {
                this.has = false;
                invalidate();
                return;
            }
            if (!anim || !on() || !this.has || c.getWidth() == 0) {
                snap();
                return;
            }
            final float l0 = this.cl;
            final float r0 = this.cr;
            final float t0 = this.ct;
            final float b0 = this.cb;
            final float l1 = c.getLeft();
            final float r1 = c.getRight();
            final float t1 = c.getTop();
            final float b1 = c.getBottom();
            final boolean right = (l1 + r1) >= (l0 + r0);
            ValueAnimator a = ValueAnimator.ofFloat(0.0f, 1.0f);
            a.setDuration(d(380L));
            a.setInterpolator(new android.view.animation.LinearInterpolator());
            a.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override
                public void onAnimationUpdate(ValueAnimator an) {
                    float f = ((Float) an.getAnimatedValue()).floatValue();
                    float lead = OUT.getInterpolation(f);
                    float trail = TRAIL.getInterpolation(f);
                    float fl = right ? trail : lead;
                    float fr = right ? lead : trail;
                    Pill.this.cl = l0 + (l1 - l0) * fl;
                    Pill.this.cr = r0 + (r1 - r0) * fr;
                    Pill.this.ct = t0 + (t1 - t0) * lead;
                    Pill.this.cb = b0 + (b1 - b0) * lead;
                    Pill.this.invalidate();
                }
            });
            this.va = a;
            a.start();
        }

        private void snap() {
            View c = (this.sel >= 0 && this.sel < getChildCount()) ? getChildAt(this.sel) : null;
            if (c == null || c.getWidth() == 0) {
                return;
            }
            this.cl = c.getLeft();
            this.cr = c.getRight();
            this.ct = c.getTop();
            this.cb = c.getBottom();
            this.has = true;
            invalidate();
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            super.onLayout(changed, l, t, r, b);
            if (!this.dragging && (this.va == null || !this.va.isRunning())) {
                snap();
            }
        }

        @Override
        protected void onDetachedFromWindow() {
            if (this.va != null) {
                this.va.cancel();
                this.va = null;
            }
            super.onDetachedFromWindow();
        }

        @Override
        protected void dispatchDraw(Canvas canvas) {
            if (this.has && this.pill != null && this.cr - this.cl > 1.0f) {
                this.pill.setBounds(Math.round(this.cl), Math.round(this.ct), Math.round(this.cr), Math.round(this.cb));
                this.pill.draw(canvas);
            }
            super.dispatchDraw(canvas);
        }
    }

    /** Cross-fades a label colour (used by the sliding pill rows). A newer call cancels a running one on the same label. */
    static void tint(final TextView tv, int from, int to) {
        if (tv == null) {
            return;
        }
        Object prev = tv.getTag(KEY_TINT);
        if (prev instanceof ValueAnimator) {
            ((ValueAnimator) prev).cancel();
        }
        if (!on()) {
            tv.setTextColor(to);
            return;
        }
        try {
            ValueAnimator a = ValueAnimator.ofObject(new ArgbEvaluator(), Integer.valueOf(from), Integer.valueOf(to));
            a.setDuration(d(260L));
            a.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override
                public void onAnimationUpdate(ValueAnimator an) {
                    tv.setTextColor(((Integer) an.getAnimatedValue()).intValue());
                }
            });
            tv.setTag(KEY_TINT, a);
            a.start();
        } catch (Throwable th) {
            tv.setTextColor(to);
        }
    }

    /** Icon "pop": the selected nav icon grows a little with a bounce, the others return to normal size. */
    static void iconPop(View v, boolean selected) {
        if (v == null) {
            return;
        }
        float s = selected ? 1.14f : 1.0f;
        v.animate().cancel();
        if (!on()) {
            v.setScaleX(s);
            v.setScaleY(s);
            return;
        }
        v.animate().scaleX(s).scaleY(s).setStartDelay(0L).setDuration(d(selected ? 420L : 260L)).setInterpolator(selected ? POP : OUT).start();
    }

    // ------------------------------------------------------------------------------------------------------------------------------
    // Tab pages
    // ------------------------------------------------------------------------------------------------------------------------------

    /**
     * Slides one tab page out and the next one in, in the direction of the tab order (like Apple Music). Both pages move, fade and
     * are hardware-layered during the move. The caller re-applies final visibility with Main.settlePages() when it ends.
     */
    static void swapPages(final View out, final View in, int dir, int w, final Runnable settle) {
        try {
            out.animate().cancel();
            in.animate().cancel();
            float shift = w * 0.10f * dir;
            in.setVisibility(View.VISIBLE);
            in.setTranslationX(shift);
            in.setAlpha(0.0f);
            in.animate().translationX(0.0f).alpha(1.0f).setStartDelay(0L).setDuration(d(380L)).setInterpolator(OUT).withLayer().start();
            out.setVisibility(View.VISIBLE);
            out.animate().translationX(-shift * 0.6f).alpha(0.0f).setStartDelay(0L).setDuration(d(220L)).setInterpolator(OUT).withLayer()
                    .withEndAction(new Runnable() {
                        @Override
                        public void run() {
                            settle.run();
                        }
                    }).start();
        } catch (Throwable th) {
            settle.run();
        }
    }

    // ------------------------------------------------------------------------------------------------------------------------------
    // Screen push / pop (iOS style: the new screen slides over, the one below moves back a little)
    // ------------------------------------------------------------------------------------------------------------------------------

    static float parallax(int w) {
        return w * 0.26f;
    }

    static void pushIn(View v, View under, int w) {
        try {
            v.animate().cancel();
            under.animate().cancel();
            v.setTranslationX(w);
            v.setAlpha(1.0f);
            v.animate().translationX(0.0f).alpha(1.0f).setStartDelay(0L).setDuration(d(400L)).setInterpolator(PUSH).withLayer().start();
            under.animate().translationX(-parallax(w)).setStartDelay(0L).setDuration(d(400L)).setInterpolator(PUSH).withLayer().start();
        } catch (Throwable th) {
            v.setTranslationX(0.0f);
        }
    }

    static void popOut(final View v, View under, final ViewGroup host, int w) {
        final Runnable cleanup = new Runnable() {
            @Override
            public void run() {
                if (v.getParent() == host) {
                    host.removeView(v);
                }
            }
        };
        try {
            v.animate().cancel();
            under.animate().cancel();
            v.animate().translationX(w).setStartDelay(0L).setDuration(d(320L)).setInterpolator(PUSH).withLayer()
                    .withEndAction(cleanup).start();
            under.animate().translationX(0.0f).setStartDelay(0L).setDuration(d(320L)).setInterpolator(PUSH).withLayer().start();
            // og62: an animation that is cancelled (or never runs because the app was in the background) skips withEndAction,
            // which left an invisible clickable screen on top. This timer always removes it.
            v.postDelayed(cleanup, d(320L) + 250L);
        } catch (Throwable th) {
            cleanup.run();
            under.setTranslationX(0.0f);
        }
    }

    // ------------------------------------------------------------------------------------------------------------------------------
    // Small reveals
    // ------------------------------------------------------------------------------------------------------------------------------

    private static final int KEY_ALPHA = 0x7f7f0a03;

    /** 18.5: the cards of a page come in one after another. */
    static void cascade(View page) {
        if (!on()) {
            return;
        }
        ViewGroup box = content(page);
        if (box == null) {
            return;
        }
        int shown = 0;
        for (int i = 0; i < box.getChildCount() && shown < 12; i++) {
            View c = box.getChildAt(i);
            if (c.getVisibility() != View.VISIBLE) {
                continue;
            }
            if (c.getTag(KEY_ALPHA) == null) {
                c.setTag(KEY_ALPHA, c.getAlpha());      // the resting value, kept even if a run is cut short
            }
            c.animate().cancel();
            c.setAlpha(0f);
            c.setTranslationY(Y.dp(36f));
            c.setScaleX(0.94f);
            c.setScaleY(0.94f);
            c.animate().alpha((Float) c.getTag(KEY_ALPHA)).translationY(0f).scaleX(1f).scaleY(1f)
                    .setStartDelay(d(55L * shown++)).setDuration(d(440L)).setInterpolator(OUT).start();
        }
    }

    /** The column inside the first scroll view (or the list itself). */
    private static ViewGroup content(View v) {
        if (v instanceof android.widget.AbsListView) {
            return (ViewGroup) v;
        }
        if (v instanceof android.widget.ScrollView) {
            ViewGroup s = (ViewGroup) v;
            return s.getChildCount() > 0 && s.getChildAt(0) instanceof ViewGroup ? (ViewGroup) s.getChildAt(0) : null;
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                ViewGroup found = content(g.getChildAt(i));
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /** Slides a view up a little while fading it in (mini player appearing, dialogs). */
    static void rise(View v, float fromDp, long ms) {
        if (!on() || v == null) {
            return;
        }
        try {
            v.animate().cancel();
            v.setAlpha(0.0f);
            v.setTranslationY(Y.dp(fromDp));
            v.animate().alpha(1.0f).translationY(0.0f).setStartDelay(0L).setDuration(d(ms)).setInterpolator(OUT).withLayer().start();
        } catch (Throwable th) {
            v.setAlpha(1.0f);
            v.setTranslationY(0.0f);
        }
    }

    /** Dialog body: fades and scales in from 92 %. */
    static void dialogIn(View v) {
        if (!on() || v == null) {
            return;
        }
        try {
            v.setAlpha(0.0f);
            v.setScaleX(0.92f);
            v.setScaleY(0.92f);
            v.animate().alpha(1.0f).scaleX(1.0f).scaleY(1.0f).setStartDelay(0L).setDuration(d(300L)).setInterpolator(OUT).withLayer().start();
        } catch (Throwable th) {
            v.setAlpha(1.0f);
            v.setScaleX(1.0f);
            v.setScaleY(1.0f);
        }
    }

    /** Whole-UI fade after a theme / 3D change (the activity is re-created). */
    static void reveal(View v) {
        if (!on() || v == null) {
            return;
        }
        try {
            v.setAlpha(0.35f);
            v.setScaleX(0.985f);
            v.setScaleY(0.985f);
            v.animate().alpha(1.0f).scaleX(1.0f).scaleY(1.0f).setStartDelay(0L).setDuration(d(420L)).setInterpolator(OUT).withLayer().start();
        } catch (Throwable th) {
            v.setAlpha(1.0f);
            v.setScaleX(1.0f);
            v.setScaleY(1.0f);
        }
    }

    /** Changes a label's text; when it really changes (and was not empty) the new text rises in softly. */
    static void text(TextView tv, CharSequence s) {
        if (tv == null) {
            return;
        }
        String n = s == null ? "" : s.toString();
        CharSequence old = tv.getText();
        if (old != null && old.toString().equals(n)) {
            return;
        }
        boolean wasEmpty = old == null || old.length() == 0;
        tv.setText(n);
        if (!on() || wasEmpty || tv.getVisibility() != View.VISIBLE) {
            return;
        }
        try {
            tv.animate().cancel();
            tv.setAlpha(0.0f);
            tv.setTranslationY(Y.dp(5.0f));
            tv.animate().alpha(1.0f).translationY(0.0f).setStartDelay(0L).setDuration(d(300L)).setInterpolator(OUT).start();
        } catch (Throwable th) {
            tv.setAlpha(1.0f);
            tv.setTranslationY(0.0f);
        }
    }

    /** Apple-Music style cover art: full size while playing, shrinks to 88 % when paused (springs back on play). */
    static void artPulse(View v, boolean playing) {
        if (v == null) {
            return;
        }
        float s = playing ? 1.0f : 0.88f;
        boolean first = v.getTag(KEY_ART) == null;
        v.setTag(KEY_ART, Boolean.TRUE);
        if (first || !on()) {
            v.animate().cancel();
            v.setScaleX(s);
            v.setScaleY(s);
            return;
        }
        if (Math.abs(v.getScaleX() - s) < 0.002f) {
            return;
        }
        v.animate().cancel();
        v.animate().scaleX(s).scaleY(s).setStartDelay(0L).setDuration(d(playing ? 520L : 380L)).setInterpolator(playing ? SPRING : OUT).start();
    }

    // ------------------------------------------------------------------------------------------------------------------------------
    // Press feedback for every tappable thing (one hook in Main.dispatchTouchEvent, one in every dialog)
    // ------------------------------------------------------------------------------------------------------------------------------

    /** Frame used as dialog content so dialogs get the same press feedback as the main window. */
    static class Frame extends FrameLayout {
        Frame(Context c) {
            super(c);
        }

        @Override
        public boolean dispatchTouchEvent(MotionEvent ev) {
            track(this, ev);
            return super.dispatchTouchEvent(ev);
        }
    }

    private static View pending;
    private static View pressed;
    private static float x0;
    private static float y0;
    private static boolean blocked;
    private static final int[] LOC = new int[2];

    private static final Runnable ARM = new Runnable() {
        @Override
        public void run() {
            if (pending != null) {
                pressed = pending;
                pending = null;
                down(pressed);
            }
        }
    };

    private static final Runnable LATE_UP = new Runnable() {
        @Override
        public void run() {
            release();
        }
    };

    private static boolean inside(View v, int x, int y) {
        v.getLocationOnScreen(LOC);
        return x >= LOC[0] && x < LOC[0] + v.getWidth() && y >= LOC[1] && y < LOC[1] + v.getHeight();
    }

    /** Top-most view under the finger that has a click listener. A clickable screen without one (a pushed screen) hides everything below it. */
    private static View hit(View v, int x, int y) {
        if (v.getVisibility() != View.VISIBLE || !inside(v, x, y)) {
            return null;
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = g.getChildCount() - 1; i >= 0; i--) {
                View r = hit(g.getChildAt(i), x, y);
                if (r != null) {
                    return r;
                }
                if (blocked) {
                    return null;
                }
            }
        }
        if (v.hasOnClickListeners() && v.isEnabled()) {
            return v;
        }
        if (v.isClickable()) {
            blocked = true;
        }
        return null;
    }

    private static void down(View v) {
        try {
            float m = Math.max(1, Math.min(v.getWidth(), v.getHeight()));
            float s = 1.0f - Math.min(0.045f, Math.max(0.012f, Y.dp(3.5f) / m));
            v.animate().cancel();
            v.animate().scaleX(s).scaleY(s).setStartDelay(0L).setDuration(d(90L)).setInterpolator(OUT).start();
        } catch (Throwable th) {
        }
    }

    private static void release() {
        View v = pressed;
        pressed = null;
        if (v == null) {
            return;
        }
        try {
            v.animate().cancel();
            v.animate().scaleX(1.0f).scaleY(1.0f).setStartDelay(0L).setDuration(d(300L)).setInterpolator(SPRING).start();
        } catch (Throwable th) {
            v.setScaleX(1.0f);
            v.setScaleY(1.0f);
        }
    }

    private static void cancelAll() {
        H.removeCallbacks(ARM);
        H.removeCallbacks(LATE_UP);
        pending = null;
        release();
    }

    /** Observes touches only (never consumes them): a tappable view shrinks a little while pressed and springs back on release. */
    static void track(View root, MotionEvent ev) {
        try {
            if (root == null) {
                return;
            }
            int a = ev.getActionMasked();
            if (!on()) {
                if (a == MotionEvent.ACTION_DOWN) {
                    blocked = false;
                    View hv = hit(root, (int) ev.getRawX(), (int) ev.getRawY());
                    if (hv != null && !(hv instanceof Ui.Tog) && !(hv instanceof android.widget.SeekBar)) {
                        Hp.tap(hv);
                    }
                }
                return;
            }
            if (a == MotionEvent.ACTION_DOWN) {
                cancelAll();
                blocked = false;
                View v = hit(root, (int) ev.getRawX(), (int) ev.getRawY());
                if (v == null) {
                    return;
                }
                if (!(v instanceof Ui.Tog) && !(v instanceof android.widget.SeekBar)) {
                    Hp.tap(v);   // 10.4: soft tick on every tap (play / pause adds its own, stronger one)
                }
                int sw = Main.I != null ? Main.I.scrW : 0;
                int sh = Main.I != null ? Main.I.scrH : 0;
                if (sw > 0 && v.getWidth() > sw * 0.9f && v.getHeight() > sh * 0.4f) {
                    return;
                }
                pending = v;
                x0 = ev.getRawX();
                y0 = ev.getRawY();
                H.postDelayed(ARM, 55L);
            } else if (a == MotionEvent.ACTION_MOVE) {
                if (pending != null || pressed != null) {
                    float slop = ViewConfiguration.get(root.getContext()).getScaledTouchSlop();
                    if (Math.abs(ev.getRawX() - x0) > slop || Math.abs(ev.getRawY() - y0) > slop) {
                        cancelAll();
                    }
                }
            } else if (a == MotionEvent.ACTION_UP) {
                if (pending != null) {
                    // quick tap: show the dip for a moment, then spring back
                    H.removeCallbacks(ARM);
                    pressed = pending;
                    pending = null;
                    down(pressed);
                    H.postDelayed(LATE_UP, 70L);
                } else {
                    release();
                }
            } else if (a == MotionEvent.ACTION_CANCEL) {
                cancelAll();
            }
        } catch (Throwable th) {
        }
    }
}

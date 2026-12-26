package com.aura.player;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOverlay;
import android.widget.FrameLayout;
import com.aura.player.Y;

/** Custom-drawn widgets: Panel, Tog (switch), VSlider, SpecView (spectrum), Viz (visualizer). */
public class Ui {
    public static boolean reduceMotion;
    public static int fftN = 2048;
    public static int vizFps = 60;
    public static boolean peakHold = true;

    /** Rounded chrome panel with optional corner screws. */
    public static class Panel extends FrameLayout {
        final Paint p;
        final boolean screws;

        public Panel(Context context, int i, boolean z, float f) {
            super(context);
            this.p = new Paint(1);
            this.screws = z;
            if (i == 0) {
                com.aura.player.Y.silver(this, f);
                return;
            }
            if (i == 1) {
                com.aura.player.Y.green(this, f);
            } else if (i == 2) {
                com.aura.player.Y.lcd(this, f);
            } else {
                com.aura.player.Y.dark(this, f);
            }
        }

        @Override
        protected void dispatchDraw(Canvas canvas) {
            super.dispatchDraw(canvas);
            if (Th.t != 0) {
                Th.panel(this, canvas);
                return;
            }
            if (this.screws && !Th.flat) {
                float f = Main.I.d;
                float f2 = 2.6f * f;
                float f3 = 7.0f * f;
                int width = getWidth();
                int height = getHeight();
                for (float[] fArr : new float[][]{new float[]{f3, f3}, new float[]{width - f3, f3}, new float[]{f3, height - f3}, new float[]{width - f3, height - f3}}) {
                    this.p.setStyle(Paint.Style.FILL);
                    Th.pc(this.p, -4669252);
                    canvas.drawCircle(fArr[0], fArr[1], f2, this.p);
                    this.p.setStyle(Paint.Style.STROKE);
                    this.p.setStrokeWidth(0.8f * f);
                    Th.pc(this.p, -11182502);
                    canvas.drawCircle(fArr[0], fArr[1], f2, this.p);
                    canvas.drawLine(fArr[0] - (f2 * 0.7f), fArr[1] + (f2 * 0.7f), fArr[0] + (f2 * 0.7f), fArr[1] - (f2 * 0.7f), this.p);
                }
            }
        }
    }

    /** On/off toggle switch. 10.3: the knob slides and the track colour cross-fades (spring); Reduce motion switches it instantly. */
    public static class Tog extends View {
        final com.aura.player.Y.BoolCb cb;
        boolean on;
        final Paint p;
        /** 0 = off, 1 = on; animated. */
        float pos;
        android.animation.ValueAnimator va;

        public Tog(Context context, boolean z, com.aura.player.Y.BoolCb boolCb) {
            super(context);
            this.p = new Paint(1);
            this.on = z;
            this.pos = z ? 1.0f : 0.0f;
            this.cb = boolCb;
            setOnClickListener(new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
                Tog.this.on = !Tog.this.on;
                Hp.toggle(Tog.this, Tog.this.on);
                Tog.this.moveTo(Tog.this.on ? 1.0f : 0.0f, true);
                if (Tog.this.cb != null) {
                    Tog.this.cb.on(Tog.this.on);
                }
            } });
        }

        void moveTo(final float target, boolean anim) {
            if (this.va != null) {
                this.va.cancel();
                this.va = null;
            }
            if (!anim || !Mo.on()) {
                this.pos = target;
                invalidate();
                return;
            }
            final float from = this.pos;
            android.animation.ValueAnimator a = android.animation.ValueAnimator.ofFloat(0.0f, 1.0f);
            a.setDuration(Mo.d(320L));
            a.setInterpolator(new android.view.animation.OvershootInterpolator(1.5f));
            a.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() { @Override public void onAnimationUpdate(android.animation.ValueAnimator an) {
                float f = ((Float) an.getAnimatedValue()).floatValue();
                Tog.this.pos = from + (target - from) * f;
                Tog.this.invalidate();
            } });
            this.va = a;
            a.start();
        }

        public void setOn(boolean z) {
            this.on = z;
            moveTo(z ? 1.0f : 0.0f, false);
        }

        private final android.graphics.Path px = new android.graphics.Path();
        private Pix trackOn, trackOff;
        private Pix.Skin skinOf;

        /** og64 Retro Pixel: square black slot, teal fill when on, amber square knob that steps to the other end. */
        private void drawPixel(Canvas canvas) {
            int u = Pix.u();
            int w = getWidth(), h = getHeight();
            int th = Math.min(h, 10 * u), top = (h - th) / 2;
            Pix.Skin sk = Pix.sk();
            if (trackOn == null || skinOf != sk) {
                skinOf = sk;
                trackOn = new Pix(sk.togOn, sk.togLine, false);
                trackOff = new Pix(sk.togOff, sk.togLine, false);
            }
            float t = Math.max(0.0f, Math.min(1.0f, this.pos));
            Pix.box(canvas, this.p, px, 0, top, w, top + th, t > 0.5f ? trackOn : trackOff, sk.togLine, false, Th.flat);
            int kw = 8 * u, kh = Math.min(h, 14 * u), ky = (h - kh) / 2;
            int kx = u + Math.round((w - kw - 2 * u) * t / u) * u;   // knob moves in whole pixels
            Pix.box(canvas, this.p, px, kx, ky, kx + kw, ky + kh, Pix.amberKnob(0, 0), sk.knobLine, true, Th.flat);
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
        protected void onMeasure(int i, int i2) {
            setMeasuredDimension(com.aura.player.Y.dp(54.0f), com.aura.player.Y.dp(30.0f));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (Th.pix()) {
                drawPixel(canvas);
                return;
            }
            float width = getWidth();
            float height = getHeight();
            float f = height / 2.0f;
            float f2 = Main.I.d;
            RectF rectF = new RectF(f2, f2, width - f2, height - f2);
            this.p.setStyle(Paint.Style.FILL);
            Paint paint = this.p;
            int[] onC = {-6561686, -12611798};
            Th.ma(onC);
            int[] offC = {-14999522, -12959426};
            Th.ma(offC);
            float t = Math.max(0.0f, Math.min(1.0f, this.pos));
            int[] iArr = {Mo.mix(offC[0], onC[0], t), Mo.mix(offC[1], onC[1], t)};
            paint.setShader(Th.gs(0.0f, 0.0f, 0.0f, height, iArr));
            canvas.drawRoundRect(rectF, f, f, this.p);
            this.p.setShader(null);
            this.p.setStyle(Paint.Style.STROKE);
            this.p.setStrokeWidth(f2);
            Th.pc(this.p, -16048376);
            canvas.drawRoundRect(rectF, f, f, this.p);
            float f3 = f + ((width - (2.0f * f)) * this.pos);
            this.p.setStyle(Paint.Style.FILL);
            this.p.setShader(Th.gs(0.0f, 0.0f, 0.0f, height, new int[]{Th.ms(com.aura.player.Y.S1), Th.ms(com.aura.player.Y.S3)}));
            canvas.drawCircle(f3, height / 2.0f, f - (3.0f * f2), this.p);
            this.p.setShader(null);
            this.p.setStyle(Paint.Style.STROKE);
            Th.pc(this.p, com.aura.player.Y.S4);
            canvas.drawCircle(f3, height / 2.0f, f - (3.0f * f2), this.p);
        }
    }

    /** Vertical slider used by the 10-band EQ. */
    public static class VSlider extends View {
        public Cb cb;
        public float max;
        public float min;
        final Paint p;
        public float val;
        /** Touch resolution (1 = whole dB; the parametric editor uses 0.1). */
        public float step = 1.0f;

        public interface Cb {
            void v(float f, boolean z);
        }

        public VSlider(Context context) {
            super(context);
            this.min = -12.0f;
            this.max = 12.0f;
            this.p = new Paint(1);
        }

        public void set(float f) {
            this.val = Math.max(this.min, Math.min(this.max, f));
            invalidate();
        }

        float yOf(float f) {
            float f2 = 12.0f * Main.I.d;
            return f2 + ((1.0f - ((f - this.min) / (this.max - this.min))) * (getHeight() - (2.0f * f2)));
        }

        private final android.graphics.Path px = new android.graphics.Path();
        private Pix slotPix, knobPix;
        private Pix.Skin vSkin;

        /** og64 Retro Pixel: black pixel slot, teal level bar, zero ticks and an amber square knob (like the reference equalizer). */
        private void drawPixel(Canvas canvas) {
            int u = Pix.u();
            int w = getWidth(), cx = w / 2;
            Pix.Skin sk = Pix.sk();
            if (slotPix == null || vSkin != sk) {
                vSkin = sk;
                slotPix = new Pix(sk.slot, sk.slotLine, false);
                knobPix = Pix.amberKnob(0, 0);
            }
            int top = 10 * u, bottom = getHeight() - 10 * u;
            Pix.box(canvas, this.p, px, cx - 3 * u, top, cx + 3 * u, bottom, slotPix, sk.slotLine, false, Th.flat);
            int y0 = Math.round(yOf(0.0f)), y1 = Math.round(yOf(this.val));
            this.p.setStyle(Paint.Style.FILL);
            this.p.setShader(null);
            this.p.setColor(Th.flat ? sk.fill : sk.fillHi);
            canvas.drawRect(cx - u, Math.min(y0, y1), cx + u, Math.max(y0, y1), this.p);
            this.p.setColor(sk.tick);
            canvas.drawRect(cx - 7 * u, y0, cx - 4 * u, y0 + u, this.p);
            canvas.drawRect(cx + 4 * u, y0, cx + 7 * u, y0 + u, this.p);
            int kh = 7 * u, kw = 11 * u, ky = Math.round(yOf(this.val)) - kh / 2;
            Pix.box(canvas, this.p, px, cx - kw / 2, ky, cx + kw / 2 + (kw % 2), ky + kh, knobPix, sk.knobLine, true, Th.flat);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (Th.pix()) {
                drawPixel(canvas);
                return;
            }
            float width = getWidth();
            float f = Main.I.d;
            float f2 = width / 2.0f;
            RectF rectF = new RectF(f2 - (3.5f * f), 10.0f * f, (3.5f * f) + f2, getHeight() - (10.0f * f));
            this.p.setStyle(Paint.Style.FILL);
            Th.pc(this.p, -15720436);
            canvas.drawRoundRect(rectF, 3.0f * f, 3.0f * f, this.p);
            Th.pc(this.p, 1723268923);
            float yOf = yOf(0.0f);
            float yOf2 = yOf(this.val);
            canvas.drawRect(f2 - (2.0f * f), Math.min(yOf, yOf2), f2 + (2.0f * f), Math.max(yOf, yOf2), this.p);
            Th.pc(this.p, -2000027798);
            canvas.drawRect(f2 - (9.0f * f), yOf - (0.5f * f), f2 - (5.0f * f), yOf + (0.5f * f), this.p);
            canvas.drawRect(f2 + (5.0f * f), yOf - (0.5f * f), f2 + (9.0f * f), yOf + (0.5f * f), this.p);
            RectF rectF2 = new RectF(f2 - (11.0f * f), yOf2 - (7.0f * f), (11.0f * f) + f2, (7.0f * f) + yOf2);
            Paint paint = this.p;
            float f3 = rectF2.top;
            float f4 = rectF2.bottom;
            int[] iArr = {com.aura.player.Y.S1, -4866631, -7695473};
            Th.ma(iArr);
            paint.setShader(Th.gs(0.0f, f3, 0.0f, f4, iArr));
            canvas.drawRoundRect(rectF2, 4.0f * f, 4.0f * f, this.p);
            this.p.setShader(null);
            this.p.setStyle(Paint.Style.STROKE);
            this.p.setStrokeWidth(f);
            Th.pc(this.p, -12827584);
            canvas.drawRoundRect(rectF2, 4.0f * f, 4.0f * f, this.p);
            Th.pc(this.p, -12827584);
            canvas.drawLine((4.0f * f) + rectF2.left, yOf2, rectF2.right - (4.0f * f), yOf2, this.p);
        }

        /** 7.4/7.5: when true the slider only reacts to a drag that starts on its thumb, so a swipe that starts on it scrolls the page. */
        public boolean thumbOnly;
        float grabDy;
        boolean grabbed;

        /**
         * 10.2: for sliders placed inside a HorizontalScrollView (Graphic EQ "BANDS (dB)"). Without this the slider claims every touch,
         * so the row could never be swiped. Rules: a touch on the handle is reserved for the slider only until the finger has moved
         * a few dp - a vertical move sets the value, a horizontal move hands the gesture to the scroller; a touch anywhere else on the
         * track never blocks scrolling, and a plain tap (no movement) jumps the handle to that point.
         */
        public boolean swipeFriendly;
        float sfX0, sfY0;
        /** 0 idle, 1 handle touched (undecided), 2 dragging the value, 3 track touched (tap pending), 4 gesture belongs to the scroller. */
        int sfMode;

        void sfApply(float y) {
            float f = 12.0f * Main.I.d;
            float v = 1.0f - ((y - f) / (getHeight() - (f * 2.0f)));
            float before = this.val;
            set(Math.round(((v * (this.max - this.min)) + this.min) / this.step) * this.step);
            if (this.val != before) {
                Hp.tick(this);
            }
            if (this.cb != null) {
                this.cb.v(this.val, true);
            }
        }

        boolean swipeTouch(MotionEvent ev) {
            float d = Main.I.d;
            int a = ev.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) {
                sfX0 = ev.getX();
                sfY0 = ev.getY();
                float dy = ev.getY() - yOf(this.val);
                if (Math.abs(dy) <= 22.0f * d && Math.abs(ev.getX() - getWidth() / 2.0f) <= 30.0f * d) {
                    sfMode = 1;
                    grabDy = dy;
                    getParent().requestDisallowInterceptTouchEvent(true);   // protects a vertical drag from the page scroll until the direction is known
                } else {
                    sfMode = 3;
                }
                return true;
            }
            if (a == MotionEvent.ACTION_MOVE) {
                float ax = Math.abs(ev.getX() - sfX0), ay = Math.abs(ev.getY() - sfY0);
                if (sfMode == 1) {
                    if (Math.max(ax, ay) < 4.0f * d) {
                        return true;
                    }
                    if (ax > ay) {
                        sfMode = 4;
                        getParent().requestDisallowInterceptTouchEvent(false);   // horizontal: let the BANDS row scroll
                        return true;
                    }
                    sfMode = 2;
                }
                if (sfMode == 2) {
                    sfApply(ev.getY() - grabDy);
                } else if (sfMode == 3 && Math.max(ax, ay) > android.view.ViewConfiguration.get(getContext()).getScaledTouchSlop()) {
                    sfMode = 4;
                }
                return true;
            }
            if (a == MotionEvent.ACTION_UP) {
                if (sfMode == 3) {
                    sfApply(ev.getY());   // tap on the track
                }
                sfMode = 0;
                return true;
            }
            if (a == MotionEvent.ACTION_CANCEL) {
                sfMode = 0;
            }
            return true;
        }

        @Override
        public boolean onTouchEvent(MotionEvent motionEvent) {
            if (swipeFriendly) {
                return swipeTouch(motionEvent);
            }
            float d = Main.I.d;
            if (thumbOnly) {
                int a = motionEvent.getActionMasked();
                if (a == MotionEvent.ACTION_DOWN) {
                    float ty = yOf(this.val);
                    float dy = motionEvent.getY() - ty;
                    if (Math.abs(dy) > 22.0f * d || Math.abs(motionEvent.getX() - getWidth() / 2.0f) > 30.0f * d) {
                        grabbed = false;
                        return false; // not on the thumb: let the parent scroll
                    }
                    grabbed = true;
                    grabDy = dy; // keep the offset so the thumb does not jump under the finger
                    getParent().requestDisallowInterceptTouchEvent(true);
                    return true;
                }
                if (!grabbed) {
                    return false;
                }
                if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                    grabbed = false;
                    return true;
                }
                if (a != MotionEvent.ACTION_MOVE) {
                    return true;
                }
                getParent().requestDisallowInterceptTouchEvent(true);
                float f = 12.0f * d;
                float y = 1.0f - (((motionEvent.getY() - grabDy) - f) / (getHeight() - (f * 2.0f)));
                set(Math.round(((y * (this.max - this.min)) + this.min) / this.step) * this.step);
                if (this.cb != null) {
                    this.cb.v(this.val, true);
                }
                return true;
            }
            getParent().requestDisallowInterceptTouchEvent(true);
            float f = 12.0f * Main.I.d;
            float y = 1.0f - ((motionEvent.getY() - f) / (getHeight() - (f * 2.0f)));
            set(Math.round(((y * (this.max - this.min)) + this.min) / this.step) * this.step);
            if (this.cb != null) {
                this.cb.v(this.val, true);
            }
            return true;
        }
    }

    /** Zoomable spectrum / spectrogram view for the Analysis screen. */
    public static class SpecView extends View {
        double[] avg;
        final GestureDetector gd;
        double hi;
        double lo;
        final Paint p;
        double[] pk;
        int rate;
        boolean scaling;
        final ScaleGestureDetector sg;
        String tip;
        float tx;

        public SpecView(Context context) {
            super(context);
            this.lo = 20.0d;
            this.hi = 22050.0d;
            this.tx = -1.0f;
            this.p = new Paint(1);
            this.tip = "";
            com.aura.player.Y.lcd(this, 10.0f);
            this.p.setTextSize(Main.I.d * 10.0f);
            this.p.setTypeface(Typeface.MONOSPACE);
            this.sg = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override
                public boolean onScale(ScaleGestureDetector scaleGestureDetector) {
                    SpecView.this.zoom(scaleGestureDetector.getScaleFactor(), scaleGestureDetector.getFocusX());
                    return true;
                }
            });
            this.gd = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
                @Override
                public boolean onDoubleTap(MotionEvent motionEvent) {
                    SpecView.this.lo = 20.0d;
                    SpecView.this.hi = Math.min(24000.0d, SpecView.this.rate / 2.0d);
                    SpecView.this.tx = -1.0f;
                    SpecView.this.invalidate();
                    return true;
                }
            });
        }

        public void data(double[] dArr, double[] dArr2, int i) {
            this.avg = dArr;
            this.pk = dArr2;
            this.rate = i;
            this.lo = 20.0d;
            this.hi = Math.min(24000.0d, i / 2.0d);
            invalidate();
        }

        float xOf(double d, float f, float f2) {
            return (float) (f + (((Math.log(d) - Math.log(this.lo)) / (Math.log(this.hi) - Math.log(this.lo))) * f2));
        }

        double fOf(float f, float f2, float f3) {
            return Math.exp(Math.log(this.lo) + (((f - f2) / f3) * (Math.log(this.hi) - Math.log(this.lo))));
        }

        void zoom(float f, float f2) {
            float f3 = Main.I.d;
            float f4 = 36.0f * f3;
            double fOf = fOf(f2, f4, (getWidth() - f4) - (f3 * 6.0f));
            double log = Math.log(this.lo);
            double log2 = Math.log(this.hi);
            double log3 = Math.log(fOf);
            this.lo = Math.max(10.0d, Math.exp(log3 - ((log3 - log) / f)));
            this.hi = Math.min(this.rate / 2.0d, Math.exp(log3 + ((log2 - log3) / f)));
            if (this.hi / this.lo < 1.3d) {
                this.hi = this.lo * 1.3d;
            }
            invalidate();
        }

        @Override
        public boolean onTouchEvent(MotionEvent motionEvent) {
            getParent().requestDisallowInterceptTouchEvent(true);
            this.sg.onTouchEvent(motionEvent);
            this.gd.onTouchEvent(motionEvent);
            if (this.sg.isInProgress()) {
                this.tx = -1.0f;
            } else if (motionEvent.getPointerCount() == 1) {
                this.tx = (motionEvent.getActionMasked() == 1 || motionEvent.getActionMasked() == 3) ? this.tx : motionEvent.getX();
                invalidate();
            }
            return true;
        }

        double at(double[] dArr, double d) {
            return dArr[Math.max(0, Math.min(dArr.length - 1, (int) Math.round(d / ((double) this.rate / (double) (dArr.length * 2)))))];
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float f = Main.I.d;
            float width = getWidth();
            float height = getHeight();
            float f2 = 36.0f * f;
            float f3 = (width - f2) - (6.0f * f);
            float f4 = 8.0f * f;
            float f5 = (height - f4) - (18.0f * f);
            if (this.avg != null) {
                this.p.setStyle(Paint.Style.STROKE);
                this.p.setStrokeWidth(0.6f * f);
                int i = 0;
                while (true) {
                    int i2 = i;
                    if (i2 < -120) {
                        break;
                    }
                    float f6 = f4 + (((-i2) / 120.0f) * f5);
                    Th.pc(this.p, 868876138);
                    canvas.drawLine(f2, f6, f2 + f3, f6, this.p);
                    this.p.setStyle(Paint.Style.FILL);
                    Th.pc(this.p, -1429602454);
                    canvas.drawText(String.valueOf(i2), 4.0f * f, f6 + (3.0f * f), this.p);
                    this.p.setStyle(Paint.Style.STROKE);
                    i = i2 - 20;
                }
                double[] dArr = {20.0d, 50.0d, 100.0d, 200.0d, 500.0d, 1000.0d, 2000.0d, 5000.0d, 10000.0d, 20000.0d};
                int length = dArr.length;
                int i3 = 0;
                while (true) {
                    int i4 = i3;
                    if (i4 >= length) {
                        break;
                    }
                    double d = dArr[i4];
                    if (d > this.lo && d < this.hi) {
                        float xOf = xOf(d, f2, f3);
                        Th.pc(this.p, 868876138);
                        canvas.drawLine(xOf, f4, xOf, f4 + f5, this.p);
                        this.p.setStyle(Paint.Style.FILL);
                        Th.pc(this.p, -1429602454);
                        canvas.drawText(d >= 1000.0d ? ((int) (d / 1000.0d)) + "k" : String.valueOf((int) d), xOf - (8.0f * f), height - (4.0f * f), this.p);
                        this.p.setStyle(Paint.Style.STROKE);
                    }
                    i3 = i4 + 1;
                }
                Path path = new Path();
                Path path2 = new Path();
                Path path3 = new Path();
                boolean z = true;
                int i5 = (int) f3;
                for (int i6 = 0; i6 <= i5; i6 += 2) {
                    double fOf = fOf(i6 + f2, f2, f3);
                    double fOf2 = fOf(i6 + f2 + 2.0f, f2, f3);
                    double max = Math.max(-120.0d, at(this.avg, (fOf + fOf2) / 2.0d));
                    double max2 = Math.max(-120.0d, at(this.pk, (fOf + fOf2) / 2.0d));
                    float f7 = (((float) ((-Math.min(0.0d, max)) / 120.0d)) * f5) + f4;
                    float f8 = (((float) ((-Math.min(0.0d, max2)) / 120.0d)) * f5) + f4;
                    if (z) {
                        path.moveTo(f2, f4 + f5);
                        path.lineTo(f2, f7);
                        path2.moveTo(f2, f7);
                        path3.moveTo(f2, f8);
                        z = false;
                    } else {
                        path.lineTo(i6 + f2, f7);
                        path2.lineTo(i6 + f2, f7);
                        path3.lineTo(i6 + f2, f8);
                    }
                }
                path.lineTo(f2 + f3, f4 + f5);
                path.close();
                this.p.setStyle(Paint.Style.FILL);
                this.p.setShader(new LinearGradient(0.0f, f4, 0.0f, f4 + f5, Th.m(-2001273029), Th.m(297205563), Shader.TileMode.CLAMP));
                canvas.drawPath(path, this.p);
                this.p.setShader(null);
                this.p.setStyle(Paint.Style.STROKE);
                this.p.setStrokeWidth(f);
                Th.pc(this.p, -1711276033);
                canvas.drawPath(path3, this.p);
                this.p.setStrokeWidth(1.6f * f);
                Th.pc(this.p, -4784325);
                canvas.drawPath(path2, this.p);
                if (this.tx >= f2 && this.tx <= f2 + f3) {
                    double fOf3 = fOf(this.tx, f2, f3);
                    Th.pc(this.p, -1);
                    this.p.setStrokeWidth(f);
                    canvas.drawLine(this.tx, f4, this.tx, f4 + f5, this.p);
                    this.p.setStyle(Paint.Style.FILL);
                    String format = String.format("%.0f Hz  avg %.1f  peak %.1f dBFS", Double.valueOf(fOf3), Double.valueOf(at(this.avg, fOf3)), Double.valueOf(at(this.pk, fOf3)));
                    float measureText = this.p.measureText(format) + (10.0f * f);
                    float min = Math.min(Math.max(f2, this.tx - (measureText / 2.0f)), (f2 + f3) - measureText);
                    Th.pc(this.p, -586473720);
                    canvas.drawRoundRect(min, (2.0f * f) + f4, min + measureText, f4 + (20.0f * f), 4.0f * f, 4.0f * f, this.p);
                    Th.pc(this.p, com.aura.player.Y.LF);
                    canvas.drawText(format, (5.0f * f) + min, (15.0f * f) + f4, this.p);
                    return;
                }
                return;
            }
            Th.pc(this.p, com.aura.player.Y.LF);
            this.p.setStyle(Paint.Style.FILL);
            canvas.drawText("Run an analysis to see the spectrum", f2, height / 2.0f, this.p);
        }
    }

    /** Live level / spectrum visualizer on the player screen. */
    public static class Viz extends View {
        final float[] bar;
        final float[] cap;
        final Engine e;
        float[] hann;
        float[] im;
        long last;
        public int mode;
        final Paint p;
        float[] re;
        float[] w;

        public Viz(Context context, Engine engine) {
            super(context);
            this.bar = new float[48];
            this.cap = new float[48];
            this.p = new Paint(1);
            this.e = engine;
            com.aura.player.Y.lcd(this, 8.0f);
        }

        boolean snapOk;
        boolean live;

        /** Recomputes bars / peak caps from the engine (rate limited). */
        void update() {
            int i = Ui.fftN;
            Engine engine = this.e;
            this.snapOk = engine != null ? engine.snap(this.w) : false;
            boolean any = this.snapOk;
            if (this.mode != 1) {
                if (this.snapOk) {
                    for (int i7 = 0; i7 < i; i7++) {
                        this.re[i7] = this.w[i7] * this.hann[i7];
                        this.im[i7] = 0.0f;
                    }
                    Dsp.fft(this.re, this.im);
                }
                int rate = engine != null ? engine.rate() : 44100;
                if (rate <= 0) {
                    rate = 44100;
                }
                double d = rate / i;
                double min = Math.min(20000.0d, rate / 2.0d);
                for (int i8 = 0; i8 < 48; i8++) {
                    float f4 = 0.0f;
                    if (this.snapOk) {
                        int pow = (int) ((30.0d * Math.pow(min / 30.0d, i8 / 48.0d)) / d);
                        int max2 = Math.max(pow + 1, (int) ((30.0d * Math.pow(min / 30.0d, (i8 + 1) / 48.0d)) / d));
                        float f5 = 0.0f;
                        for (int max3 = Math.max(1, pow); max3 < max2 && max3 < i / 2; max3++) {
                            f5 = Math.max(f5, (float) Math.hypot(this.re[max3], this.im[max3]));
                        }
                        f4 = (float) Math.max(0.0d, Math.min(1.0d, ((Math.log10((f5 / (i / 4.0f)) + 1.0E-6d) * 20.0d) + 80.0d) / 80.0d));
                    }
                    this.bar[i8] = f4 > this.bar[i8] ? ((f4 - this.bar[i8]) * 0.6f) + this.bar[i8] : this.bar[i8] * 0.9f;
                    if (this.bar[i8] > this.cap[i8]) {
                        this.cap[i8] = this.bar[i8];
                    } else {
                        this.cap[i8] = Math.max(0.0f, this.cap[i8] - 0.012f);
                    }
                    if (this.bar[i8] > 0.01f || this.cap[i8] > 0.01f) {
                        any = true;
                    }
                }
            }
            this.live = any;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int i = Ui.fftN;
            if (this.w == null || this.w.length != i) {
                this.w = new float[i];
                this.re = new float[i];
                this.im = new float[i];
                this.hann = new float[i];
                for (int i2 = 0; i2 < i; i2++) {
                    this.hann[i2] = (float) (0.5d - (0.5d * Math.cos((6.283185307179586d * i2) / (i - 1))));
                }
            }
            long nanoTime = System.nanoTime();
            if (nanoTime - this.last >= (1.0E9d / Math.max(10, Ui.vizFps)) * 0.9d) {
                this.last = nanoTime;
                try {
                    update();
                } catch (Throwable th) {
                    this.live = false;
                }
            }
            // Always paint the latest state: skipping a frame used to blank the bars (flicker).
            float width = getWidth();
            float height = getHeight();
            float f = getResources().getDisplayMetrics().density;
            float f2 = width / 48.0f;
            this.p.setStyle(Paint.Style.STROKE);
            this.p.setStrokeWidth(0.6f * f);
            Th.pc(this.p, 583663466);
            for (int i4 = 1; i4 < 4; i4++) {
                canvas.drawLine(0.0f, (i4 * height) / 4.0f, width, (i4 * height) / 4.0f, this.p);
            }
            if (this.mode == 1) {
                Th.pc(this.p, -4784325);
                this.p.setStrokeWidth(1.4f * f);
                if (this.snapOk) {
                    Path path = new Path();
                    int max = Math.max(1, i / Math.max(1, (int) (width / 2.0f)));
                    int i5 = 0;
                    int i6 = 0;
                    while (i5 < i) {
                        float f3 = (height / 2.0f) - ((this.w[i5] * height) * 0.45f);
                        if (i5 == 0) {
                            path.moveTo(0.0f, f3);
                        } else {
                            path.lineTo(i6, f3);
                        }
                        i5 += max;
                        i6 += 2;
                    }
                    canvas.drawPath(path, this.p);
                } else {
                    canvas.drawLine(0.0f, height / 2.0f, width, height / 2.0f, this.p);
                }
            } else {
                for (int i8 = 0; i8 < 48; i8++) {
                    float max4 = Math.max(2.0f * f, this.bar[i8] * height);
                    this.p.setStyle(Paint.Style.FILL);
                    Th.pc(this.p, -4784325);
                    canvas.drawRect((i8 * f2) + f, height - max4, ((i8 + 1) * f2) - f, height, this.p);
                    if (Ui.peakHold) {
                        Th.pc(this.p, -1);
                        canvas.drawRect((i8 * f2) + f, (height - (this.cap[i8] * height)) - (2.0f * f), ((i8 + 1) * f2) - f, height - (this.cap[i8] * height), this.p);
                    }
                }
            }
            // Keep the loop alive while attached: it used to stop for good if no audio data was ready on the
            // first frame (empty box on Home); now it idles at ~7 fps and speeds up as soon as audio arrives.
            if (this.live || this.snapOk) {
                postInvalidateOnAnimation();
            } else {
                postInvalidateDelayed(140L);
            }
        }
    }
}

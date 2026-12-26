package com.aura.player;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.View;

/** 15.6 top-down preview of the 8D orbit (listener in the middle, front = up). Retro skin follows the Stage setting. */
final class OrbitView extends View {
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float d;
    private double phase;
    private long lastNs;
    private boolean attached;
    private static final int TRAIL = 26;
    private final float[] tx = new float[TRAIL], ty = new float[TRAIL];
    private int tn;
    private float clock;

    OrbitView(Context c) {
        super(c);
        d = c.getResources().getDisplayMetrics().density;
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        attached = true;
        lastNs = System.nanoTime();
        postInvalidateOnAnimation();
    }

    /** og62: no animation loop while the app is in the background; it restarts when the window is shown again. */
    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility == VISIBLE && attached) {
            lastNs = System.nanoTime();
            postInvalidateOnAnimation();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        attached = false;
        super.onDetachedFromWindow();
    }

    @Override
    protected void onMeasure(int w, int h) {
        setMeasuredDimension(MeasureSpec.getSize(w), Math.round(250 * d));
    }

    /** Same orbit maths as aura_eight.h (azimuth radians, 0 = ahead, + = right). Returns {az, dist}. */
    private static float[] orbit(float u) {
        float tau = 6.2831853f, deg = (float) (Math.PI / 180.0), az, dist = Eight.radius;
        switch (Eight.mode) {
            case 1: az = 100f * deg * (float) Math.sin(tau * u); break;
            case 2: az = 75f * deg * (float) Math.tanh(4.0 * Math.sin(tau * u)); break;
            case 3: az = tau * u; dist = Math.max(0.5f, Eight.radius * (1f + 0.45f * (float) Math.sin(2f * az))); break;
            default: az = tau * u; break;
        }
        return new float[]{az, dist};
    }

    @Override
    protected void onDraw(Canvas c) {
        long now = System.nanoTime();
        float dt = Math.min(0.05f, (now - lastNs) / 1e9f);
        lastNs = now;
        clock += dt;
        phase += (Eight.ccw ? -1.0 : 1.0) * dt / Eight.period;
        phase -= Math.floor(phase);
        final boolean retro = Stage.retro;
        final float w = getWidth(), h = getHeight(), cx = w / 2f, cy = h / 2f, maxR = Math.min(w, h) * 0.46f;
        final int line = retro ? 0xFF39FF88 : 0xFFD9CFC9, hot = retro ? 0xFFFFB000 : 0xFFE4B9A3;
        if (retro) {
            c.drawColor(0xFF050D08);
        } else {
            p.setShader(new LinearGradient(0, 0, 0, h, 0xFF2A2523, 0xFF1A1716, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, p);
            p.setShader(null);
        }
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1f, d));
        for (int i = 1; i <= 3; i++) {
            p.setColor((line & 0x00FFFFFF) | (0x38 << 24));
            c.drawCircle(cx, cy, maxR * i / 3f, p);
        }
        p.setColor((line & 0x00FFFFFF) | (0x30 << 24));
        c.drawLine(cx - maxR, cy, cx + maxR, cy, p);
        c.drawLine(cx, cy - maxR, cx, cy + maxR, p);
        // orbit path
        float scale = maxR / 4.2f;
        p.setColor((hot & 0x00FFFFFF) | (0x55 << 24));
        float px = 0, py = 0;
        for (int i = 0; i <= 96; i++) {
            float[] o = orbit(i / 96f);
            float x = cx + o[1] * (float) Math.sin(o[0]) * scale, y = cy - o[1] * (float) Math.cos(o[0]) * scale;
            if (i > 0) c.drawLine(px, py, x, y, p);
            px = x; py = y;
        }
        // source + trail
        float[] o = orbit((float) phase);
        float sx = cx + o[1] * (float) Math.sin(o[0]) * scale, sy = cy - o[1] * (float) Math.cos(o[0]) * scale;
        if (!Eight.on) {
            sx = cx; sy = cy - Eight.radius * scale;
        }
        if (tn < TRAIL) {
            tx[tn] = sx; ty[tn] = sy; tn++;
        } else {
            System.arraycopy(tx, 1, tx, 0, TRAIL - 1);
            System.arraycopy(ty, 1, ty, 0, TRAIL - 1);
            tx[TRAIL - 1] = sx; ty[TRAIL - 1] = sy;
        }
        p.setStyle(Paint.Style.FILL);
        for (int i = 0; i < tn; i++) {
            float a = (i + 1f) / tn;
            p.setColor((hot & 0x00FFFFFF) | ((int) (a * 150f * (Eight.on ? 1f : 0.3f)) << 24));
            float r = (retro ? 1.6f : 1.2f + 2.4f * a) * d;
            if (retro) {
                c.drawRect(tx[i] - r, ty[i] - r, tx[i] + r, ty[i] + r, p);
            } else {
                c.drawCircle(tx[i], ty[i], r, p);
            }
        }
        float r = 9 * d;
        if (retro) {
            p.setColor((hot & 0x00FFFFFF) | (0x40 << 24));
            c.drawCircle(sx, sy, r * 2f, p);
            p.setColor(hot);
            c.drawRect(sx - r * 0.7f, sy - r * 0.7f, sx + r * 0.7f, sy + r * 0.7f, p);
        } else {
            p.setShader(new RadialGradient(sx, sy, r * 2.6f, (hot & 0x00FFFFFF) | (0x66 << 24), hot & 0x00FFFFFF, Shader.TileMode.CLAMP));
            c.drawCircle(sx, sy, r * 2.6f, p);
            p.setShader(new RadialGradient(sx - r * 0.3f, sy - r * 0.35f, r * 1.3f, 0xFFFFFFFF, hot, Shader.TileMode.CLAMP));
            c.drawCircle(sx, sy, r, p);
            p.setShader(null);
        }
        // listener: head + headphones
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1.6f, 1.8f * d));
        p.setColor(retro ? 0xFF39FF88 : 0xFFFFFFFF);
        c.drawCircle(cx, cy, 15 * d, p);
        p.setStyle(Paint.Style.FILL);
        c.drawCircle(cx - 15 * d, cy, 4 * d, p);
        c.drawCircle(cx + 15 * d, cy, 4 * d, p);
        p.setColor(hot);
        c.drawCircle(cx, cy - 15 * d, 3 * d, p);   // nose
        if (retro) {
            p.setStyle(Paint.Style.FILL);
            p.setColor(0x26000000);
            float step = Math.max(3f, 3f * d);
            for (float y = 0; y < h; y += step) c.drawRect(0, y, w, y + Math.max(1f, d * 0.9f), p);
            p.setTypeface(Typeface.MONOSPACE);
            p.setTextSize(10.5f * d);
            p.setColor(0xFF39FF88);
            c.drawText("8D ORBIT  " + (Eight.on ? "ACTIVE" : "STANDBY") + "  " + Eight.MODES[Eight.mode].toUpperCase(java.util.Locale.US)
                    + String.format(java.util.Locale.US, "  %.1fs/turn  R%.1fm", Eight.period, Eight.radius), 10 * d, 18 * d, p);
            p.setTypeface(Typeface.DEFAULT);
        }
        if (attached && getWindowVisibility() == VISIBLE) postInvalidateOnAnimation();
    }
}

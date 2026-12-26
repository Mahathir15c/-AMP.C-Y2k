package com.aura.player;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import java.util.Locale;

/**
 * 15.4 Stage view: a 3D room (perspective, orbit with one finger, pinch to zoom) where the six sound sources and the listener can be
 * dragged. Two skins: MODERN (soft glowing spheres) and RETRO (phosphor-green CRT: wireframe, scanlines, vignette, pixel sources,
 * a text read-out and a particle stream that flows from every source to the listener). Pure Canvas, no assets.
 */
final class StageView extends View {
    interface Listener {
        void onSelect(int idx);   // 0 = listener, 1..6 = sources

        void onDragEnd();
    }

    static final int[] RETRO = {0xFF39FF88, 0xFFFF5EA8, 0xFFFFB000, 0xFFFFF27A, 0xFF4DE8FF, 0xFFB98CFF};
    private static final float HX = 4f, HY = 3f, HZ = 4f;   // half room width, room height, half depth

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final float d;
    private final float[] o = new float[3], o2 = new float[3], o3 = new float[3];
    private final float[][] sp = new float[7][3];   // projected items: x, y, scale
    private final float[] depth = new float[7];
    private float lastDepth;
    private float yaw = 0.55f, pitch = 0.42f, zoom = 1f, cx, cy;
    private Listener lis;
    private int dragIdx = -1;
    private float lastX, lastY;
    private long lastPush, lastNs;
    private boolean attached;
    private float clock;
    private final ScaleGestureDetector sg;

    // particles flowing from a source to the listener
    private static final int NP = 84, ND = 44;
    private final float[] pT = new float[NP], pSpd = new float[NP], pJ = new float[NP * 3];
    private final int[] pSrc = new int[NP];
    // drifting dust of the retro display (room coordinates)
    private final float[] dust = new float[ND * 4];

    StageView(Context c) {
        super(c);
        d = c.getResources().getDisplayMetrics().density;
        java.util.Random r = new java.util.Random(7);
        for (int i = 0; i < NP; i++) {
            pT[i] = r.nextFloat();
            pSpd[i] = 0.18f + r.nextFloat() * 0.32f;
            pSrc[i] = i % 6;
            for (int k = 0; k < 3; k++) pJ[i * 3 + k] = (r.nextFloat() - 0.5f) * 0.5f;
        }
        for (int i = 0; i < ND; i++) {
            dust[i * 4] = (r.nextFloat() * 2 - 1) * HX; dust[i * 4 + 1] = r.nextFloat() * HY; dust[i * 4 + 2] = (r.nextFloat() * 2 - 1) * HZ;
            dust[i * 4 + 3] = 0.05f + r.nextFloat() * 0.12f;
        }
        sg = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector det) {
                zoom = Math.max(0.55f, Math.min(2.2f, zoom * det.getScaleFactor()));
                invalidate();
                return true;
            }
        });
    }

    void setListener(Listener l) {
        lis = l;
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        attached = true;
        lastNs = System.nanoTime();
        postInvalidateOnAnimation();
    }

    @Override
    protected void onDetachedFromWindow() {
        attached = false;
        super.onDetachedFromWindow();
    }

    @Override
    protected void onMeasure(int w, int h) {
        setMeasuredDimension(MeasureSpec.getSize(w), Math.round(360 * d));
    }

    // ------------------------------------------------------------------ projection
    private void proj(float x, float y, float z, float[] out) {
        float px = x, py = y - HY * 0.5f, pz = z;
        float cyw = (float) Math.cos(yaw), syw = (float) Math.sin(yaw), cp = (float) Math.cos(pitch), spt = (float) Math.sin(pitch);
        float rx = px * cyw - pz * syw, rz = px * syw + pz * cyw;
        float ry = py * cp + rz * spt, rz2 = rz * cp - py * spt;
        float cam = 13f, fov = Math.min(getWidth(), getHeight() * 1.25f) * 1.35f * zoom;
        float s = fov / (cam + rz2);
        out[0] = cx + rx * s;
        out[1] = cy - ry * s;
        out[2] = s;
        lastDepth = rz2;
    }

    private float[] item(int i) {   // 0 = listener, 1..6 = sources
        return i == 0 ? Stage.you : Stage.src[i - 1];
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        cx = w / 2f;
        cy = h * 0.55f;
    }

    // ------------------------------------------------------------------ drawing
    @Override
    protected void onDraw(Canvas c) {
        long now = System.nanoTime();
        float dt = Math.min(0.05f, (now - lastNs) / 1e9f);
        lastNs = now;
        clock += dt;
        final boolean retro = Stage.retro;
        final float w = getWidth(), h = getHeight();
        // background
        if (retro) {
            c.drawColor(0xFF050D08);
        } else {
            p.setShader(new LinearGradient(0, 0, 0, h, 0xFF2A2523, 0xFF1A1716, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, p);
            p.setShader(null);
        }
        final int line = retro ? 0xFF39FF88 : 0xFFD9CFC9;
        // floor grid
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        for (int i = -4; i <= 4; i++) {
            seg(c, i, 0, -HZ, i, 0, HZ, line, i == 0 ? 0.30f : 0.13f, 1f);
            seg(c, -HX, 0, i, HX, 0, i, line, i == 0 ? 0.30f : 0.13f, 1f);
        }
        // box edges
        float[][] e = {{-HX, 0, -HZ, HX, 0, -HZ}, {HX, 0, -HZ, HX, 0, HZ}, {HX, 0, HZ, -HX, 0, HZ}, {-HX, 0, HZ, -HX, 0, -HZ},
                {-HX, HY, -HZ, HX, HY, -HZ}, {HX, HY, -HZ, HX, HY, HZ}, {HX, HY, HZ, -HX, HY, HZ}, {-HX, HY, HZ, -HX, HY, -HZ},
                {-HX, 0, -HZ, -HX, HY, -HZ}, {HX, 0, -HZ, HX, HY, -HZ}, {HX, 0, HZ, HX, HY, HZ}, {-HX, 0, HZ, -HX, HY, HZ}};
        for (float[] k : e) seg(c, k[0], k[1], k[2], k[3], k[4], k[5], line, retro ? 0.55f : 0.40f, retro ? 1.4f : 1.2f);

        // project listener + sources, sort far to near
        Integer[] order = new Integer[7];
        for (int i = 0; i < 7; i++) {
            float[] it = item(i);
            proj(it[0], it[1], it[2], o);
            sp[i][0] = o[0]; sp[i][1] = o[1]; sp[i][2] = o[2];
            order[i] = i;
            depth[i] = lastDepth;
        }
        final float[] dd = depth.clone();
        java.util.Arrays.sort(order, new java.util.Comparator<Integer>() {
            @Override
            public int compare(Integer a, Integer b) {
                return Float.compare(dd[b], dd[a]);   // far first
            }
        });

        // retro dust (behind everything)
        if (retro) {
            for (int i = 0; i < ND; i++) {
                float y = dust[i * 4 + 1] + dust[i * 4 + 3] * dt;
                if (y > HY) y = 0;
                dust[i * 4 + 1] = y;
                proj(dust[i * 4], y, dust[i * 4 + 2], o);
                float a = (float) Math.sin(Math.PI * y / HY) * 0.55f;
                p.setStyle(Paint.Style.FILL);
                p.setColor(withAlpha(0xFF39FF88, a));
                float q = Math.max(1.2f, 0.9f * d);
                c.drawRect(o[0], o[1], o[0] + q, o[1] + q, p);
            }
        }

        // floor shadows + drop lines
        for (int i = 0; i < 7; i++) {
            float[] it = item(i);
            if (i > 0 && !Stage.srcOn(i - 1)) continue;
            proj(it[0], 0, it[2], o);
            int col = colorOf(i, retro);
            p.setStyle(Paint.Style.FILL);
            p.setColor(withAlpha(col, 0.18f));
            float rr = (i == 0 ? 0.55f : 0.28f) * o[2];
            c.drawOval(o[0] - rr, o[1] - rr * 0.38f, o[0] + rr, o[1] + rr * 0.38f, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1f, d));
            p.setColor(withAlpha(col, 0.35f));
            c.drawLine(o[0], o[1], sp[i][0], sp[i][1], p);
        }

        // particles: sound travelling from each source to the listener
        drawParticles(c, dt, retro);

        // items, far to near
        for (Integer idx : order) drawItem(c, idx, retro);

        if (retro) {
            // scanlines
            p.setStyle(Paint.Style.FILL);
            p.setColor(0x26000000);
            float step = Math.max(3f, 3f * d);
            for (float y = 0; y < h; y += step) c.drawRect(0, y, w, y + Math.max(1f, d * 0.9f), p);
            // rolling bright band
            float by = (clock * 0.22f % 1f) * (h + 60 * d) - 30 * d;
            p.setShader(new LinearGradient(0, by - 30 * d, 0, by + 30 * d, new int[]{0x00000000, 0x1239FF88, 0x00000000}, null, Shader.TileMode.CLAMP));
            c.drawRect(0, by - 30 * d, w, by + 30 * d, p);
            // vignette
            p.setShader(new RadialGradient(w / 2f, h / 2f, Math.max(w, h) * 0.75f, new int[]{0x00000000, 0x00000000, 0xAA000000}, new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, p);
            p.setShader(null);
            // text read-out
            p.setTypeface(Typeface.MONOSPACE);
            p.setTextSize(10.5f * d);
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xFF39FF88);
            boolean blink = ((int) (clock * 2)) % 2 == 0;
            c.drawText("AMP.C STAGE  " + (Stage.on ? "ONLINE" : "STANDBY") + (blink ? " _" : "  "), 10 * d, 18 * d, p);
            float[] s = item(Stage.sel);
            String nm = Stage.sel == 0 ? "YOU" : Stage.NAMES[Stage.sel - 1].toUpperCase(Locale.US);
            c.drawText(String.format(Locale.US, "%s  X%+.1f Y%.1f Z%+.1f", nm, s[0], s[1], s[2]), 10 * d, h - 10 * d, p);
            p.setTypeface(Typeface.DEFAULT);
        } else {
            p.setStyle(Paint.Style.FILL);
            p.setColor(0x99FFFFFF);
            p.setTextSize(11f * d);
            c.drawText("Drag a source to move it - drag the room to rotate - pinch to zoom", 12 * d, h - 12 * d, p);
        }
        if (attached) postInvalidateOnAnimation();
    }

    private void drawParticles(Canvas c, float dt, boolean retro) {
        float[] you = Stage.you;
        float level = Stage.on ? 1f : 0.35f;
        p.setStyle(Paint.Style.FILL);
        for (int i = 0; i < NP; i++) {
            int si = pSrc[i];
            if (!Stage.srcOn(si)) continue;
            float[] s = Stage.src[si];
            float g = Math.max(0.15f, s[3]);
            pT[i] += dt * pSpd[i] * (0.5f + g);
            if (pT[i] > 1f) {
                pT[i] -= 1f;
                pJ[i * 3] = (pJ[i * 3] + 0.37f) % 0.5f - 0.25f;
            }
            float t = pT[i];
            float x = s[0] + (you[0] - s[0]) * t + pJ[i * 3] * (float) Math.sin(clock * 2 + i) * (1 - t);
            float y = s[1] + (you[1] - s[1]) * t + pJ[i * 3 + 1] * 0.6f * (1 - t);
            float z = s[2] + (you[2] - s[2]) * t + pJ[i * 3 + 2] * (1 - t);
            proj(x, y, z, o);
            float a = (float) Math.sin(Math.PI * t) * level * Math.min(1f, g);
            int col = colorOf(si + 1, retro);
            p.setColor(withAlpha(col, a * 0.9f));
            if (retro) {
                float q = Math.max(1.6f * d, 0.045f * o[2]);
                c.drawRect(o[0] - q / 2, o[1] - q / 2, o[0] + q / 2, o[1] + q / 2, p);
            } else {
                c.drawCircle(o[0], o[1], Math.max(1.4f * d, 0.03f * o[2]), p);
            }
        }
    }

    private void drawItem(Canvas c, int i, boolean retro) {
        float x = sp[i][0], y = sp[i][1], s = sp[i][2];
        boolean sel = i == Stage.sel;
        int col = colorOf(i, retro);
        if (i == 0) {   // listener head: circle + nose + ears (they turn with the facing angle)
            float[] u = Stage.you;
            float yw = u[3] * (float) (Math.PI / 180.0);
            float fx = (float) Math.sin(yw), fz = (float) Math.cos(yw), rx = (float) Math.cos(yw), rz = -(float) Math.sin(yw);
            proj(u[0] + fx * 0.55f, u[1], u[2] + fz * 0.55f, o);
            proj(u[0] + rx * 0.42f, u[1], u[2] + rz * 0.42f, o2);
            proj(u[0] - rx * 0.42f, u[1], u[2] - rz * 0.42f, o3);
            float r = 0.4f * s;
            p.setStyle(Paint.Style.FILL);
            if (!retro) {
                p.setShader(new RadialGradient(x - r * 0.3f, y - r * 0.3f, r * 1.4f, 0xFFF4EEEA, 0xFF8F8783, Shader.TileMode.CLAMP));
                c.drawCircle(x, y, r, p);
                p.setShader(null);
            } else {
                p.setColor(0xFF08170C);
                c.drawCircle(x, y, r, p);
            }
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1.5f, retro ? 1.6f * d : 1.2f * d));
            p.setColor(retro ? 0xFF39FF88 : 0xFFFFFFFF);
            c.drawCircle(x, y, r, p);
            p.setStyle(Paint.Style.FILL);
            c.drawCircle(o2[0], o2[1], r * 0.28f, p);
            c.drawCircle(o3[0], o3[1], r * 0.28f, p);
            p.setColor(retro ? 0xFFFFB000 : 0xFF4FE3C1);
            c.drawCircle(o[0], o[1], r * 0.22f, p);   // nose = facing direction
            if (sel) ring(c, x, y, r + 6 * d, col);
            label(c, "YOU", x, y + r + 14 * d, retro, col);
            return;
        }
        if (!Stage.srcOn(i - 1)) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1f, d));
            p.setColor(withAlpha(col, 0.4f));
            float r = Math.max(7 * d, 0.2f * s);
            c.drawCircle(x, y, r, p);
            label(c, Stage.NAMES[i - 1] + " off", x, y + r + 13 * d, retro, withAlpha(col, 0.5f));
            return;
        }
        float r = Math.max(8 * d, 0.22f * s * (0.8f + 0.25f * Stage.src[i - 1][3]));
        if (retro) {
            // glow + chunky pixel diamond
            p.setStyle(Paint.Style.FILL);
            p.setColor(withAlpha(col, 0.16f));
            c.drawCircle(x, y, r * 1.9f, p);
            p.setColor(withAlpha(col, 0.28f));
            c.drawCircle(x, y, r * 1.3f, p);
            path.reset();
            path.moveTo(x, y - r); path.lineTo(x + r, y); path.lineTo(x, y + r); path.lineTo(x - r, y); path.close();
            p.setColor(col);
            c.drawPath(path, p);
            p.setColor(0xFF050D08);
            float q = r * 0.42f;
            c.drawRect(x - q, y - q, x + q, y + q, p);
        } else {
            p.setStyle(Paint.Style.FILL);
            p.setShader(new RadialGradient(x, y, r * 2.6f, withAlpha(col, 0.38f), withAlpha(col, 0f), Shader.TileMode.CLAMP));
            c.drawCircle(x, y, r * 2.6f, p);
            p.setShader(new RadialGradient(x - r * 0.35f, y - r * 0.4f, r * 1.3f, 0xFFFFFFFF, col, Shader.TileMode.CLAMP));
            c.drawCircle(x, y, r, p);
            p.setShader(null);
        }
        if (sel) ring(c, x, y, r + 7 * d, col);
        label(c, Stage.NAMES[i - 1], x, y + r + 14 * d, retro, col);
    }

    private void ring(Canvas c, float x, float y, float r, int col) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1.5f, 1.6f * d));
        p.setColor(withAlpha(col, 0.55f + 0.35f * (float) Math.sin(clock * 5)));
        c.drawCircle(x, y, r, p);
    }

    private void label(Canvas c, String t, float x, float y, boolean retro, int col) {
        p.setStyle(Paint.Style.FILL);
        p.setTextAlign(Paint.Align.CENTER);
        if (retro) {
            p.setTypeface(Typeface.MONOSPACE);
            p.setTextSize(10.5f * d);
            p.setColor(col);
            c.drawText(t.toUpperCase(Locale.US), x, y, p);
            p.setTypeface(Typeface.DEFAULT);
        } else {
            p.setTextSize(12.5f * d);
            p.setColor(0xE6FFFFFF);
            c.drawText(t, x, y, p);
        }
        p.setTextAlign(Paint.Align.LEFT);
    }

    private void seg(Canvas c, float x1, float y1, float z1, float x2, float y2, float z2, int col, float a, float wd) {
        proj(x1, y1, z1, o);
        proj(x2, y2, z2, o2);
        p.setStyle(Paint.Style.STROKE);
        if (Stage.retro && a > 0.3f) {   // phosphor glow under the line
            p.setStrokeWidth(wd * 3.2f * d);
            p.setColor(withAlpha(col, a * 0.18f));
            c.drawLine(o[0], o[1], o2[0], o2[1], p);
        }
        p.setStrokeWidth(Math.max(1f, wd * d * 0.9f));
        p.setColor(withAlpha(col, a));
        c.drawLine(o[0], o[1], o2[0], o2[1], p);
    }

    private int colorOf(int i, boolean retro) {
        if (i == 0) return retro ? 0xFFFFB000 : 0xFFE4B9A3;
        return retro ? RETRO[i - 1] : Stage.COLORS[i - 1];
    }

    private static int withAlpha(int col, float a) {
        int al = Math.max(0, Math.min(255, Math.round(a * 255f)));
        return (col & 0x00FFFFFF) | (al << 24);
    }

    // ------------------------------------------------------------------ touch
    @Override
    public boolean onTouchEvent(MotionEvent e) {
        sg.onTouchEvent(e);
        if (sg.isInProgress()) {
            dragIdx = -1;
            return true;
        }
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                lastX = e.getX();
                lastY = e.getY();
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                dragIdx = pick(lastX, lastY);
                if (dragIdx >= 0) {
                    Stage.sel = dragIdx;
                    if (lis != null) lis.onSelect(dragIdx);
                }
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                float dx = e.getX() - lastX, dy = e.getY() - lastY;
                lastX = e.getX();
                lastY = e.getY();
                if (e.getPointerCount() > 1) return true;
                if (dragIdx >= 0) {
                    move(dragIdx, dx, dy);
                } else {
                    yaw += dx * 0.008f;
                    pitch = Math.max(0.05f, Math.min(1.35f, pitch + dy * 0.006f));
                }
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (dragIdx >= 0) {
                    Stage.touch(true);
                    if (lis != null) lis.onDragEnd();
                }
                dragIdx = -1;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                return true;
            default:
                return true;
        }
    }

    private int pick(float x, float y) {
        int best = -1;
        float bd = 34 * d * 34 * d;
        for (int i = 0; i < 7; i++) {
            float[] it = item(i);
            proj(it[0], it[1], it[2], o);
            float dx = o[0] - x, dy = o[1] - y, dist = dx * dx + dy * dy;
            if (dist < bd) {
                bd = dist;
                best = i;
            }
        }
        return best;
    }

    /** Moves an item on the floor plane (x, z) by a screen delta: solves the 2x2 system built from the projected axes. */
    private void move(int i, float dx, float dy) {
        float[] it = item(i);
        proj(it[0], it[1], it[2], o);
        proj(it[0] + 0.5f, it[1], it[2], o2);
        proj(it[0], it[1], it[2] + 0.5f, o3);
        float exx = (o2[0] - o[0]) * 2f, exy = (o2[1] - o[1]) * 2f, ezx = (o3[0] - o[0]) * 2f, ezy = (o3[1] - o[1]) * 2f;
        float det = exx * ezy - ezx * exy;
        if (Math.abs(det) < 1e-3f) return;
        float mx = (dx * ezy - ezx * dy) / det, mz = (exx * dy - dx * exy) / det;
        it[0] = Math.max(-3.9f, Math.min(3.9f, it[0] + mx));
        it[2] = Math.max(-3.9f, Math.min(3.9f, it[2] + mz));
        Stage.touch(false);
    }
}

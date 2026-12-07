package com.aura.player;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

/**
 * AMP.C glass renderer.
 *
 * A palette-driven Y2K / early-2000s translucent glass treatment: see-through
 * tinted enamel, a restrained chrome bevel, soft inner shadows and a static
 * glass reflection. 7.3: the moving shine/sweep animation was removed and every
 * surface is translucent (3D mode only; 2D mode stays flat and opaque).
 *
 * Works with all Aura palettes (Aqua, silver, green, dark and future themes).
 */
public final class Gloss extends Drawable {
    private final int[] colors;
    private final float radius;
    private final int rim;
    private final float stroke;
    private final boolean raised;

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final RectF body = new RectF();
    private final RectF inset = new RectF();
    private final RectF edge = new RectF();

    /** Glass opacity (0..1) of raised surfaces and of the recessed LCD face in 3D mode. */
    private static final float GLASS_RAISED = 0.74f;
    private static final float GLASS_WELL = 0.70f;

    private int drawableAlpha = 255;
    private ColorFilter colorFilter;

    public Gloss(int[] colors, float radiusPx, int rim, float strokePx, boolean raised) {
        this.colors = colors == null || colors.length == 0
                ? new int[]{0xFF55BDEB, 0xFF2585BD, 0xFF145B91}
                : colors.clone();
        this.radius = Math.max(0f, radiusPx);
        this.rim = rim;
        this.stroke = Math.max(1f, strokePx);
        this.raised = raised;
    }

    private void fill(Canvas c, RectF r, float cr, Shader shader) {
        p.setStyle(Paint.Style.FILL);
        p.setShader(shader);
        p.setColor(0xFFFFFFFF);
        p.setAlpha(drawableAlpha);
        c.drawRoundRect(r, cr, cr, p);
        p.setShader(null);
    }

    private void stroke(Canvas c, RectF r, float cr, float width, int color) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(width);
        p.setColor(color);
        p.setShader(null);
        c.drawRoundRect(r, cr, cr, p);
        p.setStyle(Paint.Style.FILL);
    }

    /** Scales the alpha channel of a colour (translucent glass tint). */
    private static int fade(int c, float k) {
        int a = Math.round(((c >>> 24) & 255) * k);
        return (Math.min(255, Math.max(0, a)) << 24) | (c & 0x00FFFFFF);
    }

    private static int[] fade(int[] c, float k) {
        int[] o = new int[c.length];
        for (int i = 0; i < c.length; i++) o[i] = fade(c[i], k);
        return o;
    }

    private static int mix(int a, int b, float t) {
        int r = Math.round(((a >> 16) & 255) * (1f - t) + ((b >> 16) & 255) * t);
        int g = Math.round(((a >> 8) & 255) * (1f - t) + ((b >> 8) & 255) * t);
        int bl = Math.round((a & 255) * (1f - t) + (b & 255) * t);
        return (a & 0xFF000000) | (r << 16) | (g << 8) | bl;
    }

    /** 2D mode (Settings -> Appearance -> 3D effects off): flat fill and a thin outline, no bevel, shadow or shine. */
    private void drawFlat(Canvas canvas, Rect b) {
        float min = Math.min(b.width(), b.height());
        float s = Math.min(stroke, Math.max(1f, min / 10f));
        float r = Math.min(radius, min * .5f);
        body.set(b.left + s * .5f, b.top + s * .5f, b.right - s * .5f, b.bottom - s * .5f);
        int first = colors[0];
        int last = colors[colors.length - 1];
        int fill;
        int line;
        if (raised) {
            fill = mix(first, last, 0.45f);
            line = rim != 0 ? rim : mix(fill, 0xFF000000, 0.35f);
        } else {
            fill = mix(first, 0xFF000000, 0.18f);
            line = rim != 0 ? mix(rim, 0xFF000000, 0.25f) : mix(fill, 0xFF000000, 0.45f);
        }
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        p.setColor(fill);
        p.setAlpha(drawableAlpha);
        canvas.drawRoundRect(body, r, r, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1f, s));
        p.setColor(line);
        p.setAlpha(drawableAlpha);
        canvas.drawRoundRect(body, r, r, p);
        p.setStyle(Paint.Style.FILL);
    }

    @Override public void draw(Canvas canvas) {
        Rect b = getBounds();
        if (b.width() < 2 || b.height() < 2 || drawableAlpha == 0) return;
        p.setAlpha(drawableAlpha);
        p.setColorFilter(colorFilter);
        if (Th.flat) {
            drawFlat(canvas, b);
            return;
        }

        float min = Math.min(b.width(), b.height());
        float s = Math.min(stroke, Math.max(1f, min / 10f));
        float r = Math.min(radius, min * .5f);
        body.set(b.left + s, b.top + s, b.right - s, b.bottom - s);
        float insetSize = Math.max(1f, s * .95f);
        inset.set(body.left + insetSize, body.top + insetSize,
                body.right - insetSize, body.bottom - insetSize);
        float innerR = Math.max(0f, r - insetSize);

        int save = canvas.save();
        if (raised) {
            // Soft cast shadow / lower extrusion: no oversized black slab.
            // Clipped OUT of the body so the see-through glass is not darkened by it.
            android.graphics.Path clip = new android.graphics.Path();
            clip.addRoundRect(body, r, r, android.graphics.Path.Direction.CW);
            edge.set(body.left + s * .25f, body.top + s * 1.25f,
                    body.right - s * .25f, body.bottom + s * 1.7f);
            int shadowSave = canvas.save();
            canvas.clipOutPath(clip);
            fill(canvas, edge, r,
                    new LinearGradient(0, edge.top, 0, edge.bottom,
                            new int[]{0x2A000000, 0x60000000}, null, Shader.TileMode.CLAMP));
            canvas.restoreToCount(shadowSave);

            // Translucent tinted glass body.
            fill(canvas, body, r,
                    new LinearGradient(0, body.top, 0, body.bottom,
                            fade(colors, GLASS_RAISED), null, Shader.TileMode.CLAMP));

            canvas.clipPath(clip);

            // Broad, soft glass reflection.
            p.setStyle(Paint.Style.FILL);
            p.setShader(new LinearGradient(0, body.top, 0, body.top + body.height() * .68f,
                    new int[]{0x72FFFFFF, 0x28FFFFFF, 0x00FFFFFF},
                    new float[]{0f, .38f, 1f}, Shader.TileMode.CLAMP));
            canvas.drawRect(body.left, body.top, body.right,
                    body.top + body.height() * .68f, p);
            p.setShader(new LinearGradient(0, body.bottom - body.height() * .28f,
                    0, body.bottom,
                    new int[]{0x00000000, 0x1A000000, 0x3D000000},
                    null, Shader.TileMode.CLAMP));
            canvas.drawRect(body.left, body.bottom - body.height() * .28f,
                    body.right, body.bottom, p);
            p.setShader(null);

            // Subtle chrome edge: bright top/left, shaded bottom/right.
            stroke(canvas, body, r, Math.max(1f, s * .72f), 0xA8FFFFFF);
            stroke(canvas, inset, innerR, Math.max(1f, s * .55f), 0x4D000000);
            edge.set(body.left + s * 1.8f, body.top + s * .85f,
                    body.right - s * 1.8f, body.top + s * 2.0f);
            stroke(canvas, edge, Math.max(0f, r - s), Math.max(1f, s * .42f), 0x65FFFFFF);

            canvas.restoreToCount(save);

            if (rim != 0) stroke(canvas, body, r, Math.max(1f, s * .7f), rim);
            edge.set(body.left + s, body.bottom - s * 1.45f,
                    body.right - s, body.bottom - s * .45f);
            stroke(canvas, edge, Math.max(0f, r - s), Math.max(1f, s * .42f), 0x48FFFFFF);
        } else {
            // Recessed LCD glass: dark outer well and palette-coloured inner face.
            fill(canvas, body, r,
                    new LinearGradient(0, body.top, 0, body.bottom,
                            new int[]{0xB9000000, 0x50000000}, null, Shader.TileMode.CLAMP));
            android.graphics.Path clip = new android.graphics.Path();
            clip.addRoundRect(body, r, r, android.graphics.Path.Direction.CW);
            canvas.clipPath(clip);
            fill(canvas, inset, innerR,
                    new LinearGradient(0, inset.top, 0, inset.bottom,
                            fade(colors, GLASS_WELL), null, Shader.TileMode.CLAMP));
            p.setShader(new LinearGradient(0, inset.top, 0, inset.top + inset.height() * .4f,
                    new int[]{0x50000000, 0x00000000}, null, Shader.TileMode.CLAMP));
            canvas.drawRect(inset.left, inset.top, inset.right,
                    inset.top + inset.height() * .4f, p);
            p.setShader(null);
            canvas.restoreToCount(save);
            stroke(canvas, body, r, Math.max(1f, s * .7f),
                    rim == 0 ? 0x99000000 : rim);
            stroke(canvas, inset, innerR, Math.max(1f, s * .5f), 0x55000000);
        }

        p.setShader(null);
        p.setColorFilter(colorFilter);
        p.setAlpha(drawableAlpha);
        p.setStyle(Paint.Style.FILL);
    }

    @Override public void getOutline(Outline outline) {
        Rect b = getBounds();
        outline.setRoundRect(b, Math.min(radius, Math.min(b.width(), b.height()) * .5f));
    }

    @Override public void setAlpha(int alpha) {
        drawableAlpha = Math.max(0, Math.min(255, alpha));
        invalidateSelf();
    }

    @Override public void setColorFilter(ColorFilter filter) {
        colorFilter = filter;
        p.setColorFilter(filter);
        invalidateSelf();
    }

    @Override public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}

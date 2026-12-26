package com.aura.player;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;

/**
 * og64 Retro Pixel theme renderer (theme 9). Everything is built from hard-edged "art pixel" blocks (no anti-aliasing, no rounded corners):
 *   3D OFF (Th.flat)  -> flat 2D pixel art: one fill colour, a 1-pixel dark outline, stair-stepped corners.
 *   3D ON             -> dimensional pixel art: banded (quantised) fill, light top / left bevel, dark bottom / right bevel, glints, rivets, pixel lighting.
 * The layout and the behaviour of every control are the same in both modes; only the way a surface is drawn changes.
 * Colours follow the reference skin: dark emerald / teal bodies, aqua LCD text, amber buttons and knobs.
 */
final class Pix extends Drawable {
    /** Colours of one pixel skin. Three skins share the same drawing code: Retro Pixel (emerald), Digital Touch (silver) and Retrofunk (amber / brown). */
    static final class Skin {
        int[] btn, knob, pill, slot, togOn, togOff;
        int btnLine, btnInk, knobLine, pillLine, slotLine, togLine;
        int bg, bgHi, dot, dotHi, grid, stripe, stripeHi, headLine;
        int fill, fillHi, tick, seekSlot, seekSlotLine, seekFill;
    }

    static final Skin EMERALD = new Skin();
    static final Skin DIGITAL = new Skin();
    static final Skin RETRO = new Skin();

    static {
        Skin e = EMERALD;   // dark emerald / teal body, aqua LCD, amber gems
        e.btn = new int[]{0xFFF8CB70, 0xFFE9A040, 0xFFBD6C1C}; e.btnLine = 0xFF4A2608; e.btnInk = 0xFF2A1604;
        e.knob = e.btn; e.knobLine = e.btnLine;
        e.pill = new int[]{0xFF22A898, 0xFF168A7C, 0xFF0F6F64}; e.pillLine = 0xFF4A2608;
        e.slot = new int[]{0xFF020F0E, 0xFF031816}; e.slotLine = 0xFF0B6A60;
        e.togOn = new int[]{0xFF2BC4AF, 0xFF16907F}; e.togOff = new int[]{0xFF062E2A, 0xFF031816}; e.togLine = 0xFF031514;
        e.bg = 0xFF042927; e.bgHi = 0xFF0B4F49; e.dot = 0xFF0A4A44; e.dotHi = 0xFF1B8579; e.grid = 0x2236E8CC;
        e.stripe = 0xFF0B6A60; e.stripeHi = 0xFF14998A; e.headLine = 0xFF031514;
        e.fill = 0xFF16907F; e.fillHi = 0xFF35D9C2; e.tick = 0xFF2BC4AF;
        e.seekSlot = 0xFF031514; e.seekSlotLine = 0xFF0B6A60; e.seekFill = 0xFFE9A040;

        Skin d = DIGITAL;   // Digital Touch 2: silver bevel, grey-green LCD, brown trim
        d.btn = new int[]{0xFFF4F3EF, 0xFFC4C4C4, 0xFF8E8E8C}; d.btnLine = 0xFF2B2B2B; d.btnInk = 0xFF141816;
        d.knob = new int[]{0xFFFFFFFF, 0xFFD2D2CE, 0xFF9C9C9C}; d.knobLine = 0xFF2B2B2B;
        d.pill = new int[]{0xFFF4F3EF, 0xFFD8D8D4, 0xFFB6B6B2}; d.pillLine = 0xFF554126;
        d.slot = new int[]{0xFF6B746F, 0xFF7C8781}; d.slotLine = 0xFF3A3F3C;
        d.togOn = new int[]{0xFF2E8A8A, 0xFF0F6060}; d.togOff = new int[]{0xFF7C8781, 0xFF6B746F}; d.togLine = 0xFF2B2B2B;
        d.bg = 0xFF3A3C3B; d.bgHi = 0xFF5A5D5B; d.dot = 0xFF444746; d.dotHi = 0xFF6A6E6C; d.grid = 0x22FFFFFF;
        d.stripe = 0xFF6A6A6A; d.stripeHi = 0xFFFFFFFF; d.headLine = 0xFF2B2B2B;
        d.fill = 0xFF0F6060; d.fillHi = 0xFF1E8080; d.tick = 0xFF554126;
        d.seekSlot = 0xFF5A625E; d.seekSlotLine = 0xFF2B2B2B; d.seekFill = 0xFF0F6060;

        Skin r = RETRO;     // Retrofunk: brown frame, cream panels, amber trim, dark navy-teal buttons
        r.btn = new int[]{0xFF2F5560, 0xFF22404A, 0xFF15292B}; r.btnLine = 0xFF0B1517; r.btnInk = 0xFFEFE6B8;
        r.knob = new int[]{0xFFE6B955, 0xFFBC872B, 0xFF8C5E1C}; r.knobLine = 0xFF47382B;
        r.pill = new int[]{0xFFE6B955, 0xFFCFA03C, 0xFFBC872B}; r.pillLine = 0xFF47382B;
        r.slot = new int[]{0xFF15292B, 0xFF22352C}; r.slotLine = 0xFF6F572B;
        r.togOn = new int[]{0xFFE6B955, 0xFFBC872B}; r.togOff = new int[]{0xFF22352C, 0xFF15292B}; r.togLine = 0xFF47382B;
        r.bg = 0xFF47382B; r.bgHi = 0xFF6F572B; r.dot = 0xFF54432F; r.dotHi = 0xFF7A6030; r.grid = 0x22BC872B;
        r.stripe = 0xFFBC872B; r.stripeHi = 0xFFE6B955; r.headLine = 0xFF26232B;
        r.fill = 0xFFBC872B; r.fillHi = 0xFFE6B955; r.tick = 0xFFBC872B;
        r.seekSlot = 0xFF15292B; r.seekSlotLine = 0xFF6F572B; r.seekFill = 0xFFBC872B;
    }

    /** The skin of the selected theme (9 = Retro Pixel, 10 = Digital Touch, 11 = Retrofunk). */
    static Skin sk() {
        return Th.t == 10 ? DIGITAL : Th.t == 11 ? RETRO : EMERALD;
    }

    private final int[] pal;
    private final int line;
    private final boolean raised;
    private final int iw, ih;
    private final Paint p = new Paint();
    private final Path path = new Path();

    Pix(int[] palette, int stroke, boolean raised) {
        this(palette, stroke, raised, -1, -1);
    }

    Pix(int[] palette, int stroke, boolean raised, int intrinsicW, int intrinsicH) {
        this.pal = palette;
        this.line = stroke == 0 ? 0xFF031514 : stroke;
        this.raised = raised;
        this.iw = intrinsicW;
        this.ih = intrinsicH;
        this.p.setAntiAlias(false);
        this.p.setFilterBitmap(false);
        this.p.setStyle(Paint.Style.FILL);
    }

    /** Skin button (amber / silver / navy depending on the skin). pressed = sunken, light and dark swapped. */
    static Pix amber(boolean pressed) {
        Skin k = sk();
        int[] b = k.btn;
        return pressed ? new Pix(new int[]{b[2], b[1], b[0]}, k.btnLine, false) : new Pix(b, k.btnLine, true);
    }

    static Pix amberKnob(int w, int h) {
        Skin k = sk();
        return new Pix(k.knob, k.knobLine, true, w, h);
    }

    // ------------------------------------------------------------------------------------------------ pixel unit
    private static float lastD = -1f;
    private static int lastU = 3;

    /** One art pixel in screen pixels (about 1.5 dp, at least 2 px), so the pixel size looks the same on every screen and refresh rate. */
    static int u() {
        float d = Main.I != null ? Main.I.d : 2.5f;
        if (d != lastD) {
            lastD = d;
            lastU = Math.max(2, Math.round(d * 1.5f));
        }
        return lastU;
    }

    static int mix(int a, int b, float t) {
        t = t < 0f ? 0f : t > 1f ? 1f : t;
        int ar = (a >> 16) & 255, ag = (a >> 8) & 255, ab = a & 255, br = (b >> 16) & 255, bg = (b >> 8) & 255, bb = b & 255;
        return 0xFF000000 | (((int) (ar + (br - ar) * t)) << 16) | (((int) (ag + (bg - ag) * t)) << 8) | (int) (ab + (bb - ab) * t);
    }

    private int sample(float t) {
        int n = pal.length;
        if (n == 0) {
            return 0xFF0F6B63;
        }
        if (n == 1) {
            return pal[0] | 0xFF000000;
        }
        float f = t * (n - 1);
        int i = Math.min(n - 2, Math.max(0, (int) f));
        return mix(pal[i], pal[i + 1], f - i);
    }

    // ------------------------------------------------------------------------------------------------ geometry
    /** Rectangle with the four corners cut in a pixel stair (cut = c). */
    private void shape(Path pa, int l, int t, int r, int b, int c) {
        pa.reset();
        if (c <= 0) {
            pa.addRect(l, t, r, b, Path.Direction.CW);
            return;
        }
        int s = c > u() ? u() : c;
        pa.moveTo(l + c, t);
        pa.lineTo(r - c, t);
        pa.lineTo(r - c, t + s);
        pa.lineTo(r - s, t + s);
        pa.lineTo(r - s, t + c);
        pa.lineTo(r, t + c);
        pa.lineTo(r, b - c);
        pa.lineTo(r - s, b - c);
        pa.lineTo(r - s, b - s);
        pa.lineTo(r - c, b - s);
        pa.lineTo(r - c, b);
        pa.lineTo(l + c, b);
        pa.lineTo(l + c, b - s);
        pa.lineTo(l + s, b - s);
        pa.lineTo(l + s, b - c);
        pa.lineTo(l, b - c);
        pa.lineTo(l, t + c);
        pa.lineTo(l + s, t + c);
        pa.lineTo(l + s, t + s);
        pa.lineTo(l + c, t + s);
        pa.close();
    }

    @Override
    public void draw(Canvas canvas) {
        Rect bo = getBounds();
        int w = bo.width(), h = bo.height();
        if (w <= 0 || h <= 0) {
            return;
        }
        box(canvas, p, path, bo.left, bo.top, bo.right, bo.bottom, this, line, raised, Th.flat);
    }

    /** Draws one pixel box. Used by the drawable and by the custom views (toggle, EQ slider knob). */
    static void box(Canvas cv, Paint p, Path path, int l, int t, int r, int b, Pix src, int line, boolean raised, boolean flat) {
        int w = r - l, h = b - t, u = u();
        if (w <= 0 || h <= 0) {
            return;
        }
        int m = Math.min(w, h);
        int c = m < 6 * u ? 0 : m < 14 * u ? u : 2 * u;
        // outline
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        p.setColor(line);
        if (c == 0) {
            cv.drawRect(l, t, r, b, p);
        } else {
            src.shape(path, l, t, r, b, c);
            cv.drawPath(path, p);
        }
        int il = l + u, it = t + u, ir = r - u, ib = b - u;
        if (ir <= il || ib <= it) {
            return;
        }
        int ic = Math.max(0, c - u);
        int top = src.sample(0f), bot = src.sample(1f);
        cv.save();
        if (ic == 0) {
            cv.clipRect(il, it, ir, ib);
        } else {
            src.shape(path, il, it, ir, ib, ic);
            cv.clipPath(path);
        }
        if (flat) {
            p.setColor(src.sample(0.5f));
            cv.drawRect(il, it, ir, ib, p);
        } else {
            // quantised gradient: hard colour bands, never a smooth blend
            int nb = Math.max(2, Math.min(5, (ib - it) / (3 * u)));
            for (int k = 0; k < nb; k++) {
                int y0 = it + (ib - it) * k / nb, y1 = it + (ib - it) * (k + 1) / nb;
                p.setColor(src.sample((k + 0.5f) / nb));
                cv.drawRect(il, y0, ir, y1, p);
            }
            int light = mix(top, 0xFFFFFFFF, 0.42f), dark = mix(bot, 0xFF000000, 0.45f);
            int a = raised ? light : dark, d = raised ? dark : light;
            if (!raised) {
                a = mix(top, 0xFF000000, 0.40f);
                d = mix(bot, 0xFFFFFFFF, 0.22f);
            }
            p.setColor(a);
            cv.drawRect(il, it, ir, it + u, p);          // top
            cv.drawRect(il, it, il + u, ib, p);          // left
            p.setColor(d);
            cv.drawRect(il, ib - u, ir, ib, p);          // bottom
            cv.drawRect(ir - u, it, ir, ib, p);          // right
            if (raised && w > 8 * u && h > 6 * u) {      // glint: two bright pixels near the top left, like a lit plastic edge
                p.setColor(mix(top, 0xFFFFFFFF, 0.75f));
                cv.drawRect(il + 2 * u, it + u, il + 3 * u + u, it + 2 * u, p);
                cv.drawRect(il + u, it + u, il + 2 * u, it + 3 * u, p);
            }
            if (w * h < 140 * u * 90 * u && w > 10 * u && h > 8 * u) {   // pixel dither on the lower band of small / medium surfaces only
                p.setColor(mix(bot, 0xFF000000, 0.25f));
                for (int x = il + u; x < ir - u; x += 2 * u) {
                    cv.drawRect(x, ib - 2 * u, x + u, ib - u, p);
                }
            }
        }
        cv.restore();
    }

    @Override public void setAlpha(int a) { }
    @Override public void setColorFilter(ColorFilter cf) { }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    @Override public int getIntrinsicWidth() { return iw; }
    @Override public int getIntrinsicHeight() { return ih; }

    // ------------------------------------------------------------------------------------------------ fonts
    private static Typeface body, head;

    /** VT323 for text, Silkscreen Bold for labels (both SIL OFL, bundled in assets/fonts). */
    static Typeface face(boolean label) {
        try {
            if (label) {
                if (head == null) {
                    head = Typeface.createFromAsset(Main.I.getAssets(), "fonts/Silkscreen-Bold.ttf");
                }
                return head;
            }
            if (body == null) {
                body = Typeface.createFromAsset(Main.I.getAssets(), "fonts/VT323-Regular.ttf");
            }
            return body;
        } catch (Throwable t) {
            return label ? Typeface.create(Typeface.MONOSPACE, Typeface.BOLD) : Typeface.MONOSPACE;
        }
    }

    // ------------------------------------------------------------------------------------------------ decoration layers (Th.deco2)
    private static Bitmap dotTile, dotTileHi, gridTile;
    private static int tileU = -1;
    private static Skin tileSkin;

    private static void tiles(int u, Skin sk) {
        if (tileU == u && dotTile != null && tileSkin == sk) {
            return;
        }
        tileU = u;
        tileSkin = sk;
        int n = 8 * u;
        dotTile = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888);
        dotTile.eraseColor(0);
        Canvas c = new Canvas(dotTile);
        Paint q = new Paint();
        q.setAntiAlias(false);
        q.setColor(sk.dot);
        c.drawRect(0, 0, u, u, q);
        dotTileHi = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888);
        dotTileHi.eraseColor(0);
        c = new Canvas(dotTileHi);
        q.setColor(sk.dotHi);
        c.drawRect(0, 0, u, u, q);
        int g = 6 * u;
        gridTile = Bitmap.createBitmap(g, g, Bitmap.Config.ARGB_8888);
        gridTile.eraseColor(0);
        c = new Canvas(gridTile);
        q.setColor(sk.grid);
        c.drawRect(g - u, 0, g, g, q);
        c.drawRect(0, g - u, g, g, q);
    }

    private static final Paint DP = new Paint();

    /** k: 0 screen background, 1 panel overlay, 2 header, 3 LCD plate overlay. */
    static void deco(Canvas c, float w, float h, int k) {
        int u = u();
        Skin sk = sk();
        tiles(u, sk);
        DP.setAntiAlias(false);
        DP.setFilterBitmap(false);
        if (k == 0) {
            DP.setShader(null);
            DP.setColor(sk.bg);
            c.drawRect(0, 0, w, h, DP);
            if (!Th.flat) {   // 3D: pixel ambient light, hard-banded from the top
                for (int i = 0; i < 6; i++) {
                    DP.setColor(mix(sk.bgHi, sk.bg, i / 5f) & 0x00FFFFFF | ((0x70 - i * 0x10) << 24));
                    c.drawRect(0, h * i / 14f, w, h * (i + 1) / 14f, DP);
                }
            }
            DP.setShader(new BitmapShader(Th.flat ? dotTile : dotTileHi, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT));
            c.drawRect(0, 0, w, h, DP);
            DP.setShader(null);
        } else if (k == 1) {
            if (!Th.flat && w > 20 * u && h > 14 * u) {   // 3D: four amber rivets
                int rr = 2 * u;
                float[][] pts = {{3 * u, 3 * u}, {w - 3 * u - rr, 3 * u}, {3 * u, h - 3 * u - rr}, {w - 3 * u - rr, h - 3 * u - rr}};
                for (float[] q : pts) {
                    int[] kb = sk.knob;
                    DP.setColor(sk.knobLine);
                    c.drawRect(q[0] - u, q[1] - u, q[0] + rr + u, q[1] + rr + u, DP);
                    DP.setColor(kb[1]);
                    c.drawRect(q[0], q[1], q[0] + rr, q[1] + rr, DP);
                    DP.setColor(kb[0]);
                    c.drawRect(q[0], q[1], q[0] + u, q[1] + u, DP);
                }
            }
        } else if (k == 2) {
            DP.setColor(Th.flat ? sk.stripe : sk.stripeHi);
            float y = h / 2f - u / 2f;
            for (float x = 4 * u; x < w - 4 * u; x += 3 * u) {   // the dotted title strip of the reference skin
                c.drawRect(x, y, x + u, y + u, DP);
            }
            if (!Th.flat) {
                DP.setColor(sk.headLine);
                c.drawRect(0, h - u, w, h, DP);
            }
        } else if (k == 3) {
            DP.setShader(new BitmapShader(gridTile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT));
            c.drawRect(u, u, w - u, h - u, DP);
            DP.setShader(null);
            if (!Th.flat) {   // 3D: soft CRT-style scanlines on the LCD
                DP.setColor(0x14000000);
                for (float y = u; y < h - u; y += 4 * u) {
                    c.drawRect(u, y, w - u, y + u, DP);
                }
            }
        }
    }
}

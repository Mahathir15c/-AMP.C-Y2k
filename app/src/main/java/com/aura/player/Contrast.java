package com.aura.player;

/**
 * OG67: keeps graph text and outlines readable on every theme. A colour that already contrasts enough with its background is returned unchanged;
 * otherwise it is blended toward white or black (whichever contrasts more with the background) just far enough, so the theme hue survives.
 * Pure Java (desktop-tested).
 */
final class Contrast {
    static final float TEXT = 4.8f, LINE = 3.0f, GRID = 2.0f;

    private Contrast() {
    }

    private static double lin(int c) {
        double v = c / 255.0;
        return v <= 0.04045 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
    }

    static double lum(int c) {
        return 0.2126 * lin((c >> 16) & 255) + 0.7152 * lin((c >> 8) & 255) + 0.0722 * lin(c & 255);
    }

    static double ratio(int a, int b) {
        double x = lum(a), y = lum(b);
        return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05);
    }

    static int mix(int a, int b, float t) {
        int r = Math.round(((a >> 16) & 255) * (1 - t) + ((b >> 16) & 255) * t);
        int g = Math.round(((a >> 8) & 255) * (1 - t) + ((b >> 8) & 255) * t);
        int bl = Math.round((a & 255) * (1 - t) + (b & 255) * t);
        return (a & 0xFF000000) | (r << 16) | (g << 8) | bl;
    }

    static int readable(int fg, int bg, float min) {
        if (ratio(fg, bg) >= min) {
            return fg;
        }
        int target = ratio(0xFFFFFF, bg) >= ratio(0x000000, bg) ? 0xFFFFFF : 0x000000;
        for (int i = 1; i <= 20; i++) {
            int c = mix(fg, target, i / 20f);
            if (ratio(c, bg) >= min) {
                return c;
            }
        }
        return (fg & 0xFF000000) | target;
    }
}

package com.aura.player;

import android.content.SharedPreferences;
import android.view.View;
import android.widget.LinearLayout;
import com.aura.player.Y;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parametric EQ (10.0: up to 32 RBJ biquads: peaking, low / high shelf, low / high pass, notch, all-pass) plus tanh soft limiter, run after the graphic EQ. Added in 6.5; off by default, bypassed in bit-perfect mode. */
public class Px {
    static int cr;
    public static volatile boolean lim;
    static int n;
    public static volatile boolean on;
    static final int MAXF = 32;
    static int[] ty = new int[MAXF];
    static float[] fr = new float[MAXF];
    static float[] gn = new float[MAXF];
    static float[] qq = new float[MAXF];
    static float[] c = new float[MAXF * 5];
    static float[] z = new float[MAXF * 16];
    static float[] K = new float[6];
    static float pre = 1.0f;
    static String txt = "";

    /** Callback: text pasted by the user (AutoEQ profile). */
    public static class In implements Y.StrCb {
        @Override
        public void on(String str) {
            Px.setProfile(str);
        }
    }

    /** Click handler for the Profile row (opens the preset / paste dialog). */
    public static class Nav implements View.OnClickListener {
        @Override
        public void onClick(View view) {
            Y.list("Parametric EQ profile", new String[]{"Off (flat)", "Bass boost", "Treble boost", "Vocal clarity", "Loudness (V-shape)", "Paste AutoEQ / text profile..."}, new Pk());
        }
    }

    /** Callback: a built-in preset was picked. */
    public static class Pk implements Y.IntCb {
        @Override
        public void on(int i) {
            if (i == 5) {
                Y.input("Paste AutoEQ profile text", "", new In());
            } else {
                Px.preset(i);
            }
        }
    }

    /** Callback: the Parametric EQ (0) or Soft limiter (1) switch was toggled. */
    public static class Sw implements Y.BoolCb {
        final int k;

        public Sw(int i) {
            this.k = i;
        }

        @Override
        public void on(boolean z) {
            if (this.k == 0) {
                Px.on = z;
                Px.putB("px_on", z);
            } else {
                Px.lim = z;
                Px.putB("px_lim", z);
            }
            Px.push();
        }
    }

    /** dB to linear amplitude. */
    static float amp(float f) {
        return p10(f / 40.0f);
    }

    /** Computes biquad coefficients for band i. */
    static void coef(int i) {
        int i2 = n;
        float[] fArr = new float[MAXF * 5];
        float[] fArr2 = K;
        float f = i;
        for (int i3 = 0; i3 < i2; i3++) {
            float f2 = fr[i3];
            float f3 = gn[i3];
            float f4 = qq[i3];
            if (f2 < 0.45f * f) {
                if (f4 <= 0.01f) {
                    f4 = 0.70710677f;
                }
                float amp = amp(f3);
                float f5 = (6.2831855f * f2) / f;
                float fcos = fcos(f5);
                float fsin = fsin(f5) / (2.0f * f4);
                int i4 = ty[i3];
                if (i4 == 0) {
                    kpk(amp, fcos, fsin);
                } else if (i4 == 1) {
                    kls(amp, fcos, fsin);
                } else if (i4 >= 3 && i4 <= 6) {
                    kflat(i4, fcos, fsin);
                } else {
                    khs(amp, fcos, fsin);
                }
                float f6 = fArr2[3];
                int i5 = i3 * 5;
                fArr[i5 + 0] = fArr2[0] / f6;
                fArr[i5 + 1] = fArr2[1] / f6;
                fArr[i5 + 2] = fArr2[2] / f6;
                fArr[i5 + 3] = fArr2[4] / f6;
                fArr[i5 + 4] = fArr2[5] / f6;
            } else {
                fArr[i3 * 5] = 1.0f;
            }
        }
        c = fArr;
        cr = i;
    }

    static float fcos(float f) {
        return (float) Math.cos(f);
    }

    static float fsin(float f) {
        return (float) Math.sin(f);
    }

    static float fsqrt(float f) {
        return (float) Math.sqrt(f);
    }

    /** 10.0: low-pass (3), high-pass (4), notch (5) and all-pass (6) coefficient helper (gain is ignored). */
    static void kflat(int type, float cs, float al) {
        float[] k = K;
        if (type == 3) {
            k[0] = (1.0f - cs) * 0.5f;
            k[1] = 1.0f - cs;
            k[2] = k[0];
        } else if (type == 4) {
            k[0] = (1.0f + cs) * 0.5f;
            k[1] = -(1.0f + cs);
            k[2] = k[0];
        } else if (type == 5) {
            k[0] = 1.0f;
            k[1] = -2.0f * cs;
            k[2] = 1.0f;
        } else {
            k[0] = 1.0f - al;
            k[1] = -2.0f * cs;
            k[2] = 1.0f + al;
        }
        k[3] = 1.0f + al;
        k[4] = -2.0f * cs;
        k[5] = 1.0f - al;
    }

    /** High-shelf coefficient helper. */
    static void khs(float f, float f2, float f3) {
        float fsqrt = 2.0f * fsqrt(f) * f3;
        float f4 = f + 1.0f;
        float f5 = f - 1.0f;
        float f6 = f5 * f2;
        float f7 = f4 * f2;
        float[] fArr = K;
        fArr[0] = f * (f4 + f6 + fsqrt);
        fArr[1] = (f5 + f7) * f * (-2.0f);
        fArr[2] = f * ((f4 + f6) - fsqrt);
        fArr[3] = (f4 - f6) + fsqrt;
        fArr[4] = (f5 - f7) * 2.0f;
        fArr[5] = (f4 - f6) - fsqrt;
    }

    /** Low-shelf coefficient helper. */
    static void kls(float f, float f2, float f3) {
        float fsqrt = 2.0f * fsqrt(f) * f3;
        float f4 = f + 1.0f;
        float f5 = f - 1.0f;
        float f6 = f5 * f2;
        float f7 = f4 * f2;
        float[] fArr = K;
        fArr[0] = f * ((f4 - f6) + fsqrt);
        fArr[1] = (f5 - f7) * f * 2.0f;
        fArr[2] = f * ((f4 - f6) - fsqrt);
        fArr[3] = f4 + f6 + fsqrt;
        fArr[4] = (f5 + f7) * (-2.0f);
        fArr[5] = (f4 + f6) - fsqrt;
    }

    /** Peaking-filter coefficient helper. */
    static void kpk(float f, float f2, float f3) {
        float f4 = f3 * f;
        float f5 = f3 / f;
        float[] fArr = K;
        fArr[0] = 1.0f + f4;
        fArr[1] = (-2.0f) * f2;
        fArr[2] = 1.0f - f4;
        fArr[3] = 1.0f + f5;
        fArr[4] = (-2.0f) * f2;
        fArr[5] = 1.0f - f5;
    }

    /** Loads saved on/limiter/profile preferences and parses the profile. */
    static void load(SharedPreferences sharedPreferences) {
        on = sharedPreferences.getBoolean("px_on", false);
        lim = sharedPreferences.getBoolean("px_lim", false);
        String string = sharedPreferences.getString("px_prof", "");
        txt = string;
        parse(string);
    }

    static float p10(float f) {
        return (float) Math.pow(10.0d, f);
    }

    /** Builds the Parametric EQ settings card shown in Settings -> DSP. */
    public static View panel() {
        LinearLayout col = Y.col();
        int dp = Y.dp(14.0f);
        int dp2 = Y.dp(10.0f);
        col.setPadding(dp, dp2, dp, dp2);
        col.addView(Y.t("PARAMETRIC EQ & LIMITER", 11.0f, Y.INK2, true));
        col.addView(Y.rowSwitch("Parametric EQ", on, new Sw(0), "Up to 32 filters (peaking, shelves, low/high-pass, notch, all-pass) after the graphic EQ. Bypassed in bit-perfect mode."));
        col.addView(Y.rowNav("Visual editor", "Band sliders, response graph, presets", new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                Main main = Main.I;
                if (main != null) {
                    main.push(Peq.screen());
                }
            }
        }));
        col.addView(Y.rowNav("Profile", Integer.toString(n).concat(" filters - presets or paste AutoEQ text"), new Nav()));
        col.addView(Y.rowSwitch("Soft limiter", lim, new Sw(1), "Smoothly rounds peaks above 0.9 full scale so EQ boosts do not hard-clip."));
        return col;
    }

    /** Parses AutoEQ-style text ("Preamp:", "Filter n: ON PK Fc .. Hz Gain .. dB Q ..") into filter arrays. */
    static void parse(String str) {
        int[] iArr = new int[MAXF];
        float[] fArr = new float[MAXF];
        float[] fArr2 = new float[MAXF];
        float[] fArr3 = new float[MAXF];
        int i = 0;
        float r6 = 1.0f;
        if (str != null) {
            try {
                Matcher matcher = Pattern.compile("Preamp:\\s*(-?[0-9.]+)", 2).matcher(str);
                r6 = matcher.find() ? p10(Float.parseFloat(matcher.group(1)) / 20.0f) : 1.0f;
                Matcher matcher2 = Pattern.compile("(ON|OFF)\\s+(PK|LSC|HSC|LPQ|HPQ|LS|HS|LP|HP|NO|AP)\\s+Fc\\s+([0-9.]+)\\s*Hz(?:\\s+Gain\\s+(-?[0-9.]+)\\s*dB)?(?:\\s+Q\\s+([0-9.]+))?", 2).matcher(str);
                while (i < MAXF) {
                    if (!matcher2.find()) {
                        break;
                    }
                    if (matcher2.group(1).equalsIgnoreCase("ON")) {
                        iArr[i] = typeOf(matcher2.group(2));
                        fArr[i] = Float.parseFloat(matcher2.group(3));
                        fArr2[i] = matcher2.group(4) != null ? Float.parseFloat(matcher2.group(4)) : 0.0f;
                        String group = matcher2.group(5);
                        fArr3[i] = group != null ? Float.parseFloat(group) : 0.70710677f;
                        i++;
                    }
                }
            } catch (Throwable th) {
            }
        }
        c = new float[MAXF * 5];
        z = new float[MAXF * 16];
        ty = iArr;
        fr = fArr;
        gn = fArr2;
        qq = fArr3;
        pre = r6;
        cr = 0;
        n = i;
        push();
    }

    /** Applies bands edited by the visual editor (Peq) straight to the audio path without re-parsing text. */
    static void apply(int[] t, float[] f, float[] g, float[] q, int cnt, float preDb, boolean resetState) {
        int c2 = Math.max(0, Math.min(MAXF, cnt));
        int[] ty2 = new int[MAXF];
        float[] fr2 = new float[MAXF];
        float[] gn2 = new float[MAXF];
        float[] qq2 = new float[MAXF];
        for (int i = 0; i < c2; i++) {
            ty2[i] = t[i];
            fr2[i] = f[i];
            gn2[i] = g[i];
            qq2[i] = q[i];
        }
        if (resetState) {
            z = new float[MAXF * 16];
        }
        ty = ty2;
        fr = fr2;
        gn = gn2;
        qq = qq2;
        pre = p10(preDb / 20.0f);
        cr = 0;
        n = c2;
        push();
    }

    /** 10.0: filter type code from an AutoEQ / Equalizer APO token (PK 0, LS 1, HS 2, LP 3, HP 4, NO 5, AP 6). */
    static int typeOf(String tok) {
        String t = tok.toUpperCase();
        if (t.startsWith("LS")) {
            return 1;
        }
        if (t.startsWith("HS")) {
            return 2;
        }
        if (t.startsWith("LP")) {
            return 3;
        }
        if (t.startsWith("HP")) {
            return 4;
        }
        if (t.equals("NO")) {
            return 5;
        }
        if (t.equals("AP")) {
            return 6;
        }
        return 0;
    }

    /** Applies a built-in preset profile. */
    static void preset(int i) {
        setProfile(i == 0 ? "" : i == 1 ? "Preamp: -4.0 dB\nFilter 1: ON LSC Fc 105 Hz Gain 5.0 dB Q 0.70\nFilter 2: ON PK Fc 250 Hz Gain 1.5 dB Q 0.90" : i == 2 ? "Preamp: -3.5 dB\nFilter 1: ON HSC Fc 8000 Hz Gain 4.0 dB Q 0.70\nFilter 2: ON PK Fc 4000 Hz Gain 1.5 dB Q 1.00" : i == 3 ? "Preamp: -3.0 dB\nFilter 1: ON PK Fc 250 Hz Gain -2.0 dB Q 1.00\nFilter 2: ON PK Fc 3000 Hz Gain 3.0 dB Q 1.20\nFilter 3: ON PK Fc 6000 Hz Gain 1.5 dB Q 1.50" : i == 4 ? "Preamp: -5.0 dB\nFilter 1: ON LSC Fc 90 Hz Gain 5.0 dB Q 0.70\nFilter 2: ON PK Fc 1000 Hz Gain -2.0 dB Q 0.80\nFilter 3: ON HSC Fc 9000 Hz Gain 4.0 dB Q 0.70" : "");
    }

    /** 9.0: hands the current settings to the native engine right away (it also re-checks them on every write). */
    static void push() {
        try {
            Engine e = Engine.I;
            Engine.Out o = e == null ? null : e.liveOut;
            if (o != null && o.at instanceof Sink.Oboe) {
                ((Sink.Oboe) o.at).syncPeq(false);
            }
        } catch (Throwable t) {
        }
    }

    /** Saves a boolean preference. */
    static void putB(String str, boolean z2) {
        Main main = Main.I;
        if (main != null) {
            main.sp.edit().putBoolean(str, z2).apply();
        }
    }

    /** Saves a string preference. */
    static void putS(String str, String str2) {
        Main main = Main.I;
        if (main != null) {
            main.sp.edit().putString(str, str2).apply();
        }
    }

    /** Applies the EQ and limiter in place to an interleaved float block. */
    public static void run(float[] fArr, int i, int i2) {
        boolean z2 = on;
        boolean z3 = lim;
        if ((z2 || z3) && i <= 8) {
            int i3 = 0;
            if (z2) {
                try {
                    i3 = n;
                } catch (Throwable th) {
                    on = false;
                    lim = false;
                    return;
                }
            }
            if (i3 != 0 && cr != i2) {
                coef(i2);
            }
            float[] fArr2 = c;
            float[] fArr3 = z;
            float f = pre;
            if (i3 == 0) {
                f = 1.0f;
            }
            int length = fArr.length / i;
            for (int i4 = 0; i4 < length; i4++) {
                for (int i5 = 0; i5 < i; i5++) {
                    int i6 = (i4 * i) + i5;
                    float f2 = fArr[i6] * f;
                    for (int i7 = 0; i7 < i3; i7++) {
                        int i8 = i7 * 5;
                        int i9 = ((i7 * 8) + i5) * 2;
                        float f3 = (fArr2[i8] * f2) + fArr3[i9];
                        int i10 = i8 + 1;
                        float f4 = fArr2[i10] * f2;
                        int i11 = i10 + 2;
                        int i12 = i9 + 1;
                        fArr3[i9] = (f4 - (fArr2[i11] * f3)) + fArr3[i12];
                        int i13 = i11 - 1;
                        fArr3[i12] = (fArr2[i13] * f2) - (fArr2[i13 + 2] * f3);
                        f2 = f3;
                    }
                    if (z3) {
                        f2 = soft(f2);
                    }
                    fArr[i6] = f2;
                }
            }
        }
    }

    /** Stores and applies a new profile text and flashes the result. */
    static void setProfile(String str) {
        txt = str;
        parse(str);
        putS("px_prof", str);
        int i = n;
        boolean z2 = i > 0;
        on = z2;
        putB("px_on", z2);
        Main main = Main.I;
        if (main != null) {
            main.flash(i <= 0 ? "No valid filters found - Parametric EQ is off" : "Parametric EQ profile applied");
        }
    }

    /** Soft limiter: tanh rounding of peaks above 0.9 full scale. */
    static float soft(float f) {
        if (Math.abs(f) <= 0.9f) {
            return f;
        }
        float tanh = (((float) Math.tanh((Math.abs(f) - 0.9f) / 0.1f)) * 0.1f) + 0.9f;
        return f < 0.0f ? -tanh : tanh;
    }
}

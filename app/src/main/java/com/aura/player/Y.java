package com.aura.player;

import android.R;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.TextUtils;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import com.aura.player.Ui;

/** Programmatic UI toolkit: colours, text, buttons, rows, dialogs and panel backgrounds used everywhere instead of XML layouts. */
public class Y {
    public static final int BAD = -38326;
    public static final int BK = -15460331;
    public static final int G1 = -4919670;
    public static final int G2 = -8992690;
    public static final int G3 = -11623885;
    public static final int GD = -13731300;
    public static final int INK = -15783414;
    public static final int INK2 = -13870558;
    public static final int LB = -15255022;
    public static final int LB2 = -14661095;
    public static final int LF = -3539094;
    public static final int S1 = -723211;
    public static final int S2 = -3551028;
    public static final int S3 = -6642785;
    public static final int S4 = -10853537;
    public static final int WARN = -20434;

    /** Boolean value callback. */
    public interface BoolCb {
        void on(boolean z);
    }

    /** Int value callback. */
    public interface IntCb {
        void on(int i);
    }

    /** String value callback. */
    public interface StrCb {
        void on(String str);
    }

    static Context cx() {
        return Main.I;
    }

    /** dp to pixels. */
    public static int dp(float f) {
        return (int) ((Main.I.d * f) + 0.5f);
    }

    static GradientDrawable g(int[] iArr, float f, int i) {
        Th.ma(iArr);
        if (Th.flat && iArr.length > 1) {
            int mid = iArr[iArr.length / 2];
            iArr = new int[]{mid, mid};
        }
        float r = Th.r(f);
        GradientDrawable gradientDrawable = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, iArr);
        gradientDrawable.setCornerRadius(dp(r));
        if (i != 0) {
            Th.ss(gradientDrawable, dp(Th.sw()), i);
        }
        return gradientDrawable;
    }

    /** Theme-aware glossy 3D surface shared by all four visual themes. */
    static Drawable gd(int[] iArr, float f, int i, boolean raised) {
        // Shared renderer for every theme. Keep the caller's active palette intact;
        // Gloss adds the glass, bevel and animated specular pass without hardcoding Aqua.
        Th.ma(iArr);
        if (Th.pix()) {   // og64 Retro Pixel (og65: three pixel skins): hard-edged pixel surfaces (flat 2D or dimensional 3D)
            return new Pix(iArr == null || iArr.length == 0 ? new int[]{0xFF157E73} : iArr.clone(), Th.ms(i), raised);
        }
        int[] palette = (iArr == null || iArr.length == 0)
                ? new int[]{0xFF4A91B8, 0xFF17618F, 0xFF0B426C}
                : iArr.clone();
        return new Gloss(palette, dp(Th.r(f)), Th.ms(i), dp(Th.sw()), raised);
    }

    public static void silver(View view, float f) {
        view.setBackground(gd(new int[]{S1, S2, S3}, f, S4, true));
    }

    public static void green(View view, float f) {
        view.setBackground(gd(new int[]{G1, G2, G3}, f, GD, true));
    }

    public static void lcd(View view, float f) {
        view.setBackground(gd(new int[]{LB2, LB}, f, -16048376, false));
    }

    public static void dark(View view, float f) {
        view.setBackground(gd(new int[]{-13748942, BK}, f, -16777216, false));
    }

    static StateListDrawable st(Drawable gradientDrawable, Drawable gradientDrawable2) {
        StateListDrawable stateListDrawable = new StateListDrawable();
        stateListDrawable.addState(new int[]{R.attr.state_pressed}, gradientDrawable2);
        stateListDrawable.addState(new int[0], gradientDrawable);
        return stateListDrawable;
    }

    public static TextView t(String str, float f, int i, boolean z) {
        TextView textView = new TextView(cx());
        textView.setText(str);
        textView.setTextSize(f);
        Th.tc(textView, i);
        textView.setIncludeFontPadding(false);
        textView.setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
        if (z) {
            textView.setTypeface(Typeface.create(Typeface.MONOSPACE, 1));
            textView.setLetterSpacing(0.04f);
        }
        Th.font(textView, z);
        if (!z && !Th.flat && !Th.pix() && (i == INK || i == INK2)) {
            textView.setTypeface(Typeface.create(textView.getTypeface(), 600, false));   // 11.6: semi-bold on glossy surfaces
        }
        return textView;
    }

    public static TextView line(String str, float f, int i, boolean z) {
        TextView t = t(str, f, i, z);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    public static TextView btn(String str, View.OnClickListener onClickListener) {
        TextView t = t(str, 14.0f, INK, false);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setGravity(17);
        t.setPadding(dp(14.0f), dp(9.0f), dp(14.0f), dp(9.0f));
        t.setBackground(st(gd(new int[]{S1, S2, S3}, 8.0f, S4, true), gd(new int[]{S3, S2, S1}, 8.0f, S4, false)));
        if (Th.pix()) {   // og64: buttons use the skin button colours (amber / silver / navy) with matching ink
            t.setBackground(st(Pix.amber(false), Pix.amber(true)));
            Th.font(t, true);
            t.setTextColor(Pix.sk().btnInk);
        }
        t.setOnClickListener(onClickListener);
        t.setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
        return t;
    }

    public static TextView gbtn(String str, View.OnClickListener onClickListener) {
        TextView btn = btn(str, onClickListener);
        btn.setBackground(st(gd(new int[]{G1, G2, G3}, 8.0f, GD, true), gd(new int[]{G3, G2, G1}, 8.0f, GD, false)));
        if (Th.pix()) {
            btn.setBackground(st(Pix.amber(false), Pix.amber(true)));
        }
        return btn;
    }

    public static ImageView ibtn(String str, int i, View.OnClickListener onClickListener) {
        ImageView imageView = new ImageView(cx());
        imageView.setImageResource(Main.I.rid(str));
        Th.cf(imageView, INK);
        int dp = dp(i * 0.22f);
        imageView.setPadding(dp, dp, dp, dp);
        imageView.setBackground(st(gd(new int[]{S1, S2, S3}, 8.0f, S4, true), gd(new int[]{S3, S2, S1}, 8.0f, S4, false)));
        if (Th.pix()) {   // og64: pixel buttons with skin-coloured icons (reference transport buttons)
            imageView.setBackground(st(Pix.amber(false), Pix.amber(true)));
            imageView.setColorFilter(Pix.sk().btnInk);
        }
        imageView.setLayoutParams(new LinearLayout.LayoutParams(dp(i), dp(i)));
        imageView.setOnClickListener(onClickListener);
        return imageView;
    }

    public static ImageView ic(String str, int i, int i2) {
        ImageView imageView = new ImageView(cx());
        imageView.setImageResource(Main.I.rid(str));
        Th.cf(imageView, i2);
        imageView.setLayoutParams(new LinearLayout.LayoutParams(dp(i), dp(i)));
        return imageView;
    }

    public static LinearLayout col() {
        LinearLayout linearLayout = new LinearLayout(cx());
        linearLayout.setOrientation(1);
        return linearLayout;
    }

    public static LinearLayout row() {
        LinearLayout linearLayout = new LinearLayout(cx());
        linearLayout.setGravity(16);
        return linearLayout;
    }

    public static LinearLayout.LayoutParams lp(int i, int i2, float f) {
        LinearLayout.LayoutParams layoutParams = new LinearLayout.LayoutParams(i, i2);
        layoutParams.topMargin = dp(f);
        return layoutParams;
    }

    public static LinearLayout.LayoutParams wt(float f) {
        return new LinearLayout.LayoutParams(0, -2, f);
    }

    public static View scroll(View view) {
        ScrollView scrollView = new ScrollView(cx());
        scrollView.setFillViewport(true);
        scrollView.setVerticalScrollBarEnabled(false);
        scrollView.addView(view);
        return scrollView;
    }

    public static Ui.Panel panel(int i, boolean z) {
        return new Ui.Panel(cx(), i, z, 12.0f);
    }

    public static LinearLayout bar(String str, String str2, View.OnClickListener onClickListener, View... viewArr) {
        LinearLayout row = row();
        silver(row, 0.0f);
        Th.hdr(row);
        row.setPadding(dp(8.0f), dp(6.0f), dp(8.0f), dp(6.0f));
        if (str2 != null) {
            row.addView(ibtn(str2, 40, onClickListener));
        } else {
            row.addView(new View(cx()), new LinearLayout.LayoutParams(dp(8.0f), 1));
        }
        TextView line = line(str, 16.0f, LF, true);
        line.setGravity(17);
        lcd(line, 10.0f);
        Th.plate(line);
        line.setPadding(dp(12.0f), dp(8.0f), dp(12.0f), dp(8.0f));
        row.addView(line, new LinearLayout.LayoutParams(0, -2, 1.0f));
        ((LinearLayout.LayoutParams) line.getLayoutParams()).setMargins(dp(8.0f), 0, dp(8.0f), 0);
        for (View view : viewArr) {
            row.addView(view);
        }
        if (viewArr.length == 0) {
            row.addView(new View(cx()), new LinearLayout.LayoutParams(dp(8.0f), 1));
        }
        return row;
    }

    /** Segmented control. 10.3: the selected item sits on a glossy pill that slides to the tapped item (Mo.Pill). */
    public static LinearLayout seg(String[] strArr, int i, final IntCb intCb) {
        final Mo.Pill row = new Mo.Pill(cx());
        row.setGravity(16);
        dark(row, 10.0f);
        row.setPadding(dp(3.0f), dp(3.0f), dp(3.0f), dp(3.0f));
        row.setPillDrawable(Th.pix() ? new Pix(Pix.sk().pill, Pix.sk().pillLine, true) : gd(new int[]{G1, G2, G3}, 8.0f, GD, true));
        final TextView[] textViewArr = new TextView[strArr.length];
        for (int i2 = 0; i2 < strArr.length; i2++) {
            final int k = i2;
            textViewArr[k] = t(strArr[k], 13.0f, k == i ? INK : LF, true);
            textViewArr[k].setGravity(17);
            textViewArr[k].setPadding(dp(6.0f), dp(8.0f), dp(6.0f), dp(8.0f));
            textViewArr[k].setOnClickListener(new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
                boolean changed = row.selected() != k;
                for (int i3 = 0; i3 < textViewArr.length; i3++) {
                    if (i3 != k && i3 == row.selected()) {
                        Mo.tint(textViewArr[i3], Th.m(Y.INK), Th.m(Y.LF));
                    } else if (i3 != k) {
                        Mo.tint(textViewArr[i3], Th.m(Y.LF), Th.m(Y.LF));
                    }
                }
                if (changed) {
                    Mo.tint(textViewArr[k], Th.m(Y.LF), Th.m(Y.INK));
                } else {
                    Mo.tint(textViewArr[k], Th.m(Y.INK), Th.m(Y.INK));
                }
                row.select(k, true);
                intCb.on(k);
            } });
            row.addView(textViewArr[k], new LinearLayout.LayoutParams(0, -2, 1.0f));
        }
        row.select(i, false);
        return row;
    }

    /** Settings row with a toggle. */
    public static View rowSwitch(String str, boolean z, BoolCb boolCb, String str2) {
        LinearLayout col = col();
        col.setPadding(dp(14.0f), dp(10.0f), dp(14.0f), dp(6.0f));
        LinearLayout row = row();
        row.addView(t(str, 15.0f, INK, false), new LinearLayout.LayoutParams(0, -2, 1.0f));
        row.addView(new Ui.Tog(cx(), z, boolCb));
        col.addView(row);
        if (str2 != null) {
            col.addView(t(str2, 12.0f, INK2, false), lp(-1, -2, 3.0f));
        }
        return col;
    }

    /** Settings row with a slider. */
    /** Themed seek bar look: visible track, light thumb (the old dark thumb / faint track vanished on dark themes). */
    public static void styleSeek(SeekBar seekBar) {
        if (Th.pix()) {   // og64 Retro Pixel: square slot, skin fill, skin square knob
            int u = Pix.u();
            GradientDrawable slot = new GradientDrawable();
            slot.setColor(Pix.sk().seekSlot);
            slot.setStroke(u, Pix.sk().seekSlotLine);
            slot.setSize(-1, 6 * u);
            GradientDrawable fill = new GradientDrawable();
            fill.setColor(Pix.sk().seekFill);
            fill.setStroke(u, Pix.sk().btnLine);
            fill.setSize(-1, 6 * u);
            android.graphics.drawable.LayerDrawable layers = new android.graphics.drawable.LayerDrawable(new Drawable[]{slot, new android.graphics.drawable.ClipDrawable(fill, 3, 1)});
            layers.setId(0, R.id.background);
            layers.setId(1, R.id.progress);
            seekBar.setProgressDrawable(layers);
            seekBar.setThumb(Pix.amberKnob(7 * u, 11 * u));
            seekBar.setThumbOffset(0);
            seekBar.setSplitTrack(false);
            seekBar.setPadding(dp(12.0f), 0, dp(12.0f), 0);
            return;
        }
        seekBar.setProgressTintList(Th.vo(GD));
        seekBar.setThumbTintList(Th.vo(S1));
        seekBar.setProgressBackgroundTintList(ColorStateList.valueOf((Th.ms(S4) & 16777215) | (-1728053248)));
        seekBar.setPadding(dp(12.0f), 0, dp(12.0f), 0);
    }

    public static View rowSlider(String str, final String[] strArr, int i, int i2, final IntCb intCb) {
        LinearLayout col = col();
        col.setPadding(dp(14.0f), dp(8.0f), dp(14.0f), dp(4.0f));
        LinearLayout row = row();
        row.setGravity(16);
        TextView title = t(str, str.length() > 34 ? 13.0f : 15.0f, INK, false);
        title.setPadding(0, 0, dp(8.0f), 0);
        row.addView(title, new LinearLayout.LayoutParams(0, -2, 1.0f));
        final TextView t = t("", 13.0f, INK, true);
        row.addView(t);
        col.addView(row);
        SeekBar seekBar = new SeekBar(cx());
        seekBar.setMax(i);
        seekBar.setProgress(i2);
        styleSeek(seekBar);
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar2, int i3, boolean z) {
                t.setText(strArr[0].replace("%", String.valueOf(Integer.parseInt(strArr[1]) + i3)));
                if (z) {
                    intCb.on(i3);
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar2) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar2) {
            }
        });
        t.setText(strArr[0].replace("%", String.valueOf(Integer.parseInt(strArr[1]) + i2)));
        col.addView(seekBar);
        return col;
    }

    /** Settings row that navigates. */
    public static View rowNav(String str, String str2, View.OnClickListener onClickListener) {
        LinearLayout row = row();
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(str2 == null ? 52.0f : 62.0f));
        row.setPadding(dp(16.0f), dp(12.0f), dp(14.0f), dp(12.0f));
        row.setClipToPadding(false);
        LinearLayout col = col();
        col.addView(t(str, 16.0f, INK, false));
        if (str2 != null) {
            col.addView(t(str2, 12.0f, INK2, false), lp(-1, -2, 2.0f));
        }
        row.addView(col, new LinearLayout.LayoutParams(0, -2, 1.0f));
        row.addView(ic("ic_chev", 22, INK));
        row.setOnClickListener(onClickListener);
        return row;
    }

    /** Read-only settings row. */
    public static View rowInfo(String str, String str2) {
        LinearLayout row = row();
        row.setPadding(dp(14.0f), dp(7.0f), dp(14.0f), dp(7.0f));
        row.addView(t(str, 13.0f, INK2, false), new LinearLayout.LayoutParams(0, -2, 1.0f));
        TextView t = t(str2, 13.0f, INK, true);
        t.setGravity(8388613);
        row.addView(t, new LinearLayout.LayoutParams(0, -2, 1.4f));
        return row;
    }

    /** og56: a navigation row for DARK (LCD) panels. rowNav uses dark ink, which is unreadable on the LCD surface. */
    public static View rowNavLcd(String str, String str2, View.OnClickListener onClickListener) {
        LinearLayout row = row();
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(str2 == null ? 52.0f : 62.0f));
        row.setPadding(dp(16.0f), dp(12.0f), dp(14.0f), dp(12.0f));
        row.setClipToPadding(false);
        LinearLayout col = col();
        col.addView(t(str, 16.0f, LF, false));
        if (str2 != null) {
            col.addView(t(str2, 12.0f, -6567078, false), lp(-1, -2, 2.0f));
        }
        row.addView(col, new LinearLayout.LayoutParams(0, -2, 1.0f));
        row.addView(ic("ic_chev", 22, LF));
        row.setOnClickListener(onClickListener);
        return row;
    }

    /** og56: read-only row for DARK (LCD) panels. */
    public static View rowInfoLcd(String str, String str2) {
        LinearLayout row = row();
        row.setPadding(dp(14.0f), dp(7.0f), dp(14.0f), dp(7.0f));
        row.addView(t(str, 13.0f, -6567078, false), new LinearLayout.LayoutParams(0, -2, 1.0f));
        TextView t = t(str2, 13.0f, LF, true);
        t.setGravity(8388613);
        row.addView(t, new LinearLayout.LayoutParams(0, -2, 1.4f));
        return row;
    }

    public static View divider() {
        View view = new View(cx());
        Th.bc(view, 856963596);
        view.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(1.0f)));
        return view;
    }

    /** Base themed dialog. */
    static Dialog base(String str, View view) {
        Dialog dialog = new Dialog(cx());
        dialog.requestWindowFeature(1);
        Ui.Panel panel = panel(0, true);
        LinearLayout col = col();
        col.setPadding(dp(14.0f), dp(16.0f), dp(14.0f), dp(14.0f));
        TextView line = line(str, 15.0f, LF, true);
        line.setGravity(17);
        lcd(line, 8.0f);
        line.setPadding(dp(10.0f), dp(8.0f), dp(10.0f), dp(8.0f));
        col.addView(line);
        col.addView(view, lp(-1, -2, 10.0f));
        panel.addView(col);
        Mo.Frame host = new Mo.Frame(cx());
        host.addView(panel, new android.widget.FrameLayout.LayoutParams(-1, -2));
        dialog.setContentView(host);
        final View dlgBody = panel;
        dialog.setOnShowListener(new android.content.DialogInterface.OnShowListener() { @Override public void onShow(android.content.DialogInterface di) {
            Mo.dialogIn(dlgBody);
        } });
        dialog.getWindow().setBackgroundDrawable(new ColorDrawable(0));
        dialog.getWindow().setLayout(Math.max(dp(240.0f),
                Math.min(Main.I.scrW - dp(32.0f), dp(360.0f))), -2);
        return dialog;
    }

    /** Dialog with a list of choices. */
    public static void list(String str, String[] strArr, final IntCb intCb) {
        LinearLayout col = col();
        final Dialog[] dialogArr = new Dialog[1];
        for (int idx = 0; idx < strArr.length; idx++) {
            final int i = idx;
            TextView btn = btn(strArr[i], new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
                dialogArr[0].dismiss();
                intCb.on(i);
            } });
            btn.setGravity(8388627);
            col.addView(btn, lp(-1, -2, i == 0 ? 0.0f : 6.0f));
        }
        dialogArr[0] = base(str, strArr.length > 7 ? scrollSmall(col) : col);
        dialogArr[0].show();
    }

    static View scrollSmall(View view) {
        ScrollView scrollView = new ScrollView(cx());
        scrollView.addView(view);
        scrollView.setLayoutParams(new LinearLayout.LayoutParams(-1, Math.min(Main.I.scrH / 2, dp(420.0f))));
        return scrollView;
    }

    /** Dialog with a text input. */
    /** Set right before input(): the next box hides what is typed (passwords and keys). */
    static boolean maskNext;

    public static void input(String str, String str2, final StrCb strCb) {
        LinearLayout col = col();
        final Dialog[] dialogArr = new Dialog[1];
        final EditText editText = new EditText(cx());
        editText.setText(str2);
        editText.setSingleLine(true);
        Th.tc(editText, LF);
        Th.hc(editText, -2000027798);
        lcd(editText, 8.0f);
        editText.setPadding(dp(12.0f), dp(10.0f), dp(12.0f), dp(10.0f));
        editText.setTypeface(Typeface.MONOSPACE);
        if (maskNext) {
            maskNext = false;
            editText.setInputType(0x81);
        }
        col.addView(editText);
        LinearLayout row = row();
        row.addView(btn("Cancel", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            dialogArr[0].dismiss();
        } }), new LinearLayout.LayoutParams(0, -2, 1.0f));
        TextView gbtn = gbtn("OK", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            dialogArr[0].dismiss();
            String trim = editText.getText().toString().trim();
            if (trim.length() > 0) {
                strCb.on(trim);
            }
        } });
        LinearLayout.LayoutParams layoutParams = new LinearLayout.LayoutParams(0, -2, 1.0f);
        layoutParams.leftMargin = dp(8.0f);
        row.addView(gbtn, layoutParams);
        col.addView(row, lp(-1, -2, 10.0f));
        dialogArr[0] = base(str, col);
        dialogArr[0].show();
        editText.requestFocus();
    }

    /** Dialog showing a message. */
    public static void msg(String str, String str2) {
        LinearLayout col = col();
        final Dialog[] dialogArr = new Dialog[1];
        TextView t = t(str2, 13.0f, INK, true);
        t.setTextIsSelectable(true);
        col.addView(t);
        col.addView(btn("Close", new android.view.View.OnClickListener() { @Override public void onClick(android.view.View view) {
            dialogArr[0].dismiss();
        } }), lp(-1, -2, 10.0f));
        ScrollView scrollView = new ScrollView(cx());
        scrollView.addView(col);
        dialogArr[0] = base(str, scrollView);
        dialogArr[0].show();
    }
}

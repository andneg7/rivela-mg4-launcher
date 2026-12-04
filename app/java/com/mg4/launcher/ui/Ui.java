package com.mg4.launcher.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Attrezzi per costruire l'interfaccia da codice (riscritto da capo il 19/11/2026): misure, caratteri, sfondi
 * arrotondati, testi, icone, righe e colonne. Nessun layout XML: ogni schermata si compone con questi pezzi.
 */
public final class Ui {
    /** i tre pesi del carattere di sistema usati in tutto il launcher */
    public static final Typeface LIGHT = font("sans-serif-light"), REGULAR = font("sans-serif"),
            MEDIUM = font("sans-serif-medium");

    private Ui() {}

    private static Typeface font(String family) {
        return Typeface.create(family, Typeface.NORMAL);
    }

    /** grandezza dei comandi toccabili scelta nelle impostazioni (1 normale, 1,15 grande, 1,3 molto grande) */
    public static float K = 1f;

    // ------------------------------------------------------------------ misure

    /** dp in pixel (in auto 1 dp = 1 px: schermo a 160 dpi) */
    public static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    /** misura di un comando toccabile: dp moltiplicati per la grandezza scelta */
    public static int tp(Context c, float v) {
        return dp(c, K * v);
    }

    /** grandezza del testo di un comando toccabile (sp) */
    public static float ts(float sp) {
        return K * sp;
    }

    // ------------------------------------------------------------------ sfondi

    public static GradientDrawable round(int color, float radiusPx) {
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(radiusPx);
        shape.setColor(color);
        return shape;
    }

    private static GradientDrawable vertical(int top, int bottom) {
        return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{top, bottom});
    }

    /** riquadro con la sfumatura del tema dall'alto in basso */
    public static GradientDrawable panelBg(Theme t, float radiusPx) {
        GradientDrawable shape = vertical(t.panelTop, t.panelBottom);
        shape.setCornerRadius(radiusPx);
        return shape;
    }

    /** sfondo di una schermata intera con la sfumatura del tema */
    public static GradientDrawable screenBg(Theme t) {
        return vertical(t.bgTop, t.bgBottom);
    }

    /** forma arrotondata che si illumina al tocco (più scura di giorno, più chiara di notte); colore trasparente = solo il tocco */
    public static Drawable pressable(Context c, int color, float radiusDp, Theme t) {
        int radius = dp(c, radiusDp);
        ColorStateList touch = ColorStateList.valueOf(t.day ? 0x22000000 : 0x33FFFFFF);
        Drawable body = Color.alpha(color) != 0 ? round(color, radius) : null;
        return new RippleDrawable(touch, body, round(0xFFFFFFFF, radius));
    }

    // ------------------------------------------------------------------ testi e icone

    private static boolean lightAndSolid(int color) {
        int a = color >>> 24, r = (color >> 16) & 0xFF, g = (color >> 8) & 0xFF, b = color & 0xFF;
        return a >= 0x80 && (299 * r + 587 * g + 114 * b) / 1000.0 > 150;
    }

    public static TextView text(Context c, String s, float sizeSp, int color, Typeface tf) {
        TextView label = new TextView(c);
        label.setIncludeFontPadding(false);
        label.setTypeface(tf);
        label.setTextColor(color);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        label.setText(s);
        // le scritte chiare hanno un'ombra leggera: si leggono anche dove il vetro sotto è chiaro
        if (lightAndSolid(color)) label.setShadowLayer(dp(c, 3), 0, dp(c, 1), 0x73000000);
        return label;
    }

    /** una riga sola, con «…» se non ci sta */
    public static TextView oneLine(TextView tv) {
        tv.setEllipsize(TextUtils.TruncateAt.END);
        tv.setSingleLine(true);
        return tv;
    }

    public static ImageView icon(Context c, int res, int color, int sizeDp) {
        ImageView img = new ImageView(c);
        img.setScaleType(ImageView.ScaleType.FIT_CENTER);
        img.setImageResource(res);
        img.setColorFilter(color, PorterDuff.Mode.SRC_IN);
        int side = dp(c, sizeDp);
        img.setLayoutParams(new LinearLayout.LayoutParams(side, side));
        return img;
    }

    /** pulsante con un'icona al centro (misure moltiplicate per la grandezza dei comandi) */
    public static FrameLayout iconButton(Context c, Theme t, int res, int iconColor, int bgColor, int sizeDp, int iconDp,
                                         float radiusDp, String description, View.OnClickListener click) {
        int side = dp(c, Math.round(K * sizeDp)), glyph = Math.round(K * iconDp);
        FrameLayout button = new FrameLayout(c);
        button.setContentDescription(description);
        button.setBackground(pressable(c, bgColor, K * radiusDp, t));
        button.addView(icon(c, res, iconColor, glyph), new FrameLayout.LayoutParams(dp(c, glyph), dp(c, glyph), Gravity.CENTER));
        button.setLayoutParams(new LinearLayout.LayoutParams(side, side));
        button.setClickable(true);
        button.setOnClickListener(click);
        return button;
    }

    // ------------------------------------------------------------------ contenitori e misure dei figli

    private static LinearLayout line(Context c, int orientation) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(orientation);
        return box;
    }

    /** riga orizzontale con i figli centrati in verticale */
    public static LinearLayout row(Context c) {
        LinearLayout box = line(c, LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        return box;
    }

    public static LinearLayout column(Context c) {
        return line(c, LinearLayout.VERTICAL);
    }

    public static LinearLayout.LayoutParams lp(int w, int h) {
        return new LinearLayout.LayoutParams(w, h);
    }

    public static LinearLayout.LayoutParams lpWeight(int w, int h, float weight) {
        return new LinearLayout.LayoutParams(w, h, weight);
    }

    /** imposta i quattro margini e restituisce gli stessi parametri, per usarli in una riga sola */
    public static <T extends ViewGroup.MarginLayoutParams> T margins(T params, int left, int top, int right, int bottom) {
        params.setMargins(left, top, right, bottom);
        return params;
    }

    /** spazio elastico che spinge i vicini ai lati di una riga */
    public static View spacer(Context c) {
        View gap = new View(c);
        gap.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1f));
        return gap;
    }
}

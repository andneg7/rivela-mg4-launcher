package com.mg4.launcher.ui;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import java.util.Locale;

/**
 * Segno di un operatore di ricarica (utente 23/11 23:05): un cerchietto con le iniziali, colore scelto dal nome.
 * Non sono i loghi veri (marchi delle aziende): segno nostro, uguale per tutti, anche per gli operatori scritti a mano.
 * Lo stesso nome (maiuscole a parte) ha sempre lo stesso colore.
 */
final class OperatorBadge extends Drawable {
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final String initials;
    private final int size;

    /** {@code sizePx}: diametro del cerchietto; {@code letters}: falso = solo il pallino colorato (scritte piccole) */
    OperatorBadge(String name, int sizePx, boolean letters) {
        size = sizePx;
        initials = letters ? initials(name) : "";
        fill.setColor(colorOf(name));
        text.setColor(Color.WHITE);
        text.setTypeface(Ui.MEDIUM);
        text.setTextAlign(Paint.Align.CENTER);
        text.setTextSize(sizePx * (initials.length() > 1 ? 0.42f : 0.5f));
        setBounds(0, 0, sizePx, sizePx);
    }

    /** iniziali: prima lettera delle prime due parole (senza la parte tra parentesi), o le prime due lettere */
    static String initials(String name) {
        String n = name == null ? "" : name.replaceAll("\\(.*?\\)", " ").trim();
        String[] w = n.split("[\\s\\-_/]+");
        StringBuilder b = new StringBuilder();
        for (String s : w) {
            String t = s.replaceAll("[^\\p{L}\\p{N}]", "");
            if (t.isEmpty()) continue;
            b.append(t.charAt(0));
            if (b.length() == 2) break;
        }
        if (b.length() < 2) {
            String t = n.replaceAll("[^\\p{L}\\p{N}]", "");
            b.setLength(0);
            b.append(t.length() >= 2 ? t.substring(0, 2) : t.isEmpty() ? "?" : t);
        }
        return b.toString().toUpperCase(Locale.ROOT);
    }

    /** colore dal nome: tinta presa dal nome, saturazione e luminosità fisse (leggibile col bianco sopra) */
    static int colorOf(String name) {
        String k = name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
        int h = 0;
        for (int i = 0; i < k.length(); i++) h = h * 31 + k.charAt(i);
        float hue = ((h & 0x7FFFFFFF) % 360);
        return Color.HSVToColor(new float[]{hue, 0.55f, 0.72f});
    }

    @Override public void draw(Canvas c) {
        Rect r = getBounds();
        float cx = r.exactCenterX(), cy = r.exactCenterY(), rad = Math.min(r.width(), r.height()) / 2f;
        c.drawCircle(cx, cy, rad, fill);
        if (initials.isEmpty()) return;
        Paint.FontMetrics m = text.getFontMetrics();
        c.drawText(initials, cx, cy - (m.ascent + m.descent) / 2f, text);
    }

    @Override public int getIntrinsicWidth() { return size; }

    @Override public int getIntrinsicHeight() { return size; }

    @Override public void setAlpha(int a) { fill.setAlpha(a); text.setAlpha(a); }

    @Override public void setColorFilter(ColorFilter f) { fill.setColorFilter(f); }

    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }

    /** mette il segno a sinistra di una scritta; {@code letters} falso: solo il pallino (per le scritte piccole) */
    static void attach(TextView tv, String name, int sizePx, int gapPx, boolean letters) {
        tv.setCompoundDrawables(new OperatorBadge(name, sizePx, letters), null, null, null);
        tv.setCompoundDrawablePadding(gapPx);
    }

    /**
     * Dopo {@code Confirm.pick}: mette il segno alle voci che sono operatori (scritta uguale a uno dei nomi), senza
     * toccare {@code Confirm}. Le voci «scrivilo» e «nessuno» non sono nella lista dei nomi e restano senza.
     */
    static void decorate(View root, java.util.Collection<String> names, int sizePx, int gapPx) {
        if (root instanceof TextView) {
            CharSequence s = ((TextView) root).getText();
            if (s != null && names.contains(s.toString())) attach((TextView) root, s.toString(), sizePx, gapPx, true);
            return;
        }
        if (root instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) root;
            for (int i = 0; i < g.getChildCount(); i++) decorate(g.getChildAt(i), names, sizePx, gapPx);
        }
    }
}

package com.mg4.launcher.ui;

import android.graphics.drawable.Drawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Aggiornamenti della schermata che non fanno niente se il valore è già quello mostrato.
 *
 * I dati dell'auto e della musica arrivano ogni 1–2 secondi, quasi sempre uguali. Riscrivere un testo identico fa
 * comunque ricalcolare l'impaginazione; setImageResource ricarica l'icona (vettoriale: memoria nativa), setColorFilter
 * e un nuovo sfondo creano oggetti nativi ogni volta (nel log: garbage collection «NativeAlloc»). Qui si confronta
 * con l'ultimo valore messo e si salta. Solo dal thread principale.
 */
public final class Same {
    private static final WeakHashMap<View, Map<String, Object>> LAST = new WeakHashMap<>();

    private Same() { }

    private static boolean changed(View v, String slot, Object value) {
        Map<String, Object> m = LAST.get(v);
        if (m == null) {
            m = new HashMap<>(4);
            LAST.put(v, m);
        }
        Object old = m.get(slot);
        if (m.containsKey(slot) && (old == null ? value == null : old.equals(value))) return false;
        m.put(slot, value);
        return true;
    }

    /** Testo, solo se diverso da quello mostrato. */
    public static void text(TextView tv, CharSequence s) {
        if (tv == null) return;
        if (TextUtils.equals(tv.getText(), s == null ? "" : s)) return;
        tv.setText(s);
    }

    /** Dimensione del testo in dp, solo se cambia. */
    public static void textSize(TextView tv, float dpSize) {
        if (tv != null && changed(tv, "size", dpSize)) tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, dpSize);
    }

    /** Icona da risorsa, solo se è un'altra. */
    public static void image(ImageView iv, int res) {
        if (iv != null && changed(iv, "img", res)) iv.setImageResource(res);
    }

    /** Colore dell'icona, solo se è un altro. */
    public static void tint(ImageView iv, int color) {
        if (iv != null && changed(iv, "tint", color)) iv.setColorFilter(color);
    }

    /** Sfondo costruito solo se cambia la sua «chiave» (es. colore e raggio). */
    public static void background(View v, Object key, Maker make) {
        if (v != null && changed(v, "bg", key)) v.setBackground(make.make());
    }

    /** Il tema (giorno/notte) ricostruisce le viste: si dimentica tutto. */
    public static void forget(View v) {
        LAST.remove(v);
    }

    public interface Maker {
        Drawable make();
    }
}

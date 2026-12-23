package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.function.Consumer;

/**
 * Popup del launcher (riscritto da capo il 19/11/2026): conferme, avvisi, scelte da un elenco, campo di testo,
 * riquadro con contenuto libero e avviso breve in basso.
 * <p>Tutti i popup sono un velo scuro a tutto schermo con un pannello al centro: titolo, eventuale spiegazione, il
 * contenuto e i pulsanti a destra. Con il tema vetro ({@link Theme#glass}) velo, pannello e pulsanti sono in vetro.
 */
public final class Confirm {
    private Confirm() {}

    public interface OnText {
        void text(String value);
    }

    public interface OnPick {
        void picked(int index);
    }

    // ------------------------------------------------------------------ popup pronti

    /** domanda con «Annulla» (se {@code cancel} non è null) e il pulsante principale */
    public static void show(FrameLayout root, Theme t, String title, String msg, String cancel, String ok, Runnable onOk) {
        Sheet s = new Sheet(root, t, 40, 34);
        s.title(title, 30).message(msg, 20, 16);
        LinearLayout bar = s.buttonBar(28);
        if (cancel != null) s.addButton(bar, cancel, false, null);
        s.addButton(bar, ok, true, onOk);
        s.show(980);
    }

    /** contenuto a piacere sotto il titolo, con un solo pulsante di chiusura */
    public static void panel(FrameLayout root, Theme t, String title, View content, String close) {
        panel(root, t, title, content, close, null);
    }

    /**
     * Come sopra; {@code then} parte dopo «Chiudi». Restituisce il velo del popup: chi apre un secondo popup sopra
     * lo nasconde (setVisibility GONE) e lo rimostra alla chiusura del secondo, così i due pannelli non si sovrappongono.
     */
    public static View panel(FrameLayout root, Theme t, String title, View content, String close, Runnable then) {
        Sheet s = new Sheet(root, t, 40, 34);
        s.title(title, 30).add(content, 20);
        s.addButton(s.buttonBar(26), close, true, then);
        s.show(980);
        return s.veil;
    }

    /** campo di testo con la tastiera del sistema, tutto in maiuscolo (es. codice del paese dei loghi) */
    public static void input(FrameLayout root, Theme t, String title, String msg, String initial, String hint,
                             String cancel, String ok, OnText onOk) {
        input(root, t, title, msg, initial, hint, cancel, ok, false, onOk);
    }

    /** {@code secret}: il testo resta com'è scritto e la tastiera non suggerisce niente (token, chiavi, nomi) */
    public static void input(FrameLayout root, Theme t, String title, String msg, String initial, String hint,
                             String cancel, String ok, boolean secret, OnText onOk) {
        Sheet s = new Sheet(root, t, 40, 34);
        s.title(title, 30).message(msg, 20, 16);
        Context c = s.c;
        EditText field = new EditText(c);
        field.setSingleLine(true);
        field.setTextSize(26);
        field.setTextColor(t.text);
        field.setHintTextColor(t.sub);
        field.setHint(hint);
        field.setText(initial != null ? initial : "");
        int kind = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;
        field.setInputType(kind | (secret ? InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD : InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS));
        field.setBackground(Ui.round(t.chip, Ui.dp(c, 16)));
        field.setPadding(Ui.dp(c, 20), Ui.dp(c, 12), Ui.dp(c, 20), Ui.dp(c, 12));
        field.setSelection(field.getText().length());
        s.add(field, 22);
        s.beforeClose = () -> keyboard(field, false);
        LinearLayout bar = s.buttonBar(28);
        s.addButton(bar, cancel, false, null);
        s.addButton(bar, ok, true, () -> onOk.text(field.getText().toString()));
        // in alto e non al centro: sotto resta posto per la tastiera
        s.show(980, Gravity.CENTER_HORIZONTAL | Gravity.TOP, 60, 0);
        field.requestFocus();
        field.postDelayed(() -> keyboard(field, true), 200);
    }

    /**
     * Scelta di un valore (quello attuale evidenziato) e «Annulla». Fino a {@value #ONE_ROW} valori stanno su una riga,
     * di più vanno in un elenco che scorre. Toccare un valore chiude il popup e lo applica; anche toccare fuori chiude.
     */
    public static void pick(FrameLayout root, Theme t, String title, String msg, String[] options, int selected, String cancel, OnPick onPick) {
        pick(root, t, title, msg, options, selected, cancel, onPick, null, null);
    }

    /** come sopra, con in basso a sinistra un tasto in rosso (es. «Elimina»); {@code extra} null = non c'è */
    public static void pick(FrameLayout root, Theme t, String title, String msg, String[] options, int selected, String cancel,
                            OnPick onPick, String extra, Runnable onExtra) {
        Sheet s = new Sheet(root, t, 40, 34);
        s.veil.setOnClickListener(v -> s.close());
        s.title(title, 30);
        boolean hasMsg = msg != null && !msg.isEmpty();
        if (hasMsg) s.message(msg, 20, 16);
        Context c = s.c;
        Consumer<Integer> choose = i -> {
            s.close();
            if (i != selected) onPick.picked(i);
        };
        if (options.length <= ONE_ROW) {
            LinearLayout line = Ui.row(c);
            for (int i = 0; i < options.length; i++) {
                final int index = i;
                TextView b = choice(c, t, options[i], 24, i == selected);
                b.setGravity(Gravity.CENTER);
                b.setBackground(choiceBg(c, t, i == selected, 18));
                b.setOnClickListener(v -> choose.accept(index));
                line.addView(b, Ui.margins(Ui.lpWeight(0, Ui.tp(c, 84), 1), i > 0 ? Ui.dp(c, 12) : 0, 0, 0, 0));
            }
            s.add(line, 26);
        } else {
            LinearLayout list = Ui.column(c);
            View current = null;
            // 14/12/2026: con 6 o 7 voci le righe si stringono un po' (min 50) perché stiano tutte nella lista senza tagliare l'ultima
            int viewH = listHeight(c, hasMsg, 420), gap = Ui.dp(c, 8);
            int rowH = Ui.tp(c, 64);
            if (options.length > 5 && options.length <= 7) rowH = Math.max(Ui.tp(c, 50), Math.min(rowH, (viewH - gap * (options.length - 1)) / options.length));
            for (int i = 0; i < options.length; i++) {
                final int index = i;
                TextView b = Ui.oneLine(choice(c, t, options[i], 22, i == selected));
                b.setGravity(Gravity.CENTER_VERTICAL);
                b.setPadding(Ui.dp(c, 24), 0, Ui.dp(c, 24), 0);
                b.setBackground(choiceBg(c, t, i == selected, 16));
                b.setOnClickListener(v -> choose.accept(index));
                if (i == selected) current = b;
                list.addView(b, Ui.margins(new LinearLayout.LayoutParams(-1, rowH), 0, i > 0 ? gap : 0, 0, 0));
            }
            ScrollView scroll = scroller(c, list);
            scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
            s.card.addView(scroll, Ui.margins(new LinearLayout.LayoutParams(-1, viewH), 0, Ui.dp(c, 22), 0, 0));
            final View target = current;
            if (target != null) scroll.post(() -> scroll.scrollTo(0, Math.max(0, target.getTop() - Ui.dp(c, 8))));
        }
        LinearLayout bar = s.buttonBar(24);
        if (extra != null) {
            s.addButton(bar, extra, false, onExtra);
            ((TextView) bar.getChildAt(0)).setTextColor(0xFFFF6B6B);
            bar.addView(new View(c), new LinearLayout.LayoutParams(0, 0, 1f));   // spinge «Annulla» a destra
        }
        s.addButton(bar, cancel, false, null);
        s.show(1080);
    }

    /** avviso con elenco puntato e un solo pulsante (popup «Novità») */
    public static void notice(FrameLayout root, Theme t, String title, String subtitle, String[] items, String ok, Runnable onClose) {
        Sheet s = new Sheet(root, t, 44, 36);
        s.title(title, 32);
        Context c = s.c;
        if (subtitle != null && !subtitle.isEmpty())
            s.card.addView(Ui.text(c, subtitle, 18, t.sub, Ui.REGULAR), Ui.margins(new LinearLayout.LayoutParams(-2, -2), 0, Ui.dp(c, 8), 0, 0));
        LinearLayout list = Ui.column(c);
        for (String item : items) {
            LinearLayout line = Ui.row(c);
            line.setGravity(Gravity.TOP);
            View bullet = new View(c);
            bullet.setBackground(Ui.round(t.text, Ui.dp(c, 4)));
            line.addView(bullet, Ui.margins(new LinearLayout.LayoutParams(Ui.dp(c, 8), Ui.dp(c, 8)), 0, Ui.dp(c, 10), Ui.dp(c, 16), 0));
            TextView words = Ui.text(c, item, 20, t.text, Ui.REGULAR);
            words.setLineSpacing(0, 1.1f);
            line.addView(words, Ui.lpWeight(0, -2, 1));
            list.addView(line, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, Ui.dp(c, 12), 0, 0));
        }
        // il testo scorre e prende solo l'altezza che resta: il pulsante resta sempre dentro lo schermo
        // (con le note lunghe della 1.0.4.11 l'elenco spingeva il pulsante sotto il bordo, 02/12)
        LinearLayout.LayoutParams fit = new LinearLayout.LayoutParams(-1, -2, 1f);
        fit.topMargin = Ui.dp(c, 12);
        s.card.addView(scroller(c, list), fit);
        s.addButton(s.buttonBar(26), ok, true, onClose);
        // tocco fuori dal pannello e tasto Indietro: come il pulsante
        s.dismiss = () -> {
            s.close();
            if (onClose != null) onClose.run();
        };
        s.veil.setOnClickListener(v -> s.dismiss.run());
        s.show(1000, Gravity.CENTER, 30, 30);
    }

    /**
     * Tasto Indietro: chiude l'ultimo avviso ({@link #notice}) aperto direttamente su {@code root}, come il suo
     * pulsante. Gli altri popup non cambiano.
     * @return true se ha chiuso qualcosa
     */
    public static boolean back(FrameLayout root) {
        if (root == null) return false;
        for (int i = root.getChildCount() - 1; i >= 0; i--) {
            Object tag = root.getChildAt(i).getTag();
            if (tag instanceof Sheet && ((Sheet) tag).dismiss != null) {
                ((Sheet) tag).dismiss.run();
                return true;
            }
        }
        return false;
    }

    /** avviso breve in basso, sopra la barra: sparisce da solo dopo 2,5 s, non blocca i tocchi, sostituisce il precedente */
    public static void toast(FrameLayout root, Theme t, String text) {
        if (root == null) return;
        Context c = root.getContext();
        View previous = root.findViewWithTag(TOAST_TAG);
        if (previous != null) root.removeView(previous);
        TextView pill = Ui.text(c, text, 26, 0xFFFFFFFF, Ui.MEDIUM);
        pill.setTag(TOAST_TAG);
        pill.setGravity(Gravity.CENTER);
        pill.setPadding(Ui.dp(c, 36), Ui.dp(c, 16), Ui.dp(c, 36), Ui.dp(c, 16));
        GradientDrawable bg = Ui.round(0xE61A1B22, Ui.dp(c, 40));
        bg.setStroke(Ui.dp(c, 1), 0x33FFFFFF);
        pill.setBackground(bg);
        pill.setClickable(false);
        pill.setFocusable(false);
        pill.setAlpha(0f);
        FrameLayout.LayoutParams at = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        at.bottomMargin = Ui.dp(c, 120);
        root.addView(pill, at);
        pill.animate().alpha(1f).setDuration(160).start();
        pill.postDelayed(() -> pill.animate().alpha(0f).setDuration(260).withEndAction(() -> {
            if (pill.getParent() == root) root.removeView(pill);
        }).start(), 2500);
    }

    /** pulsante di scelta nello stile dei popup (anche per righe di impostazioni con passi −/+) */
    static TextView chip(Context c, Theme t, String text, boolean on, View.OnClickListener l) {
        TextView b = choice(c, t, text, 20, on);
        b.setGravity(Gravity.CENTER);
        b.setPadding(Ui.tp(c, 22), 0, Ui.tp(c, 22), 0);
        b.setBackground(choiceBg(c, t, on, 16));
        b.setClickable(l != null);
        if (l != null) b.setOnClickListener(l);
        return b;
    }

    /** interruttore Spento/Acceso: la scelta attiva è blu con scritta bianca (05/12/2026, l'utente), l'altra resta come le scelte normali */
    static TextView switchChip(Context c, Theme t, String text, boolean on, View.OnClickListener l) {
        TextView b = Ui.text(c, text, Ui.ts(20), on ? 0xFFFFFFFF : t.text, Ui.MEDIUM);
        b.setGravity(Gravity.CENTER);
        b.setPadding(Ui.tp(c, 22), 0, Ui.tp(c, 22), 0);
        b.setBackground(on ? Ui.pressable(c, GLASS_BLUE, 16 * Ui.K, t) : choiceBg(c, t, false, 16));
        b.setClickable(l != null);
        if (l != null) b.setOnClickListener(l);
        return b;
    }

    // ------------------------------------------------------------------ il popup

    private static final int ONE_ROW = 4;
    private static final String TOAST_TAG = "mg4-toast";
    /** vetro: blu delle scelte e dei pulsanti principali, vetro dei secondari e delle scelte non attive */
    private static final int GLASS_BLUE = 0xFF1F6BFF, GLASS_BUTTON = 0x33FFFFFF, GLASS_CHOICE = 0x29FFFFFF;

    /** velo + pannello: si riempie dall'alto in basso e poi si mostra */
    private static final class Sheet {
        final FrameLayout root;
        final Theme t;
        final Context c;
        final FrameLayout veil;
        final LinearLayout card;
        /** prima di togliere il popup (es. chiudere la tastiera) */
        Runnable beforeClose;
        /** chiusura con il tocco fuori o con Indietro (solo gli avvisi); null = non si chiude così */
        Runnable dismiss;

        Sheet(FrameLayout root, Theme t, int sideDp, int topDp) {
            this.root = root;
            this.t = t;
            c = root.getContext();
            veil = new FrameLayout(c);
            veil.setBackgroundColor(veilColor(t));
            veil.setClickable(true);   // i tocchi non passano alla schermata sotto
            veil.setTag(this);         // per trovare il popup con il tasto Indietro
            card = Ui.column(c);
            card.setBackground(cardBg(c, t));
            card.setPadding(Ui.dp(c, sideDp), Ui.dp(c, topDp), Ui.dp(c, sideDp), Ui.dp(c, 30));
            card.setClickable(true);
        }

        Sheet title(String text, float sp) {
            card.addView(Ui.text(c, text, sp, t.text, Ui.MEDIUM));
            return this;
        }

        Sheet message(String text, float sp, int topDp) {
            TextView m = Ui.text(c, text, sp, t.sub, Ui.REGULAR);
            m.setLineSpacing(0, 1.15f);
            return add(m, topDp);
        }

        Sheet add(View v, int topDp) {
            card.addView(v, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, Ui.dp(c, topDp), 0, 0));
            return this;
        }

        LinearLayout buttonBar(int topDp) {
            LinearLayout bar = Ui.row(c);
            bar.setGravity(Gravity.END);
            add(bar, topDp);
            return bar;
        }

        /** pulsante che chiude il popup e poi fa {@code then} (se c'è) */
        void addButton(LinearLayout bar, String label, boolean primary, Runnable then) {
            TextView b = choice(c, t, label, 20, primary);
            b.setGravity(Gravity.CENTER);
            b.setPadding(Ui.tp(c, 28), 0, Ui.tp(c, 28), 0);
            int fill = t.glass ? (primary ? GLASS_BLUE : GLASS_BUTTON) : (primary ? t.text : t.chip);
            b.setBackground(Ui.pressable(c, fill, (t.glass ? 20 : 16) * Ui.K, t));
            b.setClickable(true);
            b.setOnClickListener(v -> {
                close();
                if (then != null) then.run();
            });
            LinearLayout.LayoutParams size = Ui.lp(-2, Ui.tp(c, 60));
            if (bar.getChildCount() > 0) size.leftMargin = Ui.dp(c, 12);
            bar.addView(b, size);
        }

        void close() {
            if (beforeClose != null) beforeClose.run();
            ViewGroup parent = (ViewGroup) veil.getParent();
            if (parent != null) parent.removeView(veil);
        }

        void show(int widthDp) {
            show(widthDp, Gravity.CENTER, 0, 0);
        }

        void show(int widthDp, int gravity, int topDp, int bottomDp) {
            FrameLayout.LayoutParams at = new FrameLayout.LayoutParams(Ui.dp(c, widthDp), -2, gravity);
            at.topMargin = Ui.dp(c, topDp);
            at.bottomMargin = Ui.dp(c, bottomDp);
            veil.addView(card, at);
            root.addView(veil, new FrameLayout.LayoutParams(-1, -1));
        }
    }

    // ------------------------------------------------------------------ pezzi

    private static TextView choice(Context c, Theme t, String text, float sp, boolean on) {
        // vetro: sempre bianco; tema normale: la scelta attiva o il pulsante principale sono a colori invertiti
        int color = t.glass || !on ? t.text : t.panel;
        return Ui.text(c, text, Ui.ts(sp), color, Ui.MEDIUM);
    }

    private static Drawable choiceBg(Context c, Theme t, boolean on, float radiusDp) {
        if (t.glass) return Ui.pressable(c, on ? GLASS_BLUE : GLASS_CHOICE, radiusDp * Ui.K, t);
        if (on) return Ui.round(t.text, Ui.tp(c, radiusDp));
        return Ui.pressable(c, t.chip, radiusDp * Ui.K, t);
    }

    private static ScrollView scroller(Context c, View content) {
        ScrollView sv = new ScrollView(c);
        sv.setVerticalScrollBarEnabled(false);
        sv.addView(content, new FrameLayout.LayoutParams(-1, -2));
        return sv;
    }

    /** altezza di un elenco che scorre: quella voluta, ma mai più di quanto resta sullo schermo attorno al popup */
    private static int listHeight(Context c, boolean hasMsg, int wantDp) {
        int around = Ui.dp(c, 190) + Ui.tp(c, 60) + (hasMsg ? Ui.dp(c, 70) : 0);
        int free = c.getResources().getDisplayMetrics().heightPixels - around;
        return Math.max(Ui.dp(c, 140), Math.min(Ui.dp(c, wantDp), free));
    }

    private static void keyboard(EditText field, boolean show) {
        try {
            InputMethodManager im = (InputMethodManager) field.getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
            if (show) im.showSoftInput(field, 0);
            else im.hideSoftInputFromWindow(field.getWindowToken(), 0);
        } catch (RuntimeException ignored) {
            // nessuna tastiera: niente da fare
        }
    }

    /** velo dietro il popup: scuro nel tema normale, viola del tramonto o blu notte (come la home) nel tema vetro */
    private static int veilColor(Theme t) {
        if (t.glass) return NewHomeView.mixArgb(0x8C281446, 0x8C050A1E, NewHomeView.nightMix());
        return t.day ? 0x66000000 : 0xB3000000;
    }

    /** pannello: pieno nel tema normale, vetro sfumato con un bordo chiaro nel tema vetro */
    private static Drawable cardBg(Context c, Theme t) {
        if (!t.glass) return Ui.round(t.panel, Ui.dp(c, 28));
        float night = NewHomeView.nightMix();
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{
                NewHomeView.mixArgb(0xF06B4FA0, 0xF0182A5C, night), NewHomeView.mixArgb(0xF0A770A8, 0xF0101C40, night)});
        g.setCornerRadius(Ui.dp(c, 30));
        g.setStroke(Math.max(1, Ui.dp(c, 1)), NewHomeView.mixArgb(0x59FFFFFF, 0x40A0BEFF, night));
        return g;
    }
}

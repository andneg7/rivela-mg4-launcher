package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.mg4.launcher.L;
import com.mg4.launcher.R;
import com.mg4.launcher.svc.MsgProbe;
import com.mg4.launcher.svc.VoiceNotePlayer;

/**
 * Chat T 01/12/2026 (l'utente: «Mittente e testo»): riquadro con gli ultimi messaggi di un'app, aperto toccando la sua
 * icona nella riga in alto della home. Vetro scuro come l'avviso «Aria in auto», largo 1000 (era 760), centrato sull'icona e
 * tenuto dentro lo schermo con 24 di margine. Intestazione 56 (icona, nome dell'app, X), sotto la scritta che spiega
 * lo swipe; per ogni messaggio (22 sopra e sotto) mittente (26, una riga) con l'ora a destra e testo (24, al massimo
 * 2 righe), tutto con «…» se non ci sta. Caso peggiore (3 messaggi da 2 righe) alto 597: da y 70 a y 667, 53 liberi sotto. Si chiude con la X, toccandolo o da solo dopo {@link #AUTO_CLOSE_MS}.
 * I testi vengono da {@link MsgProbe#messages} e restano solo in memoria.
 * 02/12/2026 (l'utente): con lo swipe dall'alto sopra le icone ({@link #showAll}) lo stesso riquadro mostra i messaggi di
 * tutte le app insieme, i più recenti per primi (al massimo {@link #ALL_MAX}, come il caso peggiore di prima), con il
 * cerchio colorato dell'app davanti al mittente.
 * 22/12/2026 (l'utente: «proviamo»): i vocali di WhatsApp hanno a destra un tasto tondo da {@link #PLAY} per ascoltarli
 * (scuro finché l'audio non è arrivato dal telefono). La riga resta più bassa di un messaggio da 2 righe, quindi il
 * caso peggiore non cambia. Finché suona il riquadro non si chiude da solo; chiudendolo l'audio si ferma.
 */
final class MsgPanel {
    static final long AUTO_CLOSE_MS = 20_000;
    private static final int WIDTH = 1000, MARGIN = 24, GAP_BELOW_ICON = 15;
    /** spazio sopra e sotto ogni messaggio (l'utente 01/12 22:03: riquadro più grande per lo swipe; era 12) */
    private static final int ROW_PAD = 22;
    private static final int WHITE = 0xFFFFFFFF, BODY = 0xD1FFFFFF, DIM = 0x99FFFFFF, LINE = 0x24FFFFFF;

    /** tasto per ascoltare un vocale: diametro e distanza dal testo */
    private static final int PLAY = 72, PLAY_GAP = 20;
    private static final int PLAY_ON = 0xFF25D366, PLAY_WAIT = 0x1AFFFFFF;

    /** messaggi nel riquadro di tutte le app: 3 da 2 righe è il caso peggiore già misurato (alto 597, 53 liberi sotto) */
    static final int ALL_MAX = 3;
    /** icone e colori come nella riga in alto della home (0 WhatsApp, 1 Telegram, 2 SMS) */
    private static final int[] APP_RES = {R.drawable.ic_msg_whatsapp, R.drawable.ic_msg_telegram, R.drawable.ic_msg_sms};
    private static final int[] APP_COLOR = {0xFF25D366, 0xFF2AABEE, 0xFFFF9F0A};

    private MsgPanel() { }

    /** quanti messaggi da leggere ci sono in tutto (per il log) */
    static int allCount() {
        int n = 0;
        for (int a = 0; a < 3; a++) n += MsgProbe.messages(a).length;
        return n;
    }

    /** riquadro con i messaggi di tutte le app, aperto con lo swipe dall'alto sopra le icone */
    static View showAll(FrameLayout root, View anchor) {
        java.util.List<MsgProbe.Msg> all = new java.util.ArrayList<>();
        java.util.Map<MsgProbe.Msg, Integer> appOf = new java.util.IdentityHashMap<>();
        for (int a = 0; a < 3; a++) {
            for (MsgProbe.Msg m : MsgProbe.messages(a)) {
                all.add(m);
                appOf.put(m, a);
            }
        }
        java.util.Collections.sort(all, (x, y) -> Long.compare(y.time, x.time));   // i più recenti per primi
        int total = all.size();
        MsgProbe.Msg[] msgs = all.subList(0, Math.min(ALL_MAX, total)).toArray(new MsgProbe.Msg[0]);
        int[] apps = new int[msgs.length];
        for (int i = 0; i < msgs.length; i++) apps[i] = appOf.get(msgs[i]);
        String title = total > ALL_MAX ? tr("Messaggi · " + ALL_MAX + " di " + total, "Messages · " + ALL_MAX + " of " + total)
                : tr("Messaggi", "Messages");
        return build(root, anchor, title, 0, 0, msgs, apps);
    }

    static View show(FrameLayout root, View anchor, int app, String appName, int iconRes, int color) {
        return build(root, anchor, appName, iconRes, color, MsgProbe.messages(app), null);
    }

    /**
     * Apre il riquadro in {@code root} sotto {@code anchor}; restituisce la vista aggiunta, che il chiamante toglie con
     * {@link #close} quando la home si stacca.
     */
    private static View build(FrameLayout root, View anchor, String appName, int iconRes, int color, MsgProbe.Msg[] msgs,
                              int[] apps) {
        Context c = root.getContext();
        LinearLayout p = Ui.column(c);
        p.setPadding(dp(c, 28), dp(c, 24), dp(c, 28), dp(c, 24));
        GradientDrawable bg = Ui.round(0xF51A1B22, dp(c, 36));   // vetro degli avvisi, più coprente: sotto c'è testo
        bg.setStroke(dp(c, 1), 0x33FFFFFF);
        p.setBackground(bg);
        p.setClickable(true);

        // intestazione: icona nel cerchio colorato (non nel riquadro di tutte le app), nome dell'app, X
        LinearLayout head = Ui.row(c);
        head.setGravity(Gravity.CENTER_VERTICAL);
        if (iconRes != 0) head.addView(appDot(c, iconRes, color, 8), new LinearLayout.LayoutParams(dp(c, 42), dp(c, 42)));
        TextView title = Ui.oneLine(Ui.text(c, appName, 28, WHITE, Ui.MEDIUM));
        head.addView(title, Ui.margins(new LinearLayout.LayoutParams(0, -2, 1), iconRes != 0 ? dp(c, 14) : 0, 0, dp(c, 14), 0));
        ImageView x = Ui.icon(c, R.drawable.ic_close, WHITE, 28);
        x.setPadding(dp(c, 14), dp(c, 14), dp(c, 14), dp(c, 14));
        GradientDrawable xbg = new GradientDrawable();
        xbg.setShape(GradientDrawable.OVAL);
        xbg.setColor(0x1AFFFFFF);
        x.setBackground(xbg);
        x.setContentDescription(tr("Chiudi", "Close"));
        head.addView(x, new LinearLayout.LayoutParams(dp(c, 56), dp(c, 56)));
        p.addView(head, new LinearLayout.LayoutParams(-1, dp(c, 56)));
        p.addView(line(c), Ui.margins(new LinearLayout.LayoutParams(-1, dp(c, 1)), 0, dp(c, 12), 0, 0));
        if (msgs.length > 0) {
            // l'utente 01/12 22:03: avviso che lo swipe cancella (20, una riga, 27 + 10 sopra)
            TextView hint = Ui.oneLine(Ui.text(c, tr("Fai swipe a destra o a sinistra su un messaggio per cancellarlo",
                    "Swipe a message left or right to delete it"), 20, DIM, Ui.REGULAR));
            p.addView(hint, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(c, 10), 0, 0));
        }

        if (msgs.length == 0) {
            // app del telefono prima della v6, o anteprima dei messaggi spenta nell'app di chat
            TextView none = Ui.text(c, tr("Testo non disponibile: aggiorna Rivela Notifiche sul telefono",
                    "Text not available: update Rivela Notifiche on the phone"), 24, BODY, Ui.REGULAR);
            none.setMaxLines(2);
            none.setEllipsize(TextUtils.TruncateAt.END);
            p.addView(none, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(c, 12), 0, 0));
        }
        java.text.SimpleDateFormat hm = new java.text.SimpleDateFormat("HH:mm", L.locale());
        for (int i = 0; i < msgs.length; i++) {
            if (i > 0) p.addView(line(c, SEPARATOR), new LinearLayout.LayoutParams(-1, dp(c, 1)));
            LinearLayout m = Ui.column(c);
            m.setTag(ROW);
            m.setPadding(0, dp(c, ROW_PAD), 0, dp(c, ROW_PAD));   // righe alte: più facili da prendere con lo swipe
            LinearLayout top = Ui.row(c);
            top.setGravity(Gravity.CENTER_VERTICAL);
            if (apps != null) {   // riquadro di tutte le app: cerchio dell'app davanti al mittente (35, come la riga)
                int a = apps[i];
                top.addView(appDot(c, APP_RES[a], APP_COLOR[a], 6), Ui.margins(new LinearLayout.LayoutParams(dp(c, 35), dp(c, 35)), 0, 0, dp(c, 12), 0));
            }
            TextView from = Ui.oneLine(Ui.text(c, msgs[i].from, 26, WHITE, Ui.MEDIUM));
            top.addView(from, new LinearLayout.LayoutParams(0, dp(c, 35), 1));
            from.setGravity(Gravity.CENTER_VERTICAL);
            if (msgs[i].time > 0) {
                TextView when = Ui.oneLine(Ui.text(c, hm.format(new java.util.Date(msgs[i].time)), 20, DIM, Ui.REGULAR));
                top.addView(when, Ui.margins(new LinearLayout.LayoutParams(-2, -2), dp(c, 16), 0, 0, 0));
            }
            m.addView(top, new LinearLayout.LayoutParams(-1, dp(c, 35)));
            TextView body = Ui.text(c, msgs[i].body, 24, BODY, Ui.REGULAR);
            body.setMaxLines(2);
            body.setEllipsize(TextUtils.TruncateAt.END);
            body.setLineSpacing(dp(c, 32) - body.getPaint().getFontMetricsInt(null), 1f);   // righe da 32
            m.addView(body, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(c, 4), 0, 0));
            View row = m;
            if (msgs[i].voc != null) {   // vocale: testo a sinistra, tasto a destra, nella stessa riga da trascinare
                LinearLayout h = Ui.row(c);
                h.setGravity(Gravity.CENTER_VERTICAL);
                h.setPadding(0, dp(c, ROW_PAD), 0, dp(c, ROW_PAD));
                h.setTag(ROW);
                m.setTag(null);
                m.setPadding(0, 0, 0, 0);
                h.addView(m, new LinearLayout.LayoutParams(0, -2, 1));
                h.addView(new PlayButton(c, p, msgs[i]),
                        Ui.margins(new LinearLayout.LayoutParams(dp(c, PLAY), dp(c, PLAY)), dp(c, PLAY_GAP), 0, 0, 0));
                row = h;
            }
            p.addView(row, new LinearLayout.LayoutParams(-1, -2));
            row.setOnTouchListener(new Swipe(p, row, msgs[i]));
        }
        p.setLayoutTransition(new android.animation.LayoutTransition());   // dopo uno swipe il riquadro si accorcia piano

        // sotto l'icona, centrato su di essa, dentro lo schermo
        int[] at = new int[2], ro = new int[2];
        anchor.getLocationInWindow(at);
        root.getLocationInWindow(ro);
        int w = dp(c, WIDTH);
        int cx = at[0] - ro[0] + anchor.getWidth() / 2;
        int maxLeft = Math.max(dp(c, MARGIN), root.getWidth() - dp(c, MARGIN) - w);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w, -2, Gravity.TOP | Gravity.START);
        lp.leftMargin = Math.min(maxLeft, Math.max(dp(c, MARGIN), cx - w / 2));
        lp.topMargin = at[1] - ro[1] + anchor.getHeight() + dp(c, GAP_BELOW_ICON);
        p.setAlpha(0f);
        root.addView(p, lp);
        p.animate().alpha(1f).setDuration(160).start();

        Runnable close = () -> close(p);
        p.setTag(close);   // per toglierlo in close()
        p.setOnClickListener(v -> close(p));
        x.setOnClickListener(v -> close(p));
        p.postDelayed(close, AUTO_CLOSE_MS);
        return p;
    }

    /** fa ripartire i 20 s della chiusura da sola; mentre suona un vocale il riquadro resta aperto */
    private static void restartAutoClose(View panel) {
        if (!(panel.getTag() instanceof Runnable)) return;
        Runnable close = (Runnable) panel.getTag();
        panel.removeCallbacks(close);
        if (panel.getParent() != null && !VoiceNotePlayer.isPlaying()) panel.postDelayed(close, AUTO_CLOSE_MS);
    }

    /** tasto tondo di un vocale: ascolta o ferma; finché l'audio non è arrivato è scuro e controlla ogni secondo */
    @android.annotation.SuppressLint("ViewConstructor")
    private static final class PlayButton extends ImageView {
        private final View panel;
        private final MsgProbe.Msg msg;
        private final Drawable play, pause;
        private final GradientDrawable dot = new GradientDrawable();
        private final Runnable check = this::refresh;

        PlayButton(Context c, View panel, MsgProbe.Msg msg) {
            super(c);
            this.panel = panel;
            this.msg = msg;
            play = c.getDrawable(R.drawable.ic_play).mutate();
            pause = c.getDrawable(R.drawable.ic_pause).mutate();
            play.setTint(WHITE);
            pause.setTint(WHITE);
            dot.setShape(GradientDrawable.OVAL);
            setBackground(dot);
            int pad = dp(c, 18);
            setPadding(pad, pad, pad, pad);
            setOnClickListener(v -> toggle());
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            refresh();
        }

        @Override protected void onDetachedFromWindow() {
            removeCallbacks(check);
            if (VoiceNotePlayer.isPlaying(msg)) VoiceNotePlayer.stop();   // riquadro chiuso o messaggio cancellato
            super.onDetachedFromWindow();
        }

        private void toggle() {
            if (VoiceNotePlayer.isPlaying(msg)) VoiceNotePlayer.stop();
            else VoiceNotePlayer.play(getContext(), msg, this::changed);
            changed();
        }

        /** partito, fermato o finito: tasto e chiusura da sola del riquadro */
        private void changed() {
            refresh();
            restartAutoClose(panel);
        }

        private void refresh() {
            removeCallbacks(check);
            boolean on = VoiceNotePlayer.isPlaying(msg), ready = on || MsgProbe.voice(msg) != null;
            setImageDrawable(on ? pause : play);
            setImageAlpha(ready ? 255 : 90);
            dot.setColor(ready ? PLAY_ON : PLAY_WAIT);
            setEnabled(ready);
            setContentDescription(!ready ? tr("Vocale in arrivo", "Voice message on its way")
                    : on ? tr("Ferma", "Stop") : tr("Ascolta", "Play"));
            if (!ready && isAttachedToWindow()) postDelayed(check, 1000);
        }
    }

    /** icona bianca dell'app dentro il suo cerchio colorato */
    private static ImageView appDot(Context c, int res, int color, int pad) {
        ImageView ic = Ui.icon(c, res, WHITE, 42);
        GradientDrawable dot = new GradientDrawable();
        dot.setShape(GradientDrawable.OVAL);
        dot.setColor(color);
        ic.setBackground(dot);
        ic.setPadding(dp(c, pad), dp(c, pad), dp(c, pad), dp(c, pad));
        return ic;
    }

    /** toglie il riquadro (con il suo ritardo di chiusura); si può chiamare anche se è già chiuso */
    static void close(View p) {
        if (p == null) return;
        if (p.getTag() instanceof Runnable) p.removeCallbacks((Runnable) p.getTag());
        p.animate().cancel();
        if (p.getParent() instanceof ViewGroup) ((ViewGroup) p.getParent()).removeView(p);
    }

    private static View line(Context c) {
        return line(c, null);
    }

    private static View line(Context c, Object tag) {
        View v = new View(c);
        v.setBackgroundColor(LINE);
        v.setTag(tag);
        return v;
    }

    /** segni sulle viste: riga di un messaggio e linea fra due messaggi (non quella sotto l'intestazione) */
    private static final Object ROW = new Object(), SEPARATOR = new Object();
    /** oltre questa parte della larghezza (o con un colpo veloce) il messaggio si cancella; sotto torna al suo posto */
    private static final float DISMISS_FRACTION = 0.35f;

    /**
     * Swipe di lato su un messaggio: la riga segue il dito e sbiadisce; lasciata oltre {@link #DISMISS_FRACTION} esce e
     * si cancella, altrimenti torna. Un tocco senza trascinare chiude il riquadro, come prima.
     */
    private static final class Swipe implements View.OnTouchListener {
        private final LinearLayout panel;
        private final View row;
        private final MsgProbe.Msg msg;
        private final int slop, minFling;
        private float downX, downY;
        private boolean dragging, gone;
        private android.view.VelocityTracker vt;

        Swipe(LinearLayout panel, View row, MsgProbe.Msg msg) {
            this.panel = panel;
            this.row = row;
            this.msg = msg;
            android.view.ViewConfiguration vc = android.view.ViewConfiguration.get(row.getContext());
            slop = vc.getScaledTouchSlop();
            minFling = vc.getScaledMinimumFlingVelocity() * 4;
        }

        @Override public boolean onTouch(View v, android.view.MotionEvent e) {
            if (gone) return true;
            if (vt == null) vt = android.view.VelocityTracker.obtain();
            vt.addMovement(e);
            float dx = e.getRawX() - downX;
            switch (e.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    downX = e.getRawX();
                    downY = e.getRawY();
                    dragging = false;
                    row.animate().cancel();
                    return true;
                case android.view.MotionEvent.ACTION_MOVE:
                    if (!dragging && Math.abs(dx) > slop && Math.abs(dx) > Math.abs(e.getRawY() - downY)) {
                        dragging = true;
                        Runnable close = panel.getTag() instanceof Runnable ? (Runnable) panel.getTag() : null;
                        if (close != null) panel.removeCallbacks(close);   // mentre si trascina non si chiude da solo
                    }
                    if (dragging) {
                        row.setTranslationX(dx);
                        row.setAlpha(Math.max(0f, 1f - Math.abs(dx) / Math.max(1, row.getWidth())));
                    }
                    return true;
                case android.view.MotionEvent.ACTION_UP:
                    vt.computeCurrentVelocity(1000);
                    float vx = vt.getXVelocity();
                    release();
                    if (!dragging) {
                        close(panel);   // tocco semplice: come prima, chiude
                        return true;
                    }
                    boolean fling = Math.abs(vx) > minFling && Math.signum(vx) == Math.signum(dx);
                    if (Math.abs(dx) > row.getWidth() * DISMISS_FRACTION || fling) dismiss(dx != 0 ? Math.signum(dx) : Math.signum(vx));
                    else back();
                    return true;
                case android.view.MotionEvent.ACTION_CANCEL:
                    release();
                    back();
                    return true;
                default:
                    return true;
            }
        }

        private void release() {
            if (vt != null) vt.recycle();
            vt = null;
        }

        private void back() {
            row.animate().translationX(0).alpha(1f).setDuration(160).start();
            restartAutoClose();
        }

        /** esce dal lato dello swipe, poi via la riga (e una linea vicina) e il messaggio */
        private void dismiss(float dir) {
            gone = true;
            row.animate().translationX(dir * row.getWidth()).alpha(0f).setDuration(160).withEndAction(() -> {
                MsgProbe.dismiss(msg);
                MsgProbe.dismissOnPhone(msg);   // l'utente 14/12: chiusa sull'auto = chiusa anche sul telefono (come col joystick)
                int at = panel.indexOfChild(row);
                if (at < 0) return;   // riquadro già chiuso
                View before = panel.getChildAt(at - 1), after = panel.getChildAt(at + 1);
                if (before != null && before.getTag() == SEPARATOR) panel.removeView(before);
                else if (after != null && after.getTag() == SEPARATOR) panel.removeView(after);
                panel.removeView(row);
                for (int i = 0; i < panel.getChildCount(); i++) {
                    if (panel.getChildAt(i).getTag() == ROW) {
                        restartAutoClose();
                        return;
                    }
                }
                close(panel);   // cancellato l'ultimo: il riquadro si chiude
            }).start();
        }

        private void restartAutoClose() {
            MsgPanel.restartAutoClose(panel);
        }
    }

    private static int dp(Context c, float v) {
        return Ui.dp(c, v);
    }

    private static String tr(String it, String en) {
        return L.it() ? it : en;
    }
}

package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;

import com.mg4.launcher.L;
import com.mg4.launcher.R;
import com.mg4.launcher.svc.MsgProbe;

/**
 * Chat T 01/12/2026 (l'utente: «Pagina Messaggi col joystick»): pagina della finestra sul quadro con un messaggio
 * (il più recente, o il secondo o il terzo: pagine 1, 2 e 3) fra WhatsApp, Telegram e SMS (da {@link MsgProbe#messages}), nelle misure scelte dall'utente (vedi le costanti):
 * in alto icona, nome e ora; sotto il mittente (una riga con «…») e il testo (12, righe da 21, al massimo 8 con «…»,
 * finisce al più a y 233); in basso i puntini della posizione. Senza messaggi: «Nessun messaggio» al centro.
 * Si aggiorna quando arrivano numeri o testi nuovi e ogni minuto (i messaggi spariscono dopo 12 min senza telefono).
 * Le scritte si preparano in {@link #refresh}: in {@code onDraw} non si crea nessun oggetto.
 */
public final class ClusterPageMsg extends View {
    private static final int BG = 0xFF0C0C0C, WHITE = 0xFFFFFFFF, BODY = 0xD9FFFFFF, DIM = 0x99FFFFFF,
            DOT_OFF = 0x55FFFFFF, EMPTY_DOT = 0xFF7CF0B4;
    private static final int[] ICONS = {R.drawable.ic_msg_whatsapp, R.drawable.ic_msg_telegram, R.drawable.ic_msg_sms};
    private static final String[] NAMES = {"WhatsApp", "Telegram", "SMS"};
    private static final int[] COLORS = {0xFF25D366, 0xFF2AABEE, 0xFFFF9F0A};
    /**
     * Misure scelte dall'utente nel mockup interattivo (01/12 22:38), x/y = angolo in alto a sinistra, su 260 px:
     * icona 28 a (15,6); nome 15 a (52,10); ora 15 a (196,8); mittente 14 a (10,40) largo 235; testo 12, righe da 21,
     * al massimo 8, a (8,65) largo 240; puntini di 10 con 10 di spazio, in alto a y 242 (centro y 247, 8 px liberi sotto), centrati su 125.
     * Le scritte stanno in una riga alta 1,3 × la grandezza (come nel mockup), il testo ha la sua riga da 21.
     */
    private static final float REF = 260f, ICON_X = 15, ICON_Y = 6, ICON_SIDE = 28, ICON_IN = 18,
            NAME_X = 52, NAME_Y = 10, NAME_SIZE = 17, TIME_X = 196, TIME_Y = 8, TIME_SIZE = 17,
            FROM_X = 10, FROM_Y = 36, FROM_SIZE = 18, FROM_W = 235,
            BODY_X = 8, BODY_Y = 64, BODY_SIZE = 16, BODY_LINE = 24, BODY_W = 240,
            EMPTY_SIZE = 20, DOT_CX = 125, DOT_CY = 247, DOT_R = 5, DOT_STEP = 20;
    private static final int BODY_LINES = 6;   // 05/12 l'utente: font più grande (versione B), testo fino a y 208, 34 px sopra i puntini
    private static final long REFRESH_MS = 60_000;

    private final Paint dotP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint nameP = new TextPaint(Paint.ANTI_ALIAS_FLAG), timeP = new TextPaint(Paint.ANTI_ALIAS_FLAG),
            fromP = new TextPaint(Paint.ANTI_ALIAS_FLAG), bodyP = new TextPaint(Paint.ANTI_ALIAS_FLAG),
            emptyP = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Drawable[] icons = new Drawable[3];
    private final java.text.SimpleDateFormat hm = new java.text.SimpleDateFormat("HH:mm", L.locale());
    private final Runnable refresher = this::refresh;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            refresh();
            postDelayed(this, REFRESH_MS);
        }
    };

    private int app = -1, pos, total, rank;
    private String name = "", time = "", empty = "";
    /** mittente già accorciato con «…» alla larghezza della pagina */
    private CharSequence from = "";
    private StaticLayout body;
    /** messaggio mostrato ora (null se la pagina è vuota): serve al tasto centrale che lo segna come letto */
    private MsgProbe.Msg shownMsg;
    private float k = 1f;

    public ClusterPageMsg(Context c) {
        super(c);
        nameP.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        nameP.setColor(WHITE);
        timeP.setColor(DIM);
                fromP.setTypeface(Typeface.DEFAULT_BOLD);
        fromP.setColor(WHITE);
        bodyP.setColor(BODY);
        emptyP.setColor(DIM);
        emptyP.setTextAlign(Paint.Align.CENTER);
        for (int i = 0; i < 3; i++) {
            icons[i] = c.getDrawable(ICONS[i]).mutate();
            icons[i].setTint(WHITE);
        }
        setBackgroundColor(BG);   // copre la pagina MG che resta sotto
    }

    /** posizione fra tutte le pagine (da 0), per i puntini */
    public void show(int pos, int total, int rank) {
        this.pos = pos;
        this.total = total;
        this.rank = rank;   // 0 = il più recente, 1 = il secondo, 2 = il terzo
        refresh();
    }

    /** il messaggio di questa pagina, o null */
    public MsgProbe.Msg message() {
        return shownMsg;
    }

    /** rilegge l'ultimo messaggio e prepara le scritte (thread principale) */
    public void refresh() {
        int best = -1;
        MsgProbe.Msg m = null;
        // i messaggi di tutte le app, dal più recente: la pagina mostra quello di posizione «rank»
        java.util.List<MsgProbe.Msg> list = new java.util.ArrayList<>();
        java.util.List<Integer> apps = new java.util.ArrayList<>();
        for (int i = 0; i < 3; i++) {
            for (MsgProbe.Msg x : MsgProbe.messages(i)) {
                int at = 0;
                while (at < list.size() && list.get(at).time >= x.time) at++;
                list.add(at, x);
                apps.add(at, i);
            }
        }
        if (rank < list.size()) {
            m = list.get(rank);
            best = apps.get(rank);
        }
        app = best;
        shownMsg = m;
        empty = L.it() ? "Nessun messaggio" : "No messages";
        if (m == null) {
            body = null;
        } else {
            name = NAMES[best];
            time = m.time > 0 ? hm.format(new java.util.Date(m.time)) : "";
            // prima delle misure niente impaginazione: la ripete onSizeChanged
            boolean sized = getWidth() > 0;
            from = sized ? TextUtils.ellipsize(m.from, fromP, FROM_W * k, TextUtils.TruncateAt.END) : "";
            body = sized ? bodyLayout(m.body) : null;
        }
        invalidate();
    }

    private StaticLayout bodyLayout(String text) {
        int w = Math.round(BODY_W * k);
        float spacing = BODY_LINE * k - bodyP.getFontMetricsInt(null);
        return StaticLayout.Builder.obtain(text, 0, text.length(), bodyP, w)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(spacing, 1f)
                .setIncludePad(false)
                .setMaxLines(BODY_LINES)
                .setEllipsize(TextUtils.TruncateAt.END)
                .build();
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        k = Math.min(w, h) / REF;
        nameP.setTextSize(NAME_SIZE * k);
        timeP.setTextSize(TIME_SIZE * k);
        fromP.setTextSize(FROM_SIZE * k);
        bodyP.setTextSize(BODY_SIZE * k);
        emptyP.setTextSize(EMPTY_SIZE * k);
        int side = Math.round(ICON_IN * k), off = Math.round((ICON_SIDE - ICON_IN) / 2f * k);
        int ix = Math.round(ICON_X * k) + off, iy = Math.round(ICON_Y * k) + off;
        for (Drawable d : icons) d.setBounds(ix, iy, ix + side, iy + side);
        refresh();   // ripete l'impaginazione del testo con la misura vera
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        MsgProbe.setPageListener(refresher);
        postDelayed(tick, REFRESH_MS);
    }

    @Override
    protected void onDetachedFromWindow() {
        MsgProbe.setPageListener(null);
        removeCallbacks(tick);
        super.onDetachedFromWindow();
    }

    /** riga di base di una scritta messa in una riga alta 1,3 × la grandezza, con l'angolo in alto a sinistra a {@code top} */
    private float lineBase(float top, float size, TextPaint p) {
        float lh = Math.round(size * 1.3f) * k;
        return top * k + (lh - (p.descent() - p.ascent())) / 2f - p.ascent();
    }

    @Override
    protected void onDraw(Canvas c) {
        float mid = getWidth() / 2f;
        int dotColor = EMPTY_DOT;
        if (app < 0) {
            c.drawText(empty, mid, (REF / 2 - 10) * k, emptyP);
        } else {
            dotColor = COLORS[app];
            dotP.setColor(dotColor);
            c.drawCircle((ICON_X + ICON_SIDE / 2) * k, (ICON_Y + ICON_SIDE / 2) * k, ICON_SIDE / 2 * k, dotP);
            icons[app].draw(c);
            c.drawText(name, NAME_X * k, lineBase(NAME_Y, NAME_SIZE, nameP), nameP);
            c.drawText(time, TIME_X * k, lineBase(TIME_Y, TIME_SIZE, timeP), timeP);
            c.drawText(from, 0, from.length(), FROM_X * k, lineBase(FROM_Y, FROM_SIZE, fromP), fromP);
            if (body != null) {
                c.save();
                c.translate(BODY_X * k, BODY_Y * k);
                body.draw(c);
                c.restore();
            }
        }
        float x0 = DOT_CX * k - (total - 1) * DOT_STEP * k / 2f;
        for (int i = 0; i < total; i++) {
            dotP.setColor(i == pos ? dotColor : DOT_OFF);
            c.drawCircle(x0 + i * DOT_STEP * k, DOT_CY * k, DOT_R * k, dotP);
        }
    }
}

package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.mg4.launcher.L;
import com.mg4.launcher.R;
import com.mg4.launcher.svc.Diag;
import com.mg4.launcher.svc.EnergyMonitor;
import com.mg4.launcher.svc.KmReminder;
import com.mg4.launcher.svc.Reminders;
import com.mg4.launcher.svc.Tagliando;
import com.mg4.launcher.svc.VehicleClient;

/**
 * Avviso dei promemoria (27/11/2026, chat B): mentre il launcher è davanti ({@link #start} in {@code onResume},
 * {@link #stop} in {@code onPause}) controlla ogni 30 s se un promemoria ({@link Reminders}) è arrivato alla sua ora e
 * lo mostra in un riquadro al centro con il solo «OK» (l'utente 27/11 23:57: niente rinvii).
 * <p>Non compare sopra Android Auto, CarPlay o altre app (il launcher è in pausa e il controllo è fermo), né sopra la
 * retrocamera: serve la finestra del launcher con il fuoco e la marcia diversa da R. Aspetta il ritorno nel launcher.
 * Se il riquadro sparisce senza risposta (es. la home si ricostruisce al cambio giorno/notte) ricompare al giro dopo.
 */
public final class ReminderPopup {
    private ReminderPopup() {}

    private static final long FIRST_CHECK_MS = 3_000, CHECK_EVERY_MS = 30_000;
    private static final int GEAR_R = 2;   // VehicleClient: 1 = P, 2 = R, 3 = N, 4 = D
    private static final String TAG = "mg4-promemoria";
    private static final int SOFT = 0xFFB9CDEB, WHITE = 0xFFFFFFFF, ON = 0xFF6EDCFF, ON_TEXT = 0xFF06223A, CHIP = 0x24FFFFFF;
    private static final int SCRIM = 0xB3000000, PANEL = 0xFF0E1A2C, PANEL_LINE = 0x40FFFFFF;

    /** schermata del launcher su cui si controlla; null quando il launcher non è davanti */
    private static FrameLayout host;
    /** ultimo motivo per cui l'avviso aspetta (scritto nel log solo quando cambia) */
    private static String lastWait = "";
    private static final Runnable TICK = ReminderPopup::tick;

    // 28/11 (l'utente): tagliando scaduto = avviso con suono; «OK» lo zittisce fino al prossimo avvio del launcher,
    // «Non mostrare più» fino al prossimo tagliando salvato (Tagliando.muteAlert)
    // 11/12 (l'utente): promemoria a km delle gomme: «Più tardi» lo zittisce fino al prossimo avvio, «Fatto» riparte dai km di oggi
    private static boolean kmAnswered;
    private static boolean serviceAnswered;
    private static Tagliando serviceData;
    // 28/11 (l'utente): al posto del doppio bip il jingle «Campanella» (app/assets/tagliando, creato da
    // tools/jingle-tagliando/genera.py), 3 volte, una ogni 5 s; se il file non si carica resta il bip di sistema
    private static final String JINGLE = "tagliando/campanella.wav";
    private static final int MAX_BEEPS = 3;
    private static final long BEEP_EVERY_MS = 5_000;
    private static android.media.SoundPool pool;
    private static int jingleId;
    private static android.media.ToneGenerator tone;
    private static int beeps;
    private static final Runnable BEEP = ReminderPopup::beep;

    /** il launcher è davanti: primo controllo dopo 3 s, poi ogni 30 s */
    public static void start(FrameLayout root) {
        stop();
        if (root == null) return;
        host = root;
        root.postDelayed(TICK, FIRST_CHECK_MS);
    }

    /** il launcher va dietro o si chiude: il controllo si ferma (il riquadro già aperto resta lì) */
    public static void stop() {
        FrameLayout h = host;
        host = null;
        if (h != null) h.removeCallbacks(TICK);
        stopBeep();   // niente suono con un'altra app davanti
    }

    private static void tick() {
        FrameLayout root = host;
        if (root == null) return;
        try {
            check(root);
        } catch (RuntimeException e) {
            Diag.put("promemoria.errore", Diag.trace(e));
        }
        if (host == root) root.postDelayed(TICK, CHECK_EVERY_MS);
    }

    private static void check(FrameLayout root) {
        if (root.findViewWithTag(TAG) != null) return;   // già aperto
        Reminders data = Reminders.get(root.getContext());
        Reminders.Entry e = data.firstDue(System.currentTimeMillis());
        Tagliando service = null;
        if (!serviceAnswered) {
            if (serviceData == null) serviceData = new Tagliando(root.getContext());   // storico in cache, riletto se cambia
            Tagliando t = serviceData;
            if (t.homeLevel() == Tagliando.LEVEL_DUE && !t.alertMuted()) service = t;
        }
        boolean km = !kmAnswered && KmReminder.get(root.getContext()).due(EnergyMonitor.odometerKm());
        if (e == null && service == null && !km) return;
        String wait = null;
        if (!root.isAttachedToWindow() || !root.hasWindowFocus()) wait = "launcher senza fuoco (altra finestra davanti)";
        else {
            VehicleClient vc = VehicleClient.instance;
            VehicleClient.State s = vc == null ? null : vc.last();
            if (s != null && s.connected && s.gear == GEAR_R) wait = "retromarcia";
        }
        if (wait != null) {
            if (!wait.equals(lastWait)) Diag.put("promemoria.attesa", wait);
            lastWait = wait;
            return;
        }
        lastWait = "";
        if (service != null) showService(root, service);
        else if (e != null) show(root, data, e);
        else showKm(root, KmReminder.get(root.getContext()));
    }

    /** tagliando scaduto: avviso con suono, «Non mostrare più» e «OK» */
    private static void showService(FrameLayout root, Tagliando t) {
        Context c = root.getContext();
        Diag.put("tagliando.avvisoSonoro", "mostrato · " + t.shortText());
        FrameLayout veil = new FrameLayout(c);
        veil.setTag(TAG);
        veil.setBackgroundColor(SCRIM);
        veil.setClickable(true);
        LinearLayout card = card(c);
        TextView label = Ui.text(c, L.s(R.string.svc_due_title), 17, 0xFFFF5252, MyCarScreen.semi(c));
        label.setLetterSpacing(0.2f);
        card.addView(label);
        card.addView(Ui.text(c, L.s(R.string.svc_due_text), 30, WHITE, Ui.MEDIUM), Ui.margins(Ui.lp(-1, -2), 0, Ui.dp(c, 12), 0, 0));
        TextView sum = Ui.text(c, t.summary(), 20, SOFT, Ui.REGULAR);
        sum.setMaxLines(2);
        card.addView(sum, Ui.margins(Ui.lp(-1, -2), 0, Ui.dp(c, 10), 0, 0));
        LinearLayout bar = Ui.row(c);
        bar.setGravity(Gravity.END);
        card.addView(bar, Ui.margins(Ui.lp(-1, -2), 0, Ui.dp(c, 28), 0, 0));
        addButton(c, bar, veil, L.s(R.string.svc_never), false, () -> {
            serviceAnswered = true;
            stopBeep();
            t.muteAlert();
        });
        addButton(c, bar, veil, L.s(R.string.rem_ok), true, () -> {
            serviceAnswered = true;   // fino al prossimo avvio del launcher
            stopBeep();
            Diag.put("tagliando.avvisoSonoro", "OK");
        });
        // se il riquadro sparisce senza risposta (home ricostruita) il suono si ferma e l'avviso torna al giro dopo
        veil.addOnAttachStateChangeListener(new android.view.View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(android.view.View v) {}
            @Override public void onViewDetachedFromWindow(android.view.View v) { stopBeep(); }
        });
        veil.addView(card, new FrameLayout.LayoutParams(Ui.dp(c, 980), -2, Gravity.CENTER));
        root.addView(veil, new FrameLayout.LayoutParams(-1, -1));
        startBeep();
    }

    /** inversione gomme (o altro intervallo a km) scaduta: «Più tardi» e «Fatto» */
    private static void showKm(FrameLayout root, KmReminder k) {
        Context c = root.getContext();
        int odo = EnergyMonitor.odometerKm();
        Diag.put("promemoria.km", "avviso mostrato · scadenza " + k.dueKm() + " km, odometro " + odo);
        FrameLayout veil = new FrameLayout(c);
        veil.setTag(TAG);
        veil.setBackgroundColor(SCRIM);
        veil.setClickable(true);
        LinearLayout card = card(c);
        TextView label = Ui.text(c, L.s(R.string.rem_popup_title) + " · " + L.s(R.string.rem_kind_tyres), 17, SOFT, MyCarScreen.semi(c));
        label.setLetterSpacing(0.2f);
        card.addView(label);
        TextView text = Ui.text(c, L.s(R.string.rem_km_popup), 30, WHITE, Ui.MEDIUM);
        text.setMaxLines(3);
        text.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(text, Ui.margins(Ui.lp(-1, -2), 0, Ui.dp(c, 12), 0, 0));
        TextView sum = Ui.text(c, L.f(R.string.rem_km_popup_when, Tagliando.km(k.interval()), Tagliando.km(k.dueKm())), 20, SOFT, Ui.REGULAR);
        sum.setMaxLines(2);
        card.addView(sum, Ui.margins(Ui.lp(-1, -2), 0, Ui.dp(c, 10), 0, 0));
        LinearLayout bar = Ui.row(c);
        bar.setGravity(Gravity.END);
        card.addView(bar, Ui.margins(Ui.lp(-1, -2), 0, Ui.dp(c, 28), 0, 0));
        addButton(c, bar, veil, L.s(R.string.rem_km_later), false, () -> {
            kmAnswered = true;   // fino al prossimo avvio del launcher
            Diag.put("promemoria.km", "Più tardi");
        });
        addButton(c, bar, veil, L.s(R.string.rem_km_done), true, () -> k.done(EnergyMonitor.odometerKm()));
        veil.addView(card, new FrameLayout.LayoutParams(Ui.dp(c, 980), -2, Gravity.CENTER));
        root.addView(veil, new FrameLayout.LayoutParams(-1, -1));
    }

    private static LinearLayout card(Context c) {
        LinearLayout card = Ui.column(c);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(Ui.dp(c, 30));
        bg.setColor(PANEL);
        bg.setStroke(Math.max(1, Ui.dp(c, 1)), PANEL_LINE);
        card.setBackground(bg);
        card.setPadding(Ui.dp(c, 40), Ui.dp(c, 34), Ui.dp(c, 40), Ui.dp(c, 30));
        card.setClickable(true);
        return card;
    }

    private static void startBeep() {
        stopBeep();
        beeps = 0;
        FrameLayout h = host;
        if (h == null) return;
        android.media.AudioAttributes aa = new android.media.AudioAttributes.Builder()
                .setUsage(android.media.AudioAttributes.USAGE_NOTIFICATION)   // stesso canale del bip di prima
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build();
        android.media.SoundPool sp = new android.media.SoundPool.Builder().setMaxStreams(1).setAudioAttributes(aa).build();
        pool = sp;
        sp.setOnLoadCompleteListener((p, id, status) -> {
            if (p != pool) return;   // avviso già chiuso
            if (status == 0) {
                FrameLayout hh = host;
                if (hh != null) hh.post(BEEP);
            } else {
                Diag.put("tagliando.avvisoSonoro", "jingle non caricato (stato " + status + "): bip di sistema");
                useTone();
            }
        });
        int id = 0;
        try (android.content.res.AssetFileDescriptor fd = h.getContext().getAssets().openFd(JINGLE)) {
            id = sp.load(fd, 1);
        } catch (java.io.IOException | RuntimeException e) {
            Diag.put("tagliando.avvisoSonoro", "jingle non aperto: " + e.getClass().getSimpleName() + ": bip di sistema");
        }
        jingleId = id;
        if (id == 0) useTone();
    }

    /** riserva: il doppio bip di sistema di prima, se il jingle non si carica */
    private static void useTone() {
        android.media.SoundPool sp = pool;
        pool = null;
        jingleId = 0;
        if (sp != null) sp.release();
        try {
            tone = new android.media.ToneGenerator(android.media.AudioManager.STREAM_NOTIFICATION, 80);
        } catch (RuntimeException e) {
            Diag.put("tagliando.avvisoSonoro", "suono non disponibile: " + e.getClass().getSimpleName());
            tone = null;
            return;
        }
        FrameLayout h = host;
        if (h != null) h.post(BEEP);
    }

    private static void beep() {
        FrameLayout h = host;
        android.media.SoundPool sp = pool;
        android.media.ToneGenerator tg = tone;
        if (h == null || (sp == null && tg == null)) return;
        if (sp != null) {
            int stream = sp.play(jingleId, 0.8f, 0.8f, 1, 0, 1f);
            if (beeps == 0) Diag.put("tagliando.avvisoSonoro", stream == 0 ? "jingle NON suonato" : "jingle suonato");
        } else {
            tg.startTone(android.media.ToneGenerator.TONE_PROP_BEEP2, 500);
        }
        if (++beeps < MAX_BEEPS) h.postDelayed(BEEP, BEEP_EVERY_MS);
    }

    /** ferma il suono e libera il lettore (chiamato a ogni risposta, in stop() e prima di un nuovo avviso) */
    private static void stopBeep() {
        FrameLayout h = host;
        if (h != null) h.removeCallbacks(BEEP);
        android.media.SoundPool sp = pool;
        pool = null;
        jingleId = 0;
        if (sp != null) sp.release();
        android.media.ToneGenerator tg = tone;
        tone = null;
        if (tg != null) tg.release();
    }

    private static void show(FrameLayout root, Reminders data, Reminders.Entry e) {
        Context c = root.getContext();
        Diag.put("promemoria.avviso", "mostrato " + e.kind + " " + Tagliando.dateShort(e.date) + " " + e.timeText() + (e.yearly ? " ogni anno" : ""));
        FrameLayout veil = new FrameLayout(c);
        veil.setTag(TAG);
        veil.setBackgroundColor(SCRIM);
        veil.setClickable(true);   // i tocchi non passano alla schermata sotto; si chiude solo con un pulsante

        LinearLayout card = Ui.column(c);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(Ui.dp(c, 30));
        bg.setColor(PANEL);
        bg.setStroke(Math.max(1, Ui.dp(c, 1)), PANEL_LINE);
        card.setBackground(bg);
        card.setPadding(Ui.dp(c, 40), Ui.dp(c, 34), Ui.dp(c, 40), Ui.dp(c, 30));
        card.setClickable(true);

        String kindName = L.s(Reminders.KIND_SERVICE.equals(e.kind) ? R.string.rem_kind_service : R.string.rem_kind_tyres);
        TextView label = Ui.text(c, L.s(R.string.rem_popup_title) + " · " + kindName, 17, SOFT, MyCarScreen.semi(c));
        label.setLetterSpacing(0.2f);
        card.addView(label);
        String body = e.text.isEmpty() ? ReminderEditor.defaultText(e.kind) : e.text;
        TextView text = Ui.text(c, body, 30, WHITE, Ui.MEDIUM);
        text.setMaxLines(3);
        text.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(text, Ui.margins(Ui.lp(-1, -2), 0, Ui.dp(c, 12), 0, 0));
        String when = L.f(R.string.rem_popup_when, Tagliando.dateText(e.date), e.timeText());
        if (e.yearly) when += " · " + L.s(R.string.rem_yearly).toLowerCase();
        card.addView(Ui.oneLine(Ui.text(c, when, 20, SOFT, Ui.REGULAR)), Ui.margins(Ui.lp(-1, -2), 0, Ui.dp(c, 10), 0, 0));

        LinearLayout bar = Ui.row(c);
        bar.setGravity(Gravity.END);
        card.addView(bar, Ui.margins(Ui.lp(-1, -2), 0, Ui.dp(c, 28), 0, 0));
        final long id = e.id;
        // 27/11 23:57 (l'utente): solo «OK», niente rinvii
        addButton(c, bar, veil, L.s(R.string.rem_ok), true, () -> data.done(id, System.currentTimeMillis()));

        veil.addView(card, new FrameLayout.LayoutParams(Ui.dp(c, 980), -2, Gravity.CENTER));
        root.addView(veil, new FrameLayout.LayoutParams(-1, -1));
    }

    private static void addButton(Context c, LinearLayout bar, FrameLayout veil, String s, boolean accent, Runnable then) {
        TextView b = Ui.oneLine(Ui.text(c, s, 21, accent ? ON_TEXT : WHITE, Ui.MEDIUM));
        b.setGravity(Gravity.CENTER);
        b.setPadding(Ui.dp(c, 30), 0, Ui.dp(c, 30), 0);
        b.setBackground(Ui.round(accent ? ON : CHIP, Ui.dp(c, 30)));
        b.setClickable(true);
        b.setOnClickListener(v -> {
            ViewGroup parent = (ViewGroup) veil.getParent();
            if (parent != null) parent.removeView(veil);
            then.run();
            // se c'è un altro promemoria scaduto compare subito dopo, non tra 30 s
            FrameLayout h = host;
            if (h != null) {
                h.removeCallbacks(TICK);
                h.postDelayed(TICK, 1_500);
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, Ui.dp(c, 60));
        if (bar.getChildCount() > 0) lp.leftMargin = Ui.dp(c, 12);
        bar.addView(b, lp);
    }
}

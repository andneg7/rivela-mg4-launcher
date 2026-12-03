package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.mg4.launcher.L;
import com.mg4.launcher.R;
import com.mg4.launcher.svc.Diag;
import com.mg4.launcher.svc.DataUsage;

import java.util.Calendar;

/**
 * Impostazioni › Bluetooth e rete › «Dati usati» (chat N, 26/11/2026; idea dalla schermata di MG4Dash, codice nostro).
 * Pagina 1328 × 510 senza scorrimento:
 * riga delle scelte (4G dell'auto | Wi-Fi · Ultimi 30 giorni | Questo mese · avviso), poi a sinistra il totale con la
 * barra dell'avviso e il grafico giorno per giorno, a destra le app che hanno usato più dati.
 * I numeri arrivano da {@link DataUsage} (letti fuori dal thread principale).
 *
 * 26/11/2026 (l'utente: «153 MB non è coerente con la SIM, che segna 9 MB»): per il 4G il numero grande è il piano dati
 * MG, cioè lo stesso contatore di Wi-Fi e rete › «SIM dell'auto» (server MG, NetPriority.planUsed, in MB). Le
 * statistiche di Android sulla rete tbox0 contano anche il traffico dei servizi di sistema (uid 1000: 144 MB su 153
 * nel log del 26/11) che passa dalla T-Box ma non pesa sul piano (dal log: piano 4 → 10 MB dal 12 al 26/11, ~0,4 MB
 * al giorno, mentre tbox0 conta ~5 MB al giorno). Il grafico e le app restano come «traffico sulla T-Box».
 * Se il piano non si legge, resta il conto di Android come prima.
 */
final class DataUsagePage extends LinearLayout {

    /** Pezzi grafici delle impostazioni (vetro, testi, scelte) che seguono il giorno/notte. */
    interface Kit {
        Drawable card();

        TextView text(String s, float size, boolean sub, Typeface tf);

        View seg(String[] names, int sel, java.util.function.IntConsumer l);

        TextView button(String s, View.OnClickListener l);
    }

    /** scelte dell'avviso in GB (0 = nessuno), si cambiano toccando il tasto */
    private static final int[] WARN_GB = {0, 1, 2, 5, 10, 20, 50};
    /** 03/12/2026: 5 righe alte 42 (prima 6 da 46) per far posto alla scelta Oggi | Ieri | Dal … */
    private static final int APP_ROWS = 5;
    private static final int BLUE = 0xFF4F8BFF, ORANGE = 0xFFFFA53C, RED = 0xFFFF5A5A;
    /** rete mostrata: resta tra le aperture */
    static int net = DataUsage.NET_4G;
    /** periodo della lista per app (03/12/2026): oggi, ieri o dall'inizio del periodo scelto sopra; resta tra le aperture */
    static final int APPS_TODAY = 0, APPS_YESTERDAY = 1, APPS_SINCE = 2;
    static int appPeriod = APPS_SINCE;
    /** il piano MG si richiede al server al massimo ogni 10 minuti */
    private static final long PLAN_MAX_AGE = 10 * 60_000L;

    private final Kit kit;
    private final Prefs prefs;
    private final Runnable rebuild;
    private volatile boolean alive;

    private TextView total, today, rx, tx, warnText, chartMax;
    private Meter meter;
    private Bars bars;
    private LinearLayout apps;
    private TextView totalLabel, appTotal;
    /** consumo per app di oggi e di ieri (null finché non è letto) */
    private DataUsage.Days days;
    /** consenso alla VPN già dato quando la pagina è stata costruita (si ricontrolla al ritorno della finestra) */
    private boolean consentSeen;
    /** ultima lettura delle statistiche (per ridisegnare quando arriva il piano MG) */
    private DataUsage.Result last;

    DataUsagePage(Context c, Kit kit, Prefs prefs, Runnable rebuild) {
        super(c);
        this.kit = kit;
        this.prefs = prefs;
        this.rebuild = rebuild;
        setOrientation(VERTICAL);
        build(c);
    }

    private int dp(float v) {
        return Ui.dp(getContext(), v);
    }

    private void build(Context c) {
        boolean m = prefs.dataPeriod() == 1;
        // --- riga delle scelte (alta 72: le pillole sono 62 + 5 sopra e sotto) ---
        LinearLayout top = Ui.row(c);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(kit.seg(new String[]{L.s(R.string.data_net_4g), "Wi-Fi"}, net, i -> {
            net = i;
            rebuild.run();
        }));
        top.addView(kit.seg(new String[]{L.s(R.string.data_last30), L.s(R.string.data_month)}, m ? 1 : 0, i -> {
            prefs.setDataPeriod(i);
            rebuild.run();
        }), Ui.margins(new LinearLayout.LayoutParams(-2, -2), dp(20), 0, 0, 0));
        top.addView(new View(c), Ui.lpWeight(0, 1, 1));
        if (net == DataUsage.NET_4G) {
            // 03/12/2026: blocco del 4G per le app scelte (svc/AppNetBlock), spento di serie
            consentSeen = com.mg4.launcher.svc.AppNetBlock.consentIntent(c) == null;
            boolean on = com.mg4.launcher.svc.AppNetBlock.enabled(c);
            boolean noDialog = on && !consentSeen && com.mg4.launcher.svc.AppNetBlock.dialogMissing(c,
                    com.mg4.launcher.svc.AppNetBlock.consentIntent(c));
            String bt = !on ? L.s(R.string.net_block_off) : noDialog ? L.s(R.string.net_block_nodialog)
                    : !consentSeen ? L.s(R.string.net_block_consent)
                    : L.f(R.string.net_block_on, com.mg4.launcher.svc.AppNetBlock.apps(c).size());
            TextView blk = kit.button(bt, v -> toggleBlock());
            if (on) blk.setTextColor(ORANGE);
            top.addView(blk, Ui.margins(Ui.lp(-2, dp(62)), 0, 0, dp(16), 0));
            int gb = prefs.dataWarnGb();
            TextView w = kit.button(gb > 0 ? L.f(R.string.data_warn_at, gb + " GB") : L.s(R.string.data_warn_off), v -> {
                int k = 0;
                for (int i = 0; i < WARN_GB.length; i++) if (WARN_GB[i] == prefs.dataWarnGb()) k = i;
                prefs.setDataWarnGb(WARN_GB[(k + 1) % WARN_GB.length]);
                rebuild.run();
            });
            top.addView(w, Ui.lp(-2, dp(62)));
        }
        addView(top, new LayoutParams(-1, dp(72)));

        LinearLayout two = Ui.row(c);
        addView(two, Ui.margins(Ui.lpWeight(-1, 0, 1), 0, dp(14), 0, 0));
        LinearLayout left = Ui.column(c);
        two.addView(left, new LayoutParams(dp(700), -1));

        // --- totale del periodo ---
        LinearLayout card = Ui.column(c);
        card.setBackground(kit.card());
        card.setPadding(dp(22), dp(18), dp(22), dp(18));
        LinearLayout l1 = Ui.row(c);
        l1.setGravity(Gravity.CENTER_VERTICAL);
        String netName = net == DataUsage.NET_4G ? L.s(R.string.data_net_4g) : "Wi-Fi";
        totalLabel = label((m ? L.s(R.string.data_month) : L.s(R.string.data_last30)) + " · " + netName);
        l1.addView(totalLabel, Ui.lpWeight(0, -2, 1));
        today = kit.text("", 18, true, Ui.REGULAR);
        l1.addView(today);
        card.addView(l1, new LayoutParams(-1, -2));
        LinearLayout l2 = Ui.row(c);
        l2.setGravity(Gravity.BOTTOM);
        total = Ui.oneLine(kit.text(L.s(R.string.data_loading), 60, false, Ui.MEDIUM));
        l2.addView(total, Ui.lp(-2, -2));
        LinearLayout rt = Ui.column(c);
        rx = kit.text("", 18, true, Ui.REGULAR);
        tx = kit.text("", 18, true, Ui.REGULAR);
        rt.addView(rx);
        rt.addView(tx, Ui.margins(new LayoutParams(-2, -2), 0, dp(4), 0, 0));
        l2.addView(rt, Ui.margins(new LayoutParams(-2, -2), dp(24), 0, 0, dp(6)));
        card.addView(l2, Ui.margins(new LayoutParams(-1, -2), 0, dp(6), 0, 0));
        if (net == DataUsage.NET_4G && prefs.dataWarnGb() > 0) {
            meter = new Meter(c);
            card.addView(meter, Ui.margins(new LayoutParams(-1, dp(10)), 0, dp(12), 0, 0));
            // senza la tinta giorno/notte: diventa rossa quando si supera l'avviso
            warnText = Ui.text(c, "", 16, 0xD9FFFFFF, Ui.REGULAR);
            card.addView(Ui.oneLine(warnText), Ui.margins(new LayoutParams(-1, -2), 0, dp(6), 0, 0));
        }
        // 03/12/2026: il piano MG non si muove durante il giorno, lo dice una frase fissa
        if (net == DataUsage.NET_4G) {
            card.addView(Ui.oneLine(kit.text(L.s(R.string.data_plan_night), 16, true, Ui.REGULAR)),
                    Ui.margins(new LayoutParams(-1, -2), 0, dp(6), 0, 0));
        }
        left.addView(card, new LayoutParams(-1, -2));

        // --- grafico giorno per giorno ---
        LinearLayout ch = Ui.column(c);
        ch.setBackground(kit.card());
        ch.setPadding(dp(22), dp(16), dp(22), dp(14));
        LinearLayout ct = Ui.row(c);
        ct.addView(label(net == DataUsage.NET_4G ? L.s(R.string.data_tbox_per_day) : L.s(R.string.data_per_day)), Ui.lpWeight(0, -2, 1));
        chartMax = kit.text("", 15, true, Ui.REGULAR);
        ct.addView(chartMax);
        ch.addView(ct, new LayoutParams(-1, -2));
        bars = new Bars(c);
        ch.addView(bars, Ui.margins(Ui.lpWeight(-1, 0, 1), 0, dp(8), 0, 0));
        left.addView(ch, Ui.margins(Ui.lpWeight(-1, 0, 1), 0, dp(12), 0, 0));

        // --- per app ---
        LinearLayout ap = Ui.column(c);
        ap.setBackground(kit.card());
        ap.setPadding(dp(22), dp(18), dp(22), dp(14));
        // 03/12/2026: scelta Oggi | Ieri | Dal … (inizio del mese o dei 30 giorni, es. «Dal 1 dic») e totale a destra
        String since = L.f(R.string.data_since, new java.text.SimpleDateFormat("d MMM", L.locale())
                .format(new java.util.Date(m ? DataUsage.monthStart() : DataUsage.midnight(29))));
        since = since.substring(0, 1).toUpperCase(L.locale()) + since.substring(1);
        ap.addView(kit.seg(new String[]{L.s(R.string.data_apps_today), L.s(R.string.data_apps_yesterday), since}, appPeriod, i -> {
            appPeriod = i;
            rebuild.run();
        }), new LayoutParams(-2, -2));
        // titolo con il totale del periodo a destra (stessa misura dei MB delle app)
        LinearLayout at = Ui.row(c);
        at.setGravity(Gravity.CENTER_VERTICAL);
        at.addView(label(net == DataUsage.NET_4G ? L.s(R.string.data_tbox_per_app) : L.s(R.string.data_per_app)), Ui.lpWeight(0, -2, 1));
        appTotal = Ui.oneLine(kit.text("", 19, false, Ui.MEDIUM));
        at.addView(appTotal, Ui.margins(Ui.lp(-2, -2), dp(16), 0, 0, 0));
        ap.addView(at, Ui.margins(new LayoutParams(-1, -2), 0, dp(6), 0, 0));
        apps = Ui.column(c);
        ap.addView(apps, Ui.margins(new LayoutParams(-1, -2), 0, dp(8), 0, 0));
        two.addView(ap, Ui.margins(Ui.lpWeight(0, -1, 1), dp(24), 0, 0, 0));
    }

    /**
     * Tasto «Blocco 4G»: spento → acceso (e finestra di consenso di Android la prima volta); acceso senza consenso →
     * riapre la finestra; acceso → spento.
     */
    private void toggleBlock() {
        Context c = getContext();
        boolean on = com.mg4.launcher.svc.AppNetBlock.enabled(c);
        android.content.Intent ask = com.mg4.launcher.svc.AppNetBlock.consentIntent(c);
        if (on && ask == null) {
            com.mg4.launcher.svc.AppNetBlock.setEnabled(c, false);
        } else {
            if (!on) com.mg4.launcher.svc.AppNetBlock.setEnabled(c, true);
            if (ask != null && com.mg4.launcher.svc.AppNetBlock.dialogMissing(c, ask)) {
                // la radio non ha la finestra di consenso: si prova senza finestra, altrimenti si dice a schermo perché
                if (com.mg4.launcher.svc.AppNetBlock.tryGrantConsent(c)) {
                    Diag.put("bloccoRete.consenso", "dato senza finestra");
                    com.mg4.launcher.svc.AppNetBlock.changed();
                } else {
                    Diag.put("bloccoRete.consenso", "finestra assente su questa radio");
                    android.widget.Toast.makeText(c, L.s(R.string.net_block_nodialog_msg), android.widget.Toast.LENGTH_LONG).show();
                }
            } else if (ask != null) {
                try {
                    c.startActivity(ask.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
                    Diag.put("bloccoRete.consenso", "finestra di Android aperta");
                } catch (Throwable e) {
                    Diag.put("bloccoRete.consenso", "finestra non apribile: " + e);
                }
            }
        }
        rebuild.run();
    }

    /** al ritorno dalla finestra del consenso: se è cambiato, si ridisegna e il blocco si riattiva */
    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus || net != DataUsage.NET_4G) return;
        boolean now = com.mg4.launcher.svc.AppNetBlock.consentIntent(getContext()) == null;
        if (now != consentSeen) {
            Diag.put("bloccoRete.consenso", now ? "dato" : "non dato");
            com.mg4.launcher.svc.AppNetBlock.changed();
            rebuild.run();
        }
    }

    private TextView label(String s) {
        TextView tv = kit.text(s.toUpperCase(L.locale()), 15, true, Ui.MEDIUM);
        tv.setLetterSpacing(1.4f / 15f);
        return Ui.oneLine(tv);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        alive = true;
        final Context app = getContext().getApplicationContext();
        final int n = net;
        final long from = prefs.dataPeriod() == 1 ? DataUsage.monthStart() : DataUsage.midnight(29);
        Thread th = new Thread(() -> {
            DataUsage.Result r;
            try {
                r = DataUsage.load(app, n, from);
            } catch (Throwable e) {
                Diag.put("dati.lettura", "errore: " + e);
                r = null;
            }
            DataUsage.Days d = null;
            try {
                d = DataUsage.loadDays(app, n);
            } catch (Throwable e) {
                Diag.put("dati.oggiIeri", "errore: " + e);
            }
            final DataUsage.Result res = r;
            final DataUsage.Days dd = d;
            post(() -> {
                if (!alive) return;
                days = dd;
                show(res);
            });
        }, "dati-usati");
        th.setDaemon(true);
        th.start();
        // piano dati MG: se manca o è vecchio lo si richiede al server (risposta in qualche secondo, fino a 60 s)
        if (n == DataUsage.NET_4G && (!planOk() || System.currentTimeMillis() - com.mg4.launcher.svc.NetPriority.planAt > PLAN_MAX_AGE)) {
            com.mg4.launcher.svc.NetPriority.refreshPlan(app, () -> {
                if (alive && last != null) show(last);
            });
        }
    }

    /** il piano dati MG è stato letto (totale e usati in MB) */
    private static boolean planOk() {
        return com.mg4.launcher.svc.NetPriority.planTotal > 0 && com.mg4.launcher.svc.NetPriority.planUsed >= 0;
    }

    @Override
    protected void onDetachedFromWindow() {
        alive = false;   // la lettura in corso finisce da sola e non tocca più la pagina
        super.onDetachedFromWindow();
    }

    private void show(DataUsage.Result r) {
        Context c = getContext();
        last = r;
        apps.removeAllViews();
        if (net == DataUsage.NET_4G && planOk()) showPlan();
        if (r == null || !r.ok) {
            if (net == DataUsage.NET_4G && planOk()) {
                apps.addView(kit.text(L.s(R.string.data_none), 18, true, Ui.REGULAR));
                return;
            }
            total.setText("—");
            total.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 60);
            rx.setText(net == DataUsage.NET_4G ? L.s(R.string.data_no_4g) : L.s(R.string.data_none));
            apps.addView(kit.text(L.s(R.string.data_none), 18, true, Ui.REGULAR));
            return;
        }
        boolean plan = net == DataUsage.NET_4G && planOk();
        if (!plan) {
            total.setText(DataUsage.fmt(r.total()));
            today.setText(L.f(R.string.data_today, DataUsage.fmt(r.today)));
            rx.setText("↓ " + L.f(R.string.data_rx, DataUsage.fmt(r.rx)));
            tx.setText("↑ " + L.f(R.string.data_tx, DataUsage.fmt(r.tx)));
        }
        if (meter != null) {
            long lim = prefs.dataWarnGb() * 1_073_741_824L;
            // con il piano MG l'avviso guarda i MB del piano, non il traffico della T-Box
            long used = plan ? com.mg4.launcher.svc.NetPriority.planUsed * 1_048_576L : r.total();
            float k = lim > 0 ? used / (float) lim : 0f;
            int col = k >= 1f ? RED : k >= 0.8f ? ORANGE : BLUE;
            meter.set(Math.min(1f, k), col);
            if (k >= 1f) {
                warnText.setText(L.f(R.string.data_over, prefs.dataWarnGb() + " GB"));
                warnText.setTextColor(RED);
                Diag.put("dati.avviso", "superato: " + DataUsage.fmt(used) + " su " + prefs.dataWarnGb() + " GB");
            } else {
                warnText.setText(L.f(R.string.data_of_warn, String.valueOf(Math.round(k * 100)), prefs.dataWarnGb() + " GB"));
            }
        }
        long mx = 0;
        for (long v : r.days) mx = Math.max(mx, v);
        chartMax.setText(mx > 0 ? "max " + DataUsage.fmt(mx) : "");
        bars.set(r.days, r.firstDay);

        // lista del periodo scelto: oggi e ieri da loadDays, «Dal …» come prima
        java.util.List<DataUsage.App> list = r.apps;
        if (appPeriod != APPS_SINCE) {
            if (days == null || !days.ok) {
                apps.addView(kit.text(L.s(R.string.data_no_apps), 18, true, Ui.REGULAR));
                return;
            }
            list = appPeriod == APPS_TODAY ? days.today : days.yesterday;
        }
        long sum = 0;
        for (DataUsage.App a : list) sum += a.bytes;
        appTotal.setText(DataUsage.fmt(sum));
        if (list.isEmpty()) {
            apps.addView(kit.text(r.noApps && appPeriod == APPS_SINCE ? L.s(R.string.data_no_apps) : L.s(R.string.data_none), 18, true, Ui.REGULAR));
            return;
        }
        long top = list.get(0).bytes;
        int shown = Math.min(APP_ROWS, list.size());
        for (int i = 0; i < shown; i++) apps.addView(appRow(c, list.get(i), top), Ui.margins(new LayoutParams(-1, dp(42)), 0, 0, 0, dp(6)));
        if (list.size() > shown) {
            long rest = 0;
            for (int i = shown; i < list.size(); i++) rest += list.get(i).bytes;
            apps.addView(Ui.oneLine(kit.text(L.f(R.string.data_more, list.size() - shown, DataUsage.fmt(rest)), 16, true, Ui.REGULAR)),
                    Ui.margins(new LayoutParams(-1, -2), 0, dp(2), 0, 0));
        }
    }

    /** riquadro del totale con il piano dati MG: usati, su quanto, rimasti, ora della lettura */
    private void showPlan() {
        long tot = com.mg4.launcher.svc.NetPriority.planTotal, used = com.mg4.launcher.svc.NetPriority.planUsed,
                left = com.mg4.launcher.svc.NetPriority.planLeft, at = com.mg4.launcher.svc.NetPriority.planAt;
        if (left < 0) left = Math.max(0, tot - used);
        totalLabel.setText(L.s(R.string.data_plan).toUpperCase(L.locale()));
        total.setText(DataUsage.fmt(used * 1_048_576L));
        today.setText(L.f(R.string.data_plan_read, new java.text.SimpleDateFormat("HH:mm", java.util.Locale.ITALY)
                .format(new java.util.Date(at))));
        rx.setText(L.f(R.string.data_plan_of, DataUsage.fmt(tot * 1_048_576L)));
        tx.setText(L.f(R.string.data_plan_left, DataUsage.fmt(left * 1_048_576L)));
        Diag.put("dati.piano", "usati " + used + " MB su " + tot + " MB, rimasti " + left + " MB");
    }

    /** riga di un'app (alta 42): icona 34, nome con la barra sotto, MB a destra */
    private View appRow(Context c, DataUsage.App a, long top) {
        LinearLayout r = Ui.row(c);
        r.setGravity(Gravity.CENTER_VERTICAL);
        ImageView ic = new ImageView(c);
        if (a.icon != null) ic.setImageDrawable(a.icon);
        else ic.setImageResource(R.drawable.ic_set_sis);
        r.addView(ic, Ui.margins(Ui.lp(dp(34), dp(34)), 0, 0, dp(14), 0));
        LinearLayout mid = Ui.column(c);
        mid.addView(Ui.oneLine(kit.text(a.name, 19, false, Ui.REGULAR)), new LayoutParams(-1, -2));
        Meter m = new Meter(c);
        m.set(top > 0 ? a.bytes / (float) top : 0f, BLUE);
        mid.addView(m, Ui.margins(new LayoutParams(-1, dp(5)), 0, dp(6), 0, 0));
        r.addView(mid, Ui.lpWeight(0, -2, 1));
        r.addView(kit.text(DataUsage.fmt(a.bytes), 19, false, Ui.MEDIUM), Ui.margins(Ui.lp(-2, -2), dp(16), 0, 0, 0));
        // 03/12/2026: con il blocco acceso, sulle app installate dall'utente «Blocca» / «Bloccata» (solo 4G)
        if (net == DataUsage.NET_4G && com.mg4.launcher.svc.AppNetBlock.enabled(c)
                && com.mg4.launcher.svc.AppNetBlock.blockable(c, a.pkg)) {
            final String pkg = a.pkg;
            boolean blocked = com.mg4.launcher.svc.AppNetBlock.apps(c).contains(pkg);
            // bloccata: arancione con scritta nera; libera: scritta del tema (giorno/notte) su grigio tenue
            TextView b = blocked ? Ui.text(c, L.s(R.string.net_block_app_on), 16, 0xFF000000, Ui.MEDIUM)
                    : kit.text(L.s(R.string.net_block_app), 16, false, Ui.MEDIUM);
            b.setGravity(Gravity.CENTER);
            b.setSingleLine(true);
            b.setPadding(dp(14), 0, dp(14), 0);
            b.setBackground(Ui.round(blocked ? ORANGE : 0x40808080, dp(17)));
            b.setClickable(true);
            b.setOnClickListener(v -> {
                com.mg4.launcher.svc.AppNetBlock.setBlocked(c, pkg, !blocked);
                rebuild.run();
            });
            r.addView(b, Ui.margins(Ui.lp(dp(112), dp(34)), dp(14), 0, 0, 0));
        }
        return r;
    }

    /** barra orizzontale piena per una parte (avviso, app) */
    private static final class Meter extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rc = new RectF();
        private float k;
        private int col = BLUE;

        Meter(Context c) {
            super(c);
        }

        void set(float k, int col) {
            this.k = Math.max(0f, Math.min(1f, k));
            this.col = col;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas cv) {
            float h = getHeight(), r = h / 2f;
            rc.set(0, 0, getWidth(), h);
            p.setColor(0x26FFFFFF);
            cv.drawRoundRect(rc, r, r, p);
            if (k <= 0f) return;
            rc.right = Math.max(h, getWidth() * k);
            p.setColor(col);
            cv.drawRoundRect(rc, r, r, p);
        }
    }

    /** grafico a colonne dei giorni, con il numero del giorno sotto ogni 5 colonne e sotto oggi */
    private static final class Bars extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), tp = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rc = new RectF();
        private long[] v = new long[0];
        private String[] lab = new String[0];
        private long max;

        Bars(Context c) {
            super(c);
            tp.setColor(0xB3FFFFFF);
            tp.setTextSize(Ui.dp(c, 14));
            tp.setTextAlign(Paint.Align.CENTER);
            tp.setTypeface(Ui.REGULAR);
        }

        void set(long[] days, long first) {
            v = days;
            max = 0;
            for (long x : days) max = Math.max(max, x);
            lab = new String[days.length];
            Calendar k = Calendar.getInstance();
            k.setTimeInMillis(first);
            for (int i = 0; i < days.length; i++) {
                int d = k.get(Calendar.DAY_OF_MONTH);
                if (i == days.length - 1 || d % 5 == 0) lab[i] = String.valueOf(d);
                k.add(Calendar.DAY_OF_MONTH, 1);
            }
            // niente numeri che si toccano: nessun numero nei due giorni prima di oggi
            for (int i = days.length - 2; i >= Math.max(0, days.length - 3); i--) if (lab[i] != null) lab[i] = null;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas cv) {
            int n = v.length;
            if (n == 0) return;
            float labH = tp.getTextSize() + Ui.dp(getContext(), 6);
            float w = getWidth(), h = getHeight() - labH;
            float slot = w / n, bw = Math.max(2f, slot * 0.62f), r = Math.min(bw / 2f, Ui.dp(getContext(), 4));
            for (int i = 0; i < n; i++) {
                float x = i * slot + (slot - bw) / 2f;
                float bh = max > 0 ? Math.max(Ui.dp(getContext(), 3), h * v[i] / (float) max) : Ui.dp(getContext(), 3);
                rc.set(x, h - bh, x + bw, h);
                p.setColor(i == n - 1 ? 0xFFFFFFFF : v[i] > 0 ? BLUE : 0x33FFFFFF);
                cv.drawRoundRect(rc, r, r, p);
                if (lab[i] != null) cv.drawText(lab[i], x + bw / 2f, getHeight() - Ui.dp(getContext(), 2), tp);
            }
        }
    }
}

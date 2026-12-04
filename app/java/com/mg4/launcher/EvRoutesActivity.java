package com.mg4.launcher;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.location.Location;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.mg4.launcher.svc.CarLocation;
import com.mg4.launcher.svc.ChargePoints;
import com.mg4.launcher.svc.Diag;
import com.mg4.launcher.svc.SecretStore;
import com.mg4.launcher.svc.VehicleClient;
import com.mg4.launcher.svc.Weather;
import com.mg4.launcher.ui.Confirm;
import com.mg4.launcher.ui.Prefs;
import com.mg4.launcher.ui.Theme;
import com.mg4.launcher.ui.Ui;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 27/11/2026 (Chat E): miniapp «Colonnine» (nata come «EV routes»), passo 1. Colonnine vicine da Open Charge Map: a sinistra autonomia,
 * raggio e filtro della potenza; a destra l'elenco dalla più vicina, con kW, prese, gestore e distanza. In grigio
 * quelle oltre l'autonomia (distanza in linea d'aria più il 25% per la strada), fuori servizio o senza prese CCS/Tipo 2.
 * Un tocco apre il navigatore (geo:). Senza rete si vede l'ultima ricerca salvata. Stessa grafica del Meteo.
 */
public final class EvRoutesActivity extends Activity {
    private static final int[] RADII = {10, 30, 80};
    /** la strada è in media più lunga della linea d'aria */
    private static final double ROAD = 1.25;
    /** soglie del filtro della potenza (kW); 0 = tutte */
    private static final int[] POWERS = {0, 22, 50, 100, 150};
    private static final long FRESH_MS = 10 * 60_000L, TICK_MS = 5 * 60_000L;
    private static final String PREF_RADIUS = "evroutes.raggio", PREF_POWER = "evroutes.potenza";

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable tick = () -> refresh(false);
    private Theme t;
    private SharedPreferences sp;
    private FrameLayout root;
    private LinearLayout left, list;
    private ScrollView scroll;
    private TextView status;
    private ChargePoints.Search shown;
    private double[] here;
    private boolean loading, destroyed, located;

    private int dp(float v) { return Ui.dp(this, v); }

    private static String tr(String it, String en) { return L.it() ? it : en; }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Prefs prefs = new Prefs(this);
        t = Theme.resolve(this, prefs);
        sp = getSharedPreferences("mg4launcher", MODE_PRIVATE);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        root = new FrameLayout(this);
        root.setBackground(t.day ? com.mg4.launcher.ui.Walls.day(this, prefs) : com.mg4.launcher.ui.Walls.night(this, prefs));
        LinearLayout col = Ui.column(this);
        col.setPadding(dp(28), dp(20), dp(28), dp(22));

        LinearLayout head = Ui.row(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = pill("‹", v -> finish());
        back.setTextSize(30);
        head.addView(back, new LinearLayout.LayoutParams(dp(64), dp(64)));
        head.addView(Ui.text(this, tr("Colonnine", "Chargers"), 34, t.text, Ui.MEDIUM), Ui.margins(Ui.lpWeight(0, -2, 1), dp(18), 0, 0, 0));
        status = Ui.oneLine(Ui.text(this, "", 18, t.sub, Ui.REGULAR));
        head.addView(status, Ui.margins(new LinearLayout.LayoutParams(-2, -2), 0, 0, dp(16), 0));
        head.addView(pill(tr("Chiave", "Key"), v -> askKey()), Ui.margins(new LinearLayout.LayoutParams(-2, dp(60)), 0, 0, dp(12), 0));
        head.addView(pill(tr("Aggiorna", "Refresh"), v -> refresh(true)), new LinearLayout.LayoutParams(-2, dp(60)));
        col.addView(head);

        LinearLayout content = Ui.row(this);
        left = Ui.column(this);
        content.addView(panel(left, 28, 24), new LinearLayout.LayoutParams(dp(500), -1));
        list = Ui.column(this);
        scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.addView(list, new FrameLayout.LayoutParams(-1, -2));
        content.addView(scroll, Ui.margins(Ui.lpWeight(0, -1, 1), dp(16), 0, 0, 0));
        col.addView(content, Ui.margins(Ui.lpWeight(-1, 0, 1), 0, dp(16), 0, 0));
        root.addView(col, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);

        buildLeft();
        showMessage(tr("Cerco le colonnine vicine…", "Looking for nearby chargers…"));
        // solo da dove viene la chiave, mai la chiave
        Diag.put("evroutes.chiave.fonte", ChargePoints.keySource(this));
    }

    @Override
    protected void onResume() {
        super.onResume();
        CarLocation.start(this);
        located = true;
        refresh(false);
    }

    @Override
    protected void onPause() {
        super.onPause();
        main.removeCallbacks(tick);
        if (located) CarLocation.stop(this);
        located = false;
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        main.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    // ------------------------------------------------------------------ dati

    private int radius() {
        int r = sp.getInt(PREF_RADIUS, 30);
        for (int x : RADII) if (x == r) return r;
        return 30;
    }

    /** potenza minima scelta in kW (0 = tutte) */
    private int minKw() {
        int k = sp.getInt(PREF_POWER, 0);
        for (int x : POWERS) if (x == k) return k;
        return 0;
    }

    /** autonomia letta dall'auto, -1 se non c'è */
    private static int rangeKm() {
        VehicleClient vc = VehicleClient.instance;
        if (vc == null) return -1;
        int r = vc.last().rangeKm;
        return r > 0 && r < 2000 ? r : -1;
    }

    /** posizione più recente: GPS in ascolto, poi l'ultima nota o salvata del Meteo (thread di sfondo) */
    private double[] position() {
        Location l = CarLocation.last();
        if (l != null && System.currentTimeMillis() - l.getTime() < 10 * 60_000L) return new double[]{l.getLatitude(), l.getLongitude()};
        return Weather.location(getApplicationContext());
    }

    private void refresh(boolean force) {
        main.removeCallbacks(tick);
        if (loading) return;
        loading = true;
        status.setText(tr("cerco…", "searching…"));
        final int radius = radius();
        new Thread(() -> {
            ChargePoints.Search s = shown;
            String err = null;
            boolean fresh = false;
            double[] pos = position();
            try {
                if (s == null) s = ChargePoints.cached(this);
                if (ChargePoints.key(this).isEmpty()) {
                    err = "key";
                } else if (pos == null) {
                    err = tr("posizione dell'auto non disponibile", "car position not available");
                } else {
                    boolean stale = s == null || force || s.radiusKm != radius
                            || System.currentTimeMillis() - s.at > FRESH_MS
                            || ChargePoints.distanceKm(s.lat, s.lon, pos[0], pos[1]) > Math.max(2, radius / 5.0);
                    if (stale) {
                        s = ChargePoints.fetch(this, pos[0], pos[1], radius);
                        fresh = true;
                    }
                }
            } catch (Exception e) {
                err = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                Diag.put("evroutes.errore", Diag.netError(e));
            }
            // senza posizione le distanze si contano dal punto della ricerca salvata
            if (s != null) ChargePoints.sortFrom(s, pos != null ? pos[0] : s.lat, pos != null ? pos[1] : s.lon);
            final ChargePoints.Search fs = s;
            final String fe = err;
            final boolean ff = fresh;
            main.post(() -> {
                loading = false;
                if (destroyed) return;
                here = pos;
                if (fs != null) show(fs);
                if ("key".equals(fe)) {
                    status.setText("");
                    if (fs == null) showNoKey();
                } else if (fe != null) {
                    status.setText(fs == null ? tr("non aggiornato", "not updated")
                            : tr("senza rete · ricerca delle ", "offline · search at ") + clock(fs.at));
                    if (fs == null) showMessage(tr("Colonnine non disponibili: ", "Chargers not available: ") + fe);
                    else Confirm.toast(root, t, tr("Non aggiornate: ", "Not updated: ") + fe);
                } else if (fs != null) {
                    status.setText((ff ? tr("aggiornato alle ", "updated at ") : tr("ricerca delle ", "search at ")) + clock(fs.at));
                }
                buildLeft();
                // solo con la schermata aperta: se la ricerca finisce dopo onPause non si riprogramma
                if (located) main.postDelayed(tick, TICK_MS);
            });
        }, "mg4-evroutes").start();
    }

    private static String clock(long ms) {
        return new SimpleDateFormat("HH:mm", Locale.ITALY).format(new Date(ms));
    }

    private void askKey() {
        String now = ChargePoints.personalKey(this);
        boolean builtIn = !ChargePoints.builtInKey().isEmpty();
        Confirm.input(root, t, tr("Chiave di Open Charge Map", "Open Charge Map key"),
                builtIn
                        ? tr("Il launcher ha già una chiave sua: questa serve solo se vuoi usare la tua."
                                        + "\nSi salva cifrata e non compare nei log. Vuoto: torna alla chiave del launcher.",
                                "The launcher already has its own key: this is only if you want to use yours."
                                        + "\nStored encrypted, never logged. Empty: back to the launcher key.")
                        : tr("Chiave gratuita: openchargemap.org › accedi › My Profile › My Apps › Register an application."
                                        + "\nSi salva cifrata e non compare nei log. Vuoto: la cancella.",
                                "Free key: openchargemap.org › sign in › My Profile › My Apps › Register an application."
                                        + "\nStored encrypted, never logged. Empty: deletes it."),
                "", now.isEmpty() ? "" : SecretStore.masked(now), L.s(R.string.btn_cancel), L.s(R.string.btn_ok), true, txt -> {
                    String k = txt == null ? "" : txt.trim();
                    SecretStore.put(getApplicationContext(), ChargePoints.SECRET, k);
                    Diag.put("evroutes.chiave", (k.isEmpty() ? "cancellata" : "salvata") + ", in uso: " + ChargePoints.keySource(this));
                    if (ChargePoints.key(this).isEmpty()) showNoKey();
                    else refresh(true);
                });
    }

    // ------------------------------------------------------------------ grafica

    private TextView pill(String s, View.OnClickListener l) {
        TextView b = Ui.text(this, s, 20, t.text, Ui.MEDIUM);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(24), 0, dp(24), 0);
        b.setBackground(Ui.panelBg(Theme.glass(t), dp(32)));
        b.setClickable(true);
        b.setOnClickListener(l);
        return b;
    }

    private TextView chip(String s, boolean on, View.OnClickListener l) {
        TextView b = Ui.oneLine(Ui.text(this, s, 20, on ? t.onAccent : t.text, Ui.MEDIUM));
        b.setGravity(Gravity.CENTER);
        b.setBackground(Ui.round(on ? t.accent : t.chip, dp(28)));
        b.setClickable(true);
        b.setOnClickListener(l);
        return b;
    }

    private View panel(View child, int padH, int padV) {
        FrameLayout f = new FrameLayout(this);
        f.setBackground(Ui.panelBg(Theme.glass(t), dp(28)));
        f.setPadding(dp(padH), dp(padV), dp(padH), dp(padV));
        f.addView(child, new FrameLayout.LayoutParams(-1, -1));
        return f;
    }

    private TextView label(String s) {
        TextView v = Ui.text(this, s, 16, t.sub, Ui.MEDIUM);
        v.setLetterSpacing(0.05f);
        return v;
    }

    /** colonna di sinistra: autonomia, conteggio, raggio, potenza, nota e fonte dei dati */
    private void buildLeft() {
        left.removeAllViews();
        int range = rangeKm();
        left.addView(label(tr("AUTONOMIA", "RANGE")));
        TextView km = Ui.oneLine(Ui.text(this, range > 0 ? range + " km" : "—", 64, t.text, Ui.LIGHT));
        km.setIncludeFontPadding(false);
        left.addView(km, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(6), 0, 0));
        String where;
        if (shown == null) where = range > 0 ? "" : tr("autonomia non letta dall'auto", "range not read from the car");
        else {
            double moved = here == null ? 0 : ChargePoints.distanceKm(shown.lat, shown.lon, here[0], here[1]);
            where = tr("Ricerca delle ", "Search at ") + clock(shown.at)
                    + (moved >= 1 ? tr(", a ", ", ") + fmtKm(moved) + tr(" da qui", " from here") : "");
        }
        left.addView(Ui.oneLine(Ui.text(this, where, 18, t.sub, Ui.REGULAR)), Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(6), 0, 0));

        String count = "";
        if (shown != null) {
            int all = 0, ok = 0;
            for (ChargePoints.Point p : shown.points) {
                if (p.maxKw < minKw()) continue;
                all++;
                if (greyReason(p, range) == null) ok++;
            }
            count = all + tr(" colonnine · ", " chargers · ") + ok + tr(" raggiungibili", " reachable");
        }
        left.addView(Ui.oneLine(Ui.text(this, count, 21, t.text, Ui.MEDIUM)), Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(14), 0, 0));

        left.addView(label(tr("RAGGIO", "RADIUS")), Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(22), 0, 0));
        LinearLayout rr = Ui.row(this);
        int cur = radius();
        for (int i = 0; i < RADII.length; i++) {
            final int r = RADII[i];
            rr.addView(chip(r + " km", r == cur, v -> {
                if (r == radius()) return;
                sp.edit().putInt(PREF_RADIUS, r).apply();
                buildLeft();
                refresh(true);
            }), Ui.margins(Ui.lpWeight(0, dp(56), 1), i == 0 ? 0 : dp(10), 0, 0, 0));
        }
        left.addView(rr, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(8), 0, 0));

        left.addView(label(tr("POTENZA MINIMA (kW)", "MINIMUM POWER (kW)")), Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(18), 0, 0));
        LinearLayout pr = Ui.row(this);
        int min = minKw();
        for (int i = 0; i < POWERS.length; i++) {
            final int k = POWERS[i];
            // «Tutte» un po' più larga: le soglie sono numeri corti
            pr.addView(chip(k == 0 ? tr("Tutte", "All") : "≥ " + k, k == min, v -> setMinKw(k)),
                    Ui.margins(Ui.lpWeight(0, dp(56), k == 0 ? 1.3f : 1), i == 0 ? 0 : dp(8), 0, 0, 0));
        }
        left.addView(pr, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(8), 0, 0));

        TextView note = Ui.text(this, tr("Distanze in linea d'aria (per la strada si conta il 25% in più). In grigio: oltre l'autonomia, "
                        + "fuori servizio o senza prese CCS/Tipo 2.",
                "Straight-line distances (25% added for the road). Grey: beyond range, out of order or without CCS/Type 2."),
                16, t.sub, Ui.REGULAR);
        note.setMaxLines(3);
        note.setEllipsize(TextUtils.TruncateAt.END);
        left.addView(note, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(18), 0, 0));
        left.addView(Ui.oneLine(Ui.text(this, tr("Dati © Open Charge Map (CC BY 4.0)", "Data © Open Charge Map (CC BY 4.0)"), 15, t.sub, Ui.REGULAR)),
                Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(8), 0, 0));
    }

    private void setMinKw(int k) {
        if (k == minKw()) return;
        sp.edit().putInt(PREF_POWER, k).apply();
        buildLeft();
        if (shown != null) show(shown);
    }

    /** perché è grigia, o null se va bene */
    private String greyReason(ChargePoints.Point p, int range) {
        if (!p.working) return tr("fuori servizio", "out of order");
        if (!p.fits) return tr("presa non adatta", "no suitable plug");
        if (range > 0 && p.km * ROAD > range) return tr("oltre l'autonomia", "beyond range");
        return null;
    }

    private static String fmtKm(double km) {
        if (km < 10) return String.format(L.it() ? Locale.ITALY : Locale.UK, "%.1f km", km);
        return Math.round(km) + " km";
    }

    private void showMessage(String s) {
        list.removeAllViews();
        TextView v = Ui.text(this, s, 24, t.text, Ui.REGULAR);
        v.setGravity(Gravity.CENTER);
        list.addView(panel(v, 30, 30), new LinearLayout.LayoutParams(-1, dp(300)));
    }

    private void showNoKey() {
        list.removeAllViews();
        LinearLayout c = Ui.column(this);
        c.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView a = Ui.text(this, tr("Serve la chiave di Open Charge Map", "An Open Charge Map key is needed"), 28, t.text, Ui.MEDIUM);
        a.setGravity(Gravity.CENTER);
        c.addView(a);
        TextView b = Ui.text(this, tr("Questa versione non ha la chiave del launcher. Puoi usarne una tua, gratuita: su openchargemap.org accedi, "
                        + "poi My Profile › My Apps › Register an application. Copia la chiave e toccami.",
                "This version has no launcher key. You can use your own, free: sign in on openchargemap.org, "
                        + "then My Profile › My Apps › Register an application. Copy the key and tap me."),
                21, t.sub, Ui.REGULAR);
        b.setGravity(Gravity.CENTER);
        b.setLineSpacing(0, 1.1f);
        c.addView(b, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(14), 0, 0));
        c.addView(pill(tr("Inserisci la chiave", "Enter the key"), v -> askKey()), Ui.margins(new LinearLayout.LayoutParams(-2, dp(64)), 0, dp(24), 0, 0));
        list.addView(panel(c, 40, 40), new LinearLayout.LayoutParams(-1, -2));
    }

    private void show(ChargePoints.Search s) {
        shown = s;
        list.removeAllViews();
        int range = rangeKm();
        int min = minKw();
        List<ChargePoints.Point> items = new ArrayList<>();
        for (ChargePoints.Point p : s.points) if (p.maxKw >= min) items.add(p);
        if (items.isEmpty()) {
            showMessage(min > 0 ? tr("Nessuna colonnina da " + min + " kW o più entro " + s.radiusKm + " km", "No " + min + " kW+ charger within " + s.radiusKm + " km")
                    : tr("Nessuna colonnina entro " + s.radiusKm + " km", "No charger within " + s.radiusKm + " km"));
            return;
        }
        for (int i = 0; i < items.size(); i++) {
            list.addView(row(items.get(i), range), Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, i == 0 ? 0 : dp(10), 0, 0));
        }
        // ultimo spazio: l'ultima riga non resta attaccata al bordo
        list.addView(new View(this), new LinearLayout.LayoutParams(-1, dp(8)));
    }

    private View row(ChargePoints.Point p, int range) {
        String why = greyReason(p, range);
        LinearLayout r = Ui.row(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(20), dp(14), dp(20), dp(14));
        r.setBackground(Ui.panelBg(Theme.glass(t), dp(24)));
        r.setClickable(true);
        r.setOnClickListener(v -> navigate(p));
        if (why != null) r.setAlpha(0.42f);

        // potenza: arancio in continua, blu in alternata
        int tint = p.dc ? 0xFFFF9F43 : 0xFF4FA3FF;
        LinearLayout badge = Ui.column(this);
        badge.setGravity(Gravity.CENTER);
        badge.setBackground(Ui.round((tint & 0x00FFFFFF) | 0x33000000, dp(18)));
        // i figli di una colonna sono larghi quanto la colonna: il testo va centrato dentro la TextView,
        // se no resta a sinistra. Il padding sotto compensa lo spazio vuoto sopra le cifre (centro ottico).
        badge.setPadding(dp(6), 0, dp(6), dp(4));
        TextView kw = Ui.oneLine(Ui.text(this, p.maxKw > 0 ? String.valueOf(Math.round(p.maxKw)) : "?", 36, tint, Ui.MEDIUM));
        kw.setIncludeFontPadding(false);
        kw.setGravity(Gravity.CENTER_HORIZONTAL);
        badge.addView(kw);
        TextView unit = Ui.oneLine(Ui.text(this, "kW · " + (p.dc ? "DC" : "AC"), 15, tint, Ui.MEDIUM));
        unit.setGravity(Gravity.CENTER_HORIZONTAL);
        badge.addView(unit);
        r.addView(badge, new LinearLayout.LayoutParams(dp(104), dp(86)));

        LinearLayout mid = Ui.column(this);
        TextView name = Ui.oneLine(Ui.text(this, p.name, 24, t.text, Ui.MEDIUM));
        name.setEllipsize(TextUtils.TruncateAt.END);
        mid.addView(name);
        StringBuilder l2 = new StringBuilder();
        if (!p.operator.isEmpty()) l2.append(p.operator);
        String place = !p.address.isEmpty() && !p.address.equals(p.name) ? p.address + (p.town.isEmpty() ? "" : ", " + p.town) : p.town;
        if (!place.isEmpty()) l2.append(l2.length() > 0 ? "  ·  " : "").append(place);
        TextView line2 = Ui.oneLine(Ui.text(this, l2.length() > 0 ? l2.toString() : tr("gestore non indicato", "operator not given"), 19, t.sub, Ui.REGULAR));
        line2.setEllipsize(TextUtils.TruncateAt.END);
        mid.addView(line2, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(2), 0, 0));
        String plugs = p.plugs.isEmpty() ? tr("prese non indicate", "plugs not given") : p.plugs;
        if (p.points > 1) plugs = p.points + tr(" punti  ·  ", " points  ·  ") + plugs;
        TextView line3 = Ui.oneLine(Ui.text(this, plugs, 19, t.text, Ui.REGULAR));
        line3.setEllipsize(TextUtils.TruncateAt.END);
        mid.addView(line3, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(2), 0, 0));
        r.addView(mid, Ui.margins(Ui.lpWeight(0, -2, 1), dp(20), 0, dp(16), 0));

        LinearLayout end = Ui.column(this);
        end.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        end.addView(Ui.oneLine(Ui.text(this, fmtKm(p.km), 30, t.text, Ui.MEDIUM)));
        end.addView(Ui.oneLine(Ui.text(this, why != null ? why : tr("Naviga ›", "Navigate ›"), 18, why != null ? t.sub : t.accent, Ui.MEDIUM)),
                Ui.margins(new LinearLayout.LayoutParams(-2, -2), 0, dp(4), 0, 0));
        r.addView(end, new LinearLayout.LayoutParams(dp(190), -2));
        return r;
    }

    /** apre il navigatore sulla colonnina, come l'officina del Tagliando */
    private void navigate(ChargePoints.Point p) {
        String label = p.name.replace('(', ' ').replace(')', ' ');
        Uri u = Uri.parse(String.format(Locale.ROOT, "geo:%.6f,%.6f?q=%.6f,%.6f(%s)", p.lat, p.lon, p.lat, p.lon, Uri.encode(label)));
        Intent i = new Intent(Intent.ACTION_VIEW, u).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            if (i.resolveActivity(getPackageManager()) == null) throw new IllegalStateException("nessun navigatore");
            startActivity(i);
            Diag.put("evroutes.naviga", "aperto (" + Math.round(p.maxKw) + " kW, " + Math.round(p.km) + " km)");
        } catch (Exception e) {
            Diag.put("evroutes.naviga", "non aperto: " + e);
            Confirm.toast(root, t, tr("Nessun navigatore accetta la colonnina", "No navigator accepts the charger"));
        }
    }
}

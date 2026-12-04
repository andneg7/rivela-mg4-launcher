package com.mg4.launcher;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.mg4.launcher.svc.Diag;
import com.mg4.launcher.svc.Tasks;
import com.mg4.launcher.ui.Prefs;
import com.mg4.launcher.ui.Theme;
import com.mg4.launcher.ui.Ui;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 1.0.1.105: «Attività» (task manager). Memoria dell'unità, app installate in esecuzione con la memoria usata e i
 * pulsanti Apri / Chiudi, «Chiudi tutte», e in fondo, solo da guardare, i processi di sistema e dell'auto che
 * occupano più memoria. Si aggiorna ogni 3 secondi.
 */
public final class TaskManagerActivity extends Activity {
    private final Handler main = new Handler(Looper.getMainLooper());
    private Theme t;
    private LinearLayout list;
    private TextView memText;
    private View memBar, memTrack, memBoxV, closeAllV;
    private TextView tabApps, tabSys;
    /** 1.0.1.112: scheda «Sistema» (CPU, temperature, memoria, spazio, processi), solo da guardare. */
    private boolean sys;
    private boolean sysPrimed;
    private final Map<String, Drawable> icons = new HashMap<>();
    private final Runnable tick = this::refresh;

    private int dp(float v) { return Ui.dp(this, v); }

    private static String tr(String it, String en) { return L.it() ? it : en; }

    private static String mb(long kb) {
        if (kb >= 1024 * 1024) return String.format(Locale.ROOT, "%.1f GB", kb / 1048576f);
        return Math.round(kb / 1024f) + " MB";
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Prefs prefs = new Prefs(this);
        t = Theme.resolve(this, prefs);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);

        FrameLayout root = new FrameLayout(this);
        // sfondo di serie o personale (24/11/2026, ui/Walls)
        root.setBackground(t.day ? com.mg4.launcher.ui.Walls.day(this, prefs) : com.mg4.launcher.ui.Walls.night(this, prefs));

        LinearLayout col = Ui.column(this);
        col.setPadding(dp(28), dp(20), dp(28), dp(20));

        // intestazione: indietro, titolo, «Chiudi tutte»
        LinearLayout head = Ui.row(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = pill("‹", false, v -> finish());
        back.setTextSize(30);
        head.addView(back, new LinearLayout.LayoutParams(dp(64), dp(64)));
        TextView title = Ui.text(this, tr("Attività", "Tasks"), 34, t.text, Ui.MEDIUM);
        head.addView(title, Ui.margins(new LinearLayout.LayoutParams(-2, -2), dp(18), 0, dp(28), 0));
        tabApps = pill(tr("App", "Apps"), true, v -> setTab(false));
        tabSys = pill(tr("Sistema", "System"), false, v -> setTab(true));
        head.addView(tabApps, new LinearLayout.LayoutParams(-2, dp(60)));
        head.addView(tabSys, Ui.margins(new LinearLayout.LayoutParams(-2, dp(60)), dp(10), 0, 0, 0));
        head.addView(new View(this), Ui.lpWeight(0, 1, 1));
        TextView ca = pill(tr("Chiudi tutte", "Close all"), true, v -> closeAll());
        closeAllV = ca;
        head.addView(ca, new LinearLayout.LayoutParams(-2, dp(60)));
        col.addView(head);

        // memoria
        LinearLayout memBox = Ui.column(this);
        memBox.setPadding(dp(24), dp(16), dp(24), dp(18));
        memBox.setBackground(Ui.panelBg(Theme.glass(t), dp(24)));
        memText = Ui.text(this, "", 21, t.text, Ui.MEDIUM);
        memBox.addView(memText);
        FrameLayout track = new FrameLayout(this);
        track.setBackground(Ui.round(t.track, dp(6)));
        memTrack = track;
        memBar = new View(this);
        memBar.setBackground(Ui.round(t.accent, dp(6)));
        track.addView(memBar, new FrameLayout.LayoutParams(0, -1));
        memBox.addView(track, Ui.margins(new LinearLayout.LayoutParams(-1, dp(12)), 0, dp(12), 0, 0));
        memBoxV = memBox;
        col.addView(memBox, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(16), 0, 0));

        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        list = Ui.column(this);
        sv.addView(list);
        col.addView(sv, Ui.margins(Ui.lpWeight(-1, 0, 1), 0, dp(14), 0, 0));

        root.addView(col, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        Diag.put("attivita.aperta", "sì");
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    @Override
    protected void onPause() {
        super.onPause();
        main.removeCallbacks(tick);
    }

    private TextView pill(String s, boolean accent, View.OnClickListener l) {
        TextView b = Ui.text(this, s, 20, accent ? t.onAccent : t.text, Ui.MEDIUM);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(24), 0, dp(24), 0);
        b.setBackground(accent ? Ui.round(t.accent, dp(30)) : Ui.panelBg(Theme.glass(t), dp(32)));
        b.setClickable(true);
        b.setOnClickListener(l);
        return b;
    }

    private void setTab(boolean system) {
        if (sys == system) return;
        sys = system;
        styleTab(tabApps, !sys);
        styleTab(tabSys, sys);
        memBoxV.setVisibility(sys ? View.GONE : View.VISIBLE);
        closeAllV.setVisibility(sys ? View.INVISIBLE : View.VISIBLE);
        list.removeAllViews();
        if (sys) Diag.put("attivita.sistema", "aperta");
        refresh();
    }

    private void styleTab(TextView b, boolean on) {
        b.setTextColor(on ? t.onAccent : t.text);
        b.setBackground(on ? Ui.round(t.accent, dp(30)) : Ui.panelBg(Theme.glass(t), dp(32)));
    }

    private void refresh() {
        main.removeCallbacks(tick);
        if (sys) {
            new Thread(() -> {
                if (!sysPrimed) {   // la CPU si calcola tra due letture
                    com.mg4.launcher.svc.SysStats.read(this);
                    try { Thread.sleep(700); } catch (InterruptedException ignored) { /* interrotto: si legge subito */ }
                    sysPrimed = true;
                }
                com.mg4.launcher.svc.SysStats.Snapshot ss = com.mg4.launcher.svc.SysStats.read(this);
                main.post(() -> {
                    if (isFinishing() || !sys) return;
                    showSys(ss);
                    main.postDelayed(tick, 2000);
                });
            }, "mg4-sistema").start();
            return;
        }
        new Thread(() -> {
            Tasks.Snapshot s = Tasks.read(this);
            main.post(() -> {
                if (isFinishing() || sys) return;
                show(s);
                main.postDelayed(tick, 3000);
            });
        }, "mg4-attivita").start();
    }

    private void show(Tasks.Snapshot s) {
        long used = s.totalKb - s.availKb;
        float frac = s.totalKb > 0 ? used / (float) s.totalKb : 0;
        memText.setText(tr("Memoria: ", "Memory: ") + mb(used) + tr(" usati su ", " used of ") + mb(s.totalKb)
                + " · " + mb(s.availKb) + tr(" liberi", " free") + (s.lowMemory ? tr(" · memoria quasi piena", " · memory low") : ""));
        memBar.setBackground(Ui.round(frac > 0.85f ? 0xFFE5484D : frac > 0.7f ? 0xFFF2A33A : t.accent, dp(6)));
        memTrack.post(() -> {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) memBar.getLayoutParams();
            lp.width = Math.round(memTrack.getWidth() * frac);
            memBar.setLayoutParams(lp);
        });

        list.removeAllViews();
        int nUser = 0;
        list.addView(section(tr("APP INSTALLATE IN ESECUZIONE", "INSTALLED APPS RUNNING")));
        for (Tasks.Item it : s.items) if (it.closable) { list.addView(row(it, true)); nUser++; }
        if (nUser == 0) list.addView(note(tr("Nessuna app installata da te è in esecuzione.", "No apps you installed are running.")));
        // 1.0.1.112: app aperte di sistema e dell'auto (con una schermata): si chiudono a mano, con conferma
        int nApps = 0;
        for (Tasks.Item it : s.items) if (it.systemApp) nApps++;
        if (nApps > 0) {
            list.addView(section(tr("APP DI SISTEMA E DELL'AUTO APERTE", "OPEN SYSTEM AND CAR APPS")));
            for (Tasks.Item it : s.items) if (it.systemApp) list.addView(row(it, true));
        }
        list.addView(section(tr("SERVIZI DI SISTEMA E DELL'AUTO (NON SI CHIUDONO)", "SYSTEM AND CAR SERVICES (CANNOT BE CLOSED)")));
        int n = 0;
        for (Tasks.Item it : s.items) {
            if (it.closable || it.systemApp) continue;
            if (++n > 12) break;
            list.addView(row(it, false));
        }
    }

    private TextView section(String s) {
        TextView v = Ui.text(this, s, 17, t.sub, Ui.MEDIUM);
        v.setLetterSpacing(0.04f);
        v.setPadding(dp(8), dp(14), 0, dp(8));
        return v;
    }

    private TextView note(String s) {
        TextView v = Ui.text(this, s, 19, t.sub, Ui.REGULAR);
        v.setPadding(dp(8), dp(4), 0, dp(8));
        return v;
    }

    private Drawable icon(String pkg) {
        Drawable d = icons.get(pkg);
        if (d == null) {
            try {
                d = getPackageManager().getApplicationIcon(pkg);
            } catch (PackageManager.NameNotFoundException e) {
                d = getDrawable(R.drawable.ic_app);
            }
            icons.put(pkg, d);
        }
        return d;
    }

    private View row(Tasks.Item it, boolean actions) {
        LinearLayout r = Ui.row(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(18), dp(10), dp(14), dp(10));
        r.setBackground(Ui.panelBg(Theme.glass(t), dp(20)));
        ImageView iv = new ImageView(this);
        iv.setImageDrawable(icon(it.pkg));
        r.addView(iv, new LinearLayout.LayoutParams(dp(actions ? 52 : 40), dp(actions ? 52 : 40)));
        LinearLayout txt = Ui.column(this);
        TextView name = Ui.text(this, it.label, actions ? 22 : 19, t.text, Ui.MEDIUM);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        txt.addView(name);
        String sub = mb(it.pssKb) + (it.processes > 1 ? " · " + it.processes + tr(" processi", " processes") : "")
                + (it.foreground ? tr(" · sullo schermo", " · on screen") : "");
        txt.addView(Ui.text(this, sub, 17, t.sub, Ui.REGULAR));
        r.addView(txt, Ui.margins(Ui.lpWeight(0, -2, 1), dp(16), 0, dp(12), 0));
        if (actions) {
            if (getPackageManager().getLaunchIntentForPackage(it.pkg) != null) {
                r.addView(pill(tr("Apri", "Open"), false, v -> {
                    Intent i = getPackageManager().getLaunchIntentForPackage(it.pkg);
                    if (i != null) startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                }), new LinearLayout.LayoutParams(-2, dp(56)));
            }
            TextView close = pill(tr("Chiudi", "Close"), true, v -> {
                if (it.systemApp) askCloseSystem(it);
                else {
                    Tasks.close(this, it.pkg);
                    main.postDelayed(this::refresh, 400);
                }
            });
            r.addView(close, Ui.margins(new LinearLayout.LayoutParams(-2, dp(56)), dp(10), 0, 0, 0));
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(8);
        r.setLayoutParams(lp);
        return r;
    }

    /** App di sistema o dell'auto: si chiede conferma (si chiude anche quello che sta facendo, es. la guida). */
    private void askCloseSystem(Tasks.Item it) {
        android.view.ViewGroup root = (android.view.ViewGroup) getWindow().getDecorView();
        FrameLayout dim = new FrameLayout(this);
        dim.setBackgroundColor(0x99000000);
        dim.setClickable(true);
        LinearLayout card = Ui.column(this);
        card.setPadding(dp(40), dp(32), dp(40), dp(28));
        card.setBackground(Ui.round(t.day ? 0xF2F4F6FA : 0xF2161C28, dp(28)));
        card.addView(Ui.text(this, tr("Chiudere ", "Close ") + it.label + "?", 28, t.text, Ui.MEDIUM));
        TextView msg = Ui.text(this, tr("È un'app di sistema o dell'auto: si ferma subito, anche se sta facendo qualcosa "
                        + "(per esempio la guida del navigatore). Si riapre da sola o toccandola quando serve.",
                "It is a system or car app: it stops right away, even if it is busy (for example navigation guidance). "
                        + "It reopens by itself or when you tap it."), 20, t.sub, Ui.REGULAR);
        msg.setLineSpacing(0, 1.15f);
        card.addView(msg, Ui.margins(new LinearLayout.LayoutParams(dp(760), -2), 0, dp(14), 0, 0));
        LinearLayout btns = Ui.row(this);
        btns.setGravity(Gravity.END);
        btns.addView(pill(tr("Annulla", "Cancel"), false, v -> root.removeView(dim)), new LinearLayout.LayoutParams(-2, dp(60)));
        btns.addView(pill(tr("Chiudi", "Close"), true, v -> {
            root.removeView(dim);
            new Thread(() -> {
                boolean ok = Tasks.close(this, it.pkg, true);
                Diag.put("attivita.chiusaSistema", it.pkg + (ok ? "" : " · rifiutato"));
                main.postDelayed(this::refresh, 400);
            }, "mg4-chiudi").start();
        }), Ui.margins(new LinearLayout.LayoutParams(-2, dp(60)), dp(14), 0, 0, 0));
        card.addView(btns, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(26), 0, 0));
        dim.setOnClickListener(v -> root.removeView(dim));
        dim.addView(card, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        root.addView(dim, new FrameLayout.LayoutParams(-1, -1));
    }

    private void closeAll() {
        new Thread(() -> {
            Tasks.Snapshot s = Tasks.read(this);
            int n = 0;
            for (Tasks.Item it : s.items) if (it.closable && Tasks.close(this, it.pkg)) n++;
            Diag.put("attivita.chiuseTutte", n + " app");
            main.postDelayed(this::refresh, 400);
        }, "mg4-chiudi").start();
    }

    // ---- scheda «Sistema»

    private static final String NA = "non disponibile";

    private void showSys(com.mg4.launcher.svc.SysStats.Snapshot s) {
        list.removeAllViews();
        String na = tr(NA, "not available");
        // riquadri: CPU, memoria, spazio, acceso da
        LinearLayout tiles = Ui.row(this);
        tiles.addView(tile("CPU", s.cpuTotal < 0 ? na : Math.round(s.cpuTotal) + "%",
                s.freqMhz.length + tr(" core", " cores") + (s.maxFreqMhz > 0 ? " · max " + s.maxFreqMhz + " MHz" : ""),
                s.cpuTotal < 0 ? -1 : s.cpuTotal / 100f), Ui.lpWeight(0, -2, 1));
        long used = s.ramTotalKb - s.ramAvailKb;
        tiles.addView(tile(tr("Memoria", "Memory"), s.ramTotalKb > 0 ? mb(used) : na,
                s.ramTotalKb > 0 ? tr("su ", "of ") + mb(s.ramTotalKb) + " · " + mb(s.ramAvailKb) + tr(" liberi", " free") : "",
                s.ramTotalKb > 0 ? used / (float) s.ramTotalKb : -1), Ui.margins(Ui.lpWeight(0, -2, 1), dp(12), 0, 0, 0));
        String life = s.emmcLife == null ? "" : tr(" · usura eMMC ", " · eMMC wear ") + s.emmcLife
                + (s.emmcEol == null ? "" : " (" + (L.it() ? s.emmcEol : s.emmcEol.equals("normale") ? "normal"
                : s.emmcEol.equals("attenzione") ? "warning" : "urgent") + ")");
        tiles.addView(tile(tr("Spazio interno", "Internal storage"), s.dataTotal > 0 ? mb((s.dataTotal - s.dataFree) / 1024) : na,
                s.dataTotal > 0 ? tr("su ", "of ") + mb(s.dataTotal / 1024) + life : "",
                s.dataTotal > 0 ? (s.dataTotal - s.dataFree) / (float) s.dataTotal : -1), Ui.margins(Ui.lpWeight(0, -2, 1), dp(12), 0, 0, 0));
        long m = s.uptimeMs / 60000;
        tiles.addView(tile(tr("Acceso da", "Up for"), m >= 60 ? (m / 60) + " h " + (m % 60) + " min" : m + " min",
                tr("dall'avvio dell'unità", "since the unit started"), -1), Ui.margins(Ui.lpWeight(0, -2, 1), dp(12), 0, 0, 0));
        list.addView(tiles, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(4), 0, 0));

        LinearLayout two = Ui.row(this);
        two.setGravity(Gravity.TOP);
        LinearLayout left = Ui.column(this), right = Ui.column(this);
        two.addView(left, Ui.lpWeight(0, -2, 1));
        two.addView(right, Ui.margins(Ui.lpWeight(0, -2, 1), dp(12), 0, 0, 0));
        list.addView(two);

        // core
        left.addView(section(tr("CORE DELLA CPU", "CPU CORES")));
        LinearLayout cores = Ui.column(this);
        cores.setPadding(dp(22), dp(14), dp(22), dp(14));
        cores.setBackground(Ui.panelBg(Theme.glass(t), dp(24)));
        int n = Math.max(s.cpuCore.length, s.freqMhz.length);
        if (n == 0) cores.addView(note(na));
        for (int i = 0; i < n; i++) {
            float pct = i < s.cpuCore.length ? s.cpuCore[i] : -1;
            int f = i < s.freqMhz.length ? s.freqMhz[i] : -1;
            cores.addView(bar("Core " + i, pct < 0 ? "–" : Math.round(pct) + "%", f > 0 ? f + " MHz" : (f == -1 ? tr("spento", "off") : ""),
                    pct < 0 ? 0 : pct / 100f));
        }
        left.addView(cores);
        // temperature
        left.addView(section(tr("TEMPERATURE", "TEMPERATURES")));
        LinearLayout temps = Ui.column(this);
        temps.setPadding(dp(22), dp(10), dp(22), dp(10));
        temps.setBackground(Ui.panelBg(Theme.glass(t), dp(24)));
        if (s.temps.isEmpty()) temps.addView(note(na));
        for (String[] x : s.temps) temps.addView(kv(x[0], x[1]));
        left.addView(temps);

        // processi
        right.addView(section(tr("PROCESSI CHE USANO PIÙ CPU (SOLO LETTURA)", "TOP PROCESSES BY CPU (READ-ONLY)")));
        LinearLayout pr = Ui.column(this);
        pr.setPadding(dp(22), dp(10), dp(22), dp(10));
        pr.setBackground(Ui.panelBg(Theme.glass(t), dp(24)));
        if (!s.procsVisible) pr.addView(note(tr("Il sistema non lascia vedere i processi degli altri: " + NA + ".",
                "The system does not expose other processes: not available.")));
        else if (s.top.isEmpty()) pr.addView(note(tr("Nessun processo sopra lo 0,5% in questo momento.", "No process above 0.5% right now.")));
        for (com.mg4.launcher.svc.SysStats.Proc p : s.top) {
            String name = p.name;
            int slash = name.lastIndexOf('/');
            if (slash >= 0 && slash < name.length() - 1) name = name.substring(slash + 1);
            pr.addView(kv(name, String.format(Locale.ROOT, "%.1f%%", p.cpu) + (p.rssKb > 0 ? "  ·  " + mb(p.rssKb) : "")));
        }
        right.addView(pr);
    }

    private View tile(String label, String value, String sub, float frac) {
        LinearLayout b = Ui.column(this);
        b.setPadding(dp(22), dp(14), dp(22), dp(16));
        b.setBackground(Ui.panelBg(Theme.glass(t), dp(24)));
        b.addView(Ui.text(this, label, 17, t.sub, Ui.MEDIUM));
        TextView v = Ui.text(this, value, 34, t.text, Ui.MEDIUM);
        v.setSingleLine(true);
        b.addView(v, Ui.margins(new LinearLayout.LayoutParams(-2, -2), 0, dp(4), 0, 0));
        TextView st = Ui.text(this, sub, 16, t.sub, Ui.REGULAR);
        st.setMaxLines(2);
        b.addView(st);
        if (frac >= 0) b.addView(meter(frac), Ui.margins(new LinearLayout.LayoutParams(-1, dp(10)), 0, dp(10), 0, 0));
        return b;
    }

    private View meter(float frac) {
        float f = Math.max(0, Math.min(1, frac));
        LinearLayout track = Ui.row(this);
        track.setBackground(Ui.round(t.track, dp(5)));
        View fill = new View(this);
        fill.setBackground(Ui.round(f > 0.85f ? 0xFFE5484D : f > 0.7f ? 0xFFF2A33A : t.accent, dp(5)));
        track.addView(fill, new LinearLayout.LayoutParams(0, -1, Math.max(0.0001f, f)));
        track.addView(new View(this), new LinearLayout.LayoutParams(0, -1, Math.max(0.0001f, 1 - f)));
        return track;
    }

    private View bar(String label, String value, String sub, float frac) {
        LinearLayout r = Ui.row(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(5), 0, dp(5));
        r.addView(Ui.text(this, label, 18, t.text, Ui.REGULAR), new LinearLayout.LayoutParams(dp(90), -2));
        r.addView(meter(frac), Ui.margins(Ui.lpWeight(0, dp(10), 1), dp(8), 0, dp(14), 0));
        TextView v = Ui.text(this, value, 18, t.text, Ui.MEDIUM);
        v.setGravity(Gravity.END);
        r.addView(v, new LinearLayout.LayoutParams(dp(64), -2));
        TextView s2 = Ui.text(this, sub, 16, t.sub, Ui.REGULAR);
        s2.setGravity(Gravity.END);
        r.addView(s2, new LinearLayout.LayoutParams(dp(110), -2));
        return r;
    }

    private View kv(String k, String v) {
        LinearLayout r = Ui.row(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(6), 0, dp(6));
        TextView a = Ui.text(this, k, 18, t.text, Ui.REGULAR);
        a.setSingleLine(true);
        a.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        r.addView(a, Ui.lpWeight(0, -2, 1));
        r.addView(Ui.text(this, v, 18, t.text, Ui.MEDIUM), Ui.margins(new LinearLayout.LayoutParams(-2, -2), dp(14), 0, 0, 0));
        return r;
    }
}

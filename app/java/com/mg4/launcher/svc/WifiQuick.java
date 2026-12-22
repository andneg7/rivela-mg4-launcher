package com.mg4.launcher.svc;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.wifi.ScanResult;
import android.net.wifi.WifiConfiguration;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import com.mg4.launcher.L;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 1.0.1.104: «Collega al Wi-Fi conosciuto» (Impostazioni › Rete). Accende il Wi-Fi se serve, fa subito una
 * ricerca, sceglie tra le reti salvate quella visibile con il segnale migliore e ci si collega, senza aspettare
 * i tempi della ricerca automatica di Android. Lo stato passa al chiamante con frasi brevi.
 * 18/11/2026: anche in automatico per 2 minuti dopo l'accensione del launcher (startAuto, vedi in fondo).
 */
public final class WifiQuick {
    public interface Listener {
        /** sul thread principale; done = finito (riuscito o no) */
        void status(String text, boolean done, boolean ok);
    }

    private static volatile boolean busy;
    /** esito dell'ultimo tentativo, per la ricerca automatica */
    static final int R_OK = 1, R_WIFI_OFF = 2, R_NO_SAVED = 3, R_NOT_IN_RANGE = 4, R_FAIL = 5;
    private static volatile int lastResult;

    private WifiQuick() { }

    private static String tr(String it, String en) { return L.it() ? it : en; }

    private static String plain(String ssid) {
        if (ssid == null) return "";
        if (ssid.length() > 1 && ssid.startsWith("\"") && ssid.endsWith("\"")) return ssid.substring(1, ssid.length() - 1);
        return ssid;
    }

    public static void connect(Context c, Listener l) { connect(c, l, false); }

    /**
     * auto = true (ricerca automatica dopo l'accensione, 18/11/2026): non accende il Wi-Fi se è spento (l'utente può
     * averlo spento apposta) e il listener può essere null (nessun messaggio sullo schermo).
     */
    static void connect(Context c, Listener l, boolean auto) {
        if (busy) return;
        busy = true;
        lastResult = 0;
        final Context app = c.getApplicationContext();
        final Handler main = new Handler(Looper.getMainLooper());
        final WifiManager wm = (WifiManager) app.getSystemService(Context.WIFI_SERVICE);
        if (wm == null) {
            finish(l, main, tr("Wi-Fi non disponibile", "Wi-Fi not available"), false);
            return;
        }
        final long t0 = SystemClock.elapsedRealtime();
        new Thread(() -> {
            try {
                // 1. Wi-Fi acceso
                if (!wm.isWifiEnabled()) {
                    if (auto) {
                        lastResult = R_WIFI_OFF;
                        finish(l, main, tr("Wi-Fi spento", "Wi-Fi off"), false);
                        return;
                    }
                    post(l, main, tr("Accendo il Wi-Fi…", "Turning Wi-Fi on…"));
                    wm.setWifiEnabled(true);
                    for (int i = 0; i < 40 && wm.getWifiState() != WifiManager.WIFI_STATE_ENABLED; i++) Thread.sleep(150);
                    if (wm.getWifiState() != WifiManager.WIFI_STATE_ENABLED) {
                        finish(l, main, tr("Il Wi-Fi non si accende", "Wi-Fi does not turn on"), false);
                        return;
                    }
                }
                // 2. reti salvate
                List<WifiConfiguration> saved = wm.getConfiguredNetworks();
                if (saved == null || saved.isEmpty()) {
                    lastResult = R_NO_SAVED;
                    finish(l, main, tr("Nessuna rete Wi-Fi salvata", "No saved Wi-Fi networks"), false);
                    return;
                }
                Map<String, WifiConfiguration> bySsid = new HashMap<>();
                for (WifiConfiguration wc : saved) if (wc.SSID != null) bySsid.put(plain(wc.SSID), wc);
                // 3. ricerca subito (risultati appena pronti, al massimo 6 s)
                post(l, main, tr("Cerco le reti…", "Scanning…"));
                final Object lock = new Object();
                final boolean[] ready = {false};
                BroadcastReceiver rc = new BroadcastReceiver() {
                    @Override public void onReceive(Context ctx, Intent i) {
                        synchronized (lock) {
                            ready[0] = true;
                            lock.notifyAll();
                        }
                    }
                };
                app.registerReceiver(rc, new IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION));
                try {
                    boolean started = wm.startScan();
                    synchronized (lock) {
                        long end = SystemClock.elapsedRealtime() + (started ? 6000 : 500);
                        while (!ready[0] && SystemClock.elapsedRealtime() < end) lock.wait(Math.max(1, end - SystemClock.elapsedRealtime()));
                    }
                } finally {
                    try {
                        app.unregisterReceiver(rc);
                    } catch (Exception ignored) {
                    }
                }
                List<ScanResult> res = wm.getScanResults();
                ScanResult best = null;
                for (ScanResult r : res) {
                    if (r.SSID == null || !bySsid.containsKey(r.SSID)) continue;
                    if (best == null || r.level > best.level) best = r;
                }
                Diag.put("wifi.rapido.ricerca", (res == null ? 0 : res.size()) + " reti visibili, " + bySsid.size()
                        + " salvate · scelta " + (best == null ? "nessuna" : best.SSID + " " + best.level + " dBm"));
                if (best == null) {
                    lastResult = R_NOT_IN_RANGE;
                    finish(l, main, tr("Nessuna rete conosciuta in vista", "No known network in range"), false);
                    return;
                }
                // 4. già collegati a quella?
                WifiInfo wi = wm.getConnectionInfo();
                if (wi != null && best.SSID.equals(plain(wi.getSSID())) && wi.getSupplicantState() == android.net.wifi.SupplicantState.COMPLETED) {
                    lastResult = R_OK;
                    finish(l, main, tr("Già collegato a ", "Already on ") + best.SSID, true);
                    return;
                }
                // 5. collegamento
                post(l, main, tr("Collego a ", "Connecting to ") + best.SSID + "…");
                WifiConfiguration wc = bySsid.get(best.SSID);
                boolean en = wm.enableNetwork(wc.networkId, true);
                wm.reconnect();
                for (int i = 0; i < 100; i++) {
                    Thread.sleep(150);
                    WifiInfo now = wm.getConnectionInfo();
                    if (now != null && best.SSID.equals(plain(now.getSSID())) && now.getIpAddress() != 0) {
                        long ms = SystemClock.elapsedRealtime() - t0;
                        Diag.put("wifi.rapido", (auto ? "auto: " : "") + "collegato a " + best.SSID + " in " + ms / 100 / 10f + " s");
                        lastResult = R_OK;
                        finish(l, main, tr("Collegato a ", "Connected to ") + best.SSID, true);
                        return;
                    }
                }
                Diag.put("wifi.rapido", (auto ? "auto: " : "") + "nessun collegamento a " + best.SSID + " (enableNetwork " + en + ")");
                lastResult = R_FAIL;
                finish(l, main, tr("Non riesco a collegarmi a ", "Could not connect to ") + best.SSID, false);
            } catch (Throwable e) {
                Diag.error("wifi.rapido", e.toString());
                finish(l, main, tr("Errore: ", "Error: ") + e.getMessage(), false);
            }
        }, "mg4-wifi").start();
    }

    private static void post(Listener l, Handler main, String s) {
        if (l != null) main.post(() -> l.status(s, false, false));
    }

    private static void finish(Listener l, Handler main, String s, boolean ok) {
        if (lastResult == 0) lastResult = ok ? R_OK : R_FAIL;
        busy = false;
        if (l != null) main.post(() -> l.status(s, true, ok));
    }

    // ---- ricerca automatica dopo l'accensione (18/11/2026) -------------------------------------------------------
    // Android, dopo l'accensione, cerca le reti con pause sempre più lunghe: lo spot del telefono acceso dopo l'auto
    // arriva tardi. Per 60 minuti (pause crescenti, vedi autoEvery; contate dall'inizio di un tentativo), si fa la stessa ricerca del tasto
    // «Wi-Fi rapido» in modo automatico (senza accendere il Wi-Fi, senza messaggi), solo se non c'è già un Wi-Fi
    // collegato con Internet. Si ferma appena collegato, dopo 60 minuti, senza reti salvate o con il Wi-Fi spento.
    // Interruttore: Prefs.wifiAutoSearch() (preferenza «wifiAutoRicerca», acceso di serie). Log: wifi.auto.

    // 14/12/2026 (chat N): dopo un clima remoto di oltre 10 minuti i 2 minuti erano finiti e la rete salvata non veniva
    // più cercata. Ora la ricerca dura 60 minuti con pause crescenti: ogni 10 s per i primi 2 minuti, ogni 30 s fino
    // a 15 minuti, poi ogni 60 s (un tentativo è uno scan di pochi secondi: consumo basso).
    private static final long AUTO_FOR_MS = 3_600_000;

    private static long autoEvery(long elapsed) {
        if (elapsed < 120_000) return 10_000;
        if (elapsed < 900_000) return 30_000;
        return 60_000;
    }
    private static boolean autoStarted;

    public static synchronized void startAuto(Context c) {
        if (autoStarted) return;   // una volta per avvio del launcher
        autoStarted = true;
        final Context app = c.getApplicationContext();
        if (!new com.mg4.launcher.ui.Prefs(app).wifiAutoSearch()) {
            Diag.put("wifi.auto", "spenta nelle Impostazioni");
            return;
        }
        final java.text.SimpleDateFormat hm = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.ITALY);
        // 22/12/2026: durate col tempo dall'accensione, non con l'ora: appena accesa l'auto segna le 01:00 e quando arriva
        // l'ora vera i 60 minuti risultavano già passati (log 19-21/12: ricerca finita dopo un solo tentativo)
        final long t0 = SystemClock.elapsedRealtime();
        final String from = hm.format(new java.util.Date());
        Diag.put("wifi.auto", "parte alle " + from);
        Thread t = new Thread(() -> {
            int tries = 0;
            String why = "60 minuti passati";
            try {
                while (SystemClock.elapsedRealtime() - t0 < AUTO_FOR_MS) {
                    if (wifiWithInternet(app)) {
                        why = (tries == 0 ? "già collegato con Internet" : "collegato") + " alle " + hm.format(new java.util.Date());
                        break;
                    }
                    long start = SystemClock.elapsedRealtime();
                    if (!busy) {
                        tries++;
                        connect(app, null, true);
                        while (busy && SystemClock.elapsedRealtime() - start < 20_000) Thread.sleep(200);   // un tentativo dura al massimo ~6 + 15 s
                        int r = lastResult;
                        if (r == R_WIFI_OFF) { why = "Wi-Fi spento"; break; }
                        if (r == R_NO_SAVED) { why = "nessuna rete salvata"; break; }
                    }
                    long wait = autoEvery(start - t0) - (SystemClock.elapsedRealtime() - start);
                    if (wait > 0) Thread.sleep(wait);
                }
                if (why.startsWith("60 minuti") && wifiWithInternet(app)) why = "collegato alle " + hm.format(new java.util.Date());
            } catch (Throwable e) {
                why = "errore " + e;
            }
            Diag.put("wifi.auto", "parte alle " + from + " · " + tries + " tentativi · fine: " + why);
        }, "mg4-wifi-auto");
        t.setDaemon(true);
        t.start();
    }

    /** true se c'è un Wi-Fi collegato con Internet verificato da Android. */
    private static boolean wifiWithInternet(Context c) {
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            for (android.net.Network n : cm.getAllNetworks()) {
                android.net.NetworkCapabilities nc = cm.getNetworkCapabilities(n);
                if (nc != null && nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)
                        && nc.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)) return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }
}

package com.mg4.launcher.svc;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.wifi.ScanResult;
import android.net.wifi.SupplicantState;
import android.net.wifi.WifiConfiguration;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Impostazioni › Wi-Fi (Chat N, 22/11/2026): elenco delle reti vicine, collegamento (salvate, aperte o con password)
 * e «dimentica». Android 9 della SWI68: WifiManager classico (addNetwork / enableNetwork), il launcher ha la firma
 * platform. Le risposte arrivano sempre sul thread principale.
 */
public final class WifiList {

    /** Una rete vista nella ricerca (le stesse reti con più antenne compaiono una volta, col segnale più forte). */
    public static final class Net {
        public String ssid;
        /** 0-4 tacche */
        public int bars;
        public int rssi;
        /** "", "WEP", "PSK" (WPA/WPA2), "EAP" (aziendale: non si collega da qui) */
        public String security;
        public boolean saved, connected;
        int netId = -1;

        public boolean open() {
            return security.isEmpty();
        }
    }

    public interface OnList {
        void done(List<Net> nets);
    }

    public interface OnResult {
        /** ok: collegata; msg: testo breve per l'utente */
        void done(boolean ok, String msg);
    }

    private static final Handler H = new Handler(Looper.getMainLooper());

    private WifiList() {
    }

    private static WifiManager wm(Context c) {
        return (WifiManager) c.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
    }

    static String plain(String ssid) {
        if (ssid == null) return "";
        if (ssid.length() > 1 && ssid.startsWith("\"") && ssid.endsWith("\"")) return ssid.substring(1, ssid.length() - 1);
        return ssid;
    }

    private static String security(String caps) {
        if (caps == null) return "";
        if (caps.contains("EAP")) return "EAP";
        if (caps.contains("PSK") || caps.contains("SAE")) return "PSK";
        if (caps.contains("WEP")) return "WEP";
        return "";
    }

    /** nome e segnale della rete collegata ora («AndroidAP · segnale ottimo»), o "" */
    public static String connectedSummary(Context c, boolean it) {
        try {
            WifiInfo wi = wm(c).getConnectionInfo();
            if (wi == null || wi.getSupplicantState() != SupplicantState.COMPLETED) return "";
            String n = plain(wi.getSSID());
            if (n.isEmpty() || "<unknown ssid>".equals(n)) return "";
            int b = WifiManager.calculateSignalLevel(wi.getRssi(), 5);
            String[] q = it ? new String[]{"debole", "debole", "discreto", "buono", "ottimo"}
                    : new String[]{"weak", "weak", "fair", "good", "excellent"};
            return n + (it ? " · segnale " : " · ") + q[Math.max(0, Math.min(4, b))] + (it ? "" : " signal");
        } catch (Throwable t) {
            return "";
        }
    }

    /** Elenco subito (ultima ricerca) e, se {@code scan}, di nuovo quando finisce una ricerca nuova (max ~8 s). */
    public static void list(Context c, boolean scan, OnList cb) {
        final Context app = c.getApplicationContext();
        H.post(() -> cb.done(read(app)));
        if (!scan) return;
        final boolean[] fired = {false};
        final BroadcastReceiver[] rx = new BroadcastReceiver[1];
        Runnable finish = () -> {
            if (fired[0]) return;
            fired[0] = true;
            try {
                app.unregisterReceiver(rx[0]);
            } catch (Throwable ignored) {
            }
            cb.done(read(app));
        };
        rx[0] = new BroadcastReceiver() {
            @Override
            public void onReceive(Context ctx, Intent i) {
                H.post(finish);
            }
        };
        try {
            app.registerReceiver(rx[0], new IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION));
            boolean started = wm(app).startScan();
            Diag.put("wifi.elenco", "ricerca " + (started ? "avviata" : "rifiutata dal sistema"));
        } catch (Throwable t) {
            Diag.put("wifi.elenco", "ricerca: " + t);
        }
        H.postDelayed(finish, 8000);
    }

    private static List<Net> read(Context app) {
        List<Net> out = new ArrayList<>();
        try {
            WifiManager w = wm(app);
            if (w == null || !w.isWifiEnabled()) return out;
            Map<String, Integer> savedIds = new HashMap<>();
            List<WifiConfiguration> cfg = w.getConfiguredNetworks();
            if (cfg != null) for (WifiConfiguration wc : cfg) if (wc.SSID != null) savedIds.put(plain(wc.SSID), wc.networkId);
            String now = "";
            WifiInfo wi = w.getConnectionInfo();
            if (wi != null && wi.getSupplicantState() == SupplicantState.COMPLETED) now = plain(wi.getSSID());
            Map<String, Net> by = new HashMap<>();
            List<ScanResult> res = w.getScanResults();
            if (res != null) for (ScanResult r : res) {
                if (r.SSID == null || r.SSID.trim().isEmpty()) continue;   // reti nascoste
                Net n = by.get(r.SSID);
                if (n != null && n.rssi >= r.level) continue;
                if (n == null) {
                    n = new Net();
                    by.put(r.SSID, n);
                }
                n.ssid = r.SSID;
                n.rssi = r.level;
                n.bars = Math.min(4, WifiManager.calculateSignalLevel(r.level, 5));
                n.security = security(r.capabilities);
                Integer id = savedIds.get(r.SSID);
                n.saved = id != null;
                n.netId = id != null ? id : -1;
                n.connected = r.SSID.equals(now);
            }
            out.addAll(by.values());
            Collections.sort(out, (a, b) -> a.connected != b.connected ? (a.connected ? -1 : 1) : b.rssi - a.rssi);
        } catch (Throwable t) {
            Diag.put("wifi.elenco", "lettura: " + t);
        }
        return out;
    }

    /** Collega a una rete: salvata o aperta subito; con password nuova la salva prima. */
    public static void connect(Context c, Net n, String password, boolean it, OnResult cb) {
        final Context app = c.getApplicationContext();
        new Thread(() -> {
            boolean ok = false, changed = false, restored = false;
            String oldSecret = null;
            String msg;
            try {
                WifiManager w = wm(app);
                int id = n.netId;
                // Rete salvata con password nuova: Android 9 non tiene due reti con lo stesso nome e la stessa
                // protezione (addNetwork sovrascrive quella che c'è), quindi prima si legge la password vecchia
                // per poterla rimettere se la nuova non si collega (23/11/2026).
                if (id >= 0 && password != null) {
                    oldSecret = storedSecret(w, id, "WEP".equals(n.security));
                    changed = true;
                }
                if (id < 0 || password != null) {
                    WifiConfiguration wc = config(n, password == null ? null : "\"" + password + "\"");
                    if (id >= 0) {
                        wc.networkId = id;              // stessa rete: si cambia solo la password
                        id = w.updateNetwork(wc);
                    } else {
                        id = w.addNetwork(wc);
                    }
                    if (id >= 0) w.saveConfiguration();
                }
                if (id < 0) {
                    msg = it ? "Non riesco a salvare la rete" : "Can't save the network";
                } else {
                    w.disconnect();
                    w.enableNetwork(id, true);
                    w.reconnect();
                    // aspetta il collegamento fino a 15 s
                    for (int i = 0; i < 30 && !ok; i++) {
                        Thread.sleep(500);
                        WifiInfo wi = w.getConnectionInfo();
                        ok = wi != null && wi.getSupplicantState() == SupplicantState.COMPLETED
                                && n.ssid.equals(plain(wi.getSSID()));
                    }
                    if (!ok && n.netId < 0) {
                        w.removeNetwork(id);   // rete nuova che non si collega (password sbagliata?): non la teniamo
                        w.saveConfiguration();
                    }
                    if (!ok && changed) restored = restore(w, n, id, oldSecret);
                    msg = ok ? (it ? "Collegato a " : "Connected to ") + n.ssid
                            : restored ? (it ? "Non collegato: rimessa la password di prima" : "Not connected: previous password restored")
                            : (it ? "Non collegato: controlla la password o il segnale" : "Not connected: check the password or signal");
                }
            } catch (Throwable t) {
                msg = it ? "Errore nel collegamento" : "Connection error";
                Diag.put("wifi.collega", n.ssid + ": " + t);
            }
            Diag.put("wifi.collega", n.ssid + " (" + (n.security.isEmpty() ? "aperta" : n.security)
                    + (n.saved ? ", salvata" : "") + "): " + (ok ? "collegata" : "non collegata")
                    + (changed ? ", password nuova" + (ok ? "" : restored ? ", rimessa la vecchia"
                    : oldSecret == null ? ", vecchia non leggibile" : ", vecchia non rimessa") : ""));
            final boolean fOk = ok;
            final String fMsg = msg;
            H.post(() -> cb.done(fOk, fMsg));
        }, "mg4-wifi-collega").start();
    }

    /** Configurazione della rete; secret = password già tra virgolette (o in esadecimale), null per le reti aperte. */
    private static WifiConfiguration config(Net n, String secret) {
        WifiConfiguration wc = new WifiConfiguration();
        wc.SSID = "\"" + n.ssid + "\"";
        if (n.open()) {
            wc.allowedKeyManagement.set(WifiConfiguration.KeyMgmt.NONE);
        } else if ("WEP".equals(n.security)) {
            wc.allowedKeyManagement.set(WifiConfiguration.KeyMgmt.NONE);
            wc.allowedAuthAlgorithms.set(WifiConfiguration.AuthAlgorithm.OPEN);
            wc.allowedAuthAlgorithms.set(WifiConfiguration.AuthAlgorithm.SHARED);
            wc.wepKeys[0] = secret;
            wc.wepTxKeyIndex = 0;
        } else {
            wc.preSharedKey = secret;
        }
        return wc;
    }

    /**
     * Password salvata di una rete, così com'è nel sistema (tra virgolette o esadecimale), o null se non si legge.
     * getConfiguredNetworks la nasconde («*»): serve getPrivilegedConfiguredNetworks (metodo nascosto di API 28)
     * col permesso READ_WIFI_CREDENTIAL, concesso al launcher dalla firma platform. Mai scritta nel log.
     */
    private static String storedSecret(WifiManager w, int id, boolean wep) {
        try {
            Object res = WifiManager.class.getMethod("getPrivilegedConfiguredNetworks").invoke(w);
            if (!(res instanceof List)) return null;
            for (Object o : (List<?>) res) {
                if (!(o instanceof WifiConfiguration)) continue;
                WifiConfiguration wc = (WifiConfiguration) o;
                if (wc.networkId != id) continue;
                String s = wep ? (wc.wepKeys != null ? wc.wepKeys[0] : null) : wc.preSharedKey;
                return s == null || s.isEmpty() || "*".equals(s) ? null : s;
            }
        } catch (Throwable t) {
            Diag.put("wifi.collega", "password vecchia non leggibile: " + t.getClass().getSimpleName());
        }
        return null;
    }

    /** Rimette la password di prima sulla stessa rete e la ricollega; false se non c'era o non si salva. */
    private static boolean restore(WifiManager w, Net n, int id, String oldSecret) {
        if (oldSecret == null) return false;
        try {
            WifiConfiguration wc = config(n, oldSecret);
            wc.networkId = id;
            if (w.updateNetwork(wc) < 0) return false;
            w.saveConfiguration();
            w.enableNetwork(id, true);   // la password sbagliata l'ha disattivata: la si riattiva
            w.reconnect();
            return true;
        } catch (Throwable t) {
            Diag.put("wifi.collega", "password vecchia non rimessa: " + t.getClass().getSimpleName());
            return false;
        }
    }

    /** Dimentica una rete salvata. */
    public static boolean forget(Context c, Net n) {
        try {
            WifiManager w = wm(c);
            boolean ok = n.netId >= 0 && w.removeNetwork(n.netId);
            if (ok) w.saveConfiguration();
            Diag.put("wifi.dimentica", n.ssid + ": " + (ok ? "fatto" : "non riuscito"));
            return ok;
        } catch (Throwable t) {
            Diag.put("wifi.dimentica", n.ssid + ": " + t);
            return false;
        }
    }
}

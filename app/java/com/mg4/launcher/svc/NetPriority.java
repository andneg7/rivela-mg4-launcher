package com.mg4.launcher.svc;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;

/**
 * «Wi-Fi prima del 4G» (Impostazioni › Sistema): quando c'è un Wi-Fi con Internet funzionante (validato da Android)
 * tutto il traffico del launcher (aggiornamenti, loghi, copertine, log) passa da lì; altrimenti dalla rete
 * predefinita del sistema (il 4G). Le altre app seguono la scelta di Android.
 * Nel log: elenco delle reti con tipo, interfaccia, Internet verificato e quale è la predefinita del sistema.
 */
public final class NetPriority {
    private static ConnectivityManager cm;
    private static Context app;
    private static Network bound;

    private NetPriority() { }

    public static synchronized void start(Context c) {
        if (cm != null) return;
        app = c.getApplicationContext();
        cm = (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) return;
        try {
            cm.registerNetworkCallback(new NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), new ConnectivityManager.NetworkCallback() {
                @Override public void onAvailable(Network n) { apply(); }
                @Override public void onLost(Network n) { apply(); }
                @Override public void onCapabilitiesChanged(Network n, NetworkCapabilities nc) { apply(); }
            });
        } catch (Throwable e) {
            Diag.put("rete.priorita", "non disponibile: " + e);
        }
        apply();
        probeSim(app);
        AppNetBlock.start(app);   // blocco del 4G per le app scelte (spento di serie)
    }

    // La lettura ogni secondo dell'interruttore MG «Intrattenimento online» (chiave rete.intrattenimento, con logcat
    // del sistema quando si rispegneva) è stata tolta il 26/11/2026: era solo diagnostica. Resta la lettura una tantum
    // all'avvio in probeSim (rete.datiMobili).

    /**
     * Diagnostica del 4G dell'auto: interruttore «dati» del sistema MG (IDataUsageService.getDataEnabled) e modalità
     * privacy (IGdprService.getPrivacyEnabled). Lo stato del piano dati (credito, scadenza) l'unità non lo conosce.
     */
    private static void probeSim(Context c) {
        bindRead(c, "com.saicmotor.service.systemsettings.IDataUsageService", 4, "rete.datiMobili",
                v -> v == 1 ? "intrattenimento online acceso (APN2)" : v == 0
                        ? "intrattenimento online SPENTO (Impostazioni MG › Gestione del traffico dati)" : "valore " + v);
        bindRead(c, "com.saicmotor.service.systemsettings.IGdprService", 2, "rete.privacy",
                v -> v != 0 ? "connessione consentita (normale)" : "connessione bloccata (icona aereo)");
        probeFlow(c);
        // il server MG può rispondere solo a connessione avviata: seconda lettura dopo 3 minuti
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> probeFlow(c), 180_000);
    }

    /**
     * Traffico del piano dati 4G (totale / usato / rimanente) come lo mostra Impostazioni MG › Gestione del traffico dati:
     * servizio veicolo SAIC, expand(2) con risposta JSON {"data":{"totalTraffic","usedTraffic","remainingTraffic"}}.
     * Solo lettura, finisce nel log come «rete.pianoDati».
     */
    /** 1.0.1.108: ultimo piano dati letto (MB), per Impostazioni. -1 = non letto. */
    public static volatile long planTotal = -1, planUsed = -1, planLeft = -1, planAt;
    public static volatile String planError = "";

    /** Rilettura dalle Impostazioni (pulsante «Aggiorna»); onDone sul thread principale. */
    public static void refreshPlan(Context c, Runnable onDone) {
        pending = onDone;
        probeFlow(c.getApplicationContext());
    }

    private static volatile Runnable pending;

    private static void planDone() {
        Runnable r = pending;
        pending = null;
        if (r != null) new android.os.Handler(android.os.Looper.getMainLooper()).post(r);
    }

    private static void probeFlow(Context c) {
        final String key = "rete.pianoDati";
        try {
            android.content.Intent i = new android.content.Intent("com.saic.vehicle.VehicleService");
            i.setPackage("com.saicvehicleservice");
            final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
            android.content.ServiceConnection conn = new android.content.ServiceConnection() {
                boolean done;
                void finish() {
                    if (done) return;
                    done = true;
                    try { c.unbindService(this); } catch (Throwable ignored) { }
                }
                @Override public void onServiceConnected(android.content.ComponentName n, android.os.IBinder b) {
                    android.os.Binder cb = new android.os.Binder() {
                        @Override protected boolean onTransact(int code, android.os.Parcel d, android.os.Parcel r, int f)
                                throws android.os.RemoteException {
                            if (code < 1 || code > 3) return super.onTransact(code, d, r, f);
                            d.enforceInterface("com.saicvehicleservice.inteface.IExpandCallback");
                            String msg;
                            if (code == 1) msg = flowText(d.readString());
                            else if (code == 2) { int st = d.readInt(); msg = "non disponibile (errore " + st + ": " + d.readString() + ")"; }
                            else msg = "non disponibile (" + d.readString() + ")";
                            Diag.put(key, msg);
                            if (code != 1) planError = msg;
                            planDone();
                            if (r != null) r.writeNoException();
                            h.post(() -> finish());
                            return true;
                        }
                    };
                    cb.attachInterface(null, "com.saicvehicleservice.inteface.IExpandCallback");
                    new Thread(() -> {
                        android.os.Parcel d = android.os.Parcel.obtain(), r = android.os.Parcel.obtain();
                        try {
                            d.writeInterfaceToken("com.saicvehicleservice.IVehicleAidlInterface");
                            d.writeInt(2);
                            d.writeStrongBinder(cb);
                            b.transact(27, d, r, 0);
                            r.readException();
                            String ret = r.readString();
                            if (ret != null && !ret.isEmpty()) Diag.put("rete.pianoDatiRisposta", ret);
                        } catch (Throwable e) {
                            Diag.put(key, "non letto: " + e);
                            planError = "non letto";
                            planDone();
                            h.post(() -> finish());
                        } finally {
                            d.recycle();
                            r.recycle();
                        }
                    }, "mg4-traffico").start();
                    // se il server non risponde entro 60 s lo si dice nel log (è già un indizio)
                    h.postDelayed(() -> {
                        if (!done) {
                            Diag.put(key, "nessuna risposta dal server MG in 60 s");
                            planError = "nessuna risposta dal server MG";
                            planDone();
                        }
                        finish();
                    }, 60_000);
                }
                @Override public void onServiceDisconnected(android.content.ComponentName n) { }
            };
            if (!c.bindService(i, conn, Context.BIND_AUTO_CREATE)) {
                Diag.put(key, "servizio veicolo non trovato");
                planError = "servizio veicolo non trovato";
                planDone();
            }
        } catch (Throwable e) {
            Diag.put(key, "non letto: " + e);
            planError = "non letto";
            planDone();
        }
    }

    private static String flowText(String json) {
        try {
            org.json.JSONObject o = new org.json.JSONObject(json).getJSONObject("data");
            long tot = o.optLong("totalTraffic", -1), used = o.optLong("usedTraffic", -1), rem = o.optLong("remainingTraffic", -1);
            planTotal = tot;
            planUsed = used;
            planLeft = rem;
            planAt = System.currentTimeMillis();
            planError = "";
            String pct = tot > 0 && rem >= 0 ? " (" + Math.round(rem * 100.0 / tot) + "% rimasto)" : "";
            return "totale " + tot + ", usato " + used + ", rimanente " + rem + pct + " — " + json;
        } catch (Throwable e) {
            return "risposta: " + json;
        }
    }

    private interface Fmt { String f(int v); }

    private static void bindRead(Context c, String action, int code, String key, Fmt fmt) {
        try {
            android.content.Intent i = new android.content.Intent(action);
            i.setComponent(new android.content.ComponentName("com.saicmotor.service.systemsettings",
                    "com.saicmotor.service.systemsettings.SettingsService"));
            boolean ok = c.bindService(i, new android.content.ServiceConnection() {
                @Override public void onServiceConnected(android.content.ComponentName n, android.os.IBinder b) {
                    new Thread(() -> {
                        android.os.Parcel d = android.os.Parcel.obtain(), r = android.os.Parcel.obtain();
                        try {
                            // il token è quello dell'AIDL dell'SDK (l'azione dell'intent è quella del servizio)
                            d.writeInterfaceToken(action.replace("com.saicmotor.service.systemsettings.", "com.saicmotor.sdk.systemsettings."));
                            b.transact(code, d, r, 0);
                            r.readException();
                            Diag.put(key, fmt.f(r.readInt()));
                        } catch (Throwable e) {
                            Diag.put(key, "non letto: " + e);
                        } finally {
                            d.recycle();
                            r.recycle();
                            try { c.unbindService(this); } catch (Throwable ignored) { }
                        }
                    }, "mg4-sim").start();
                }
                @Override public void onServiceDisconnected(android.content.ComponentName n) { }
            }, Context.BIND_AUTO_CREATE);
            if (!ok) Diag.put(key, "servizio non trovato");
        } catch (Throwable e) {
            Diag.put(key, "non letto: " + e);
        }
    }

    /** C'è un Wi-Fi con Internet funzionante (gli aggiornamenti si scaricano solo così, per non consumare il 4G). */
    public static boolean wifiOk() {
        ConnectivityManager m = cm;
        if (m == null) return false;
        try {
            for (Network n : m.getAllNetworks()) {
                NetworkCapabilities nc = m.getNetworkCapabilities(n);
                if (nc != null && nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                        && nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /** c'è una rete qualsiasi con Internet verificato (Wi-Fi o dati dell'auto) */
    public static boolean internetOk() {
        ConnectivityManager m = cm;
        if (m == null) return false;
        try {
            for (Network n : m.getAllNetworks()) {
                NetworkCapabilities nc = m.getNetworkCapabilities(n);
                if (nc != null && nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static boolean enabled() {
        return app.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE).getBoolean("wifiPrima", true);
    }

    /** Chiamata dalle impostazioni quando si cambia l'opzione. */
    public static void changed() {
        if (cm != null) apply();
    }

    private static synchronized void apply() {
        if (cm == null) return;
        Network wifi = null;
        StringBuilder b = new StringBuilder();
        Network def = null;
        try { def = cm.getActiveNetwork(); } catch (Throwable ignored) { }
        try {
            for (Network n : cm.getAllNetworks()) {
                NetworkCapabilities nc = cm.getNetworkCapabilities(n);
                if (nc == null) continue;
                LinkProperties lp = cm.getLinkProperties(n);
                String kind = nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ? "Wi-Fi"
                        : nc.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ? "cellulare"
                        : nc.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ? "cablata"
                        : nc.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH) ? "Bluetooth"
                        : nc.hasTransport(NetworkCapabilities.TRANSPORT_VPN) ? "VPN" : "altro";
                boolean inet = nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
                boolean ok = nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
                if (b.length() > 0) b.append(" | ");
                b.append(kind).append(' ').append(lp == null ? "?" : lp.getInterfaceName())
                        .append(inet ? (ok ? " Internet ok" : " Internet non verificato") : " senza Internet")
                        .append(n.equals(def) ? " (predefinita)" : "");
                if (wifi == null && inet && ok && nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) wifi = n;
            }
        } catch (Throwable e) {
            b.append("errore ").append(e);
        }
        Diag.put("rete.reti", b.length() == 0 ? "nessuna" : b.toString());
        Network want = enabled() ? wifi : null;
        if (want == null ? bound == null : want.equals(bound)) return;
        try {
            cm.bindProcessToNetwork(want);
            bound = want;
            Diag.put("rete.priorita", want != null ? "launcher sul Wi-Fi (ha Internet)"
                    : enabled() ? "nessun Wi-Fi con Internet: launcher sulla rete del sistema (4G)"
                    : "opzione spenta: launcher sulla rete del sistema");
            Offline.ok();
        } catch (Throwable e) {
            Diag.put("rete.priorita", "errore: " + e);
        }
    }
}

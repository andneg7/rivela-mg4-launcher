package com.mg4.launcher.svc;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.VpnService;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Blocco del 4G per le app scelte (chat N, 03/12/2026; l'utente: «Filtro VPN solo su 4G»).
 *
 * Perché una VPN: per Android 9 il 4G dell'auto è la rete cablata «tbox0» (Ethernet), che Android considera
 * «non a consumo». Risparmio dati, «dati in background» e NetworkPolicyManager.setUidPolicy agiscono solo sulle reti a
 * consumo, quindi sul 4G non farebbero niente. Una VPN locale invece vale per qualsiasi rete.
 *
 * Come funziona: quando la rete predefinita del sistema è tbox0, l'interruttore è acceso e c'è almeno un'app scelta,
 * il launcher apre una VPN che contiene SOLO quelle app (addAllowedApplication). La VPN è un «buco nero»: nessuno legge
 * il tunnel, quindi i pacchetti di quelle app non escono mai (il kernel li scarta quando la coda del tunnel è piena).
 * Il launcher e tutte le altre app non passano dalla VPN. Col Wi-Fi (predefinito appena ha Internet) la VPN si chiude e
 * le app tornano normali. Se il launcher si chiude, la VPN si chiude con lui: le app tornano a usare la rete.
 *
 * Il controllo della rete vive per tutto il processo, come {@link NetPriority} (che lo avvia).
 * Log: bloccoRete.verifica (una volta all'avvio), bloccoRete.rete, bloccoRete.stato, bloccoRete.errore.
 */
public final class AppNetBlock extends VpnService {
    private static final String PREFS = "blocco_rete", K_ON = "acceso", K_APPS = "app";
    private static final String ACTION_ON = "com.mg4.launcher.action.BLOCCO_4G_ON";
    /** la rete deve restare la stessa per qualche secondo (all'accensione tbox0 va e viene ogni secondo) */
    private static final long SETTLE_MS = 4000;

    private static Context app;
    private static ConnectivityManager cm;
    private static Handler handler;
    /** rete predefinita attuale: è il 4G dell'auto (tbox0) */
    private static volatile boolean on4g;
    private static String lastNet = "", lastState = "";
    /** servizio con il tunnel aperto (solo dal thread principale) */
    private static AppNetBlock running;
    /** app contenute nel tunnel aperto, in ordine */
    private static String activeKey = "";

    private ParcelFileDescriptor tun;

    // ------------------------------------------------------------------ controllo (processo del launcher)

    private static final Runnable EVAL = AppNetBlock::eval;

    /** Da {@link NetPriority#start}: una volta per processo. */
    public static synchronized void start(Context c) {
        if (app != null) return;
        app = c.getApplicationContext();
        handler = new Handler(Looper.getMainLooper());
        cm = (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
        verify();
        if (cm == null) return;
        try {
            // rete predefinita del sistema per il launcher: la VPN non contiene il launcher, quindi non la vede
            cm.registerDefaultNetworkCallback(new ConnectivityManager.NetworkCallback() {
                @Override public void onAvailable(Network n) { netChanged(); }
                @Override public void onLost(Network n) { netChanged(); }
                @Override public void onLinkPropertiesChanged(Network n, LinkProperties lp) { netChanged(); }
            });
        } catch (Throwable e) {
            Diag.put("bloccoRete.errore", "rete non osservabile: " + e);
        }
        netChanged();
    }

    /** Dopo un cambio dell'interruttore, dell'elenco o del consenso (dalle Impostazioni). */
    public static void changed() {
        if (handler == null) return;
        handler.removeCallbacks(EVAL);
        handler.post(EVAL);
    }

    private static void netChanged() {
        String iface = "";
        try {
            Network n = cm.getActiveNetwork();
            LinkProperties lp = n == null ? null : cm.getLinkProperties(n);
            if (lp != null && lp.getInterfaceName() != null) iface = lp.getInterfaceName();
        } catch (Throwable e) {
            Diag.put("bloccoRete.errore", "rete non letta: " + e);
        }
        on4g = iface.startsWith("tbox");
        if (!iface.equals(lastNet)) {
            lastNet = iface;
            Diag.put("bloccoRete.rete", iface.isEmpty() ? "nessuna" : iface + (on4g ? " (4G dell'auto)" : ""));
        }
        handler.removeCallbacks(EVAL);
        handler.postDelayed(EVAL, SETTLE_MS);
    }

    /** Apre, aggiorna o chiude il tunnel (thread principale). */
    private static void eval() {
        List<String> list = new ArrayList<>(apps(app));
        Collections.sort(list);
        String key = String.join(",", list);
        boolean consent = consentIntent(app) == null;
        boolean want = enabled(app) && !list.isEmpty() && on4g && consent;
        String why = !enabled(app) ? "interruttore spento" : list.isEmpty() ? "nessuna app scelta"
                : !consent ? "manca il consenso alla VPN" : !on4g ? "rete non 4G (" + (lastNet.isEmpty() ? "nessuna" : lastNet) + ")" : "";
        if (want) {
            if (running != null && key.equals(activeKey)) return;
            try {
                app.startService(new Intent(app, AppNetBlock.class).setAction(ACTION_ON));
            } catch (Throwable e) {
                Diag.put("bloccoRete.errore", "servizio non avviato: " + e);
            }
        } else {
            if (running != null) running.shutdown("spento: " + why);
            else state("spento: " + why);
        }
    }

    private static void state(String s) {
        if (s.equals(lastState)) return;
        lastState = s;
        Diag.put("bloccoRete.stato", s);
    }

    /** Diagnostica una tantum: reti a consumo o no, consenso e finestra della VPN, pagina dati di sistema. */
    private static void verify() {
        StringBuilder b = new StringBuilder();
        try {
            if (cm != null) for (Network n : cm.getAllNetworks()) {
                NetworkCapabilities nc = cm.getNetworkCapabilities(n);
                LinkProperties lp = cm.getLinkProperties(n);
                if (nc == null) continue;
                b.append(lp == null ? "?" : lp.getInterfaceName())
                        .append(nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) ? " non a consumo" : " A CONSUMO")
                        .append(" · ");
            }
        } catch (Throwable e) {
            b.append("reti non lette: ").append(e).append(" · ");
        }
        PackageManager pm = app.getPackageManager();
        boolean dialogs;
        try {
            pm.getPackageInfo("com.android.vpndialogs", 0);
            dialogs = true;
        } catch (PackageManager.NameNotFoundException e) {
            dialogs = false;   // risposta attesa se la radio non ha la finestra del consenso: va nel log qui sotto
        }
        boolean dataPage = false;
        try {
            dataPage = pm.resolveActivity(new Intent(android.provider.Settings.ACTION_DATA_USAGE_SETTINGS), 0) != null;
        } catch (Throwable e) {
            Diag.put("bloccoRete.errore", "pagina dati non controllata: " + e);
        }
        b.append("finestra VPN ").append(dialogs ? "presente" : "ASSENTE")
                .append(" · consenso ").append(consentIntent(app) == null ? "dato" : "da chiedere")
                .append(" · pagina dati di sistema ").append(dataPage ? "presente" : "assente")
                .append(" · interruttore ").append(enabled(app) ? "acceso" : "spento")
                .append(" · app ").append(apps(app).size());
        Diag.put("bloccoRete.verifica", b.toString());
    }

    // ------------------------------------------------------------------ scelte (preferenze proprie)

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static boolean enabled(Context c) {
        return prefs(c).getBoolean(K_ON, false);   // spento di serie
    }

    public static void setEnabled(Context c, boolean on) {
        prefs(c).edit().putBoolean(K_ON, on).apply();
        Diag.put("bloccoRete.interruttore", on ? "acceso" : "spento");
        changed();
    }

    /** Pacchetti scelti (copia). */
    public static Set<String> apps(Context c) {
        return new HashSet<>(prefs(c).getStringSet(K_APPS, Collections.emptySet()));
    }

    public static void setBlocked(Context c, String pkg, boolean block) {
        Set<String> s = apps(c);
        if (block) s.add(pkg);
        else s.remove(pkg);
        prefs(c).edit().putStringSet(K_APPS, s).apply();
        Diag.put("bloccoRete.app", (block ? "bloccata " : "sbloccata ") + pkg + " (" + s.size() + " in tutto)");
        changed();
    }

    /**
     * Si possono bloccare solo le app installate dall'utente (Prime Video, SmartTube…): mai le app di sistema
     * (servizi SAIC, mappe, clima, Android) e mai il launcher.
     */
    public static boolean blockable(Context c, String pkg) {
        if (pkg == null || pkg.equals(c.getPackageName())) return false;
        try {
            ApplicationInfo ai = c.getPackageManager().getApplicationInfo(pkg, 0);
            return (ai.flags & ApplicationInfo.FLAG_SYSTEM) == 0;
        } catch (PackageManager.NameNotFoundException e) {
            return false;   // app tolta: non si blocca
        }
    }

    /** null = consenso alla VPN già dato; altrimenti la finestra di sistema da aprire. */
    public static Intent consentIntent(Context c) {
        try {
            return VpnService.prepare(c);
        } catch (Throwable e) {
            Diag.put("bloccoRete.errore", "consenso non leggibile: " + e);
            return null;
        }
    }

    /** true se su questa radio la finestra di consenso di Android non esiste (SWI68: manca com.android.vpndialogs) */
    public static boolean dialogMissing(Context c, Intent ask) {
        try {
            return ask != null && ask.resolveActivity(c.getPackageManager()) == null;
        } catch (Throwable e) {
            Diag.put("bloccoRete.errore", "finestra non controllata: " + e);
            return false;
        }
    }

    /**
     * Prova (03/12/2026) a dare il consenso alla VPN senza la finestra di Android, che sulla radio non c'è.
     * Due tentativi per reflection, l'esito di ognuno va nel log («bloccoRete.prova»): su un'app normale il sistema
     * li può rifiutare (permessi di firma CONTROL_VPN / MANAGE_APP_OPS_MODES). Vale solo se dopo consentIntent()==null.
     */
    public static boolean tryGrantConsent(Context c) {
        final String pkg = c.getPackageName();
        final int userId = android.os.Process.myUid() / 100000;
        // 1) ConnectivityService.prepareVpn(null, <questo pacchetto>, utente): è la chiamata della finestra di consenso
        try {
            ConnectivityManager m = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
            java.lang.reflect.Field f = ConnectivityManager.class.getDeclaredField("mService");
            f.setAccessible(true);
            Object svc = f.get(m);
            java.lang.reflect.Method pv = svc.getClass().getMethod("prepareVpn", String.class, String.class, int.class);
            Object r = pv.invoke(svc, null, pkg, userId);
            Diag.put("bloccoRete.prova", "prepareVpn: " + r);
        } catch (Throwable e) {
            Throwable t = e instanceof java.lang.reflect.InvocationTargetException && e.getCause() != null ? e.getCause() : e;
            Diag.put("bloccoRete.prova", "prepareVpn rifiutata: " + t);
        }
        if (consentIntent(c) == null) return true;
        // 2) AppOpsManager.setMode(OP_ACTIVATE_VPN, uid, pacchetto, MODE_ALLOWED)
        try {
            Class<?> ops = Class.forName("android.app.AppOpsManager");
            int code = ops.getDeclaredField("OP_ACTIVATE_VPN").getInt(null);
            Object mgr = c.getSystemService(Context.APP_OPS_SERVICE);
            java.lang.reflect.Method sm = ops.getMethod("setMode", int.class, int.class, String.class, int.class);
            sm.invoke(mgr, code, android.os.Process.myUid(), pkg, 0);
            Diag.put("bloccoRete.prova", "appOps ACTIVATE_VPN (" + code + ") accettato");
        } catch (Throwable e) {
            Throwable t = e instanceof java.lang.reflect.InvocationTargetException && e.getCause() != null ? e.getCause() : e;
            Diag.put("bloccoRete.prova", "appOps rifiutato: " + t);
        }
        boolean ok = consentIntent(c) == null;
        Diag.put("bloccoRete.prova", ok ? "consenso dato senza finestra" : "consenso ancora mancante");
        return ok;
    }

    // ------------------------------------------------------------------ servizio VPN

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_ON.equals(intent.getAction())) open();
        else if (tun == null) stopSelf();
        return START_NOT_STICKY;   // lo riavvia il controllo, mai il sistema da solo
    }

    private void open() {
        List<String> list = new ArrayList<>(apps(this));
        Collections.sort(list);
        Builder b = new Builder();
        b.setSession("Rivela · blocco 4G");
        List<String> added = new ArrayList<>();
        try {
            b.addAddress("10.83.0.1", 32);
            b.addRoute("0.0.0.0", 0);
            b.addAddress("fd83::1", 128);
            b.addRoute("::", 0);
            // DNS dentro il tunnel: anche le richieste dei nomi finiscono nel buco nero
            b.addDnsServer("10.83.0.2");
            for (String p : list) {
                if (!blockable(this, p)) continue;
                try {
                    b.addAllowedApplication(p);
                    added.add(p);
                } catch (PackageManager.NameNotFoundException e) {
                    Diag.put("bloccoRete.errore", "app non trovata: " + p);
                }
            }
            if (added.isEmpty()) {
                shutdown("spento: nessuna app bloccabile installata");
                return;
            }
            ParcelFileDescriptor fd = b.establish();
            if (fd == null) {
                shutdown("spento: VPN non concessa (consenso mancante o revocato)");
                return;
            }
            // il tunnel nuovo sostituisce il vecchio: si chiude quello vecchio solo dopo
            closeTun();
            tun = fd;
            running = this;
            activeKey = String.join(",", list);
            state("attivo sul 4G per " + String.join(", ", added));
        } catch (Throwable e) {
            Diag.put("bloccoRete.errore", "VPN non aperta: " + e);
            shutdown("spento: errore");
        }
    }

    private void closeTun() {
        if (tun == null) return;
        try {
            tun.close();
        } catch (Throwable e) {
            Diag.put("bloccoRete.errore", "tunnel non chiuso: " + e);
        }
        tun = null;
    }

    private void shutdown(String why) {
        closeTun();
        if (running == this) {
            running = null;
            activeKey = "";
        }
        state(why);
        stopSelf();
    }

    @Override
    public void onRevoke() {
        // un'altra VPN o il sistema ha tolto la nostra
        shutdown("spento: VPN revocata dal sistema");
        super.onRevoke();
    }

    @Override
    public void onDestroy() {
        closeTun();
        if (running == this) {
            running = null;
            activeKey = "";
        }
        super.onDestroy();
    }
}

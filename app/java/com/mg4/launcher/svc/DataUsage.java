package com.mg4.launcher.svc;

import android.app.usage.NetworkStats;
import android.app.usage.NetworkStatsManager;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.net.ConnectivityManager;
import android.os.SystemClock;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Contatore dei dati (Impostazioni › Bluetooth e rete › «Dati usati»): legge le statistiche di rete che Android 9
 * tiene da solo (NetworkStatsService), giorno per giorno e app per app.
 *
 * Il 4G dell'auto non è una rete «mobile» per Android: la T-Box arriva come rete cablata «tbox0» (log rete.reti,
 * 26/11/2026). Le API pubbliche (TYPE_MOBILE / TYPE_WIFI) non la vedono, quindi si usa il modello di rete nascosto
 * NetworkTemplate.buildTemplateEthernet() (più buildTemplateMobileWildcard() per un'eventuale SIM vera), per
 * reflection: il launcher ha la firma di sistema, che apre le API nascoste di Android 9.
 * Con PACKAGE_USAGE_STATS (già nel manifest) Android lascia leggere i consumi di tutte le app dell'utente.
 * Ripiego se la reflection non va: Wi-Fi con le API pubbliche; il 4G resta «non disponibile» (log dati.fonte).
 */
public final class DataUsage {
    public static final int NET_4G = 0, NET_WIFI = 1;
    /** uid speciali di NetworkStats: app disinstallate e hotspot */
    private static final int UID_REMOVED = -4, UID_TETHERING = -5;

    private DataUsage() { }

    /** Una riga del dettaglio per app. */
    public static final class App {
        public String name;
        public long bytes;
        public Drawable icon;
        /** pacchetto (solo app con uid proprio), per il blocco del 4G; null per sistema, hotspot, app tolte */
        public String pkg;
    }

    /** Risultato di una lettura. */
    public static final class Result {
        public int net;
        public long rx, tx, today;
        /** byte di ogni giorno del periodo (il primo è il giorno di inizio) */
        public long[] days = new long[0];
        /** mezzanotte del primo giorno */
        public long firstDay;
        public final List<App> apps = new ArrayList<>();
        /** false: nessuna fonte leggibile per questa rete */
        public boolean ok;
        /** true: il dettaglio per app non è disponibile (solo i totali) */
        public boolean noApps;

        public long total() {
            return rx + tx;
        }
    }

    /** cache dell'ultima lettura per rete e periodo (60 s): cambiare scheda non rilegge tutto */
    private static final Map<String, Result> cache = new HashMap<>();
    private static final Map<String, Long> cacheAt = new HashMap<>();

    /** Mezzanotte di oggi meno {@code back} giorni. */
    public static long midnight(int back) {
        Calendar k = Calendar.getInstance();
        k.set(Calendar.HOUR_OF_DAY, 0);
        k.set(Calendar.MINUTE, 0);
        k.set(Calendar.SECOND, 0);
        k.set(Calendar.MILLISECOND, 0);
        k.add(Calendar.DAY_OF_MONTH, -back);
        return k.getTimeInMillis();
    }

    /** Mezzanotte del primo giorno del mese. */
    public static long monthStart() {
        Calendar k = Calendar.getInstance();
        k.setTimeInMillis(midnight(0));
        k.set(Calendar.DAY_OF_MONTH, 1);
        return k.getTimeInMillis();
    }

    /** true durante la lettura di DataWatch: niente righe di log a ogni giro (03/12/2026) */
    private static boolean quiet;

    /** Come {@link #load} ma senza scrivere i log dati.* (per il controllo ogni minuto di {@link DataWatch}). */
    public static synchronized Result loadQuiet(Context c, int net, long from) {
        quiet = true;
        try {
            return load(c, net, from);
        } finally {
            quiet = false;
        }
    }

    /**
     * Legge i consumi di una rete dal giorno {@code from} (mezzanotte) a adesso. Da chiamare fuori dal thread
     * principale: sono fino a ~70 chiamate al servizio di sistema.
     */
    public static synchronized Result load(Context c, int net, long from) {
        String key = net + "/" + from;
        Long at = cacheAt.get(key);
        if (at != null && SystemClock.elapsedRealtime() - at < 60_000L) return cache.get(key);
        long t0 = SystemClock.elapsedRealtime();
        Result r = new Result();
        r.net = net;
        r.firstDay = from;
        long now = System.currentTimeMillis();
        NetworkStatsManager nsm = (NetworkStatsManager) c.getSystemService(Context.NETWORK_STATS_SERVICE);
        if (nsm == null) {
            Diag.put("dati.fonte", "servizio delle statistiche di rete assente");
            return r;
        }
        String how;
        try {
            how = loadHidden(c, nsm, r, from, now);
        } catch (Throwable e) {
            // ripiego: API pubbliche (vedono il Wi-Fi e una SIM vera, non la T-Box)
            Diag.put("dati.nascoste", "non disponibili: " + e);
            r = new Result();
            r.net = net;
            r.firstDay = from;
            how = loadPublic(c, nsm, r, from, now);
        }
        if (!quiet) Diag.put("dati.fonte", (net == NET_4G ? "4G: " : "Wi-Fi: ") + how + " · " + fmtLog(r.total()) + " dal "
                + new java.text.SimpleDateFormat("dd/MM", java.util.Locale.ITALY).format(new java.util.Date(from))
                + ", " + r.apps.size() + " app, " + (SystemClock.elapsedRealtime() - t0) + " ms");
        if (!quiet) logTopApps(r, from);
        if (net == NET_4G && !quiet) logIfaces();
        cache.put(key, r);
        cacheAt.put(key, SystemClock.elapsedRealtime());
        return r;
    }

    /**
     * Log «dati.perApp» (02/12/2026): le prime 8 app del periodo con i loro byte e l'inizio della finestra, per vedere
     * quanto cresce ogni app (es. Prime Video in background) da un controllo al successivo. Solo diagnostica.
     */
    private static void logTopApps(Result r, long from) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < r.apps.size() && i < 8; i++) {
            if (i > 0) sb.append(" · ");
            sb.append(r.apps.get(i).name).append(' ').append(fmtLog(r.apps.get(i).bytes));
        }
        Diag.put("dati.perApp", (r.net == NET_4G ? "4G" : "Wi-Fi") + " dal "
                + new java.text.SimpleDateFormat("dd/MM HH:mm", java.util.Locale.ITALY).format(new java.util.Date(from))
                + ": " + (sb.length() > 0 ? sb.toString() : "nessuna app"));
    }

    /**
     * Log «dati.interfacce» (01/12/2026): byte ricevuti/inviati da ogni interfaccia dall'accensione, letti da
     * /sys/class/net/<nome>/statistics. Il conto del 4G sopra somma tutte le reti cablate (anche usb0, il cavo del box
     * di un tester): questa riga dice da quale interfaccia arriva davvero il traffico. Solo diagnostica.
     */
    private static void logIfaces() {
        StringBuilder sb = new StringBuilder();
        String[] names = new java.io.File("/sys/class/net").list();
        if (names == null) {
            Diag.put("dati.interfacce", "/sys/class/net non leggibile");
            return;
        }
        java.util.Arrays.sort(names);
        for (String n : names) {
            if (n.equals("lo")) continue;
            long rx = readLong("/sys/class/net/" + n + "/statistics/rx_bytes");
            long tx = readLong("/sys/class/net/" + n + "/statistics/tx_bytes");
            if (rx <= 0 && tx <= 0) continue;   // interfacce mai usate (tunnel, ap0 spento…): non servono nel log
            if (sb.length() > 0) sb.append(" · ");
            sb.append(n).append(" ↓").append(fmtLog(rx)).append(" ↑").append(fmtLog(tx));
        }
        Diag.put("dati.interfacce", sb.length() > 0 ? sb + " (dall'accensione)" : "nessun traffico");
    }

    private static long readLong(String path) {
        try (java.io.BufferedReader b = new java.io.BufferedReader(new java.io.FileReader(path))) {
            String l = b.readLine();
            return l == null ? -1 : Long.parseLong(l.trim());
        } catch (Throwable e) {
            // file assente o non leggibile per quella interfaccia: si salta (l'errore non serve nel log)
            return -1;
        }
    }

    // ------------------------------------------------------------------ oggi / ieri e file dei giorni (03/12/2026)

    /**
     * Consumo per app di oggi (dalla mezzanotte) e di ieri (da mezzanotte a mezzanotte), per la scelta
     * Oggi | Ieri | Dal … del riquadro per app di «Dati usati». Android tiene i conti per app a blocchi di 2 ore per
     * settimane, quindi «ieri» si legge direttamente, senza aspettare il piano MG che si aggiorna di notte.
     */
    public static final class Days {
        public final List<App> today = new ArrayList<>(), yesterday = new ArrayList<>();
        public boolean ok;
    }

    private static final Map<Integer, Days> daysCache = new HashMap<>();
    private static final Map<Integer, Long> daysCacheAt = new HashMap<>();

    /** Legge oggi e ieri per app (fuori dal thread principale); per il 4G aggiorna anche il file dei giorni. */
    public static synchronized Days loadDays(Context c, int net) {
        Long at = daysCacheAt.get(net);
        if (at != null && SystemClock.elapsedRealtime() - at < 60_000L) return daysCache.get(net);
        Days d = new Days();
        NetworkStatsManager nsm = (NetworkStatsManager) c.getSystemService(Context.NETWORK_STATS_SERVICE);
        if (nsm == null) return d;
        long now = System.currentTimeMillis(), t0 = midnight(0), y0 = midnight(1);
        try {
            fillApps(c, d.today, perUid(c, nsm, net, t0, now, true));
            fillApps(c, d.yesterday, perUid(c, nsm, net, y0, t0, false));
            d.ok = true;
        } catch (Throwable e) {
            Diag.put("dati.oggiIeri", "errore: " + e);
        }
        if (d.ok) Diag.put("dati.oggiIeri", (net == NET_4G ? "4G" : "Wi-Fi") + " oggi: " + topLog(d.today)
                + " | ieri: " + topLog(d.yesterday));
        if (net == NET_4G && d.ok) saveDailyFile(c, nsm);
        daysCache.put(net, d);
        daysCacheAt.put(net, SystemClock.elapsedRealtime());
        return d;
    }

    /** prime 5 app per il log, es. «Launcher 12.3 MB · Sistema Android 4.1 MB» */
    private static String topLog(List<App> l) {
        if (l.isEmpty()) return "nessuna app";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < l.size() && i < 5; i++) {
            if (i > 0) sb.append(" · ");
            sb.append(l.get(i).name).append(' ').append(fmtLog(l.get(i).bytes));
        }
        return sb.toString();
    }

    /** Byte per uid tra due istanti: API nascoste, se non vanno quelle pubbliche (che non vedono la T-Box). */
    private static Map<Integer, Long> perUid(Context c, NetworkStatsManager nsm, int net, long from, long to, boolean poll)
            throws Exception {
        try {
            return perUidHidden(c, nsm, net, from, to, poll);
        } catch (Throwable e) {
            Diag.put("dati.nascoste", "non disponibili: " + e);
        }
        Map<Integer, Long> perUid = new HashMap<>();
        int type = net == NET_4G ? ConnectivityManager.TYPE_MOBILE : ConnectivityManager.TYPE_WIFI;
        try (NetworkStats ns = nsm.querySummary(type, null, from, to)) {
            NetworkStats.Bucket b = new NetworkStats.Bucket();
            while (ns.hasNextBucket()) {
                if (!ns.getNextBucket(b)) break;
                long v = b.getRxBytes() + b.getTxBytes();
                if (v <= 0) continue;
                Long old = perUid.get(b.getUid());
                perUid.put(b.getUid(), (old == null ? 0 : old) + v);
            }
        }
        return perUid;
    }

    /**
     * File dei giorni: Documenti/RivelaMG4/dati-4g-per-giorno.csv, una riga per giorno e per app
     * («giorno;app;byte»), traffico 4G della T-Box da mezzanotte a mezzanotte. Si aggiungono i giorni finiti che
     * mancano (fino a 31 indietro) quando si apre «Dati usati»; resta dopo una disinstallazione, come gli altri dati.
     * Si tengono gli ultimi 400 giorni.
     */
    private static final java.io.File DAILY_FILE = new java.io.File(DocsFile.DIR, "dati-4g-per-giorno.csv");
    private static final String DAILY_HEADER = "giorno;app;byte\n";
    private static final int DAILY_BACK = 31, DAILY_KEEP = 400;

    private static void saveDailyFile(Context c, NetworkStatsManager nsm) {
        String old = DocsFile.read(c, DAILY_FILE, "dati.fileGiorni", "dati.permessi");
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT);
        String keepFrom = f.format(new java.util.Date(midnight(DAILY_KEEP)));
        // righe già salvate (le più vecchie di 400 giorni si lasciano cadere) e ultimo giorno presente
        StringBuilder sb = new StringBuilder(DAILY_HEADER);
        String last = null;
        if (old != null) {
            for (String line : old.split("\n")) {
                int k = line.indexOf(';');
                if (k != 10) continue;   // intestazione o riga rovinata
                String day = line.substring(0, 10);
                if (day.compareTo(keepFrom) < 0) continue;
                sb.append(line).append('\n');
                if (last == null || day.compareTo(last) > 0) last = day;
            }
        }
        int added = 0;
        String lastAdded = null;
        for (int back = DAILY_BACK; back >= 1; back--) {
            long s = midnight(back), e = midnight(back - 1);
            String day = f.format(new java.util.Date(s));
            if (last != null && day.compareTo(last) <= 0) continue;
            Map<Integer, Long> m;
            try {
                m = perUid(c, nsm, NET_4G, s, e, false);
            } catch (Throwable ex) {
                Diag.put("dati.fileGiorni", "giorno " + day + " non letto: " + ex);
                return;   // niente buchi nel file: si riprova alla prossima apertura
            }
            List<App> apps = new ArrayList<>();
            fillApps(c, apps, m);
            for (App a : apps) {
                sb.append(day).append(';').append(a.name.replace(';', ',').replace('\n', ' ')).append(';')
                        .append(a.bytes).append('\n');
            }
            if (apps.isEmpty()) sb.append(day).append(";-;0\n");   // giorno senza traffico: segnato lo stesso
            added++;
            lastAdded = day;
        }
        if (added == 0) return;
        if (DocsFile.write(c, DAILY_FILE, sb.toString(), "dati.fileGiorni", "dati.permessi")) {
            Diag.put("dati.giorniSalvati", added + " giorni aggiunti, ultimo " + lastAdded);
        }
    }

    // ------------------------------------------------------------------ via principale (API nascoste)

    /** Modelli di rete nascosti: 4G = reti cablate (tbox0) + eventuale SIM vera; Wi-Fi = tutte le reti Wi-Fi. */
    private static List<Object> templates(Class<?> tc, int net) throws Exception {
        List<Object> tpl = new ArrayList<>();
        if (net == NET_4G) {
            tpl.add(tc.getMethod("buildTemplateEthernet").invoke(null));
            tpl.add(tc.getMethod("buildTemplateMobileWildcard").invoke(null));
        } else {
            tpl.add(tc.getMethod("buildTemplateWifiWildcard").invoke(null));
        }
        return tpl;
    }

    /**
     * Byte per uid di una rete tra {@code from} e {@code to}, con le API nascoste. {@code poll}: la prima lettura
     * chiede ad Android di aggiornare i conti (le altre usano quelli appena aggiornati).
     */
    private static Map<Integer, Long> perUidHidden(Context c, NetworkStatsManager nsm, int net, long from, long to,
                                                   boolean poll) throws Exception {
        Class<?> tc = Class.forName("android.net.NetworkTemplate");
        Field svcField = NetworkStatsManager.class.getDeclaredField("mService");
        svcField.setAccessible(true);
        Object svc = svcField.get(nsm);
        Class<?> isvc = Class.forName("android.net.INetworkStatsService");
        Constructor<NetworkStats> mk = NetworkStats.class.getDeclaredConstructor(Context.class, tc, int.class, long.class,
                long.class, isvc);
        mk.setAccessible(true);
        Method startSummary = NetworkStats.class.getDeclaredMethod("startSummaryEnumeration");
        startSummary.setAccessible(true);
        int pollFlag = NetworkStatsManager.class.getField("FLAG_POLL_ON_OPEN").getInt(null);
        Map<Integer, Long> perUid = new HashMap<>();
        boolean first = poll;
        for (Object t : templates(tc, net)) {
            NetworkStats ns = mk.newInstance(c, t, first ? pollFlag : 0, from, to, svc);
            first = false;
            try {
                startSummary.invoke(ns);
                NetworkStats.Bucket b = new NetworkStats.Bucket();
                while (ns.hasNextBucket()) {
                    if (!ns.getNextBucket(b)) break;
                    long v = b.getRxBytes() + b.getTxBytes();
                    if (v <= 0) continue;
                    Long old = perUid.get(b.getUid());
                    perUid.put(b.getUid(), (old == null ? 0 : old) + v);
                }
            } finally {
                ns.close();
            }
        }
        return perUid;
    }

    private static String loadHidden(Context c, NetworkStatsManager nsm, Result r, long from, long now) throws Exception {
        Class<?> tc = Class.forName("android.net.NetworkTemplate");
        List<Object> tpl = templates(tc, r.net);
        Method forDevice = NetworkStatsManager.class.getMethod("querySummaryForDevice", tc, long.class, long.class);
        Method pollOnOpen = NetworkStatsManager.class.getMethod("setPollOnOpen", boolean.class);

        // 1) per app (la prima lettura chiede ad Android di aggiornare i conti)
        Map<Integer, Long> perUid = perUidHidden(c, nsm, r.net, from, now, true);

        // 2) totale e giorno per giorno (senza far ricontare ad Android a ogni giorno)
        int n = Math.max(1, (int) Math.round((midnight(0) - from) / 86_400_000.0) + 1);
        r.days = new long[n];
        try {
            pollOnOpen.invoke(nsm, false);
            for (Object t : tpl) {
                NetworkStats.Bucket all = (NetworkStats.Bucket) forDevice.invoke(nsm, t, from, now);
                if (all == null) continue;
                r.rx += all.getRxBytes();
                r.tx += all.getTxBytes();
                if (all.getRxBytes() + all.getTxBytes() <= 0) continue;   // es. nessuna SIM vera: niente giorni da leggere
                for (int i = 0; i < n; i++) {
                    long s = dayStart(from, i), e = Math.min(now, dayStart(from, i + 1));
                    if (e <= s) continue;
                    NetworkStats.Bucket d = (NetworkStats.Bucket) forDevice.invoke(nsm, t, s, e);
                    if (d != null) r.days[i] += d.getRxBytes() + d.getTxBytes();
                }
            }
        } finally {
            pollOnOpen.invoke(nsm, true);
        }
        r.today = r.days[n - 1];
        fillApps(c, r.apps, perUid);
        r.ok = true;
        return "statistiche di sistema (tutte le app)";
    }

    // ------------------------------------------------------------------ ripiego (API pubbliche)

    private static String loadPublic(Context c, NetworkStatsManager nsm, Result r, long from, long now) {
        int type = r.net == NET_4G ? ConnectivityManager.TYPE_MOBILE : ConnectivityManager.TYPE_WIFI;
        int n = Math.max(1, (int) Math.round((midnight(0) - from) / 86_400_000.0) + 1);
        r.days = new long[n];
        try {
            NetworkStats.Bucket all = nsm.querySummaryForDevice(type, null, from, now);
            if (all != null) {
                r.rx = all.getRxBytes();
                r.tx = all.getTxBytes();
            }
            for (int i = 0; i < n; i++) {
                long s = dayStart(from, i), e = Math.min(now, dayStart(from, i + 1));
                if (e <= s) continue;
                NetworkStats.Bucket d = nsm.querySummaryForDevice(type, null, s, e);
                if (d != null) r.days[i] = d.getRxBytes() + d.getTxBytes();
            }
            r.today = r.days[n - 1];
            r.ok = r.net == NET_WIFI || r.total() > 0;
        } catch (Throwable e) {
            Diag.put("dati.pubbliche", "errore: " + e);
            return "nessuna fonte";
        }
        Map<Integer, Long> perUid = new HashMap<>();
        try (NetworkStats ns = nsm.querySummary(type, null, from, now)) {
            NetworkStats.Bucket b = new NetworkStats.Bucket();
            while (ns.hasNextBucket()) {
                if (!ns.getNextBucket(b)) break;
                long v = b.getRxBytes() + b.getTxBytes();
                if (v <= 0) continue;
                Long old = perUid.get(b.getUid());
                perUid.put(b.getUid(), (old == null ? 0 : old) + v);
            }
        } catch (Throwable e) {
            Diag.put("dati.perApp", "non disponibile: " + e);
            r.noApps = true;
        }
        fillApps(c, r.apps, perUid);
        return r.ok ? "API pubbliche" : "API pubbliche (la T-Box non si vede)";
    }

    // ------------------------------------------------------------------ app

    /** Raggruppa per nome (le app di sistema con lo stesso uid diventano «Sistema Android»), dalla più grande. */
    private static void fillApps(Context c, List<App> out, Map<Integer, Long> perUid) {
        PackageManager pm = c.getPackageManager();
        Map<String, App> byName = new HashMap<>();
        for (Map.Entry<Integer, Long> e : perUid.entrySet()) {
            int uid = e.getKey();
            String name, pkg = null;
            Drawable icon = null;
            if (uid == UID_REMOVED) name = com.mg4.launcher.L.s(com.mg4.launcher.R.string.data_app_removed);
            else if (uid == UID_TETHERING) name = com.mg4.launcher.L.s(com.mg4.launcher.R.string.data_app_hotspot);
            else if (uid < 10000) name = com.mg4.launcher.L.s(com.mg4.launcher.R.string.data_app_system);
            else {
                name = null;
                String[] pk = pm.getPackagesForUid(uid);
                if (pk != null && pk.length > 0) {
                    try {
                        ApplicationInfo ai = pm.getApplicationInfo(pk[0], 0);
                        name = pm.getApplicationLabel(ai).toString();
                        icon = pm.getApplicationIcon(ai);
                        if (pk.length == 1) pkg = pk[0];   // uid condiviso: non si sa quale app bloccare
                    } catch (Throwable ignored) {
                        // pacchetto appena tolto: resta il nome del pacchetto
                        name = pk[0];
                    }
                }
                if (name == null) name = com.mg4.launcher.L.s(com.mg4.launcher.R.string.data_app_removed);
            }
            App a = byName.get(name);
            if (a == null) {
                a = new App();
                a.name = name;
                a.icon = icon;
                a.pkg = pkg;
                byName.put(name, a);
            }
            a.bytes += e.getValue();
        }
        out.addAll(byName.values());
        Collections.sort(out, (a, b) -> Long.compare(b.bytes, a.bytes));
    }

    private static long dayStart(long from, int i) {
        Calendar k = Calendar.getInstance();
        k.setTimeInMillis(from);
        k.add(Calendar.DAY_OF_MONTH, i);
        return k.getTimeInMillis();
    }

    // ------------------------------------------------------------------ testi

    /** «345 MB», «12,4 GB», «123 GB» (separatore della lingua scelta). */
    public static String fmt(long bytes) {
        java.util.Locale loc = com.mg4.launcher.L.locale();
        double mb = bytes / 1_048_576.0;
        if (mb < 1) return bytes < 1024 ? "0 MB" : String.format(loc, "%.1f MB", mb);
        if (mb < 1000) return String.format(loc, "%.0f MB", mb);
        double gb = mb / 1024.0;
        return gb < 100 ? String.format(loc, "%.1f GB", gb) : String.format(loc, "%.0f GB", gb);
    }

    private static String fmtLog(long bytes) {
        return String.format(java.util.Locale.ITALY, "%.1f MB", bytes / 1_048_576.0);
    }
}

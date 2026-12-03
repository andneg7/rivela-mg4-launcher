package com.mg4.launcher.svc;

import android.app.ActivityManager;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Debug;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 1.0.1.105: dati del task manager. App in esecuzione raggruppate per pacchetto, con la memoria usata (PSS) e se si
 * possono chiudere. Si chiudono con forceStopPackage (firma platform). Non si chiudono mai il sistema, i servizi
 * dell'auto (com.saicmotor…, com.android…), il launcher stesso: chiuderli potrebbe spegnere radio, clima o
 * l'infotainment.
 */
public final class Tasks {
    public static final class Item {
        public String pkg, label;
        public long pssKb;
        public int processes;
        public boolean user;       // installata da fuori
        public boolean closable;
        /** 1.0.1.112: app di sistema o dell'auto con una schermata propria (navigatore, radio MG…): si può chiudere a mano */
        public boolean systemApp;
        public boolean foreground; // visibile o in primo piano
    }

    public static final class Snapshot {
        public long totalKb, availKb;
        public boolean lowMemory;
        public final List<Item> items = new ArrayList<>();
    }

    private Tasks() { }

    /**
     * 1.0.1.112: mai chiudibili nemmeno a mano: il launcher, l'interfaccia di sistema e i servizi che tengono in piedi
     * auto, telefono, Bluetooth, tastiera e Android stesso. Le altre app con una schermata (anche quelle MG) si possono
     * chiudere con conferma: se servono si riaprono.
     */
    private static final String[] NEVER = {
            "android", "com.android.systemui", "com.android.phone", "com.android.bluetooth", "com.android.car",
            "com.android.providers.", "com.android.inputmethod", "com.android.server.", "com.android.shell",
            "com.android.settings", "com.android.keychain", "com.android.location", "com.android.nfc",
            "com.saicmotor.service.", "com.saicvehicleservice", "com.saicmotor.sdk", "com.google.android.gms",
            "com.google.android.inputmethod", "com.mediatek.", "com.mtk.", "system",
    };

    static boolean never(Context c, String pkg) {
        if (pkg.equals(c.getPackageName())) return true;
        for (String p : NEVER) if (pkg.equals(p) || (p.endsWith(".") && pkg.startsWith(p))) return true;
        return false;
    }

    private static final String[] PROTECTED_PREFIX = {
            "android", "com.android.", "com.saicmotor.", "com.google.android.gms", "com.mediatek.", "com.mtk.",
            "system", "com.qualcomm.", "com.autonavi.", "com.mg4.",
            // 14/11/2026: MG4 360 (e la sua demo/diagnosi) non si chiude con «Chiudi tutte»: spegne il ricevitore della
            // 360 di serie e apre lei in R; fermata con forceStop, in retromarcia non si apriva piu' nessuna 360.
            "com.mg4mod.",
    };

    static boolean isProtected(Context c, String pkg) {
        if (pkg.equals(c.getPackageName())) return true;
        for (String p : PROTECTED_PREFIX) if (pkg.equals(p) || pkg.startsWith(p)) return true;
        return false;
    }

    public static Snapshot read(Context c) {
        Snapshot s = new Snapshot();
        ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(mi);
        s.totalKb = mi.totalMem / 1024;
        s.availKb = mi.availMem / 1024;
        s.lowMemory = mi.lowMemory;
        List<ActivityManager.RunningAppProcessInfo> procs = am.getRunningAppProcesses();
        if (procs == null) return s;
        int[] pids = new int[procs.size()];
        for (int i = 0; i < pids.length; i++) pids[i] = procs.get(i).pid;
        Debug.MemoryInfo[] mem;
        try {
            mem = am.getProcessMemoryInfo(pids);
        } catch (Throwable e) {
            mem = null;
        }
        PackageManager pm = c.getPackageManager();
        Map<String, Item> by = new HashMap<>();
        for (int i = 0; i < procs.size(); i++) {
            ActivityManager.RunningAppProcessInfo p = procs.get(i);
            if (p.pkgList == null || p.pkgList.length == 0) continue;
            String pkg = p.pkgList[0];
            Item it = by.get(pkg);
            if (it == null) {
                it = new Item();
                it.pkg = pkg;
                try {
                    ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
                    it.label = pm.getApplicationLabel(ai).toString();
                    it.user = (ai.flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) == 0;
                } catch (Throwable e) {
                    it.label = pkg;
                }
                it.closable = it.user && !isProtected(c, pkg);
                it.systemApp = !it.closable && !never(c, pkg) && pm.getLaunchIntentForPackage(pkg) != null;
                by.put(pkg, it);
            }
            it.processes++;
            if (mem != null && i < mem.length && mem[i] != null) it.pssKb += mem[i].getTotalPss();
            if (p.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE) it.foreground = true;
        }
        s.items.addAll(by.values());
        Collections.sort(s.items, (a, b) -> Long.compare(b.pssKb, a.pssKb));
        return s;
    }

    /** Chiude un'app (forceStopPackage). false se protetta o se il sistema rifiuta. */
    public static boolean close(Context c, String pkg) {
        return close(c, pkg, false);
    }

    /** system = true: chiusura a mano di un'app di sistema con schermata (solo quelle non in NEVER). */
    public static boolean close(Context c, String pkg, boolean system) {
        if (system ? never(c, pkg) : isProtected(c, pkg)) return false;
        try {
            ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.class.getMethod("forceStopPackage", String.class).invoke(am, pkg);
            Diag.put("attivita.chiusa", pkg);
            return true;
        } catch (Throwable e) {
            Diag.error("attivita.chiudi", pkg + ": " + e);
            return false;
        }
    }
}

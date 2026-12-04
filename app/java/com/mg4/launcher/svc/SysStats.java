package com.mg4.launcher.svc;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Environment;
import android.os.StatFs;
import android.os.SystemClock;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 1.0.1.112: «Attività › Sistema», solo lettura. CPU totale e per core (da /proc/stat, differenza tra due letture),
 * frequenza dei core, temperature (thermal_zone), memoria, spazio interno con l'usura dichiarata dalla eMMC,
 * tempo dall'accensione e processi che usano più CPU. Ogni valore che l'unità non lascia leggere resta "non
 * disponibile" (campo a -1 / null) invece di far fallire tutta la schermata.
 */
public final class SysStats {
    public static final class Proc {
        public String name;
        public int pid;
        public float cpu;   // % di tutta la CPU
        public long rssKb;
    }

    public static final class Snapshot {
        public float cpuTotal = -1;
        public float[] cpuCore = new float[0];
        public int[] freqMhz = new int[0];
        public int maxFreqMhz = -1;
        public List<String[]> temps = new ArrayList<>();   // [nome, "°C"]
        public long ramTotalKb, ramAvailKb;
        public long dataTotal = -1, dataFree = -1;
        public String emmcLife;   // es. "10–20%" (null = non disponibile)
        public String emmcEol;    // "normale", "attenzione", "urgente"
        public long uptimeMs;
        public List<Proc> top = new ArrayList<>();
        public boolean procsVisible;
    }

    private static long[] prevTot, prevIdle;
    private static final Map<Integer, Long> prevProc = new HashMap<>();
    private static long prevProcTot;
    private static boolean logged;
    private static int reads;

    private SysStats() { }

    public static synchronized Snapshot read(Context c) {
        Snapshot s = new Snapshot();
        s.uptimeMs = SystemClock.elapsedRealtime();
        long totNow = cpu(s);
        freqs(s);
        temps(s);
        // 1.0.1.129: sull'auto /proc/stat e /sys/class/thermal sono chiusi alle app: si chiede al sistema
        if (s.cpuCore.length == 0) hwCpu(c, s);
        if (s.temps.isEmpty()) hwTemps(c, s);
        try {
            ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            s.ramTotalKb = mi.totalMem / 1024;
            s.ramAvailKb = mi.availMem / 1024;
        } catch (Throwable ignored) {
        }
        try {
            StatFs f = new StatFs(Environment.getDataDirectory().getPath());
            s.dataTotal = f.getTotalBytes();
            s.dataFree = f.getAvailableBytes();
        } catch (Throwable ignored) {
        }
        emmc(s);
        if (totNow > 0) procs(s, totNow);
        if (!s.procsVisible) cpuinfo(s);
        if (!logged && ++reads >= 2) {
            logged = true;
            Diag.put("sistema.letture", "cpu " + (totNow > 0 ? "sì" : "no") + " · core " + s.freqMhz.length + " · temperature "
                    + s.temps.size() + " · emmc " + (s.emmcLife == null ? "no" : s.emmcLife) + " · processi " + (s.procsVisible ? "sì" : "no")
                    + " · vie di sistema: carico " + hwCpuNote + ", temperature " + hwTempNote + ", cpuinfo " + cpuinfoNote);
        }
        return s;
    }

    // ---- CPU

    /** Ritorna il totale dei jiffies di tutta la CPU (per le percentuali dei processi), 0 se /proc/stat non si legge. */
    private static long cpu(Snapshot s) {
        List<long[]> rows = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new FileReader("/proc/stat"))) {
            String l;
            while ((l = r.readLine()) != null && l.startsWith("cpu")) {
                String[] p = l.trim().split("\\s+");
                long tot = 0, idle = 0;
                for (int i = 1; i < p.length && i <= 8; i++) {
                    long v = Long.parseLong(p[i]);
                    tot += v;
                    if (i == 4 || i == 5) idle += v;   // idle + iowait
                }
                rows.add(new long[]{tot, idle});
            }
        } catch (Throwable e) {
            return 0;
        }
        if (rows.isEmpty()) return 0;
        int n = rows.size();
        long[] tot = new long[n], idle = new long[n];
        for (int i = 0; i < n; i++) { tot[i] = rows.get(i)[0]; idle[i] = rows.get(i)[1]; }
        if (prevTot != null && prevTot.length == n) {
            float[] pct = new float[n];
            for (int i = 0; i < n; i++) {
                long dt = tot[i] - prevTot[i], di = idle[i] - prevIdle[i];
                pct[i] = dt <= 0 ? 0 : Math.max(0, Math.min(100, 100f * (dt - di) / dt));
            }
            s.cpuTotal = pct[0];
            s.cpuCore = new float[n - 1];
            System.arraycopy(pct, 1, s.cpuCore, 0, n - 1);
        }
        prevTot = tot;
        prevIdle = idle;
        return tot[0];
    }

    private static void freqs(Snapshot s) {
        List<Integer> f = new ArrayList<>();
        for (int i = 0; i < 16; i++) {
            File d = new File("/sys/devices/system/cpu/cpu" + i);
            if (!d.exists()) break;
            String v = line(new File(d, "cpufreq/scaling_cur_freq"));
            int mhz = -1;
            try { if (v != null) mhz = Integer.parseInt(v.trim()) / 1000; } catch (NumberFormatException ignored) { }
            f.add(mhz);
            // massimo tra tutti i core (sull'auto i core 4-5 arrivano più in alto dei core 0-3)
            String m = line(new File(d, "cpufreq/cpuinfo_max_freq"));
            try { if (m != null) s.maxFreqMhz = Math.max(s.maxFreqMhz, Integer.parseInt(m.trim()) / 1000); } catch (NumberFormatException ignored) { }
        }
        s.freqMhz = new int[f.size()];
        for (int i = 0; i < f.size(); i++) s.freqMhz[i] = f.get(i);
    }

    private static void temps(Snapshot s) {
        File[] zones = new File("/sys/class/thermal").listFiles();
        if (zones == null) return;
        java.util.Arrays.sort(zones);
        for (File z : zones) {
            if (!z.getName().startsWith("thermal_zone")) continue;
            String type = line(new File(z, "type")), t = line(new File(z, "temp"));
            if (type == null || t == null) continue;
            try {
                long v = Long.parseLong(t.trim());
                if (v == 0) continue;
                float c = Math.abs(v) > 1000 ? v / 1000f : v;
                if (c < -40 || c > 150) continue;
                s.temps.add(new String[]{type.trim(), String.format(java.util.Locale.ROOT, "%.0f °C", c)});
            } catch (NumberFormatException ignored) {
            }
            if (s.temps.size() >= 6) break;
        }
    }

    /** eMMC: life_time (stima dell'usura, a passi del 10%) e pre_eol_info (blocchi di riserva). */
    private static void emmc(Snapshot s) {
        File[] hosts = new File("/sys/class/mmc_host").listFiles();
        if (hosts == null) return;
        for (File h : hosts) {
            File[] cards = h.listFiles();
            if (cards == null) continue;
            for (File card : cards) {
                if (!card.getName().startsWith(h.getName() + ":")) continue;
                String life = line(new File(card, "life_time")), eol = line(new File(card, "pre_eol_info"));
                if (life != null) {
                    int worst = 0;
                    for (String p : life.trim().split("\\s+")) {
                        try { worst = Math.max(worst, Integer.decode(p)); } catch (NumberFormatException ignored) { }
                    }
                    if (worst >= 1 && worst <= 10) s.emmcLife = (worst - 1) * 10 + "–" + worst * 10 + "%";
                    else if (worst == 11) s.emmcLife = "> 100%";
                }
                if (eol != null) {
                    try {
                        int e = Integer.decode(eol.trim());
                        s.emmcEol = e == 1 ? "normale" : e == 2 ? "attenzione" : e == 3 ? "urgente" : null;
                    } catch (NumberFormatException ignored) {
                    }
                }
                if (s.emmcLife != null) return;
            }
        }
    }

    // ---- processi

    private static void procs(Snapshot s, long totNow) {
        File[] all = new File("/proc").listFiles();
        if (all == null) return;
        Map<Integer, Long> now = new HashMap<>();
        List<Proc> out = new ArrayList<>();
        long dTot = prevProcTot > 0 ? totNow - prevProcTot : 0;
        int seen = 0;
        for (File f : all) {
            String n = f.getName();
            if (n.isEmpty() || !Character.isDigit(n.charAt(0))) continue;
            int pid;
            try { pid = Integer.parseInt(n); } catch (NumberFormatException e) { continue; }
            String st = line(new File(f, "stat"));
            if (st == null) continue;
            seen++;
            int close = st.lastIndexOf(')');
            if (close < 0) continue;
            String[] p = st.substring(close + 2).split(" ");
            if (p.length < 22) continue;
            long ticks;
            try { ticks = Long.parseLong(p[11]) + Long.parseLong(p[12]); } catch (NumberFormatException e) { continue; }
            now.put(pid, ticks);
            Long before = prevProc.get(pid);
            if (before == null || dTot <= 0) continue;
            float pct = 100f * (ticks - before) / dTot;
            if (pct < 0.5f) continue;
            Proc x = new Proc();
            x.pid = pid;
            x.cpu = pct;
            String cmd = line(new File(f, "cmdline"));
            x.name = cmd != null && !cmd.trim().isEmpty() ? cmd.split("\u0000")[0].trim() : st.substring(st.indexOf('(') + 1, close);
            try { x.rssKb = Long.parseLong(p[21]) * 4; } catch (NumberFormatException ignored) { }
            out.add(x);
        }
        s.procsVisible = seen > 5;
        prevProc.clear();
        prevProc.putAll(now);
        prevProcTot = totNow;
        Collections.sort(out, (a, b) -> Float.compare(b.cpu, a.cpu));
        s.top = out.size() > 8 ? out.subList(0, 8) : out;
    }

    // ---- vie di sistema (1.0.1.129), solo lettura

    private static long[] prevActive, prevTotal;
    private static String hwCpuNote = "?", hwTempNote = "?", cpuinfoNote = "?";
    private static long cpuinfoAt;
    private static Snapshot cpuinfoLast;

    /** carico di ogni core dal sistema (HardwarePropertiesManager.getCpuUsages, differenza tra due letture) */
    private static void hwCpu(Context c, Snapshot s) {
        try {
            android.os.HardwarePropertiesManager hp = (android.os.HardwarePropertiesManager) c.getSystemService(Context.HARDWARE_PROPERTIES_SERVICE);
            android.os.CpuUsageInfo[] u = hp == null ? null : hp.getCpuUsages();
            if (u == null || u.length == 0) { hwCpuNote = "vuoto"; return; }
            long[] act = new long[u.length], tot = new long[u.length];
            for (int i = 0; i < u.length; i++) {
                if (u[i] == null) continue;
                act[i] = u[i].getActive();
                tot[i] = u[i].getTotal();
            }
            if (prevActive != null && prevActive.length == u.length) {
                float[] pct = new float[u.length];
                float sum = 0;
                int n = 0;
                for (int i = 0; i < u.length; i++) {
                    long dt = tot[i] - prevTotal[i], da = act[i] - prevActive[i];
                    pct[i] = dt <= 0 ? (u[i] == null ? -1 : 0) : Math.max(0, Math.min(100, 100f * da / dt));
                    if (pct[i] >= 0) { sum += pct[i]; n++; }
                }
                s.cpuCore = pct;
                if (s.cpuTotal < 0 && n > 0) s.cpuTotal = sum / n;
            }
            prevActive = act;
            prevTotal = tot;
            hwCpuNote = u.length + " core";
        } catch (SecurityException e) {
            hwCpuNote = "permesso negato";
        } catch (Throwable e) {
            hwCpuNote = e.getClass().getSimpleName();
        }
    }

    /** temperature dal sistema: CPU (per core), GPU, batteria dell'unità, superficie */
    private static void hwTemps(Context c, Snapshot s) {
        try {
            android.os.HardwarePropertiesManager hp = (android.os.HardwarePropertiesManager) c.getSystemService(Context.HARDWARE_PROPERTIES_SERVICE);
            if (hp == null) { hwTempNote = "nessun servizio"; return; }
            int[] types = {android.os.HardwarePropertiesManager.DEVICE_TEMPERATURE_CPU, android.os.HardwarePropertiesManager.DEVICE_TEMPERATURE_GPU,
                    android.os.HardwarePropertiesManager.DEVICE_TEMPERATURE_BATTERY, android.os.HardwarePropertiesManager.DEVICE_TEMPERATURE_SKIN};
            String[] names = {"CPU", "GPU", com.mg4.launcher.L.it() ? "Batteria unità" : "Unit battery", com.mg4.launcher.L.it() ? "Superficie" : "Surface"};
            int found = 0;
            for (int k = 0; k < types.length; k++) {
                float[] v = hp.getDeviceTemperatures(types[k], android.os.HardwarePropertiesManager.TEMPERATURE_CURRENT);
                if (v == null) continue;
                for (int i = 0; i < v.length; i++) {
                    float t = v[i];
                    if (Float.isNaN(t) || t < -40 || t > 150 || t == 0) continue;
                    String n = names[k] + (v.length > 1 ? " " + i : "");
                    s.temps.add(new String[]{n, String.format(java.util.Locale.ROOT, "%.0f °C", t)});
                    found++;
                    if (s.temps.size() >= 8) break;
                }
            }
            hwTempNote = found == 0 ? "vuoto" : found + " valori";
        } catch (SecurityException e) {
            hwTempNote = "permesso negato";
        } catch (Throwable e) {
            hwTempNote = e.getClass().getSimpleName();
        }
    }

    /**
     * Processi che usano più CPU e CPU totale dal servizio di sistema «cpuinfo» (lo stesso di «dumpsys cpuinfo»).
     * Al massimo ogni 3 s; righe come «12% 1234/com.esempio: 8% user + 4% kernel» e «25% TOTAL: …».
     */
    private static void cpuinfo(Snapshot s) {
        long now = SystemClock.elapsedRealtime();
        if (cpuinfoLast != null && now - cpuinfoAt < 3000) {
            s.top = cpuinfoLast.top;
            s.procsVisible = cpuinfoLast.procsVisible;
            if (s.cpuTotal < 0) s.cpuTotal = cpuinfoLast.cpuTotal;
            return;
        }
        cpuinfoAt = now;
        String text = dump("cpuinfo");
        if (text == null) { cpuinfoLast = new Snapshot(); return; }
        Snapshot r = parseCpuinfo(text);
        cpuinfoNote = r.procsVisible ? r.top.size() + " processi" : "illeggibile";
        cpuinfoLast = r;
        s.top = r.top;
        s.procsVisible = r.procsVisible;
        if (s.cpuTotal < 0) s.cpuTotal = r.cpuTotal;
    }

    static Snapshot parseCpuinfo(String text) {
        Snapshot r = new Snapshot();
        List<Proc> out = new ArrayList<>();
        for (String raw : text.split("\n")) {
            String l = raw.trim();
            int pc = l.indexOf("% ");
            if (pc <= 0) continue;
            float pct;
            try { pct = Float.parseFloat(l.substring(0, pc).replace(',', '.').replace("+", "")); } catch (NumberFormatException e) { continue; }
            String rest = l.substring(pc + 2);
            if (rest.startsWith("TOTAL")) { r.cpuTotal = Math.max(0, Math.min(100, pct)); r.procsVisible = true; continue; }
            int slash = rest.indexOf('/'), colon = rest.indexOf(':');
            if (slash <= 0 || colon <= slash) continue;
            Proc x = new Proc();
            try { x.pid = Integer.parseInt(rest.substring(0, slash)); } catch (NumberFormatException e) { continue; }
            x.name = rest.substring(slash + 1, colon).trim();
            x.cpu = pct;
            if (pct >= 0.5f) out.add(x);
        }
        Collections.sort(out, (a, b) -> Float.compare(b.cpu, a.cpu));
        if (!out.isEmpty()) r.procsVisible = true;
        r.top = out.size() > 8 ? new ArrayList<>(out.subList(0, 8)) : out;
        return r;
    }

    /** testo del dump di un servizio di sistema (permesso DUMP), null se non si può */
    private static String dump(String service) {
        android.os.ParcelFileDescriptor[] pipe = null;
        try {
            Object b = Class.forName("android.os.ServiceManager").getMethod("getService", String.class).invoke(null, service);
            if (!(b instanceof android.os.IBinder)) { cpuinfoNote = "servizio assente"; return null; }
            pipe = android.os.ParcelFileDescriptor.createPipe();
            ((android.os.IBinder) b).dumpAsync(pipe[1].getFileDescriptor(), new String[0]);
            pipe[1].close();
            pipe[1] = null;
            StringBuilder sb = new StringBuilder();
            try (java.io.InputStream in = new android.os.ParcelFileDescriptor.AutoCloseInputStream(pipe[0])) {
                pipe[0] = null;
                byte[] buf = new byte[8192];
                int n;
                long until = SystemClock.elapsedRealtime() + 2000;
                while ((n = in.read(buf)) > 0) {
                    sb.append(new String(buf, 0, n, "UTF-8"));
                    if (sb.length() > 200_000 || SystemClock.elapsedRealtime() > until) break;
                }
            }
            String t = sb.toString();
            if (t.contains("Permission Denial")) { cpuinfoNote = "permesso negato"; return null; }
            return t;
        } catch (Throwable e) {
            cpuinfoNote = e.getClass().getSimpleName();
            return null;
        } finally {
            if (pipe != null) for (android.os.ParcelFileDescriptor p : pipe) if (p != null) try { p.close(); } catch (Exception ignored) { }
        }
    }

    private static String line(File f) {
        try (BufferedReader r = new BufferedReader(new FileReader(f))) {
            return r.readLine();
        } catch (Throwable e) {
            return null;
        }
    }
}

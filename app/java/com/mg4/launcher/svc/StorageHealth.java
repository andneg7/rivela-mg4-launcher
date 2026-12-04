package com.mg4.launcher.svc;

import java.io.File;
import java.io.FileInputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Usura della memoria interna, come la dichiara la memoria stessa (registri JEDEC): per eMMC i file
 * {@code life_time} (due stime, 0x01 = 0-10% … 0x0A = 90-100%, 0x0B = oltre) e {@code pre_eol_info} (0x01 normale,
 * 0x02 avviso, 0x03 urgente); per UFS gli equivalenti {@code life_time_estimation_a/b} ed {@code eol_info}.
 * In più i dati scritti dall'accensione (statistiche del disco). Solo lettura; se il sistema non lo permette lo dice.
 */
public final class StorageHealth {
    private static volatile String summaryIt, summaryEn;

    private StorageHealth() { }

    /** Riga per le impostazioni (letta una volta e tenuta). */
    public static String summary(boolean it) {
        if (summaryIt == null) read();
        return it ? summaryIt : summaryEn;
    }

    /** Legge e scrive nel log («memoria.usura»). */
    public static synchronized void read() {
        StringBuilder log = new StringBuilder();
        String a = null, b = null, eol = null, kind = null;
        for (File d : candidates()) {
            String la = text(new File(d, "life_time")), pe = text(new File(d, "pre_eol_info"));
            if (la != null) {
                String[] p = la.trim().split("\\s+");
                a = p[0];
                b = p.length > 1 ? p[1] : null;
                eol = pe;
                kind = "eMMC";
                log.append("eMMC ").append(d).append(": life_time=").append(la.trim()).append(" pre_eol=").append(pe == null ? "?" : pe.trim());
                break;
            }
            String ua = text(new File(d, "life_time_estimation_a"));
            if (ua != null) {
                a = ua;
                b = text(new File(d, "life_time_estimation_b"));
                eol = text(new File(d, "eol_info"));
                kind = "UFS";
                log.append("UFS ").append(d).append(": A=").append(ua.trim()).append(" B=").append(b == null ? "?" : b.trim())
                        .append(" eol=").append(eol == null ? "?" : eol.trim());
                break;
            }
            if (new File(d, "life_time").exists() || new File(d, "pre_eol_info").exists()) log.append(d).append(": presente ma non leggibile · ");
        }
        long written = writtenSinceBoot(log);
        String wIt = written < 0 ? "" : String.format(Locale.ITALY, " · %.1f GB scritti dall'accensione", written / 1e9);
        String wEn = written < 0 ? "" : String.format(Locale.UK, " · %.1f GB written since power-on", written / 1e9);
        if (a == null) {
            summaryIt = "Usura non leggibile da qui (il sistema non la espone alle app)" + wIt;
            summaryEn = "Wear not readable from here (the system does not expose it to apps)" + wEn;
            if (log.length() == 0) log.append("nessun file di usura trovato");
        } else {
            int worst = Math.max(code(a), code(b));
            int e = code(eol);
            String st = e == 2 ? "avviso" : e == 3 ? "urgente" : e == 1 ? "stato normale" : "stato non dichiarato";
            String stEn = e == 2 ? "warning" : e == 3 ? "urgent" : e == 1 ? "normal" : "status not reported";
            summaryIt = kind + ": usura " + range(worst, true) + " · " + st + wIt;
            summaryEn = kind + ": wear " + range(worst, false) + " · " + stEn + wEn;
        }
        Diag.put("memoria.usura", log.toString());
    }

    private static String range(int n, boolean it) {
        if (n <= 0) return it ? "non dichiarata" : "not reported";
        if (n >= 11) return it ? "oltre la vita prevista" : "beyond rated life";
        return ((n - 1) * 10) + "-" + (n * 10) + "%";
    }

    private static int code(String s) {
        if (s == null) return 0;
        try {
            s = s.trim();
            return s.startsWith("0x") || s.startsWith("0X") ? Integer.parseInt(s.substring(2), 16) : Integer.parseInt(s);
        } catch (RuntimeException e) {
            return 0;
        }
    }

    private static List<File> candidates() {
        List<File> out = new ArrayList<>();
        out.add(new File("/sys/block/mmcblk0/device"));
        for (String host : new String[]{"/sys/class/mmc_host/mmc0", "/sys/class/mmc_host/mmc1"}) {
            File[] l = new File(host).listFiles();
            if (l != null) for (File f : l) if (f.getName().startsWith("mmc")) out.add(f);
        }
        // UFS: descrittore di salute sotto il controller
        for (String root : new String[]{"/sys/devices/platform/soc", "/sys/bus/platform/drivers/ufshcd"}) {
            File[] l = new File(root).listFiles();
            if (l != null) for (File f : l) if (f.getName().contains("ufs")) {
                out.add(new File(f, "health_descriptor"));
                out.add(new File(f, "health"));
            }
        }
        return out;
    }

    /** byte scritti dall'accensione: 7° campo di /sys/block/<disco>/stat (settori da 512 byte) */
    private static long writtenSinceBoot(StringBuilder log) {
        for (String dev : new String[]{"mmcblk0", "sda"}) {
            String s = text(new File("/sys/block/" + dev + "/stat"));
            if (s == null) continue;
            String[] p = s.trim().split("\\s+");
            if (p.length < 7) continue;
            try {
                long bytes = Long.parseLong(p[6]) * 512L;
                log.append(" · ").append(dev).append(" scritti dall'accensione ").append(bytes / 1_000_000L).append(" MB");
                return bytes;
            } catch (NumberFormatException ignored) {
            }
        }
        return -1;
    }

    private static String text(File f) {
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[256];
            int n = in.read(buf);
            return n > 0 ? new String(buf, 0, n).trim() : null;
        } catch (Exception e) {
            return null;
        }
    }
}

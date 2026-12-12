package com.mg4.launcher.svc;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Environment;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Promemoria a chilometri per le gomme (11/12/2026, chat B, richiesta dell'utente: es. inversione dei pneumatici).
 * Un solo promemoria: «ogni {@code interval} km», contati da {@code base} (km dell'auto all'ultima inversione).
 * Scade quando l'odometro ({@link EnergyMonitor#odometerKm()}) arriva a base + intervallo; «Fatto» riparte dai km di
 * oggi. Si imposta in Cambio gomme › Promemoria ({@code ui.ReminderEditor}); l'avviso lo mostra {@code ui.ReminderPopup}.
 * Spento di serie: esiste solo dopo «Salva», si spegne con «Togli».
 * <p>I dati stanno nelle preferenze «promemoria» e in una copia fuori dall'app ({@link #FILE}), che resta anche dopo
 * una disinstallazione; se le preferenze sono vuote si rilegge la copia.
 */
public final class KmReminder {
    public static final int DEFAULT_INTERVAL = 10_000;
    public static final File FILE = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
            "RivelaMG4/promemoria-km.txt");
    private static final String PREFS = "promemoria", K_INTERVAL = "km_ogni", K_BASE = "km_da";

    private static KmReminder shared;

    public static synchronized KmReminder get(Context c) {
        if (shared == null) shared = new KmReminder(c.getApplicationContext());
        return shared;
    }

    private final SharedPreferences sp;
    private int interval, base;

    private KmReminder(Context app) {
        sp = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        interval = sp.getInt(K_INTERVAL, 0);
        base = sp.getInt(K_BASE, 0);
        if (interval <= 0) readFile();
    }

    public synchronized boolean active() { return interval > 0; }
    public synchronized int interval() { return interval; }
    public synchronized int base() { return base; }
    public synchronized int dueKm() { return base + interval; }

    /** km che mancano (negativo = già superato); {@code Integer.MIN_VALUE} se l'odometro non si conosce */
    public synchronized int remaining(int odo) { return odo <= 0 || interval <= 0 ? Integer.MIN_VALUE : dueKm() - odo; }

    /** scaduto: l'odometro ha raggiunto la scadenza */
    public synchronized boolean due(int odo) {
        int r = remaining(odo);
        return r != Integer.MIN_VALUE && r <= 0;
    }

    public synchronized void set(int everyKm, int fromKm) {
        interval = everyKm;
        base = fromKm;
        save("impostato ogni " + everyKm + " km da " + fromKm);
    }

    /** «Fatto»: si riparte dai km di oggi */
    public synchronized void done(int odo) {
        if (interval <= 0 || odo <= 0) return;
        base = odo;
        save("fatto a " + odo + " km · prossimo a " + dueKm());
    }

    public synchronized void clear() {
        interval = 0;
        base = 0;
        save("tolto");
    }

    private void save(String what) {
        sp.edit().putInt(K_INTERVAL, interval).putInt(K_BASE, base).apply();
        Diag.put("promemoria.km", what);
        try {
            File dir = FILE.getParentFile();
            if (dir != null && !dir.isDirectory() && !dir.mkdirs()) throw new IllegalStateException("cartella non creata");
            File tmp = new File(dir, "promemoria-km.tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(("# Rivela MG4 Launcher: promemoria km gomme (ogni km|da km)\n" + (interval > 0 ? interval + "|" + base + "\n" : ""))
                        .getBytes(StandardCharsets.UTF_8));
                out.getFD().sync();
            }
            if (!tmp.renameTo(FILE)) throw new IllegalStateException("rinomina non riuscita");
        } catch (Exception e) {
            Diag.put("promemoria.kmFile", "NON salvato: " + e.getClass().getSimpleName() + " " + e.getMessage());
        }
    }

    /** preferenze vuote (es. dopo una disinstallazione): rilegge la copia nei Documenti */
    private void readFile() {
        try {
            if (!FILE.isFile()) return;
            String text = new String(java.nio.file.Files.readAllBytes(FILE.toPath()), StandardCharsets.UTF_8);
            for (String line : text.split("\n")) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                String[] p = line.split("\\|");
                if (p.length < 2) continue;
                interval = Integer.parseInt(p[0].trim());
                base = Integer.parseInt(p[1].trim());
                sp.edit().putInt(K_INTERVAL, interval).putInt(K_BASE, base).apply();
                Diag.put("promemoria.km", "riletto dal file: ogni " + interval + " km da " + base);
                return;
            }
        } catch (Exception e) {
            interval = 0;
            base = 0;
            Diag.put("promemoria.kmFile", "non letto: " + e.getClass().getSimpleName());
        }
    }
}

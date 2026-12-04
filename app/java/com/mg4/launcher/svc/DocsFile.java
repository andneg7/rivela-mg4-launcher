package com.mg4.launcher.svc;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Environment;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * 24/11/2026: file di testo in Documenti/RivelaMG4 (storico delle ricariche, consumi). Stanno nella memoria condivisa,
 * quindi restano anche se il launcher viene disinstallato e si rileggono dopo una reinstallazione.
 * Scrittura sicura: prima un file .tmp, poi rinominato al posto di quello vecchio (un'interruzione a metà non lo rovina).
 */
public final class DocsFile {

    /** Cartella comune: /storage/emulated/0/Documents/RivelaMG4 */
    public static final File DIR = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
            "RivelaMG4");

    private static final int MAX_BYTES = 512 * 1024;

    private DocsFile() { }

    /** Permessi della memoria condivisa: se mancano, il launcher (app di sistema) se li concede da solo. */
    public static void ensurePermission(Context app, String diagKey) {
        if (app == null) return;
        for (String p : new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE, Manifest.permission.READ_EXTERNAL_STORAGE}) {
            if (app.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED) continue;
            try {
                PackageManager pm = app.getPackageManager();
                pm.getClass().getMethod("grantRuntimePermission", String.class, String.class, android.os.UserHandle.class)
                        .invoke(pm, app.getPackageName(), p, android.os.Process.myUserHandle());
            } catch (Throwable e) {
                Throwable t = e.getCause() != null ? e.getCause() : e;
                Diag.put(diagKey, p.substring(p.lastIndexOf('.') + 1) + " non concesso: " + t.getClass().getSimpleName());
            }
        }
    }

    /** Testo del file, o null se non c'è o non si legge (l'errore va nel log con diagKey). */
    public static String read(Context app, File file, String diagKey, String permKey) {
        ensurePermission(app, permKey);
        if (!file.isFile()) return null;
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] buf = new byte[(int) Math.min(file.length(), MAX_BYTES)];
            int n = 0, r;
            while (n < buf.length && (r = in.read(buf, n, buf.length - n)) > 0) n += r;
            return new String(buf, 0, n, StandardCharsets.UTF_8);
        } catch (Exception e) {
            Diag.put(diagKey, "non letto: " + e.getClass().getSimpleName());
            return null;
        }
    }

    /** Scrive il testo nel file (da chiamare fuori dal thread principale). true se salvato. */
    public static boolean write(Context app, File file, String text, String diagKey, String permKey) {
        ensurePermission(app, permKey);
        synchronized (DocsFile.class) {
            try {
                File dir = file.getParentFile();
                if (dir != null && !dir.isDirectory() && !dir.mkdirs()) throw new IllegalStateException("cartella non creata");
                String name = file.getName();
                int dot = name.lastIndexOf('.');
                File tmp = new File(dir, (dot > 0 ? name.substring(0, dot) : name) + ".tmp");
                try (FileOutputStream out = new FileOutputStream(tmp)) {
                    out.write(text.getBytes(StandardCharsets.UTF_8));
                    out.getFD().sync();
                }
                if (!tmp.renameTo(file)) throw new IllegalStateException("rinomina non riuscita");
                Diag.put(diagKey, "salvato in " + file);
                return true;
            } catch (Exception e) {
                Diag.put(diagKey, "NON salvato: " + e.getClass().getSimpleName() + " " + e.getMessage());
                return false;
            }
        }
    }
}

package com.mg4.launcher.svc;

import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Assistente vocale: il modello italiano di Vosk (vosk-model-small-it-0.22, Apache 2.0, 48 MB compresso, 86 MB sul
 * disco). Non sta nell'APK: l'auto lo scarica una volta dal sito di Vosk, ne controlla l'impronta e lo scompatta in
 * files/voce/modello. Lo scaricamento riprende da dove si era fermato.
 */
final class VoceModello {
    private static final String URL_ZIP = "https://alphacephei.com/vosk/models/vosk-model-small-it-0.22.zip";
    private static final String SHA256 = "9ec65e75861d1c6c2e457cccd932705340dcdf233f5b239f00733b4de0bf3267";
    private static final long BYTES = 49665141L;
    /** file che devono esserci perché il modello sia buono */
    private static final String[] SERVONO = {"am/final.mdl", "conf/mfcc.conf", "graph/Gr.fst", "graph/HCLr.fst", "ivector/final.ie"};

    private static volatile boolean scarico;
    /** percentuale scaricata (0..100), -1 se fermo */
    static volatile int percento = -1;

    private VoceModello() {}

    static File dir(Context c) {
        return new File(c.getFilesDir(), "voce/modello");
    }

    /** una volta pronto il modello resta (si cancella solo prima di riscaricarlo): niente controlli sul disco ogni 100 ms */
    private static volatile boolean visto;

    static boolean pronto(Context c) {
        if (visto) return true;
        File d = dir(c);
        for (String f : SERVONO) if (!new File(d, f).isFile()) return false;
        return visto = true;
    }

    static boolean inCorso() {
        return scarico;
    }

    /** Scarica e prepara il modello in background (una volta sola alla volta). {@code fine}: true se è pronto. */
    static void scarica(Context c, java.util.function.Consumer<Boolean> fine) {
        synchronized (VoceModello.class) {
            if (scarico) return;
            scarico = true;
        }
        Thread t = new Thread(() -> {
            boolean ok = false;
            try {
                ok = scaricaOra(c);
            } catch (Throwable e) {
                Diag.put("voce.modello", "errore: " + Diag.netError(e));
            } finally {
                percento = -1;
                scarico = false;
            }
            fine.accept(ok);
        }, "voce-modello");
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    private static boolean scaricaOra(Context c) throws Exception {
        File base = new File(c.getFilesDir(), "voce"), zip = new File(base, "modello.zip.part");
        base.mkdirs();
        long t0 = android.os.SystemClock.elapsedRealtime();
        long have = zip.length() > BYTES ? 0 : zip.length();
        if (have < BYTES) {
            HttpURLConnection h = (HttpURLConnection) new URL(URL_ZIP).openConnection();
            h.setConnectTimeout(15000);
            h.setReadTimeout(30000);
            if (have > 0) h.setRequestProperty("Range", "bytes=" + have + "-");
            int code = h.getResponseCode();
            if (code != 200 && code != 206) throw new java.io.IOException("HTTP " + code);
            if (code == 200) have = 0;   // il server non riprende: da capo
            byte[] buf = new byte[65536];
            try (InputStream in = h.getInputStream(); FileOutputStream out = new FileOutputStream(zip, have > 0)) {
                for (int n; (n = in.read(buf)) > 0; ) {
                    out.write(buf, 0, n);
                    have += n;
                    percento = (int) (have * 100 / BYTES);
                }
            } finally {
                h.disconnect();
            }
        }
        // impronta
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] buf = new byte[65536];
        try (InputStream in = new FileInputStream(zip)) {
            for (int n; (n = in.read(buf)) > 0; ) md.update(buf, 0, n);
        }
        StringBuilder hex = new StringBuilder();
        for (byte b : md.digest()) hex.append(String.format("%02x", b));
        if (!hex.toString().equals(SHA256)) {
            zip.delete();
            Diag.put("voce.modello", "impronta diversa (" + have + " byte): file cancellato, si riscarica al prossimo tocco");
            return false;
        }
        // scompatta in una cartella provvisoria, poi la rinomina: il modello o c'è tutto o non c'è
        File tmp = new File(base, "modello.tmp"), dst = dir(c);
        visto = false;
        cancella(tmp);
        cancella(dst);
        try (ZipInputStream z = new ZipInputStream(new FileInputStream(zip))) {
            for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
                String name = e.getName();
                int cut = name.indexOf('/');   // toglie la cartella «vosk-model-small-it-0.22/»
                if (cut < 0 || cut == name.length() - 1 || name.contains("..")) continue;
                File f = new File(tmp, name.substring(cut + 1));
                if (e.isDirectory()) {
                    f.mkdirs();
                    continue;
                }
                f.getParentFile().mkdirs();
                try (FileOutputStream out = new FileOutputStream(f)) {
                    for (int n; (n = z.read(buf)) > 0; ) out.write(buf, 0, n);
                }
            }
        }
        if (!tmp.renameTo(dst)) throw new java.io.IOException("cartella del modello non rinominata");
        zip.delete();
        boolean ok = pronto(c);
        Diag.put("voce.modello", (ok ? "pronto" : "incompleto") + " in " + (android.os.SystemClock.elapsedRealtime() - t0) / 1000 + " s");
        return ok;
    }

    private static void cancella(File f) {
        File[] l = f.listFiles();
        if (l != null) for (File x : l) cancella(x);
        f.delete();
    }
}

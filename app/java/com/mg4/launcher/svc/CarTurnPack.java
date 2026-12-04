package com.mg4.launcher.svc;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 1.0.1.147: immagini dell'auto girevole («La tua MG4»). Sono 72 viste (una ogni 5°) più le luci accese di ogni
 * vista: circa 5 MB per colore, troppi per l'APK con tutti i colori. Si scarica solo il pacchetto del colore scelto
 * (releases/auto/&lt;colore&gt;_&lt;tetto&gt;.zip nel repository degli aggiornamenti, stesso token) e si tiene in
 * files/giro/&lt;colore&gt;_&lt;tetto&gt;/. Finché manca, la scheda mostra l'immagine fissa di sempre.
 */
public final class CarTurnPack {
    private CarTurnPack() { }

    public interface Done { void done(boolean ok, String error); }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final java.util.Set<String> BUSY = java.util.Collections.synchronizedSet(new java.util.HashSet<>());

    /** Black Pearl (indice 1): col tetto nero o in tinta è la stessa auto, un solo pacchetto (1_1). */
    /** «_xp» o «_17» in fondo con i cerchi X-Power o Luxury 17″ (21-22/11/2026): pacchetti releases/auto/1_1_xp.zip e
     *  1_1_17.zip, cartelle a parte. X-Power: sempre col tetto nero (CarRims.roofFor, 29/11/2026). */
    public static String key(int colorIdx, boolean blackRoof) { return colorIdx + "_" + (CarRims.roofFor(colorIdx, blackRoof) || colorIdx == 1 ? 1 : 0) + CarRims.suffixFor(colorIdx); }

    public static File dir(Context c, String key) { return new File(c.getFilesDir(), "giro/" + key); }

    /**
     * Versione delle immagini che questa app si aspetta (campo «versione» di meta.json; il primo pacchetto, senza campo, è 1).
     * 2 (1.0.1.148): nero più profondo e diffusore posteriore corretto. 3: fanale posteriore destro acceso e ruote di
     * ogni vista (cartellini delle gomme anche sul lato destro). Quando cambia, il pacchetto vecchio resta in uso
     * finché quello nuovo non è scaricato.
     */
    public static final int VERSION = 5;   // 5: gomma nuova completa e cerchio +10 % nelle 8 viste (18/11/2026); 4: le 8 viste della scheda Auto della home (CarViewsView)

    /** C'è un pacchetto completo sul disco, anche vecchio (meta.json si scrive per ultimo). */
    public static boolean present(Context c, String key) { return new File(dir(c, key), "meta.json").isFile(); }

    /** Pacchetto completo e aggiornato. */
    public static boolean ready(Context c, String key) { return present(c, key) && version(c, key) >= VERSION; }

    private static int version(Context c, String key) {
        try (java.io.FileInputStream in = new java.io.FileInputStream(new File(dir(c, key), "meta.json"))) {
            byte[] b = new byte[(int) new File(dir(c, key), "meta.json").length()];
            int n = 0;
            while (n < b.length) { int r = in.read(b, n, b.length - n); if (r < 0) break; n += r; }
            return new org.json.JSONObject(new String(b, 0, n, "UTF-8")).optInt("versione", 1);
        } catch (Exception e) {
            return 0;
        }
    }

    public static boolean busy(String key) { return BUSY.contains(key); }

    /** Scarica e apre il pacchetto in un thread; il risultato arriva sul thread principale. */
    public static void fetch(Context ctx, String repo, String token, String key, Done cb) {
        if (!BUSY.add(key)) return;
        final Context c = ctx.getApplicationContext();
        new Thread(() -> {
            String err = null;
            try {
                byte[] zip = download(repo, token, "releases/auto/" + key + ".zip");
                unpack(c, key, zip);
                Diag.put("giro.pacchetto." + key, "scaricato, " + (zip.length / 1024) + " KB");
            } catch (Exception e) {
                err = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                Diag.error("giro.pacchetto." + key, err);
            }
            BUSY.remove(key);
            final String fe = err;
            MAIN.post(() -> cb.done(fe == null, fe));
        }, "mg4-giro").start();
    }

    private static byte[] download(String repo, String token, String path) throws Exception {
        try {
            return GitHubApi.get(GitHubApi.contents(repo, path), token, GitHubApi.RAW, 60_000);
        } catch (GitHubApi.Refused e) {
            if (e.code == 404) throw new Exception("pacchetto non pubblicato (" + path + ")");
            throw new Exception("HTTP " + e.code);
        }
    }

    /** Apre lo zip in una cartella temporanea e poi la mette al posto giusto: mai un pacchetto a metà. */
    private static void unpack(Context c, String key, byte[] zip) throws Exception {
        File tmp = new File(c.getFilesDir(), "giro/." + key + ".tmp");
        delete(tmp);
        if (!tmp.mkdirs()) throw new Exception("cartella non creata");
        byte[] meta = null;
        try (ZipInputStream z = new ZipInputStream(new java.io.ByteArrayInputStream(zip))) {
            ZipEntry e;
            byte[] b = new byte[64 << 10];
            while ((e = z.getNextEntry()) != null) {
                String n = e.getName();
                if (e.isDirectory() || n.contains("/") || n.contains("..")) continue;
                if (n.equals("meta.json")) {
                    ByteArrayOutputStream bo = new ByteArrayOutputStream();
                    int r;
                    while ((r = z.read(b)) > 0) bo.write(b, 0, r);
                    meta = bo.toByteArray();
                    continue;
                }
                try (OutputStream o = new FileOutputStream(new File(tmp, n))) {
                    int r;
                    while ((r = z.read(b)) > 0) o.write(b, 0, r);
                }
            }
        }
        if (meta == null) throw new Exception("meta.json mancante nel pacchetto");
        try (OutputStream o = new FileOutputStream(new File(tmp, "meta.json"))) { o.write(meta); }
        File dst = dir(c, key);
        delete(dst);
        if (!tmp.renameTo(dst)) throw new Exception("pacchetto non spostato");
    }

    private static void delete(File f) {
        if (f == null || !f.exists()) return;
        File[] l = f.listFiles();
        if (l != null) for (File x : l) delete(x);
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }
}

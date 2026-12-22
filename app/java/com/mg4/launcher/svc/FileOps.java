package com.mg4.launcher.svc;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Operazioni del file manager (22/12/2026, chat N): memoria interna e chiavetta, copia / spostamento / eliminazione,
 * espulsione e formattazione. Copia ed eliminazione girano su un solo thread e continuano anche se la schermata si
 * chiude (es. arriva una telefonata); la schermata, quando torna, si ricollega con {@link #watch}. Nel log: {@code file.*}.
 */
public final class FileOps {
    private FileOps() { }

    /** esiti di un lavoro */
    public static final int OK = 0, FAILED = 1, CANCELLED = 2, NO_SPACE = 3, INTO_ITSELF = 4;
    private static final String PART = ".parte";

    private static final ExecutorService worker = Executors.newSingleThreadExecutor(r -> new Thread(r, "mg4-file"));
    private static final Handler main = new Handler(Looper.getMainLooper());

    /** Un lavoro in corso o appena finito. I campi si leggono dal thread principale per mostrare l'avanzamento. */
    public static final class Job {
        public volatile long done, total;
        public volatile int index, count;
        public volatile String name = "";
        public volatile boolean cancel, finished;
        public int result;
        public boolean delete, move;
    }

    public interface Watcher {
        void finished(Job job);
    }

    private static Job current;
    private static Watcher watcher;

    public static Job job() {
        return current;
    }

    public static boolean busy() {
        return current != null && !current.finished;
    }

    /** La schermata aperta (una sola); se il lavoro è finito mentre non c'era, lo riceve subito. */
    public static void watch(Watcher w) {
        watcher = w;
        if (w != null && current != null && current.finished) deliver(current);
    }

    private static void deliver(Job j) {
        if (watcher == null || current != j) return;
        current = null;
        watcher.finished(j);
    }

    private static void end(Job j, int result) {
        main.post(() -> {
            j.result = result;
            j.finished = true;
            deliver(j);
        });
    }

    // ---- dischi -------------------------------------------------------------------------------------------------

    public static File internalRoot() {
        return Environment.getExternalStorageDirectory();
    }

    /** La chiavetta montata: identificativo del volume (es. 1234-ABCD) e cartella in cui si può scrivere. */
    public static final class Usb {
        public final String uuid;
        public final File root;

        Usb(String uuid, File root) {
            this.uuid = uuid;
            this.root = root;
        }
    }

    public static Usb usb(Context c) {
        StorageManager sm = (StorageManager) c.getSystemService(Context.STORAGE_SERVICE);
        for (StorageVolume v : sm.getStorageVolumes()) {
            if (!v.isRemovable() || v.getUuid() == null || !Environment.MEDIA_MOUNTED.equals(v.getState())) continue;
            File pub = new File("/storage/" + v.getUuid());
            // con WRITE_MEDIA_STORAGE (firma di sistema) si scrive anche dal punto di montaggio interno
            File raw = new File("/mnt/media_rw/" + v.getUuid());
            File root = !pub.canWrite() && raw.canWrite() ? raw : pub;
            if (root.canRead()) return new Usb(v.getUuid(), root);
        }
        return null;
    }

    /** Il volume nascosto di Android (VolumeInfo) della chiavetta: serve l'id per smontare e formattare. */
    private static Object volumeInfo(StorageManager sm, String uuid) throws Exception {
        for (Object v : (List<?>) StorageManager.class.getMethod("getVolumes").invoke(sm)) {
            Class<?> k = v.getClass();
            int type = (Integer) k.getMethod("getType").invoke(v);
            // 0 = volume pubblico (chiavetta): la memoria interna non si tocca mai
            if (type == 0 && uuid.equals(k.getMethod("getFsUuid").invoke(v))) return v;
        }
        return null;
    }

    public interface Done {
        /** sul thread principale: null se è andata, altrimenti il motivo */
        void done(String error);
    }

    public static void eject(Context c, String uuid, Done done) {
        volume(c, uuid, false, done);
    }

    public static void format(Context c, String uuid, Done done) {
        volume(c, uuid, true, done);
    }

    private static void volume(Context c, String uuid, boolean format, Done done) {
        final Context app = c.getApplicationContext();
        final String key = format ? "file.formatta" : "file.espelli";
        worker.execute(() -> {
            String error = null;
            try {
                StorageManager sm = (StorageManager) app.getSystemService(Context.STORAGE_SERVICE);
                Object v = volumeInfo(sm, uuid);
                if (v == null) throw new IOException("chiavetta non trovata");
                String id = (String) v.getClass().getMethod("getId").invoke(v);
                Runtime.getRuntime().exec("sync").waitFor();
                if (format) {
                    StorageManager.class.getMethod("format", String.class).invoke(sm, id);
                    StorageManager.class.getMethod("mount", String.class).invoke(sm, id);
                } else {
                    StorageManager.class.getMethod("unmount", String.class).invoke(sm, id);
                }
                Diag.put(key, "ok " + id);
            } catch (Throwable e) {
                Throwable t = e.getCause() != null ? e.getCause() : e;
                error = t.getClass().getSimpleName() + ": " + t.getMessage();
                Diag.error(key, error);
            }
            final String result = error;
            main.post(() -> done.done(result));
        });
    }

    // ---- copia, spostamento, eliminazione -------------------------------------------------------------------------

    /** true se in dest c'è già qualcosa con il nome di uno dei file (e non è lui stesso). */
    public static String clash(List<File> files, File dest) {
        for (File f : files) {
            File to = new File(dest, f.getName());
            if (to.exists() && !to.equals(f)) return f.getName();
        }
        return null;
    }

    public static Job transfer(Context c, List<File> files, File dest, boolean move, boolean replace) {
        Job j = new Job();
        j.move = move;
        current = j;
        final Context app = c.getApplicationContext();
        final List<File> list = new ArrayList<>(files);
        worker.execute(() -> {
            int result = OK;
            try {
                String target = dest.getCanonicalPath() + "/";
                long total = 0;
                int count = 0;
                for (File f : list) {
                    if (target.startsWith(f.getCanonicalPath() + "/")) {
                        end(j, INTO_ITSELF);
                        return;
                    }
                    total += size(f);
                    count += fileCount(f);
                }
                j.total = total;
                j.count = count;
                // spostare sullo stesso disco non occupa spazio; negli altri casi serve quello dei file
                boolean sameDisk = true;
                for (File f : list) sameDisk &= disk(f.getCanonicalPath()).equals(disk(target));
                if (!(move && sameDisk) && total > dest.getUsableSpace()) {
                    end(j, NO_SPACE);
                    return;
                }
                for (File f : list) {
                    File to = new File(dest, f.getName());
                    if (to.equals(f)) {
                        if (move) continue;          // spostare dov'è già: niente da fare
                        to = freeName(to);           // copia nella stessa cartella: un secondo file
                    } else if (to.exists() && (!replace || to.isDirectory() != f.isDirectory()
                            || f.getCanonicalPath().startsWith(to.getCanonicalPath() + "/"))) {
                        // mai «sostituire» una cartella che contiene quello che si sta spostando: si perderebbero file
                        to = freeName(to);
                    }
                    // stesso disco e nome libero: lo spostamento è immediato
                    if (move && !to.exists() && f.renameTo(to)) {
                        scan(app, f);
                        scan(app, to);
                        continue;
                    }
                    copy(app, j, f, to);
                    if (move) remove(app, j, f);
                }
            } catch (InterruptedException e) {
                result = CANCELLED;
            } catch (Exception e) {
                Diag.error(move ? "file.sposta" : "file.copia", j.name + ": " + e);
                result = FAILED;
            }
            Diag.put(move ? "file.sposta" : "file.copia", "esito " + result + ", " + j.index + " di " + j.count);
            end(j, result);
        });
        return j;
    }

    public static Job delete(Context c, List<File> files) {
        Job j = new Job();
        j.delete = true;
        current = j;
        final Context app = c.getApplicationContext();
        final List<File> list = new ArrayList<>(files);
        worker.execute(() -> {
            int result = OK;
            try {
                for (File f : list) {
                    j.name = f.getName();
                    remove(app, j, f);
                }
            } catch (InterruptedException e) {
                result = CANCELLED;
            } catch (Exception e) {
                Diag.error("file.elimina", j.name + ": " + e);
                result = FAILED;
            }
            Diag.put("file.elimina", "esito " + result + ", " + list.size() + " voci");
            end(j, result);
        });
        return j;
    }

    /** «/storage/emulated», «/storage/1234-ABCD», «/mnt/media_rw»: la parte del percorso che dice il disco. */
    private static String disk(String path) {
        String[] p = path.split("/");
        return p.length > 2 ? p[1] + "/" + p[2] : path;
    }

    private static boolean isLink(File f) {
        return java.nio.file.Files.isSymbolicLink(f.toPath());
    }

    private static long size(File f) {
        if (f.isFile()) return f.length();
        long n = 0;
        File[] all = isLink(f) ? null : f.listFiles();
        if (all != null) for (File x : all) n += size(x);
        return n;
    }

    private static int fileCount(File f) {
        if (!f.isDirectory()) return 1;
        int n = 0;
        File[] all = isLink(f) ? null : f.listFiles();
        if (all != null) for (File x : all) n += fileCount(x);
        return n;
    }

    /** «foto.jpg» → «foto (2).jpg», il primo numero libero. */
    public static File freeName(File f) {
        if (!f.exists()) return f;
        String name = f.getName();
        int dot = f.isDirectory() ? -1 : name.lastIndexOf('.');
        String head = dot > 0 ? name.substring(0, dot) : name, tail = dot > 0 ? name.substring(dot) : "";
        for (int i = 2; ; i++) {
            File x = new File(f.getParentFile(), head + " (" + i + ")" + tail);
            if (!x.exists()) return x;
        }
    }

    private static void check(Job j) throws InterruptedException {
        if (j.cancel) throw new InterruptedException();
    }

    private static void copy(Context app, Job j, File from, File to) throws Exception {
        check(j);
        if (from.isDirectory()) {
            if (isLink(from)) return;   // un collegamento a cartella non si segue (rischio di giri senza fine)
            if (!to.isDirectory() && !to.mkdir()) throw new IOException("cartella non creata: " + to);
            File[] all = from.listFiles();
            if (all == null) throw new IOException("cartella non leggibile: " + from);
            for (File x : all) copy(app, j, x, new File(to, x.getName()));
            return;
        }
        j.name = from.getName();
        j.index++;
        // prima un file provvisorio: interrompendo non resta un file a metà con il nome vero
        File part = new File(to.getParentFile(), "." + System.nanoTime() + PART);
        boolean ok = false;
        try {
            try (InputStream in = new FileInputStream(from); FileOutputStream out = new FileOutputStream(part)) {
                byte[] buf = new byte[256 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) {
                    check(j);
                    out.write(buf, 0, n);
                    j.done += n;
                }
                out.getFD().sync();   // sulla chiavetta i dati devono esserci davvero prima di dire «fatto»
            }
            if (!part.renameTo(to)) throw new IOException("nome non assegnato: " + to);
            ok = true;
        } finally {
            if (!ok && part.exists() && !part.delete()) Diag.put("file.copia", "resto non tolto: " + part);
        }
        if (!to.setLastModified(from.lastModified())) Diag.put("file.copia.data", "data non copiata");
        scan(app, to);
    }

    private static void remove(Context app, Job j, File f) throws Exception {
        check(j);
        if (f.isDirectory() && !isLink(f)) {
            File[] all = f.listFiles();
            if (all != null) for (File x : all) remove(app, j, x);
        }
        if (!f.delete()) throw new IOException("non eliminato: " + f);
        scan(app, f);
    }

    /** Il catalogo dei media dell'auto si aggiorna (musica e video copiati o tolti). */
    public static void scan(Context app, File f) {
        app.sendBroadcast(new Intent(Intent.ACTION_MEDIA_SCANNER_SCAN_FILE, Uri.fromFile(f)));
    }
}

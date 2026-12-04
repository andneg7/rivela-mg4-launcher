package com.mg4.launcher.svc;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Manuale di uso e manutenzione (23/11/2026, chat B; dati preparati dalla chat A). Il PDF (MG4 MY23 ITA, 322 pagine,
 * 8 MB) e il suo indice dei capitoli stanno in {@code releases/manuale/} del repository degli aggiornamenti (stesso token
 * dei pacchetti dell'auto) e si scaricano una volta sola in {@code files/manuale/}: non sono nell'APK. Il manuale è un
 * documento MG: resta solo nel repository privato. L'indice si scrive per ultimo: c'è solo se anche il PDF è completo.
 */
public final class ManualPack {
    private ManualPack() { }

    public interface Done { void done(boolean ok, String error); }

    public interface Progress { void percent(int pct); }

    /** versione dell'indice che questa app si aspetta (campo «versione» di indice.json) */
    public static final int VERSION = 1;
    private static final String DIR = "releases/manuale/", INDEX = "indice.json", PDF = "manuale.pdf";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile boolean busy;
    private static volatile int lastPct = -1;

    /** Una voce dell'indice: titolo e pagina del PDF (1 = prima); {@code chapter} = numero del capitolo. */
    public static final class Item {
        public final String title;
        public final int page, chapter;
        public final boolean head;

        Item(String title, int page, int chapter, boolean head) {
            this.title = title; this.page = page; this.chapter = chapter; this.head = head;
        }
    }

    /** Indice letto: titolo del manuale, pagine, scarto tra pagina del PDF e pagina stampata, capitoli e voci in ordine. */
    public static final class Index {
        public String title = "";
        public int pages, offset;
        public final List<Item> items = new ArrayList<>();

        /** capitolo (voce di testa) che contiene la pagina, null se prima del primo */
        public Item chapterOf(int page) {
            Item best = null;
            for (Item it : items) if (it.head && it.page <= page) best = it;
            return best;
        }
    }

    public static File dir(Context c) { return new File(c.getFilesDir(), "manuale"); }

    public static File pdf(Context c) { return new File(dir(c), PDF); }

    /** PDF e indice completi e della versione giusta */
    public static boolean ready(Context c) {
        Index i = index(c);
        return i != null && pdf(c).isFile() && pdf(c).length() > 0;
    }

    public static boolean busy() { return busy; }

    /** percentuale dello scaricamento in corso, -1 se non si sa */
    public static int percent() { return lastPct; }

    /** indice dal disco, null se manca o è di un'altra versione */
    public static Index index(Context c) {
        File f = new File(dir(c), INDEX);
        if (!f.isFile()) return null;
        try {
            byte[] b = new byte[(int) f.length()];
            try (FileInputStream in = new FileInputStream(f)) {
                int n = 0;
                while (n < b.length) { int r = in.read(b, n, b.length - n); if (r < 0) break; n += r; }
            }
            return parse(new String(b, StandardCharsets.UTF_8));
        } catch (Exception e) {
            Diag.put("manuale.indice", "non letto: " + e);
            return null;
        }
    }

    static Index parse(String json) throws Exception {
        JSONObject o = new JSONObject(json);
        if (o.optInt("versione", 0) < VERSION) return null;
        Index x = new Index();
        x.title = o.optString("titolo", "");
        x.pages = o.optInt("pagine", 0);
        x.offset = o.optInt("scarto", 0);
        JSONArray caps = o.getJSONArray("capitoli");
        for (int i = 0; i < caps.length(); i++) {
            JSONObject c = caps.getJSONObject(i);
            int n = c.optInt("numero", i + 1);
            x.items.add(new Item(c.getString("titolo"), c.getInt("pagina"), n, true));
            JSONArray v = c.optJSONArray("voci");
            if (v == null) continue;
            for (int j = 0; j < v.length(); j++) {
                JSONObject e = v.getJSONObject(j);
                x.items.add(new Item(e.getString("titolo"), e.getInt("pagina"), n, false));
            }
        }
        return x;
    }

    /** Scarica indice e PDF in un thread; avanzamento e risultato arrivano sul thread principale. */
    public static void fetch(Context ctx, String repo, String token, Progress progress, Done cb) {
        if (busy) return;
        busy = true;
        lastPct = 0;
        final Context c = ctx.getApplicationContext();
        new Thread(() -> {
            String err = null;
            try {
                byte[] idx = get(repo, token, DIR + INDEX, -1, null);
                String json = new String(idx, StandardCharsets.UTF_8);
                Index ix = parse(json);
                if (ix == null) throw new Exception("indice di un'altra versione");
                String file = new JSONObject(json).optString("file", "");
                if (file.isEmpty() || file.contains("/")) throw new Exception("nome del PDF mancante nell'indice");
                byte[] pdf = get(repo, token, DIR + file, -1, pct -> {
                    lastPct = pct;
                    if (progress != null) MAIN.post(() -> progress.percent(pct));
                });
                if (pdf.length < 5 || pdf[0] != '%' || pdf[1] != 'P' || pdf[2] != 'D' || pdf[3] != 'F')
                    throw new Exception("il file scaricato non è un PDF");
                int count = pageCount(pdf, c);
                if (ix.pages > 0 && count != ix.pages) throw new Exception("PDF di " + count + " pagine, l'indice ne dice " + ix.pages);
                File d = dir(c);
                if (!d.isDirectory() && !d.mkdirs()) throw new Exception("cartella non creata");
                write(new File(d, INDEX), null);   // si toglie l'indice vecchio: il manuale vale solo a lavoro finito
                write(new File(d, PDF), pdf);
                write(new File(d, INDEX), idx);
                Diag.put("manuale.pacchetto", "scaricato: " + (pdf.length / 1024) + " KB, " + count + " pagine, " + ix.items.size() + " voci");
            } catch (Exception e) {
                err = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                Diag.error("manuale.pacchetto", err);
            }
            busy = false;
            lastPct = -1;
            final String fe = err;
            MAIN.post(() -> cb.done(fe == null, fe));
        }, "mg4-manuale").start();
    }

    private static byte[] get(String repo, String token, String path, long expected, GitHubApi.Progress p) throws Exception {
        try {
            return GitHubApi.download(GitHubApi.contents(repo, path), token, GitHubApi.RAW, expected, p);
        } catch (GitHubApi.Refused e) {
            if (e.code == 404) throw new Exception("manuale non pubblicato (" + path + ")");
            throw new Exception(e.got >= 0 ? "scaricamento interrotto" : "HTTP " + e.code);
        }
    }

    /** pagine del PDF scaricato (controllo prima di tenerlo) */
    private static int pageCount(byte[] pdf, Context c) throws Exception {
        File tmp = new File(c.getCacheDir(), "manuale-prova.pdf");
        write(tmp, pdf);
        try (ParcelFileDescriptor fd = ParcelFileDescriptor.open(tmp, ParcelFileDescriptor.MODE_READ_ONLY);
             android.graphics.pdf.PdfRenderer r = new android.graphics.pdf.PdfRenderer(fd)) {
            return r.getPageCount();
        } finally {
            if (!tmp.delete()) tmp.deleteOnExit();
        }
    }

    /** scrittura sicura (file temporaneo e poi rinomina); {@code data} null = cancella */
    private static void write(File f, byte[] data) throws Exception {
        if (data == null) {
            if (f.exists() && !f.delete()) throw new Exception("file vecchio non tolto: " + f.getName());
            return;
        }
        File tmp = new File(f.getParentFile(), f.getName() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(data);
            out.getFD().sync();
        }
        if (!tmp.renameTo(f)) throw new Exception("rinomina non riuscita: " + f.getName());
    }

    /** voci il cui titolo contiene il testo cercato (maiuscole e accenti non contano) */
    public static List<Item> search(Index ix, String q) {
        String n = norm(q);
        if (ix == null || n.isEmpty()) return Collections.emptyList();
        List<Item> out = new ArrayList<>();
        for (Item it : ix.items) if (norm(it.title).contains(n)) out.add(it);
        return out;
    }

    static String norm(String s) {
        String d = java.text.Normalizer.normalize(s == null ? "" : s, java.text.Normalizer.Form.NFD);
        return d.replaceAll("\\p{M}+", "").toLowerCase(java.util.Locale.ROOT).trim();
    }
}

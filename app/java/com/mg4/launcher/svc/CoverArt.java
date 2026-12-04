package com.mg4.launcher.svc;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.HandlerThread;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.text.Normalizer;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 1.0.1.127: copertina del brano che passa su una radio online.
 * Dal titolo che manda la stazione («Artista - Titolo») si cerca il brano nel catalogo pubblico di iTunes Search
 * (gratuito, senza chiave) e si accetta il risultato <b>solo se artista e titolo corrispondono</b>: pubblicità, giornali
 * radio e annunci non trovano niente e resta il logo della stazione. Le copertine trovate restano sul disco (max 150).
 * La parte di confronto è in metodi statici senza Android, provati a parte.
 */
public final class CoverArt {
    public interface Callback {
        /** copertina (o null) per quel titolo; sul thread delle copertine */
        void done(String icyTitle, Bitmap cover);
    }

    private static final String API = "https://itunes.apple.com/search";
    private static final int MAX_FILES = 150, MAX_MEM = 40, MAX_BYTES = 600_000;
    private static final Object NONE = new Object();

    private final Context app;
    private final File dir;
    private final Handler work;
    private final String agent;
    private final Map<String, Object> mem = new LinkedHashMap<String, Object>(32, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Object> e) { return size() > MAX_MEM; }
    };
    private volatile String wanted = "";

    public CoverArt(Context c, String agent) {
        app = c.getApplicationContext();
        this.agent = agent;
        dir = new File(app.getFilesDir(), "copertine");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        HandlerThread t = new HandlerThread("mg4-copertine");
        t.start();
        work = new Handler(t.getLooper());
    }

    public static boolean enabled(Context c) {
        return c.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE).getBoolean("radioCopertine", true);
    }

    public static void setEnabled(Context c, boolean on) {
        c.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE).edit().putBoolean("radioCopertine", on).apply();
    }

    /** cerca la copertina per il titolo ICY; station = nome della stazione (per scartare gli annunci), cc = paese */
    public void find(String icyTitle, String station, String cc, Callback cb) {
        wanted = icyTitle == null ? "" : icyTitle;
        final String asked = wanted;
        work.post(() -> {
            if (!asked.equals(wanted)) return;   // è già arrivato un altro titolo
            Bitmap b = null;
            try {
                b = lookup(asked, station, cc);
            } catch (Throwable e) {
                Diag.put("webradio.copertina", "errore " + e.getClass().getSimpleName());
            }
            if (asked.equals(wanted)) cb.done(asked, b);
        });
    }

    private Bitmap lookup(String icy, String station, String cc) throws Exception {
        String[] at = split(icy);
        if (at == null || !enabled(app)) return null;
        if (norm(at[0]).equals(norm(station)) || norm(at[1]).equals(norm(station))) return null;
        String key = norm(at[0]) + "|" + norm(at[1]);
        synchronized (mem) {
            Object o = mem.get(key);
            if (o == NONE) return null;
            if (o instanceof Bitmap) return (Bitmap) o;
        }
        File f = new File(dir, Integer.toHexString(key.hashCode()) + ".jpg");
        Bitmap b = f.isFile() ? BitmapFactory.decodeFile(f.getAbsolutePath()) : null;
        if (b == null) {
            String art = search(at[0], at[1], cc);
            if (art != null) {
                byte[] img = fetch(art, MAX_BYTES);
                b = BitmapFactory.decodeByteArray(img, 0, img.length);
                if (b != null) {
                    try (FileOutputStream o = new FileOutputStream(f)) {
                        o.write(img);
                    }
                    trim();
                }
            }
            Diag.put("webradio.copertina", (b != null ? "trovata: " : "nessuna: ") + at[0] + " - " + at[1]);
        }
        synchronized (mem) {
            mem.put(key, b != null ? b : NONE);
        }
        return b;
    }

    /** indirizzo della copertina (400 px) del primo risultato che corrisponde, null se nessuno */
    private String search(String artist, String title, String cc) throws Exception {
        String country = cc != null && cc.matches("[A-Z]{2}") ? cc : "IT";
        String term = mainArtist(artist) + " " + cleanTitle(title);
        String q = API + "?entity=song&limit=10&country=" + country + "&term=" + URLEncoder.encode(term.trim(), "UTF-8");
        JSONArray r = new JSONObject(new String(fetch(q, 400_000), "UTF-8")).optJSONArray("results");
        if (r == null) return null;
        for (int i = 0; i < r.length(); i++) {
            JSONObject o = r.getJSONObject(i);
            String ga = o.optString("artistName"), gt = o.optString("trackName"), art = o.optString("artworkUrl100");
            if (art.isEmpty()) continue;
            // alcune radio mandano «Titolo - Artista»: vale anche al contrario
            if (matches(artist, title, ga, gt) || matches(title, artist, ga, gt))
                return art.replace("100x100bb", "400x400bb");
        }
        return null;
    }

    private void trim() {
        File[] fs = dir.listFiles();
        if (fs == null || fs.length <= MAX_FILES) return;
        Arrays.sort(fs, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
        for (int i = 0; i < fs.length - MAX_FILES; i++) //noinspection ResultOfMethodCallIgnored
            fs[i].delete();
    }

    private byte[] fetch(String url, int max) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(8000);
        h.setReadTimeout(10000);
        h.setRequestProperty("User-Agent", agent);
        try (InputStream in = h.getInputStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                if (out.size() > max) throw new IllegalStateException("troppo grande");
            }
            return out.toByteArray();
        } finally {
            h.disconnect();
        }
    }

    /** svuota le copertine salvate (Impostazioni) */
    public static void clear(Context c) {
        File[] fs = new File(c.getFilesDir(), "copertine").listFiles();
        if (fs != null) for (File f : fs) //noinspection ResultOfMethodCallIgnored
            f.delete();
    }

    public static int count(Context c) {
        File[] fs = new File(c.getFilesDir(), "copertine").listFiles();
        return fs == null ? 0 : fs.length;
    }

    // =====================================================================================
    // confronto (senza Android)
    // =====================================================================================

    /** «Artista - Titolo» → {artista, titolo}; null se non è in quella forma */
    static String[] split(String icy) {
        if (icy == null) return null;
        String s = icy.trim();
        int i = s.indexOf(" - ");
        if (i < 0) i = s.indexOf(" – ");
        if (i <= 0 || i + 3 >= s.length()) return null;
        String a = s.substring(0, i).trim(), t = s.substring(i + 3).trim();
        if (norm(a).length() < 2 || norm(t).length() < 2) return null;
        return new String[]{a, t};
    }

    /** primo artista: senza «feat.», «ft.», «&», «,», « x » e quello che segue */
    static String mainArtist(String a) {
        String s = " " + a.trim() + " ";
        String low = s.toLowerCase(Locale.ROOT);
        int cut = s.length();
        for (String sep : new String[]{" feat. ", " feat ", " ft. ", " ft ", " featuring ", " & ", ", ", " x ", " vs ", " vs. ", " con "}) {
            int k = low.indexOf(sep);
            if (k > 0 && k < cut) cut = k;
        }
        return s.substring(0, cut).trim();
    }

    /** titolo senza parentesi, «feat.» e coda dopo un altro « - » (anno, «Radio Edit», «Remastered») */
    static String cleanTitle(String t) {
        String s = t.replaceAll("\\([^)]*\\)", " ").replaceAll("\\[[^]]*]", " ");
        int k = s.indexOf(" - ");
        if (k > 0) s = s.substring(0, k);
        String low = s.toLowerCase(Locale.ROOT);
        for (String sep : new String[]{" feat. ", " feat ", " ft. ", " ft "}) {
            int i = low.indexOf(sep);
            if (i > 0) { s = s.substring(0, i); low = low.substring(0, i); }
        }
        return s.trim();
    }

    /** minuscolo, senza accenti, solo lettere e cifre separate da uno spazio */
    static String norm(String s) {
        if (s == null) return "";
        String n = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT);
        n = n.replace("&", " and ").replaceAll("[^a-z0-9]+", " ").trim();
        return n;
    }

    /** il risultato (gotArtist, gotTitle) è proprio il brano cercato? */
    static boolean matches(String artist, String title, String gotArtist, String gotTitle) {
        String wa = norm(mainArtist(artist)), wt = norm(cleanTitle(title));
        String ga = norm(gotArtist), gt = norm(cleanTitle(gotTitle));
        if (wa.length() < 2 || wt.length() < 2 || ga.isEmpty() || gt.isEmpty()) return false;
        String ga1 = norm(mainArtist(gotArtist));
        boolean artistOk = ga.equals(wa) || ga1.equals(wa) || (" " + ga + " ").contains(" " + wa + " ")
                || (wa.length() >= 4 && (" " + wa + " ").contains(" " + ga1 + " ") && ga1.length() >= 4);
        if (!artistOk) return false;
        return gt.equals(wt) || (wt.length() >= 4 && gt.startsWith(wt + " ")) || (gt.length() >= 4 && wt.startsWith(gt + " "));
    }
}

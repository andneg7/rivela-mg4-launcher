package com.mg4.launcher.svc;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 1.0.1.125: loghi delle stazioni radio, scritto da zero (prende il posto dei pacchetti per paese ereditati).
 * <p>Ordine di ricerca di un logo:
 * <ol>
 *   <li>quello mandato dalla radio stessa (logo DAB), salvato con {@link #put};</li>
 *   <li>un file dell'utente su chiavetta: {@value #USB_FOLDER}/&lt;nome&gt;.png (nome in minuscolo, solo lettere e cifre);</li>
 *   <li>la copia salvata in memoria e sul disco del launcher;</li>
 *   <li>altrimenti, se c'è Internet, l'elenco pubblico delle radio italiane di radio-browser.info (scaricato una volta
 *   a settimana, 16/11/2026): vale solo il nome uguale (lettere e cifre, senza spazi e simboli). Il logo trovato si
 *   salva e da lì in poi vale anche senza rete. Un nome non trovato si riprova dopo 7 giorni.</li>
 * </ol>
 * Le ricerche in rete sono una alla volta, in un thread a parte; finita una, {@link #setOnUpdate} avvisa chi mostra.
 */
public final class RadioLogos {
    public static final String USB_FOLDER = "MG4Launcher/loghi";
    /**
     * 16/11/2026: elenco intero delle radio italiane (circa 1.600, 1,7 MB). Prima si cercava per nome con il paese del
     * sistema, che sull'auto è CH (Svizzera): quasi nessuna radio italiana veniva trovata. Senza limit il server si
     * ferma a 1000 stazioni.
     */
    private static final String LIST_URL =
            "https://de1.api.radio-browser.info/json/stations/bycountrycodeexact/IT?hidebroken=true&limit=100000";
    private static final long LIST_MS = 7L * 86_400_000L;
    private static final long RETRY_MS = 7L * 86_400_000L;
    private static final int MAX_MEM = 80, SIZE = 256, MAX_BYTES = 400_000;

    private final Context app;
    private final File dir;
    private final SharedPreferences misses;
    private final Map<String, Bitmap> mem = new LinkedHashMap<String, Bitmap>(64, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Bitmap> e) { return size() > MAX_MEM; }
    };
    private final Set<String> queued = new HashSet<>();
    private final Handler work, main = new Handler(Looper.getMainLooper());
    private Runnable onUpdate;
    /** ultimo errore di rete: per 5 minuti niente ricerche (e il nome non si segna come «non trovato») */
    private long netFailAt;
    private boolean netError;
    private static final long NET_PAUSE_MS = 5 * 60_000L;

    public RadioLogos(Context c) {
        app = c.getApplicationContext();
        dir = new File(app.getFilesDir(), "loghi-radio");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        misses = app.getSharedPreferences("loghiNonTrovati", Context.MODE_PRIVATE);
        HandlerThread t = new HandlerThread("mg4-loghi");
        t.start();
        work = new Handler(t.getLooper());
        work.post(this::removeOldPacks);
        work.post(this::dropDabCopies);
        work.post(this::dropNetGuesses);
    }

    /**
     * Una volta sola (16/11/2026): via i loghi presi in rete con la ricerca vecchia (potevano essere di un'altra
     * stazione: «Deejay» col logo di «Deejay Suona Italia») e via l'elenco dei «non trovati», che bloccava 7 giorni
     * nomi che con l'elenco italiano ora si trovano.
     */
    private void dropNetGuesses() {
        SharedPreferences p = app.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE);
        if (p.getBoolean("loghiRetePuliti2", false)) return;
        int n = 0;
        File[] f = dir.listFiles();
        if (f != null) for (File x : f) if (x.getName().startsWith("n_") && x.delete()) n++;
        misses.edit().clear().apply();
        p.edit().putBoolean("loghiRetePuliti2", true).apply();
        Diag.put("radio.loghiRete", "tolti " + n + " loghi presi in rete con la ricerca vecchia e i «non trovati»");
    }

    /**
     * Una volta sola: via i loghi DAB salvati prima della correzione (alcuni erano della stazione precedente,
     * es. «M DUE O» col logo di «Radio 24 +1»). Si risalvano da soli ascoltando le stazioni.
     */
    private void dropDabCopies() {
        SharedPreferences p = app.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE);
        if (p.getBoolean("loghiDabPuliti1", false)) return;
        int n = 0;
        File[] f = dir.listFiles();
        if (f != null) for (File x : f) if (x.getName().startsWith("k_") && x.delete()) n++;
        p.edit().putBoolean("loghiDabPuliti1", true).apply();
        Diag.put("radio.loghiDab", "tolti " + n + " loghi DAB salvati prima della correzione (si risalvano ascoltando)");
    }

    /** impronta di un'immagine (misure + 64 punti): uguale solo se il logo è lo stesso */
    public static long signature(Bitmap b) {
        if (b == null) return 0;
        int w = b.getWidth(), h = b.getHeight();
        long sig = w * 31L + h;
        for (int y = 0; y < 8; y++)
            for (int x = 0; x < 8; x++)
                sig = sig * 1_000_003L + b.getPixel((x * 2 + 1) * w / 16, (y * 2 + 1) * h / 16);
        return sig;
    }

    /** una volta sola: via i pacchetti per paese e la vecchia copia dei loghi delle versioni precedenti */
    private void removeOldPacks() {
        File base = app.getFilesDir();
        long kb = deleteTree(new File(base, "pacchetti-loghi")) + deleteTree(new File(base, "loghi"));
        if (kb > 0) {
            app.getSharedPreferences("loghi_pacchetti", Context.MODE_PRIVATE).edit().clear().apply();
            Diag.put("radio.loghiVecchi", "tolti i pacchetti delle versioni precedenti (" + kb + " KB)");
        }
    }

    private static long deleteTree(File f) {
        if (!f.exists()) return 0;
        long kb = 0;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) kb += deleteTree(k);
        kb += f.isFile() ? f.length() / 1024 : 0;
        //noinspection ResultOfMethodCallIgnored
        f.delete();
        return Math.max(kb, 1);
    }

    public void setOnUpdate(Runnable r) { onUpdate = r; }

    /** chiave di una stazione: banda + identificativo (o frequenza) + nome semplificato */
    public static String key(int band, long sid, int khz, String name) {
        return band + "-" + (sid > 0 ? Long.toHexString(sid) : String.valueOf(khz)) + "-" + simple(name);
    }

    /** nome ridotto a lettere e cifre minuscole («RTL 102.5» → «rtl1025») */
    public static String simple(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder();
        for (char ch : s.toLowerCase(Locale.ROOT).toCharArray()) if (Character.isLetterOrDigit(ch)) b.append(ch);
        return b.toString();
    }

    /** logo mandato dalla radio stessa (DAB): vale per quella stazione */
    public synchronized void put(String key, Bitmap b) {
        if (key == null || b == null) return;
        if (mem.get(key) == b) return;
        mem.put(key, b);
        final Bitmap copy = b;
        work.post(() -> save(new File(dir, "k_" + simple(key) + ".png"), copy));
    }

    /** il logo se c'è già; altrimenti null e (se serve) parte la ricerca, poi arriva onUpdate */
    public synchronized Bitmap get(String key, String name) {
        String n = simple(name);
        if (key != null && mem.containsKey(key)) return mem.get(key);
        if (!n.isEmpty() && mem.containsKey("n_" + n)) return mem.get("n_" + n);
        if (n.isEmpty() && key == null) return null;
        String job = key + "|" + n;
        if (queued.add(job)) work.post(() -> find(key, name, n));
        return null;
    }

    /**
     * Radio online: logo dall'indirizzo che dà radio-browser per quella stazione (id = suo identificativo).
     * Null finché non è pronto (poi arriva onUpdate); se manca o non si scarica resta null e si riprova dopo 7 giorni.
     */
    public synchronized Bitmap byUrl(String id, String url) {
        if (id == null || id.isEmpty()) return null;
        String k = "w_" + simple(id);
        if (mem.containsKey(k)) return mem.get(k);
        if (queued.add(k)) work.post(() -> findUrl(k, url));
        return null;
    }

    /** il logo della radio online non c'è (scaricato senza successo di recente): si può cercare per nome */
    public boolean byUrlMissing(String id) {
        return System.currentTimeMillis() - misses.getLong("w_" + simple(id), 0) < RETRY_MS;
    }

    private void findUrl(String k, String url) {
        File f = new File(dir, k + ".png");
        Bitmap b = load(f);
        long now = System.currentTimeMillis();
        if (b == null && url != null && url.startsWith("http") && online(app) && now - netFailAt > NET_PAUSE_MS
                && now - misses.getLong(k, 0) > RETRY_MS) {
            // gli indirizzi in chiaro (http) non sono permessi al launcher: si prova la stessa immagine in https
            String u = url.startsWith("http://") ? "https://" + url.substring(7) : url;
            try {
                byte[] img = fetch(u, MAX_BYTES);
                b = BitmapFactory.decodeByteArray(img, 0, img.length);
                if (b != null) {
                    b = scale(b);
                    save(f, b);
                }
            } catch (Exception ignored) {
                // ogni logo sta su un sito diverso: un errore qui non ferma le altre ricerche
            }
            // senza rete non si segna «non trovato», così si riprova appena torna
            if (b == null && hasNetwork()) misses.edit().putLong(k, now).apply();
        }
        final Bitmap res = b;
        synchronized (this) {
            queued.remove(k);
            if (res == null) return;
            mem.put(k, res);
        }
        main.post(() -> { if (onUpdate != null) onUpdate.run(); });
    }

    private boolean hasNetwork() {
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
            android.net.NetworkInfo ni = cm.getActiveNetworkInfo();
            return ni != null && ni.isConnected();
        } catch (Throwable e) {
            return false;
        }
    }

    /** quante immagini sono salvate e quanto occupano (per le impostazioni) */
    public static String summary(Context c, boolean it) {
        File[] f = new File(c.getFilesDir(), "loghi-radio").listFiles();
        int n = f == null ? 0 : f.length;
        long kb = 0;
        if (f != null) for (File x : f) kb += x.length() / 1024;
        return it ? n + " loghi salvati · " + kb + " KB" : n + " logos saved · " + kb + " KB";
    }

    /** svuota la copia salvata e i «non trovati»: i loghi si riscaricano quando servono */
    public static void clear(Context c) {
        File[] f = new File(c.getFilesDir(), "loghi-radio").listFiles();
        if (f != null) for (File x : f) //noinspection ResultOfMethodCallIgnored
            x.delete();
        c.getSharedPreferences("loghiNonTrovati", Context.MODE_PRIVATE).edit().clear().apply();
        Diag.put("radio.loghi", "copia svuotata");
    }

    public static boolean online(Context c) {
        return c.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE).getBoolean("loghiInternet", true);
    }

    public static void setOnline(Context c, boolean on) {
        c.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE).edit().putBoolean("loghiInternet", on).apply();
    }

    // ---------------------------------------------------------------- nel thread dei loghi

    private void find(String key, String name, String n) {
        Bitmap b = null;
        if (key != null) b = load(new File(dir, "k_" + simple(key) + ".png"));
        if (b == null && !n.isEmpty()) b = usb(n);
        if (b == null && !n.isEmpty()) b = load(new File(dir, "n_" + n + ".png"));
        if (b == null && !n.isEmpty() && n.length() >= 2 && online(app)
                && System.currentTimeMillis() - netFailAt > NET_PAUSE_MS
                && System.currentTimeMillis() - misses.getLong(n, 0) > RETRY_MS) {
            netError = false;
            b = fromInternet(name, n);
            if (b != null) save(new File(dir, "n_" + n + ".png"), b);
            else if (netError) netFailAt = System.currentTimeMillis();
            else misses.edit().putLong(n, System.currentTimeMillis()).apply();
        }
        final Bitmap res = b;
        synchronized (this) {
            queued.remove(key + "|" + n);
            if (res == null) return;
            if (key != null) mem.put(key, res);
            if (!n.isEmpty()) mem.put("n_" + n, res);
        }
        main.post(() -> { if (onUpdate != null) onUpdate.run(); });
    }

    /** file dell'utente su una chiavetta (qualsiasi volume montato) */
    private Bitmap usb(String n) {
        File[] roots = new File("/storage").listFiles();
        if (roots == null) return null;
        for (File r : roots) {
            for (String ext : new String[]{".png", ".jpg", ".webp"}) {
                File f = new File(r, USB_FOLDER + "/" + n + ext);
                if (f.canRead()) {
                    Bitmap b = load(f);
                    if (b != null) return b;
                }
            }
        }
        return null;
    }

    // elenco delle radio italiane: nome semplificato → indirizzo del logo (solo il thread dei loghi lo usa);
    // listCore: stesso elenco col nome «nudo» (vedi core), per la seconda prova
    private Map<String, String> list, listCore;
    private long listAt;

    /**
     * Nome senza le parole generiche all'inizio («radio») e alla fine («radio», «italia», «italy», «fm»):
     * «Deejay» = «Radio Deejay», «Virgin Radio» = «Virgin Radio Italy», «KISSKISS» = «Radio Kiss Kiss».
     * È una regola sola per tutti i nomi, non un elenco di casi; si usa solo se il nome intero non c'è.
     */
    static String core(String n) {
        String prev = null;
        while (!n.equals(prev)) {
            prev = n;
            if (n.startsWith("radio") && n.length() > 6) n = n.substring(5);
            for (String suf : new String[]{"radio", "italia", "italy", "fm"})
                if (n.endsWith(suf) && n.length() > suf.length() + 1) n = n.substring(0, n.length() - suf.length());
        }
        return n;
    }

    /** dall'elenco (nome → logo, con gli ascolti) l'elenco per nome nudo: a parità vale la stazione più ascoltata */
    private static Map<String, String> coreOf(Map<String, String> m, Map<String, Integer> clicks) {
        Map<String, String> out = new java.util.HashMap<>();
        Map<String, Integer> best = new java.util.HashMap<>();
        for (Map.Entry<String, String> e : m.entrySet()) {
            String k = core(e.getKey());
            int c = clicks.containsKey(e.getKey()) ? clicks.get(e.getKey()) : 0;
            Integer prev = best.get(k);
            if (prev == null || c > prev) { out.put(k, e.getValue()); best.put(k, c); }
        }
        return out;
    }

    private File listFile() { return new File(app.getFilesDir(), "radio-elenco-IT.tsv"); }

    /** l'elenco, scaricato se manca o ha più di 7 giorni; null se non c'è e la rete non risponde (netError) */
    private Map<String, String> list() {
        long now = System.currentTimeMillis();
        File f = listFile();
        if (list == null && f.isFile()) {
            Map<String, Integer> clicks = new java.util.HashMap<>();
            list = readList(f, clicks);
            if (list != null) listCore = coreOf(list, clicks);
            listAt = f.lastModified();
        }
        if (list == null || now - listAt > LIST_MS) {
            try {
                Map<String, Integer> clicks = new java.util.HashMap<>();
                Map<String, String> fresh = downloadList(clicks);
                if (fresh.size() >= 100) {   // un elenco quasi vuoto è un errore del server: si tiene quello di prima
                    writeList(f, fresh, clicks);
                    list = fresh;
                    listCore = coreOf(fresh, clicks);
                    listAt = now;
                    Diag.put("radio.loghiElenco", "paese IT: " + fresh.size() + " nomi con logo");
                } else {
                    Diag.put("radio.loghiElenco", "elenco IT troppo corto (" + fresh.size() + "), tengo quello di prima");
                    if (list != null) listAt = now - LIST_MS + 86_400_000L;   // si riprova domani
                    else netError = true;   // niente elenco: non si segna «non trovato», si riprova fra 5 minuti
                }
            } catch (Exception e) {
                if (list == null) netError = true;
                else listAt = now - LIST_MS + NET_PAUSE_MS;   // si usa quello vecchio e si riprova fra 5 minuti
                Diag.put("radio.loghiElenco", "non scaricato (" + e.getClass().getSimpleName() + ")"
                        + (list == null ? "" : ", uso quello del " + new java.text.SimpleDateFormat("d/M", Locale.ITALY).format(new java.util.Date(f.lastModified()))));
            }
        }
        return list;
    }

    /** lettura a flusso: niente copia intera in memoria (1,7 MB di testo) */
    private static Map<String, String> downloadList(Map<String, Integer> clicks) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(LIST_URL).openConnection();
        h.setConnectTimeout(8000);
        h.setReadTimeout(20000);
        h.setRequestProperty("User-Agent", "RivelaMG4Launcher");
        Map<String, String> out = new java.util.HashMap<>();
        try (android.util.JsonReader r = new android.util.JsonReader(new java.io.InputStreamReader(h.getInputStream(), "UTF-8"))) {
            r.beginArray();
            while (r.hasNext()) {
                String name = "", fav = "";
                int cc = 0;
                r.beginObject();
                while (r.hasNext()) {
                    String k = r.nextName();
                    if (r.peek() == android.util.JsonToken.NULL) { r.skipValue(); continue; }
                    if ("name".equals(k)) name = r.nextString();
                    else if ("favicon".equals(k)) fav = r.nextString();
                    else if ("clickcount".equals(k)) cc = r.nextInt();
                    else r.skipValue();
                }
                r.endObject();
                String n = simple(name);
                if (n.length() < 2 || !fav.startsWith("http") || fav.indexOf('\t') >= 0 || fav.indexOf('\n') >= 0) continue;
                // stesso nome più volte: vale la stazione più ascoltata
                Integer prev = clicks.get(n);
                if (prev == null || cc > prev) { out.put(n, fav); clicks.put(n, cc); }
            }
            r.endArray();
        } finally {
            h.disconnect();
        }
        return out;
    }

    /** righe «nome TAB ascolti TAB logo» */
    private static Map<String, String> readList(File f, Map<String, Integer> clicks) {
        Map<String, String> m = new java.util.HashMap<>();
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(new java.io.FileInputStream(f), "UTF-8"))) {
            for (String line; (line = r.readLine()) != null; ) {
                String[] p = line.split("\t", 3);
                if (p.length < 3 || p[0].isEmpty()) continue;
                m.put(p[0], p[2]);
                try { clicks.put(p[0], Integer.parseInt(p[1])); } catch (NumberFormatException ignored) { }
            }
        } catch (Exception e) {
            return null;
        }
        return m.isEmpty() ? null : m;
    }

    private static void writeList(File f, Map<String, String> m, Map<String, Integer> clicks) {
        File tmp = new File(f.getPath() + ".tmp");
        try (java.io.Writer w = new java.io.OutputStreamWriter(new FileOutputStream(tmp), "UTF-8")) {
            for (Map.Entry<String, String> e : m.entrySet()) {
                Integer c = clicks.get(e.getKey());
                w.write(e.getKey() + "\t" + (c == null ? 0 : c) + "\t" + e.getValue() + "\n");
            }
        } catch (Exception e) {
            return;
        }
        //noinspection ResultOfMethodCallIgnored
        tmp.renameTo(f);
    }

    private Bitmap fromInternet(String name, String n) {
        Map<String, String> l = list();
        if (l == null) {
            Diag.put("radio.loghi", "rete non raggiungibile, riprovo fra 5 minuti");
            return null;
        }
        // prima il nome uguale, poi il nome «nudo» uguale (core); niente «inizia con» o «contiene»: meglio nessun
        // logo che quello di un'altra stazione («Deejay» prendeva «Deejay Suona Italia»)
        String best = l.get(n);
        if (best == null && listCore != null) best = listCore.get(core(n));
        if (best == null) {
            Diag.put("radio.loghi", "non nell'elenco IT: " + name);
            return null;
        }
        try {
            byte[] img;
            try {
                img = fetch(best.startsWith("http://") ? "https://" + best.substring(7) : best, MAX_BYTES);   // niente http in chiaro
            } catch (java.io.IOException e) {
                // il sito della radio non dà l'immagine: conta come «non trovato», non come rete assente
                Diag.put("radio.loghi", "immagine non scaricabile: " + name);
                return null;
            }
            Bitmap b = BitmapFactory.decodeByteArray(img, 0, img.length);
            if (b == null) {
                Diag.put("radio.loghi", "immagine non leggibile: " + name);
                return null;
            }
            Diag.put("radio.loghi", "scaricato: " + name);
            return scale(b);
        } catch (Exception e) {
            Diag.put("radio.loghi", "ricerca non riuscita (" + e.getClass().getSimpleName() + "): " + name);
            return null;
        }
    }

    private static byte[] fetch(String url, int max) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(6000);
        h.setReadTimeout(8000);
        h.setInstanceFollowRedirects(true);
        h.setRequestProperty("User-Agent", "RivelaMG4Launcher");
        try (InputStream in = h.getInputStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int r;
            while ((r = in.read(buf)) > 0) {
                out.write(buf, 0, r);
                if (out.size() > max) throw new IllegalStateException("troppo grande");
            }
            return out.toByteArray();
        } finally {
            h.disconnect();
        }
    }

    private static Bitmap scale(Bitmap b) {
        int w = b.getWidth(), h = b.getHeight();
        if (Math.max(w, h) <= SIZE) return b;
        float k = SIZE / (float) Math.max(w, h);
        return Bitmap.createScaledBitmap(b, Math.max(1, Math.round(w * k)), Math.max(1, Math.round(h * k)), true);
    }

    private static Bitmap load(File f) {
        if (!f.isFile()) return null;
        try {
            return BitmapFactory.decodeFile(f.getAbsolutePath());
        } catch (Throwable e) {
            return null;
        }
    }

    private static void save(File f, Bitmap b) {
        try (FileOutputStream o = new FileOutputStream(f)) {
            b.compress(Bitmap.CompressFormat.PNG, 100, o);
        } catch (Exception ignored) {
        }
    }
}

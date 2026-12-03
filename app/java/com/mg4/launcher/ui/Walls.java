package com.mg4.launcher.ui;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapRegionDecoder;
import android.graphics.Rect;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;

import com.mg4.launcher.svc.Diag;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/**
 * Sfondi della home: quelli di serie (Prefs.WALL_DAY / WALL_NIGHT) e quelli personali dell'utente (24/11/2026, chat N,
 * richiesta dell'utente): fino a {@link #MAX}, ognuno con un nome e due immagini 1920×720 (giorno e notte) prese dalla
 * chiavetta USB ({@link #USB_FOLDER}), ritagliate nel launcher e copiate nella memoria dell'app (la chiavetta si può
 * togliere). Lo sfondo scelto resta nella preferenza «sfondo»: 0..13 di serie, {@link #BASE} + id per i personali.
 * Tutte le parti che mostrano lo sfondo lo prendono da qui ({@link #day}, {@link #night}).
 */
public final class Walls {
    private Walls() { }

    /** sfondi personali al massimo (memoria dell'unità: circa 0,5 MB a immagine) */
    public static final int MAX = 10;   // 24/11/2026: da 6 a 10 (richiesta dell'utente)
    /** valore della preferenza «sfondo» per il personale con id 1: BASE + id */
    public static final int BASE = 100;
    /** misura dello schermo, e quindi delle immagini salvate */
    public static final int W = 1920, H = 720;
    /** cartella nella radice della chiavetta (24/11/2026, richiesta dell'utente; prima MG4Launcher/sfondi) */
    public static final String USB_FOLDER = "sfondi";
    /** cartella di prima, letta ancora: le chiavette già preparate continuano a funzionare */
    private static final String USB_FOLDER_OLD = "MG4Launcher/sfondi";
    /** vetro e velo in alto di giorno per un personale non ancora misurato (vedi {@link #analyze}): valori di mezzo */
    private static final int CUSTOM_DAY_GLASS = 0x80, CUSTOM_DAY_TOP = 0x70;

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("sfondiPersonali", Context.MODE_PRIVATE);
    }

    static File dir(Context c) {
        File d = new File(c.getApplicationContext().getFilesDir(), "sfondi");
        if (!d.isDirectory() && !d.mkdirs()) Diag.error("sfondi.cartella", "non creata: " + d);
        return d;
    }

    /** file dell'immagine salvata; id 0 = quella in preparazione nell'editor */
    public static File file(Context c, int id, boolean night) {
        return new File(dir(c), (id == 0 ? "nuovo" : String.valueOf(id)) + (night ? "-notte.jpg" : "-giorno.jpg"));
    }

    /** id dei personali salvati, in ordine di creazione */
    public static int[] ids(Context c) {
        String s = sp(c).getString("ids", "");
        if (s.isEmpty()) return new int[0];
        String[] p = s.split(",");
        int[] out = new int[p.length];
        int n = 0;
        for (String x : p) {
            try {
                out[n++] = Integer.parseInt(x.trim());
            } catch (NumberFormatException e) {
                Diag.error("sfondi.elenco", "voce non valida: " + x);
            }
        }
        return java.util.Arrays.copyOf(out, n);
    }

    private static void setIds(Context c, List<Integer> ids) {
        StringBuilder b = new StringBuilder();
        for (int i : ids) b.append(b.length() == 0 ? "" : ",").append(i);
        sp(c).edit().putString("ids", b.toString()).commit();
    }

    public static boolean exists(Context c, int id) {
        for (int i : ids(c)) if (i == id) return true;
        return false;
    }

    public static String name(Context c, int id) {
        return sp(c).getString("nome" + id, "Sfondo " + id);
    }

    /** primo id libero per uno sfondo nuovo, o -1 se sono già {@link #MAX} */
    public static int freeId(Context c) {
        int[] ids = ids(c);
        if (ids.length >= MAX) return -1;
        for (int id = 1; ; id++) {
            boolean used = false;
            for (int i : ids) if (i == id) used = true;
            if (!used) return id;
        }
    }

    /**
     * Salva lo sfondo {@code id} col nome dato; le immagini «in preparazione» (id 0) che ci sono prendono il posto di
     * quelle vecchie. Vero se alla fine ha giorno e notte.
     */
    public static boolean save(Context c, int id, String name) {
        for (boolean night : new boolean[]{false, true}) {
            File tmp = file(c, 0, night), dst = file(c, id, night);
            if (tmp.isFile()) {
                if (dst.exists() && !dst.delete()) Diag.error("sfondi.salva", "vecchia non tolta: " + dst.getName());
                if (!tmp.renameTo(dst)) Diag.error("sfondi.salva", "non spostata: " + tmp.getName());
            }
        }
        String n = name == null ? "" : name.trim();
        sp(c).edit().putString("nome" + id, n.isEmpty() ? "Sfondo " + id : n).commit();
        // scuritura automatica: si misura l'immagine del giorno (anche se è rimasta la stessa: costa poco)
        int[] v = analyze(file(c, id, false));
        if (v != null) new Prefs(c).setCustomVeil(id, v[0], v[1]);
        if (!exists(c, id)) {
            List<Integer> l = new ArrayList<>();
            for (int i : ids(c)) l.add(i);
            l.add(id);
            setIds(c, l);
        }
        CACHE.clear();
        boolean ok = complete(c, id);
        Diag.put("sfondi.salva", id + " «" + name(c, id) + "»" + (ok ? "" : " (manca un'immagine)"));
        return ok;
    }

    /** toglie lo sfondo; se era quello scelto si torna al primo di serie */
    public static void delete(Context c, int id) {
        for (boolean night : new boolean[]{false, true}) {
            File f = file(c, id, night);
            if (f.exists() && !f.delete()) Diag.error("sfondi.elimina", "file non tolto: " + f.getName());
        }
        List<Integer> l = new ArrayList<>();
        for (int i : ids(c)) if (i != id) l.add(i);
        setIds(c, l);
        sp(c).edit().remove("nome" + id).commit();
        Prefs p = new Prefs(c);
        p.clearCustomVeil(id);
        if (p.wallpaperRaw() == BASE + id) p.setWallpaper(0);
        CACHE.clear();
        Diag.put("sfondi.elimina", String.valueOf(id));
    }

    /** toglie le immagini in preparazione (editor chiuso senza salvare) */
    public static void dropDraft(Context c) {
        for (boolean night : new boolean[]{false, true}) {
            File f = file(c, 0, night);
            if (f.exists() && !f.delete()) Diag.error("sfondi.bozza", "non tolta: " + f.getName());
        }
    }

    public static boolean complete(Context c, int id) {
        return file(c, id, false).isFile() && file(c, id, true).isFile();
    }

    // ---- sfondo scelto

    /** id del personale scelto, o 0 se è uno di serie (o il personale non c'è più) */
    public static int customId(Context c, int sel) {
        if (sel < BASE) return 0;
        int id = sel - BASE;
        return exists(c, id) && complete(c, id) ? id : 0;
    }

    public static Drawable day(Context c, Prefs p) {
        return pick(c, p, false);
    }

    public static Drawable night(Context c, Prefs p) {
        return pick(c, p, true);
    }

    private static Drawable pick(Context c, Prefs p, boolean night) {
        int sel = p.wallpaperRaw(), id = customId(c, sel);
        if (id > 0) {
            Bitmap b = load(file(c, id, night));
            if (b != null) return new BitmapDrawable(c.getResources(), b);
            Diag.error("sfondi.mostra", "immagine illeggibile: " + id + (night ? " notte" : " giorno"));
        }
        int w = p.wallpaper();   // di serie (0 se il personale non c'è)
        return c.getDrawable(night ? Prefs.WALL_NIGHT[w] : Prefs.WALL_DAY[w]);
    }

    /** vetro dei riquadri di giorno (vedi Prefs.WALL_DAY_GLASS); per i personali quello misurato al salvataggio */
    public static int dayGlass(Prefs p, int sel) {
        if (sel >= BASE) {
            int v = p.customVeil(sel - BASE)[0];
            return v >= 0 ? v : CUSTOM_DAY_GLASS;
        }
        return sel >= 0 && sel < Prefs.WALL_DAY_GLASS.length ? Prefs.WALL_DAY_GLASS[sel] : 0x73;
    }

    /** velo scuro dietro la barra in alto di giorno (vedi Prefs.WALL_DAY_TOP); per i personali quello misurato */
    public static int dayTop(Prefs p, int sel) {
        if (sel >= BASE) {
            int v = p.customVeil(sel - BASE)[1];
            return v >= 0 ? v : CUSTOM_DAY_TOP;
        }
        return sel >= 0 && sel < Prefs.WALL_DAY_TOP.length ? Prefs.WALL_DAY_TOP[sel] : 0;
    }

    // ---- scuritura automatica

    /** luminanza oltre la quale il testo bianco non ha più contrasto 4,5:1: (1 + 0,05) / 4,5 − 0,05 */
    private static final double L_MAX = 1.05 / 4.5 - 0.05;
    /** luminanza del colore del vetro e del velo (0x101828, come NewHomeView.GLASS) */
    private static final double L_GLASS = lum(0x10, 0x18, 0x28);

    private static double lin(int v) {
        double c = v / 255.0;
        return c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }

    private static double lum(int r, int g, int b) {
        return 0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b);
    }

    /**
     * Misura l'immagine del giorno e dà {vetro, velo in alto} (0-255) come quelli di serie (Prefs.WALL_DAY_GLASS /
     * WALL_DAY_TOP), o null se non si legge. Stesso obiettivo dei valori di serie, misurati a mano il 22/11: testo
     * bianco con contrasto 4,5:1.
     * <ul>
     * <li>velo in alto: il punto chiaro della barra (97° percentile della luminanza nella striscia 4–64 su 720) deve
     * scendere sotto {@link #L_MAX} col velo sopra; il velo è sfumato e lì ne arriva circa 3/4;</li>
     * <li>vetro dei riquadri: dal 90° percentile della zona dei riquadri (righe 72–640), con la retta che ritrova i
     * valori di serie (al massimo 6 di differenza su 14 sfondi): 109,5 + 37,1 × p90, mai sotto 0x73 (il vetro di
     * prima) né sopra 0xA0.</li>
     * </ul>
     */
    public static int[] analyze(File day) {
        Bitmap b = thumb(day, 4);   // 480×180: basta per la misura
        if (b == null) {
            Diag.error("sfondi.misura", "immagine del giorno non letta: " + day.getName());
            return null;
        }
        try {
            int w = b.getWidth(), h = b.getHeight();
            int[] px = new int[w * h];
            b.getPixels(px, 0, w, 0, 0, w, h);
            double top = percentile(px, w, Math.round(h * 4f / 720f), Math.round(h * 64f / 720f), 0.97);
            double body = percentile(px, w, Math.round(h * 72f / 720f), Math.round(h * 640f / 720f), 0.90);
            double need = top <= L_MAX ? 0 : (top - L_MAX) / (top - L_GLASS) / 0.75;
            int veil = (int) Math.round(Math.max(0, Math.min(1, need)) * 255);
            int glass = (int) Math.round(Math.max(0x73, Math.min(0xA0, 109.5 + 37.1 * body)));
            Diag.put("sfondi.misura", day.getName() + String.format(java.util.Locale.ROOT,
                    ": luce barra %.2f, riquadri %.2f → velo %d, vetro %d", top, body, veil, glass));
            return new int[]{glass, veil};
        } finally {
            b.recycle();
        }
    }

    /** {@code q}-esimo percentile della luminanza nelle righe [y0, y1) */
    private static double percentile(int[] px, int w, int y0, int y1, double q) {
        int n = Math.max(1, (y1 - y0) * w);
        double[] v = new double[n];
        int k = 0;
        for (int y = y0; y < y1; y++)
            for (int x = 0; x < w; x++) {
                int p = px[y * w + x];
                v[k++] = lum((p >> 16) & 0xFF, (p >> 8) & 0xFF, p & 0xFF);
            }
        java.util.Arrays.sort(v, 0, k);
        return k == 0 ? 0 : v[Math.min(k - 1, (int) Math.floor(q * (k - 1)))];
    }

    /** immagini salvate a tutta misura, una per file (cambiano solo salvando: la cache si svuota lì) */
    private static final HashMap<String, Bitmap> CACHE = new HashMap<>();

    private static synchronized Bitmap load(File f) {
        String k = f.getPath() + "@" + f.lastModified();
        Bitmap b = CACHE.get(k);
        if (b != null) return b;
        try {
            b = BitmapFactory.decodeFile(f.getPath());
        } catch (OutOfMemoryError e) {
            Diag.error("sfondi.mostra", "memoria: " + f.getName());
            b = null;
        }
        if (b != null) {
            if (CACHE.size() >= 2) CACHE.clear();   // al massimo giorno e notte dello sfondo in uso (circa 5,5 MB l'una)
            CACHE.put(k, b);
        }
        return b;
    }

    /** miniatura ridotta di {@code sample} volte (per le schede e l'elenco della chiavetta) */
    public static Bitmap thumb(File f, int sample) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = sample;
            return BitmapFactory.decodeFile(f.getPath(), o);
        } catch (Throwable e) {
            Diag.error("sfondi.miniatura", f.getName() + ": " + e);
            return null;
        }
    }

    /** misura in pixel dell'immagine, senza caricarla; {0,0} se non si legge */
    public static int[] size(File f) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getPath(), o);
        return new int[]{Math.max(0, o.outWidth), Math.max(0, o.outHeight)};
    }

    // ---- chiavetta

    /** immagini JPG, PNG o WebP in /sfondi (o nella vecchia MG4Launcher/sfondi) su qualsiasi chiavetta montata, per nome */
    public static List<File> usbImages() {
        List<File> out = new ArrayList<>();
        File[] roots = new File("/storage").listFiles();
        if (roots == null) return out;
        for (File r : roots) for (String folder : new String[]{USB_FOLDER, USB_FOLDER_OLD}) {
            File[] fs = new File(r, folder).listFiles();
            if (fs == null) continue;   // volume senza la cartella (o non leggibile): si passa al prossimo
            for (File f : fs) {
                String n = f.getName().toLowerCase(java.util.Locale.ROOT);
                if (f.isFile() && f.canRead() && (n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png") || n.endsWith(".webp")))
                    out.add(f);
            }
        }
        java.util.Collections.sort(out, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        Diag.put("sfondi.chiavetta", out.size() + " immagini");
        return out;
    }

    /**
     * Ritaglia {@code region} (pixel dell'immagine originale) da {@code src} e la salva in {@code out} a 1920×720,
     * JPEG. Legge solo la parte ritagliata e già ridotta: anche una foto da 12 MP non riempie la memoria.
     */
    public static boolean crop(File src, Rect region, File out) {
        BitmapRegionDecoder dec = null;
        Bitmap part = null, scaled = null;
        try {
            dec = BitmapRegionDecoder.newInstance(src.getPath(), false);
            Rect r = new Rect(region);
            if (!r.intersect(0, 0, dec.getWidth(), dec.getHeight()) || r.width() < 8 || r.height() < 3) {
                Diag.error("sfondi.ritaglio", "riquadro fuori dall'immagine: " + region);
                return false;
            }
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = 1;
            while (r.width() / (o.inSampleSize * 2) >= W) o.inSampleSize *= 2;   // mai sotto i 1920 di larghezza
            part = dec.decodeRegion(r, o);
            if (part == null) {
                Diag.error("sfondi.ritaglio", "parte non letta: " + src.getName());
                return false;
            }
            scaled = part.getWidth() == W && part.getHeight() == H ? part : Bitmap.createScaledBitmap(part, W, H, true);
            try (FileOutputStream fo = new FileOutputStream(out)) {
                if (!scaled.compress(Bitmap.CompressFormat.JPEG, 92, fo)) {
                    Diag.error("sfondi.ritaglio", "non salvata: " + out.getName());
                    return false;
                }
            }
            Diag.put("sfondi.ritaglio", src.getName() + " " + r.width() + "×" + r.height() + " → " + out.getName());
            return true;
        } catch (Throwable e) {
            Diag.error("sfondi.ritaglio", src.getName() + ": " + e);
            return false;
        } finally {
            if (scaled != null && scaled != part) scaled.recycle();
            if (part != null) part.recycle();
            if (dec != null) dec.recycle();
        }
    }
}

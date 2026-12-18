package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.LruCache;
import android.view.View;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;

/**
 * Scheda «Auto» della home: l'auto vista da 8 lati (richiesta dell'utente 15/11/2026). Un tocco passa alla vista
 * successiva, con una breve dissolvenza; un tocco lungo apre la pagina Veicolo. Ordine (l'auto gira su se stessa):
 * 3/4 anteriore sinistra (la vista di sempre), laterale sinistra, 3/4 posteriore sinistra, posteriore,
 * 3/4 posteriore destra, laterale destra, 3/4 anteriore destra, frontale.
 * Le 8 immagini sono rese apposta (angoli esatti) e stanno nel pacchetto dell'auto girevole (CarTurnPack, versione 4:
 * file vNN.webp e campo «viste» di meta.json), con le luci vere e il numero di targa sopra la targa che si vede.
 * La vista scelta resta finché l'utente non la cambia (anche quando la home si ricostruisce).
 */
public final class CarViewsView extends View {
    private static int current = -1;     // vista scelta: resta anche se la scheda si ricostruisce; -1 = ancora da leggere dalle preferenze

    private final File dir;
    private int count;
    private float cropX, cropY, cropW, cropH;
    private float[][] plate, plateR;
    private JSONObject lightOff;
    private boolean ok;

    private int prev = -1;
    private long fadeStart;
    private static final long FADE_MS = 220;

    private final Paint bp = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Matrix m = new Matrix();
    private final LruCache<String, Bitmap> cache;
    private final java.util.Set<String> pending = java.util.Collections.synchronizedSet(new java.util.HashSet<>());
    private static HandlerThread decoderThread;
    private final Handler decoder;

    private final com.mg4.launcher.svc.DriveSignals.Now drv = new com.mg4.launcher.svc.DriveSignals.Now();
    private int litMask;
    private boolean polling;
    private final boolean lightsOn;     // opzione «Luci e frecce» (Impostazioni › Auto)
    private static final String[] LIGHTS = {"head", "tail", "turnL", "turnR"};

    // ---- ombra a terra (l'utente 27/11 23:21): ellisse morbida sotto l'auto, diversa per ogni vista (CarShadow);
    // le immagini delle 8 viste sono rese con pitch 11°
    private float[] yaw;
    private float[][] shadowGeo;                                                       // per vista: cx, cy, rx, ry (px dell'immagine)
    private final Paint shadowPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final RectF shadowRect = new RectF();

    /** Il pacchetto ha le 8 viste? */
    public static boolean hasViews(File packDir) {
        try {
            return readJson(new File(packDir, "meta.json")).optJSONObject("viste") != null;
        } catch (Exception e) {
            return false;
        }
    }

    public CarViewsView(Context c, File packDir, final Runnable onLongTap) {
        super(c);
        dir = packDir;
        cache = new LruCache<String, Bitmap>((int) Math.min(24L << 20, Runtime.getRuntime().maxMemory() / 10)) {
            @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
        };
        synchronized (CarViewsView.class) {
            if (decoderThread == null) {
                decoderThread = new HandlerThread("mg4-viste-img");
                decoderThread.start();
            }
        }
        decoder = new Handler(decoderThread.getLooper());
        Prefs pr = new Prefs(c);
        lightsOn = pr.car3dLights();
        if (current < 0) current = pr.carView();   // 18/12/2026: la vista resta salvata a ogni accensione
        shadowPaint.setColor(0xFF000000);
        readMeta();
        setClickable(true);
        setOnClickListener(v -> next());
        setOnLongClickListener(v -> { if (onLongTap != null) onLongTap.run(); return onLongTap != null; });
    }

    public boolean isReady() { return ok; }

    private static JSONObject readJson(File f) throws Exception {
        try (InputStream in = new FileInputStream(f)) {
            byte[] b = new byte[(int) f.length()];
            int n = 0;
            while (n < b.length) { int r = in.read(b, n, b.length - n); if (r < 0) break; n += r; }
            return new JSONObject(new String(b, 0, n, "UTF-8"));
        }
    }

    private void readMeta() {
        try {
            JSONObject o = readJson(new File(dir, "meta.json"));
            JSONObject v = o.getJSONObject("viste");
            JSONArray ya = v.getJSONArray("yaw");
            count = ya.length();
            yaw = new float[count];
            for (int i = 0; i < count; i++) yaw[i] = (float) ya.optDouble(i, 0);
            shadowGeo = new float[count][];
            JSONArray cr = v.getJSONArray("crop");
            cropX = (float) cr.getDouble(0);
            cropY = (float) cr.getDouble(1);
            cropW = (float) cr.getDouble(2) - cropX;
            cropH = (float) cr.getDouble(3) - cropY;
            plate = quads(v.optJSONArray("plate"));
            plateR = quads(v.optJSONArray("plateR"));
            lightOff = o.optJSONObject("lights");
            ok = count > 0 && cropW > 0;
            if (current >= count) current = 0;
        } catch (Exception e) {
            com.mg4.launcher.svc.Diag.error("viste.meta", String.valueOf(e));
            ok = false;
        }
    }

    private static float[][] quads(JSONArray a) throws Exception {
        if (a == null) return null;
        float[][] r = new float[a.length()][];
        for (int i = 0; i < a.length(); i++) {
            if (a.isNull(i)) continue;
            JSONArray q = a.getJSONArray(i);
            r[i] = new float[8];
            for (int k = 0; k < 4; k++) {
                r[i][k * 2] = (float) q.getJSONArray(k).getDouble(0);
                r[i][k * 2 + 1] = (float) q.getJSONArray(k).getDouble(1);
            }
        }
        return r;
    }

    private static String fname(int i) { return (i < 10 ? "0" : "") + i; }

    /** Vista successiva (tocco). */
    public void next() {
        if (!ok) return;
        Bitmap cur = cache.get("v" + current);
        prev = cur != null ? current : -1;
        current = (current + 1) % count;
        new Prefs(getContext()).setCarView(current);
        fadeStart = SystemClock.uptimeMillis();
        request(current);
        request((current + 1) % count);      // quella dopo, pronta per il prossimo tocco
        invalidate();
    }

    private void request(int i) {
        final String key = "v" + i, file = "v" + fname(i) + ".webp";
        if (cache.get(key) != null || !pending.add(key)) return;
        decoder.post(() -> {
            Bitmap b = null;
            float[] g = null;
            try {
                b = BitmapFactory.decodeFile(new File(dir, file).getPath());
                if (b != null && shadowGeo[i] == null) g = CarShadow.measure(b, yaw[i], 11f);
            } catch (Throwable t) {
                com.mg4.launcher.svc.Diag.error("viste.immagine", file + ": " + t);
            }
            final Bitmap fb = b;
            final float[] fg = g;
            post(() -> {
                pending.remove(key);
                if (fg != null) shadowGeo[i] = fg;
                if (fb != null) cache.put(key, fb);
                invalidate();
            });
        });
    }

    private Bitmap light(int view, int b) {
        String n = LIGHTS[b] + "_v" + fname(view);
        if (lightOff == null || !lightOff.has(n)) return null;
        Bitmap lb = cache.get("l" + n);
        if (lb == null) {           // piccola (pochi KB): si legge subito
            try { lb = BitmapFactory.decodeFile(new File(dir, "l_" + n + ".webp").getPath()); } catch (Throwable ignored) { }
            if (lb != null) cache.put("l" + n, lb);
        }
        return lb;
    }

    /** [scala, x0, y0]: punto (fx, fy) della cornice resa → (x0 + fx·s, y0 + fy·s) nella vista. */
    private float[] layout() {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0 || cropW <= 0) return null;
        float s = Math.min(w / cropW, h / cropH) * 0.96f;
        return new float[]{s, (w - cropW * s) / 2f - cropX * s, (h - cropH * s) / 2f - cropY * s};
    }

    @Override
    protected void onDraw(Canvas c) {
        if (!ok) return;
        float[] L = layout();
        if (L == null) return;
        request(current);
        Bitmap cur = cache.get("v" + current);
        float t = prev < 0 ? 1f : Math.min(1f, (SystemClock.uptimeMillis() - fadeStart) / (float) FADE_MS);
        if (cur == null) t = 0f;                        // nuova vista non ancora pronta: resta la precedente
        if (prev >= 0 && t < 1f) {
            Bitmap pb = cache.get("v" + prev);
            if (pb != null) drawView(c, L, prev, pb, 255);
        }
        if (cur != null) drawView(c, L, current, cur, Math.round(255 * t));
        if (prev >= 0 && t < 1f) postInvalidateOnAnimation();
        else if (cur != null) prev = -1;
    }

    private void drawView(Canvas c, float[] L, int view, Bitmap img, int alpha) {
        float s = L[0];
        drawShadow(c, L, view, alpha);
        bp.setAlpha(alpha);
        m.reset();
        m.postScale(s, s);
        m.postTranslate(L[1] + cropX * s, L[2] + cropY * s);
        c.drawBitmap(img, m, bp);
        if (litMask != 0 && lightOff != null) {
            for (int b = 0; b < 4; b++) {
                if ((litMask & (1 << b)) == 0) continue;
                Bitmap lb = light(view, b);
                JSONArray off = lightOff.optJSONArray(LIGHTS[b] + "_v" + fname(view));
                if (lb == null || off == null) continue;
                m.reset();
                m.postScale(s, s);
                m.postTranslate(L[1] + (float) off.optDouble(0) * s, L[2] + (float) off.optDouble(1) * s);
                c.drawBitmap(lb, m, bp);
            }
        }
        drawPlate(c, L, plate, view);
        drawPlate(c, L, plateR, view);
        bp.setAlpha(255);
    }

    // ---- ombra a terra

    private void drawShadow(Canvas c, float[] L, int view, int alpha) {
        float[] g = shadowGeo == null || view >= shadowGeo.length ? null : shadowGeo[view];
        float s = L[0];
        // 20 dp dal bordo della scheda: il bordo sfumato non finisce tagliato dal riquadro
        CarShadow.draw(c, g, s, L[1] + cropX * s, L[2] + cropY * s, getWidth(), getHeight(),
                20f * getResources().getDisplayMetrics().density, alpha, shadowPaint, shadowRect);
    }

    // ---- targa: numero scritto sopra la targa che si vede (come CarTurnView)

    private static Bitmap plateBmp;
    private static String plateTxt;

    private static final float[] PLATE_SRC = {0, 0, 1040, 0, 1040, 220, 0, 220};
    // targa: testo riformattato solo quando cambia, Matrix e float[] riusati (prima: nuovi a ogni disegno)
    private Prefs prefs;
    private String plateRaw, plateFmt = "";
    private final Matrix plateM = new Matrix();
    private final float[] plateDst = new float[8];

    private String plateNow() {
        if (prefs == null) prefs = new Prefs(getContext());
        String raw = prefs.plate();
        if (raw == null) raw = "";
        if (!raw.equals(plateRaw)) {
            plateRaw = raw;
            plateFmt = formatPlate(raw);
        }
        return plateFmt;
    }

    private static String formatPlate(String p) {
        String t = p == null ? "" : p.trim().toUpperCase(java.util.Locale.ROOT).replace(" ", "");
        if (t.matches("[A-Z]{2}\\d{3}[A-Z]{2}")) return t.substring(0, 2) + " " + t.substring(2, 5) + " " + t.substring(5);
        return t;
    }

    private static synchronized Bitmap plateBitmap(String text) {
        if (text.equals(plateTxt) && plateBmp != null) return plateBmp;
        Bitmap b = Bitmap.createBitmap(1040, 220, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFF111111);
        p.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        p.setTextAlign(Paint.Align.CENTER);
        float size = 176;
        p.setTextSize(size);
        while (p.measureText(text) > 820 && size > 60) { size -= 4; p.setTextSize(size); }
        Paint.FontMetrics fm = p.getFontMetrics();
        cv.drawText(text, 520, 116 - (fm.ascent + fm.descent) / 2f, p);
        plateBmp = b;
        plateTxt = text;
        return b;
    }

    private void drawPlate(Canvas c, float[] L, float[][] q, int i) {
        if (q == null || i >= q.length || q[i] == null) return;
        float[] p = q[i];
        // si vede solo se è girata verso di noi (senso orario) e non di taglio
        double area = 0;
        for (int k = 0; k < 4; k++) {
            int n = (k + 1) % 4;
            area += p[k * 2] * p[n * 2 + 1] - p[n * 2] * p[k * 2 + 1];
        }
        if (area < 900) return;
        String txt = plateNow();
        if (txt.isEmpty()) return;
        float[] dst = plateDst;
        for (int k = 0; k < 4; k++) {
            dst[k * 2] = L[1] + p[k * 2] * L[0];
            dst[k * 2 + 1] = L[2] + p[k * 2 + 1] * L[0];
        }
        if (plateM.setPolyToPoly(PLATE_SRC, 0, dst, 0, 4)) c.drawBitmap(plateBitmap(txt), plateM, bp);
    }

    /** Targa cambiata nelle impostazioni. */
    public void refreshPlate() { invalidate(); }

    // ---- luci vere (come Car3DView della home: manopola, fari, frecce, quattro frecce)

    private final Runnable lightTick = new Runnable() {
        @Override public void run() {
            if (!polling) return;
            int mask = 0;
            if (lightsOn && isShown()) {
                boolean night = (getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                        == android.content.res.Configuration.UI_MODE_NIGHT_YES;
                com.mg4.launcher.svc.DriveSignals.read(drv, night);
                if (drv.lights) mask |= 1;
                if (drv.lights || drv.parkOnly) mask |= 2;
                boolean blink = drv.live || (System.currentTimeMillis() / 350) % 2 == 0;
                if (blink) {
                    if ((drv.turn & 1) != 0) mask |= 4;
                    if ((drv.turn & 2) != 0) mask |= 8;
                }
            }
            if (mask != litMask) {
                litMask = mask;
                invalidate();
            }
            postDelayed(this, 120);
        }
    };

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        try { com.mg4.launcher.svc.DriveSignals.start(getContext().getApplicationContext()); } catch (Throwable ignored) { }
        startPolling();
        if (ok) request((current + 1) % count);
    }

    @Override
    protected void onDetachedFromWindow() {
        stopPolling();
        cache.evictAll();
        super.onDetachedFromWindow();
    }

    // il giro delle luci (ogni 120 ms) gira solo con la finestra visibile: con il launcher dietro un'altra app
    // isShown() resta vero, la visibilità della finestra no (come BatteryCarView e ChargerView)
    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility == VISIBLE) startPolling(); else stopPolling();
    }

    private void startPolling() {
        if (!isAttachedToWindow() || getWindowVisibility() != VISIBLE) return;
        polling = true;
        removeCallbacks(lightTick);
        post(lightTick);
    }

    private void stopPolling() {
        polling = false;
        removeCallbacks(lightTick);
    }
}

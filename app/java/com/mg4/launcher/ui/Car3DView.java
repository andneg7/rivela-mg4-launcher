package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 1.0.1.109: l'auto non è più in 3D. Si mostra un'immagine 2D ricavata dal modello 3D (stesso modello di prima,
 * reso fuori dall'app con luci da studio, bordi lisci, nero vero, vetri dei fari trasparenti, gomme con battistrada
 * e targa italiana). Immagini in assets/car2d: vista "home" (3/4 davanti, come la vecchia vista ferma) e vista
 * "energia" (stessa inquadratura fissa della schermata Energia), per ogni colore e con/senza tetto nero.
 * Il numero di targa si scrive qui sopra l'immagine (Impostazioni › Auto › Targa), in prospettiva sulla targa.
 * 1.0.1.111: luci come nella vecchia vista 3D. Livelli trasparenti resi dallo stesso modello (solo le luci accese, già
 * nascoste dove la carrozzeria le copre, con alone): fari, fanali e frecce sinistra/destra (le frecce solo nella vista
 * home, come prima). Si accendono con le luci vere (DriveSignals: manopola, fari, frecce, quattro frecce) e le frecce
 * lampeggiano con quelle dell'auto. Opzione «Luci e frecce» in Impostazioni › Auto.
 * Il nome e i metodi restano quelli della vecchia vista 3D, così le schermate che la usano non cambiano.
 * Modello: "2025 MG MG4" di MattDoesBlender (Sketchfab), CC BY-NC-SA 4.0 (copia privata, uso personale).
 */
public final class Car3DView extends View {
    public static final String FOLDER = "MG4-360-3d";
    public static final int SLOTS = 3;
    public static final int SLOT_ENERGY = 2;

    private static JSONObject meta;
    private static final Map<String, Bitmap> CACHE = new LinkedHashMap<String, Bitmap>(8, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Bitmap> e) { return size() > 4; }
    };

    private final int slot;
    private boolean fixed;
    private int colorIdx = 5;
    private boolean roofBlack = true;
    private Bitmap img;
    private String imgKey;
    private Runnable onTap, onState;
    private float fxYaw = -38f, fxPitch = 11f, fxFov = 32f, fxZoom = 1f, fxTargetZ = -480f;
    private final Paint bp = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Matrix m = new Matrix();
    private static Bitmap plateBmp;
    private static final Map<String, Bitmap> LIGHTS = new java.util.HashMap<>();
    private static volatile boolean optLights = true;
    private static boolean signalsStarted;
    private final com.mg4.launcher.svc.DriveSignals.Now drv = new com.mg4.launcher.svc.DriveSignals.Now();
    /** luci accese adesso: 1 fari, 2 fanali, 4 freccia sinistra, 8 freccia destra */
    private int litMask;
    /** luci accese dalle animazioni della modalità di guida (stessi bit di litMask) */
    private int fxLights;
    private boolean polling;
    private final Runnable lightTick = new Runnable() {
        @Override public void run() {
            if (!polling) return;
            updateLights();
            postDelayed(this, 120);
        }
    };
    private static String plateText;
    // ombra a terra (l'utente 28/11 00:26, come l'auto della home): ellisse per immagine, calcolata quando si legge
    private static final Map<String, float[]> SHADOWS = new java.util.HashMap<>();
    private float[] shadow;
    private final Paint shadowPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final RectF shadowRect = new RectF();

    public Car3DView(Context c) {
        this(c, 0);
    }

    public Car3DView(Context c, int slot) {
        super(c);
        this.slot = slot;
        shadowPaint.setColor(0xFF000000);
        com.mg4.launcher.svc.CarRims.init(c);
    }

    private static synchronized JSONObject meta(Context c) {
        if (meta == null) {
            try (InputStream in = c.getAssets().open("car2d/meta.json")) {
                byte[] b = new byte[in.available()];
                int n = 0;
                while (n < b.length) { int r = in.read(b, n, b.length - n); if (r < 0) break; n += r; }
                meta = new JSONObject(new String(b, 0, n, "UTF-8"));
            } catch (Exception e) {
                meta = new JSONObject();
            }
        }
        return meta;
    }

    private String view() { return fixed ? "energia" : "home"; }

    /** colore della carrozzeria (uno di Prefs.CAR_COLOR_VALUES; altrimenti il più vicino) */
    public void setBodyColor(int argb) {
        int best = 0;
        long bd = Long.MAX_VALUE;
        for (int i = 0; i < Prefs.CAR_COLOR_VALUES.length; i++) {
            int v = Prefs.CAR_COLOR_VALUES[i];
            long dr = ((v >> 16) & 255) - ((argb >> 16) & 255), dg = ((v >> 8) & 255) - ((argb >> 8) & 255), db = (v & 255) - (argb & 255);
            long d = dr * dr + dg * dg + db * db;
            if (d < bd) { bd = d; best = i; }
        }
        colorIdx = best;
        reload();
    }

    public void setLook(int argb, boolean blackRoof) {
        roofBlack = blackRoof;
        setBodyColor(argb);
    }

    /** Inquadratura fissa (schermata Energia): l'immagine "energia" è resa con la stessa camera. */
    public void setFixedView(float yawDeg, float pitchDeg, float fovDeg, float zoom, float targetZ) {
        fxYaw = yawDeg;
        fxPitch = pitchDeg;
        fxFov = fovDeg;
        fxZoom = Math.max(0.1f, zoom);
        fxTargetZ = targetZ;
        fixed = true;
        reload();
    }

    private void reload() {
        // 21-22/11/2026: con i cerchi X-Power o Luxury 17″ le immagini con suffisso _xp o _17 (svc/CarRims)
        final String key = view() + "_" + colorIdx + "_" + (com.mg4.launcher.svc.CarRims.roofFor(getContext(), colorIdx, roofBlack) ? 1 : 0)   // X-Power: tetto sempre nero
                + com.mg4.launcher.svc.CarRims.suffix(getContext(), colorIdx);
        if (key.equals(imgKey)) return;
        imgKey = key;
        Bitmap hit;
        synchronized (CACHE) { hit = CACHE.get(key); }
        if (hit != null) {
            img = hit;
            synchronized (SHADOWS) { shadow = SHADOWS.get(key); }
            invalidate();
            return;
        }
        final Context c = getContext().getApplicationContext();
        // vista home: 3/4 anteriore sinistra, pitch 11° (come la v00 delle 8 viste); Energia: la sua camera
        final float yawDeg = fixed ? fxYaw : -38f, pitchDeg = fixed ? fxPitch : 11f;
        new Thread(() -> {
            Bitmap b = null;
            float[] g = null;
            try (InputStream in = c.getAssets().open("car2d/" + key + ".webp")) {
                b = BitmapFactory.decodeStream(in);
                g = CarShadow.measure(b, yawDeg, pitchDeg);
            } catch (Exception e) {
                com.mg4.launcher.svc.Diag.error("auto2d", key + ": " + e);
            }
            final Bitmap fb = b;
            final float[] fg = g;
            if (fb != null) synchronized (CACHE) { CACHE.put(key, fb); }
            if (fg != null) synchronized (SHADOWS) { SHADOWS.put(key, fg); }
            post(() -> {
                if (!key.equals(imgKey)) return;
                img = fb;
                shadow = fg;
                invalidate();
                if (onState != null) onState.run();
            });
        }, "mg4-auto2d").start();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (imgKey == null) reload();
        synchronized (Car3DView.class) {
            if (!signalsStarted) {
                signalsStarted = true;
                try { com.mg4.launcher.svc.DriveSignals.start(getContext().getApplicationContext()); } catch (Throwable ignored) { /* DriveSignals scrive da sé nel log se non si collega (auto3d.segnali) */ }
            }
        }
        startPolling();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopPolling();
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

    private void updateLights() {
        int mask = 0;
        if (optLights && isShown()) {
            boolean night = (getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                    == android.content.res.Configuration.UI_MODE_NIGHT_YES;
            com.mg4.launcher.svc.DriveSignals.read(drv, night);
            if (drv.lights) mask |= 1;
            if (drv.lights || drv.parkOnly) mask |= 2;
            boolean blink = drv.live || (System.currentTimeMillis() / 350) % 2 == 0;   // circa 85 lampeggi al minuto
            if (!fixed && blink) {
                if ((drv.turn & 1) != 0) mask |= 4;
                if ((drv.turn & 2) != 0) mask |= 8;
            }
        }
        if (mask != litMask) {
            litMask = mask;
            invalidate();
        }
    }

    private Bitmap light(String name) {
        String key = view() + "_" + name;
        synchronized (LIGHTS) {
            if (LIGHTS.containsKey(key)) return LIGHTS.get(key);
        }
        Bitmap b = null;
        try (InputStream in = getContext().getAssets().open("car2d/luci_" + key + ".webp")) {
            b = BitmapFactory.decodeStream(in);
        } catch (Exception ignored) {
            // immagine delle luci non presente per questa vista: auto senza luci
        }
        synchronized (LIGHTS) { LIGHTS.put(key, b); }
        return b;
    }

    // ---- disposizione: cornice intera (camera) → vista

    /** [scala, x0, y0, cropX, cropY, frameW, frameH]: la cornice resa dalla camera, adattata alla vista. */
    // la disposizione dipende solo dalla misura della vista e dalla cornice: si calcola una volta per misura
    // (prima: lettura del JSON a ogni disegno, e decine di volte per fotogramma dalle animazioni della guida)
    private float[] layoutCache;
    private int layoutW = -1, layoutH = -1;
    private boolean layoutFixed;

    private float[] layout() {
        int cw0 = getWidth(), ch0 = getHeight();
        if (layoutCache != null && cw0 == layoutW && ch0 == layoutH && fixed == layoutFixed) return layoutCache;
        float[] r = computeLayout();
        if (r != null) {
            layoutCache = r;
            layoutW = cw0;
            layoutH = ch0;
            layoutFixed = fixed;
        }
        return r;
    }

    private float[] computeLayout() {
        try {
            JSONObject v = meta(getContext()).getJSONObject(view());
            JSONArray fr = v.getJSONArray("frame"), cr = v.getJSONArray("crop");
            float fw = (float) fr.getDouble(0), fh = (float) fr.getDouble(1);
            float cx = (float) cr.getDouble(0), cy = (float) cr.getDouble(1), cw = (float) cr.getDouble(2) - cx, ch = (float) cr.getDouble(3) - cy;
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return null;
            float s, x0, y0;
            if (fixed) {
                // Energia: tutta la cornice nella vista (come la vecchia camera), così la presa resta al suo posto
                s = Math.min(w / fw, h / fh);
                x0 = (w - fw * s) / 2f;
                y0 = (h - fh * s) / 2f;
            } else {
                // altre viste: l'auto (ritagliata) riempie la scheda, centrata
                s = Math.min(w / cw, h / ch) * 0.96f;
                x0 = (w - cw * s) / 2f - cx * s;
                y0 = (h - ch * s) / 2f - cy * s;
            }
            return new float[]{s, x0, y0, cx, cy, fw, fh};
        } catch (Exception e) {
            return null;
        }
    }

    @Override
    protected void onDraw(Canvas c) {
        if (img == null) return;
        float[] L = layout();
        if (L == null) return;
        float s = L[0], x0 = L[1], y0 = L[2];
        // ombra sotto l'auto, a 20 dp dal bordo della scheda (il bordo sfumato non finisce tagliato)
        CarShadow.draw(c, shadow, s, x0 + L[3] * s, y0 + L[4] * s, getWidth(), getHeight(),
                20f * getResources().getDisplayMetrics().density, 255, shadowPaint, shadowRect);
        m.reset();
        m.postScale(s, s);
        m.postTranslate(x0 + L[3] * s, y0 + L[4] * s);
        c.drawBitmap(img, m, bp);
        int lit = litMask | fxLights;
        if (lit != 0) {
            for (int i = 0; i < 4; i++) {
                if ((lit & (1 << i)) == 0) continue;
                Bitmap l = light(LIGHT_NAMES[i]);
                if (l != null) c.drawBitmap(l, m, bp);
            }
        }
        drawPlate(c, s, x0, y0);
    }

    // ---- targa: testo in prospettiva sopra la targa vuota dell'immagine

    private static final String[] LIGHT_NAMES = {"head", "tail", "turnL", "turnR"};
    private static final float[] PLATE_SRC = {0, 0, 1040, 0, 1040, 220, 0, 220};
    // targa in cache: il testo si riformatta solo quando cambia, i quattro angoli solo quando cambia la disposizione
    // (prima: Prefs, regex, JSON, Matrix e float[] nuovi a ogni disegno)
    private Prefs prefs;
    private String plateRaw, plateFmt = "";
    private final Matrix plateM = new Matrix();
    private final float[] plateDst = new float[8];
    private boolean plateOk;
    private float plateS = Float.NaN, plateX0, plateY0;
    private String plateView;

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
        if (text.equals(plateText) && plateBmp != null) return plateBmp;
        Bitmap b = Bitmap.createBitmap(1040, 220, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFF111111);
        p.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        p.setTextAlign(Paint.Align.CENTER);
        float size = 176;
        p.setTextSize(size);
        // la scritta sta tra le due fasce blu (92 px ciascuna)
        while (p.measureText(text) > 820 && size > 60) { size -= 4; p.setTextSize(size); }
        Paint.FontMetrics fm = p.getFontMetrics();
        cv.drawText(text, 520, 116 - (fm.ascent + fm.descent) / 2f, p);
        plateBmp = b;
        plateText = text;
        return b;
    }

    private void drawPlate(Canvas c, float s, float x0, float y0) {
        String txt = plateNow();
        if (txt.isEmpty()) return;
        String v = view();
        if (s != plateS || x0 != plateX0 || y0 != plateY0 || !v.equals(plateView)) {
            plateS = s;
            plateX0 = x0;
            plateY0 = y0;
            plateView = v;
            plateOk = false;
            try {
                JSONArray q = meta(getContext()).getJSONObject(v).getJSONArray("plate");
                for (int i = 0; i < 4; i++) {
                    JSONArray pt = q.getJSONArray(i);
                    plateDst[i * 2] = x0 + (float) pt.getDouble(0) * s;
                    plateDst[i * 2 + 1] = y0 + (float) pt.getDouble(1) * s;
                }
                plateOk = plateM.setPolyToPoly(PLATE_SRC, 0, plateDst, 0, 4);
            } catch (Exception ignored) {
                // angoli della targa assenti per questa vista: l'auto resta senza targa
            }
        }
        if (plateOk) c.drawBitmap(plateBitmap(txt), plateM, bp);
    }

    /** Targa cambiata nelle impostazioni: si ridisegnano tutte le viste. */
    public void refreshPlate() { invalidate(); }

    // ---- proiezione (schermata Energia: presa di ricarica e cavo)

    /**
     * Posizione nella vista di un punto del modello (mm: x a destra, y verso il retro, z verso il basso), con la stessa
     * camera con cui è stata resa l'immagine "energia". False se non c'è ancora una misura.
     */
    public boolean project(float x, float y, float z, float[] out) {
        float[] L = layout();
        if (L == null) return false;
        float fw = L[5], fh = L[6];
        float aspect = fw / fh;
        double tf = Math.tan(Math.toRadians(fxFov / 2));
        double dist = Math.max(2350 / (tf * aspect), 1500 / tf);
        if (fixed) dist /= fxZoom;
        float[] proj = new float[16], view = new float[16], mvp = new float[16], r = new float[4];
        android.opengl.Matrix.perspectiveM(proj, 0, fxFov, aspect, 300f, 60000f);
        double yaw = Math.toRadians(fxYaw), pitch = Math.toRadians(fxPitch), cp = Math.cos(pitch);
        float ex = (float) (dist * Math.sin(yaw) * cp), ey = (float) (-dist * Math.cos(yaw) * cp), ez = (float) (-dist * Math.sin(pitch));
        android.opengl.Matrix.setLookAtM(view, 0, ex, ey, ez, 0f, 0f, fxTargetZ, 0f, 0f, -1f);
        android.opengl.Matrix.multiplyMM(mvp, 0, proj, 0, view, 0);
        android.opengl.Matrix.multiplyMV(r, 0, mvp, 0, new float[]{x, y, z, 1f}, 0);
        if (r[3] <= 0) return false;
        float px = (r[0] / r[3] + 1f) / 2f * fw, py = (1f - r[1] / r[3]) / 2f * fh;
        out[0] = L[1] + px * L[0];
        out[1] = L[2] + py * L[0];
        return true;
    }

    /** Punto della cornice resa (px dell'immagine intera, es. 1600 × 800 per "home") nella vista. */
    public boolean frameToView(float fx, float fy, float[] out) {
        float[] L = layout();
        if (L == null) return false;
        out[0] = L[1] + fx * L[0];
        out[1] = L[2] + fy * L[0];
        return true;
    }

    /** px della vista per px della cornice (0 se non c'è ancora una misura) */
    public float viewScale() {
        float[] L = layout();
        return L == null ? 0f : L[0];
    }

    /** Luci accese dalle animazioni (1 fari, 2 fanali, 4 e 8 frecce), in aggiunta a quelle vere. */
    public void setFxLights(int mask) {
        if (mask == fxLights) return;
        fxLights = mask;
        invalidate();
    }

    // ---- compatibilità con la vecchia vista 3D

    public static void setDriveOptions(boolean lights, boolean follow) { optLights = lights; }

    // non serve: ogni vista ferma il suo giro da sé con onWindowVisibilityChanged (launcher dietro un'altra app)
    public static void setAppVisible(boolean v) { }

    public void setPaused(boolean p) { }

    public void setOnStateChanged(Runnable r) { onState = r; }

    public void setOnTap(Runnable r) {
        onTap = r;
        setClickable(r != null);
        setOnClickListener(r == null ? null : v -> r.run());
    }

    /** L'immagine è nell'APK: non manca mai. */
    public boolean isModelMissing() { return false; }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        return onTap != null && super.onTouchEvent(e);
    }
}

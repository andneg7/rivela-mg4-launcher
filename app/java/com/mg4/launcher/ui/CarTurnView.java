package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.LruCache;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;

/**
 * 1.0.1.147: l'auto che si gira col dito («La tua MG4»). 72 immagini rese dal modello 3D (una ogni 5°, pacchetto
 * scaricato da CarTurnPack), con le luci vere accese in ogni vista e il numero di targa scritto sopra la targa
 * anteriore o posteriore, quella che si vede. Trascinando l'auto gira sotto il dito; lasciandola continua per
 * inerzia, rallenta e si ferma sulla vista più vicina. Dopo un po' ferma lontano dalla vista di partenza ci torna da sola.
 * Le immagini si decodificano in un thread a parte e se ne tengono in memoria solo alcune (quelle vicine).
 */
public final class CarTurnView extends View {
    /** atRest: auto ferma su una vista (non trascinata, non in movimento). */
    public interface Listener { void onTurn(float pos, boolean atRest); }

    private final File dir;
    private int frames = 72;
    private float cropX, cropY, cropW, cropH;
    private float[][] plate, plateR;
    private int[][] wheelPx;
    private int[][][] wheelsAll;    // pacchetto 3: ruote di ogni vista
    private JSONObject lightOff;
    private int yaw0 = -38, stepDeg = 5;
    private boolean ok;

    /** posizione: 0 = vista di partenza (3/4 anteriore), in viste (0..frames) */
    private float pos, vel;
    private boolean dragging, animating;
    private float lastX;
    private VelocityTracker vt;
    private long idleSince;
    private Listener listener;
    private int shown = -1;

    private final Paint bp = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Matrix m = new Matrix();
    private final LruCache<String, Bitmap> cache;
    private final java.util.Set<String> pending = java.util.Collections.synchronizedSet(new java.util.HashSet<>());
    private static HandlerThread decoderThread;
    private final Handler decoder;

    private final com.mg4.launcher.svc.DriveSignals.Now drv = new com.mg4.launcher.svc.DriveSignals.Now();
    private int litMask;
    private boolean polling;
    private static final String[] LIGHTS = {"head", "tail", "turnL", "turnR"};

    public CarTurnView(Context c, File packDir) {
        super(c);
        dir = packDir;
        long mem = Runtime.getRuntime().maxMemory();
        int budget = (int) Math.min(48L << 20, mem / 6);       // ~12 viste piene
        cache = new LruCache<String, Bitmap>(budget) {
            @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
        };
        synchronized (CarTurnView.class) {
            if (decoderThread == null) {
                decoderThread = new HandlerThread("mg4-giro-img");
                decoderThread.start();
            }
        }
        decoder = new Handler(decoderThread.getLooper());
        readMeta();
    }

    public boolean isReady() { return ok; }

    public void setListener(Listener l) { listener = l; }

    private void readMeta() {
        try (InputStream in = new FileInputStream(new File(dir, "meta.json"))) {
            byte[] b = new byte[(int) new File(dir, "meta.json").length()];
            int n = 0;
            while (n < b.length) { int r = in.read(b, n, b.length - n); if (r < 0) break; n += r; }
            JSONObject o = new JSONObject(new String(b, 0, n, "UTF-8"));
            frames = o.getInt("frames");
            JSONArray cr = o.getJSONArray("crop");
            cropX = (float) cr.getDouble(0);
            cropY = (float) cr.getDouble(1);
            cropW = (float) cr.getDouble(2) - cropX;
            cropH = (float) cr.getDouble(3) - cropY;
            plate = quads(o.optJSONArray("plate"));
            plateR = quads(o.optJSONArray("plateR"));
            JSONArray w = o.optJSONArray("wheels");
            if (w != null) {
                wheelPx = new int[w.length()][];
                for (int i = 0; i < w.length(); i++) {
                    JSONArray a = w.getJSONArray(i);
                    wheelPx[i] = new int[]{a.getInt(0), a.getInt(1), a.getInt(2), a.getInt(3)};
                }
            }
            JSONArray wa = o.optJSONArray("wheelsAll");
            if (wa != null && wa.length() == frames) {
                wheelsAll = new int[frames][][];
                for (int f = 0; f < frames; f++) {
                    JSONArray w4 = wa.optJSONArray(f);
                    if (w4 == null) continue;
                    wheelsAll[f] = new int[w4.length()][];
                    for (int i = 0; i < w4.length(); i++) {
                        JSONArray a = w4.getJSONArray(i);
                        wheelsAll[f][i] = new int[]{a.getInt(0), a.getInt(1), a.getInt(2), a.getInt(3)};
                    }
                }
            }
            yaw0 = o.optInt("yaw0", -38);
            stepDeg = o.optInt("step", 5);
            lightOff = o.optJSONObject("lights");
            ok = frames > 0 && cropW > 0;
        } catch (Exception e) {
            com.mg4.launcher.svc.Diag.error("giro.meta", String.valueOf(e));
            ok = false;
        }
    }

    private float[][] quads(JSONArray a) throws Exception {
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

    // ---- immagini

    private static String fname(int i) { return (i < 10 ? "0" : "") + i; }

    private Bitmap frameBmp(int i) { return cache.get("g" + i); }

    private void request(final String key, final String file) {
        if (cache.get(key) != null || !pending.add(key)) return;
        decoder.post(() -> {
            Bitmap b = null;
            try {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inPreferredConfig = Bitmap.Config.ARGB_8888;
                b = BitmapFactory.decodeFile(new File(dir, file).getPath(), o);
            } catch (Throwable t) {
                com.mg4.launcher.svc.Diag.error("giro.immagine", file + ": " + t);
            }
            final Bitmap fb = b;
            post(() -> {
                pending.remove(key);
                if (fb != null) cache.put(key, fb);
                invalidate();
            });
        });
    }

    private void requestAround(int i, int dir) {
        request("g" + i, "g" + fname(i) + ".webp");
        for (int k = 1; k <= 3; k++) {
            int j = mod(i + (dir >= 0 ? k : -k));
            request("g" + j, "g" + fname(j) + ".webp");
        }
        if (litMask != 0) for (int k = 0; k <= 3; k++) {          // luci della vista e delle 3 successive nel verso del giro
            int j = mod(i + (dir >= 0 ? k : -k));
            for (int b = 0; b < 4; b++) if ((litMask & (1 << b)) != 0) {
                String n = LIGHTS[b] + "_" + fname(j);
                if (lightOff != null && lightOff.has(n)) request("l" + n, "l_" + n + ".webp");
            }
        }
    }

    private int mod(int i) { return ((i % frames) + frames) % frames; }

    // ---- disposizione

    /** [scala, x0, y0]: punto (fx, fy) della cornice resa → (x0 + fx·s, y0 + fy·s) nella vista. */
    private float[] layout() {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0 || cropW <= 0) return null;
        float s = Math.min(w / cropW, h / cropH) * 0.96f;
        return new float[]{s, (w - cropW * s) / 2f - cropX * s, (h - cropH * s) / 2f - cropY * s};
    }

    private int[][] wheels(int frame) {
        if (wheelsAll != null && frame >= 0 && frame < wheelsAll.length && wheelsAll[frame] != null) return wheelsAll[frame];
        return frame == 0 ? wheelPx : null;
    }

    /** Vista su cui l'auto è ferma adesso (-1 mentre gira). */
    public int restFrame() { return dragging || animating ? -1 : mod(Math.round(pos)); }

    /** Ruota idx nella vista frame: {x, y} nella vista, oppure null. idx = ordine del modello (vedi wheelSide). */
    public float[] wheelInView(int frame, int idx) {
        float[] L = layout();
        int[][] w = wheels(frame);
        if (L == null || w == null || idx < 0 || idx >= w.length) return null;
        return new float[]{L[1] + w[idx][0] * L[0], L[2] + w[idx][1] * L[0]};
    }

    /** Lato e posizione della ruota: {x del modello (− sinistra, + destra), y del modello (− davanti, + dietro)}. */
    public int[] wheelSide(int idx) {
        int[][] w = wheels(0);
        if (w == null || idx < 0 || idx >= w.length) return null;
        return new int[]{w[idx][2], w[idx][3]};
    }

    public int wheelCount() { int[][] w = wheels(0); return w == null ? 0 : w.length; }

    /**
     * Lato dell'auto che si vede di fianco nella vista frame: -1 sinistro, +1 destro, 0 se l'auto è vista quasi
     * di fronte o da dietro (entro 25°: le ruote si vedono di taglio e i cartellini coprirebbero l'auto).
     */
    public int sideInView(int frame) {
        if (wheels(frame) == null) return 0;
        double s = Math.sin(Math.toRadians(yaw0 + stepDeg * frame));     // camera: x = distanza · sin(yaw)
        return Math.abs(s) < Math.sin(Math.toRadians(25)) ? 0 : (s < 0 ? -1 : 1);
    }

    @Override
    protected void onDraw(Canvas c) {
        if (!ok) return;
        float[] L = layout();
        if (L == null) return;
        int want = mod(Math.round(pos));
        requestAround(want, vel >= 0 ? 1 : -1);
        int draw = -1;
        for (int k = 0; k <= 8 && draw < 0; k++) {           // se la vista non è ancora pronta, la più vicina che c'è
            if (frameBmp(mod(want + k)) != null) draw = mod(want + k);
            else if (frameBmp(mod(want - k)) != null) draw = mod(want - k);
        }
        if (draw < 0) return;
        if (draw != shown) {
            shown = draw;
            if (listener != null) listener.onTurn(pos, !dragging && !animating);
        }
        float s = L[0];
        m.reset();
        m.postScale(s, s);
        m.postTranslate(L[1] + cropX * s, L[2] + cropY * s);
        c.drawBitmap(frameBmp(draw), m, bp);
        if (litMask != 0 && lightOff != null) {
            for (int b = 0; b < 4; b++) {
                if ((litMask & (1 << b)) == 0) continue;
                String n = LIGHTS[b] + "_" + fname(draw);
                JSONArray off = lightOff.optJSONArray(n);
                Bitmap lb = cache.get("l" + n);
                if (off == null) continue;
                // mentre l'auto gira la luce della vista disegnata può non essere ancora pronta: è piccola (pochi KB),
                // si legge subito invece di saltarla (prima le luci sembravano spegnersi durante il giro)
                if (lb == null) {
                    try { lb = BitmapFactory.decodeFile(new File(dir, "l_" + n + ".webp").getPath()); } catch (Throwable ignored) { }
                    if (lb == null) continue;
                    cache.put("l" + n, lb);
                }
                m.reset();
                m.postScale(s, s);
                m.postTranslate(L[1] + (float) off.optDouble(0) * s, L[2] + (float) off.optDouble(1) * s);
                c.drawBitmap(lb, m, bp);
            }
        }
        drawPlate(c, L, plate, draw);
        drawPlate(c, L, plateR, draw);
    }

    // ---- targa: numero scritto sopra la targa che si vede (anteriore o posteriore)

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
        // si vede solo se è girata verso di noi (alto-sx, alto-dx, basso-dx, basso-sx in senso orario) e non di taglio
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

    // ---- luci vere (come Car3DView: manopola, fari, frecce, quattro frecce)

    private final Runnable lightTick = new Runnable() {
        @Override public void run() {
            if (!polling) return;
            int mask = 0;
            if (isShown()) {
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
            // ferma lontano dalla vista di partenza da 12 s: ci torna da sola
            if (!dragging && !animating && Math.round(pos) % frames != 0 && SystemClock.uptimeMillis() - idleSince > 12000) goHome();
            postDelayed(this, 120);
        }
    };

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        try { com.mg4.launcher.svc.DriveSignals.start(getContext().getApplicationContext()); } catch (Throwable ignored) { }
        idleSince = SystemClock.uptimeMillis();
        startPolling();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopPolling();
        removeCallbacks(step);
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
        // ferma lontano da più di 12 s mentre era nascosta: col giro acceso sarebbe già tornata alla vista di
        // partenza, quindi ci si rimette subito, senza animazione (si vede come prima)
        if (!dragging && !animating && Math.round(pos) % frames != 0 && SystemClock.uptimeMillis() - idleSince > 12000) {
            pos = 0;
            idleSince = SystemClock.uptimeMillis();
            invalidate();
            notifyTurn();
        }
        polling = true;
        removeCallbacks(lightTick);
        post(lightTick);
    }

    private void stopPolling() {
        polling = false;
        removeCallbacks(lightTick);
    }

    // ---- gesti: trascinamento, inerzia, aggancio alla vista più vicina

    /** viste per pixel: un trascinamento largo quanto la vista fa circa mezzo giro */
    private float perPx() { return frames / 2f / Math.max(1, getWidth()); }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (!ok) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                getParent().requestDisallowInterceptTouchEvent(true);
                dragging = true;
                animating = false;
                removeCallbacks(step);
                lastX = e.getX();
                if (vt != null) vt.recycle();
                vt = VelocityTracker.obtain();
                vt.addMovement(e);
                notifyTurn();
                return true;
            case MotionEvent.ACTION_MOVE:
                vt.addMovement(e);
                float dx = e.getX() - lastX;
                lastX = e.getX();
                pos -= dx * perPx();
                vel = -dx;
                invalidate();
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                dragging = false;
                float v = 0;
                if (vt != null) {
                    vt.addMovement(e);
                    vt.computeCurrentVelocity(1000);
                    v = vt.getXVelocity();
                    vt.recycle();
                    vt = null;
                }
                vel = -v * perPx();            // viste al secondo
                startAnim();
                return true;
        }
        return super.onTouchEvent(e);
    }

    private long lastStep;
    private float target = Float.NaN;

    private void startAnim() {
        animating = true;
        lastStep = SystemClock.uptimeMillis();
        removeCallbacks(step);
        postOnAnimation(step);
    }

    /** Torna alla vista di partenza per la strada più corta. */
    public void goHome() {
        int here = Math.round(pos);
        int k = mod(here);
        target = here - (k > frames / 2 ? k - frames : k);
        vel = 0;
        startAnim();
    }

    private final Runnable step = new Runnable() {
        @Override public void run() {
            long now = SystemClock.uptimeMillis();
            float dt = Math.min(0.05f, (now - lastStep) / 1000f);
            lastStep = now;
            if (Float.isNaN(target)) {
                pos += vel * dt;
                vel *= (float) Math.pow(0.08, dt);        // attrito: −92% di velocità al secondo
                if (Math.abs(vel) < 6f) target = Math.round(pos + vel * 0.15f);
            } else {
                float d = target - pos;
                pos += d * Math.min(1f, dt * 9f);
                if (Math.abs(d) < 0.02f) {
                    pos = target;
                    target = Float.NaN;
                    vel = 0;
                    animating = false;
                    idleSince = now;
                    pos = mod(Math.round(pos));
                    invalidate();
                    notifyTurn();
                    return;
                }
            }
            invalidate();
            postOnAnimation(this);
        }
    };

    private void notifyTurn() {
        if (listener != null) listener.onTurn(pos, !dragging && !animating);
    }
}

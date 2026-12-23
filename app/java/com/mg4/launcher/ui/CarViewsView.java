package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.LruCache;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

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
 * 19/12/2026: pacchetto «72 viste» (meta.json versione 7, rese con Blender, una ogni 5°): le immagini hanno già riflessi,
 * ombra e pavimento, quindi qui non si aggiunge niente (niente CarFx/CarShadow). Il tocco passa alla vista di 45° dopo
 * facendo girare l'auto per le viste in mezzo; luci accese, fascio (sommato allo schermo), frecce e retronebbia sono
 * livelli a parte (l_on, l_beam, l_turnL, l_turnR, l_fog) disegnati solo a auto ferma.
 */
public final class CarViewsView extends View {
    private static int current = -1;     // vista scelta: resta anche se la scheda si ricostruisce; -1 = ancora da leggere dalle preferenze

    private final File dir;
    private int count;
    private float cropX, cropY, cropW, cropH;
    private float[][] plate, plateR;
    private JSONObject lightOff;
    private boolean ok;

    // ---- pacchetto 72 viste (versione 7)
    private boolean hd;
    private int hdN, hdStep;                  // numero di viste e viste fra due «posti» (n / 8)
    private int hdPos;                        // vista mostrata a riposo
    private int spinFrom, spinTo = -1, spinSteps;
    private long spinT0;
    private static final long HD_FRAME_MS = 28;
    private static final String[] HD_LAYERS = {"on", "beam", "turnL", "turnR", "fog", "glow", "veil"};
    // 21/12/2026 (l'utente): fasci morbidi e interi (tools/fasci/luce.py). «glow» = luce nell'aria e a terra, sotto l'auto;
    // «veil» = luce nell'aria davanti alla carrozzeria, sopra l'auto. Sono rimpiccioliti di hdGlowScale (sfumature lisce).
    // Dove ci sono, il vecchio «beam» non si disegna; i pacchetti senza restano com'erano.
    private static final int BEAM = 1, GLOW = 5, VEIL = 6;
    private float hdGlowScale = 4f;
    private float[][][] hdOff;                // per vista e livello: x, y nella cornice resa (null = livello assente)
    private Bitmap lastBmp;
    private float lastScale = 1f;
    private int lastIdx = -1;                 // vista di lastBmp: luci e targa vanno disegnate su questa, non su quella ancora da leggere
    private final Paint beamPaint = new Paint(Paint.FILTER_BITMAP_FLAG);

    // ---- modalità studio (19/12/2026, l'utente): scheda «La tua MG4» a schermo intero. L'auto gira piano da sola, nello
    // stesso verso, e si forza col dito (trascinando a sinistra gira nello stesso verso del giro automatico, a destra
    // torna indietro); al rilascio continua per inerzia e riprende il giro lento. Solo con il pacchetto 72 viste.
    private boolean studio;
    /** 8 viste (auto «Classiche») nella scheda a schermo intero: l'auto sta fra le due colonne, come con le 72 viste */
    private boolean fitColumns;
    private boolean autoOn;                    // giro lento automatico: vale solo fino al primo tocco (poi ferma finché non lo giri tu)
    // posizione (in viste, con la virgola), velocità (viste al secondo) e punto da raggiungere (l'auto insegue il dito
    // con una velocità massima)
    private float sPos, sSpeed, sTarget;
    private long sT;
    private boolean dragging;
    // 20/12/2026 (l'utente): pressione lunga sull'auto a schermo intero = apre le selezioni dell'auto (Impostazioni › Auto)
    private Runnable studioLongPress;
    private boolean longPending;
    private final Runnable longFire = () -> {
        longPending = false;
        if (!studio || studioLongPress == null) return;
        dragging = false;
        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
        studioLongPress.run();
    };
    private float dragX0, dragPos0, dragLastX, dragVel;
    private long dragLastT;
    private float studioLastPos;
    private int studioIdx = -1, studioPrev = -1;
    private long studioFadeT0;
    private static final long STUDIO_FADE_MS = 110;
    private static final float STUDIO_FAST = 6f;          // sopra le 6 viste al secondo niente dissolvenza
    private static final float STUDIO_SPEED = 3f;        // 15° al secondo: un giro in 24 s
    private static final float STUDIO_MAX_SPEED = 9f;    // limite assoluto: 45° al secondo; sopra, le viste non fanno in tempo a decodificarsi
    private static final float STUDIO_FLICK_MAX = 3f;    // al rilascio l'auto percorre al massimo 3 viste in più (15°)
    private static final float STUDIO_DP_PER_VIEW = 20f;  // 20 px di trascinamento = una vista (5°)
    // misure del modello 3D reso con la stessa camera in tutti i colori, in frazione della cornice (crop): centro
    // dell'auto 0,503 della larghezza, base dei pneumatici 0,803 dell'altezza, auto più larga (vista laterale) 0,864
    private static final float ST_CX = 0.503f, ST_BASE = 0.803f, ST_W = 0.864f;
    /** ritaglio di riferimento delle 72 viste (quello del Volcano Orange, su cui sono misurate le costanti ST_*) */
    private static final float HD_REF_X = 46, HD_REF_Y = 115, HD_REF_W = 1179, HD_REF_H = 605;

    private int prev = -1;
    private long fadeStart;
    private static final long FADE_MS = 220;

    private final Paint bp = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    /** terzo stop (piccolo trapezio tra i due semispoiler): visibile solo nella vista da dietro dritta (indice 3), coordinate nell'immagine */
    private static final int REAR_VIEW = 3;
    private final Path stopPath = new Path();
    private final Path hdStopPath = new Path();
    /** riquadro (x0, y0, x1, y1) della lamella posteriore dentro un livello freccia delle 72 viste, calcolato una volta per livello */
    private final java.util.HashMap<String, int[]> hdBox = new java.util.HashMap<>();
    private final Paint stopPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    /** lamelle degli angoli: metà alta = frecce (gialle), metà bassa = stop (la stessa immagine della freccia, tinta di rosso) */
    private final Paint stopTint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    {
        stopTint.setColorFilter(new android.graphics.PorterDuffColorFilter(Color.rgb(255, 40, 30), android.graphics.PorterDuff.Mode.SRC_IN));
    }
    private final Matrix m = new Matrix();
    private final LruCache<String, Bitmap> cache;
    private final java.util.Set<String> pending = java.util.Collections.synchronizedSet(new java.util.HashSet<>());
    private static HandlerThread decoderThread;
    private final Handler decoder;

    // ---- 23/12/2026 (l'utente, «i fanali si staccano»): letture delle 72 viste in ordine di utilità, non di richiesta.
    // Prima la vista che serve adesso, poi le più vicine nel verso del giro; quelle ormai superate non si leggono più.
    private static final int WANT_HALF = -2, WANT_FULL = -1;   // da 0 in su: livello luce (HD_LAYERS)
    private static final class Want {
        final int idx, what;
        final String key;          // chiave in «pending»
        final boolean st, soft;
        Want(int idx, int what, String key, boolean st, boolean soft) {
            this.idx = idx; this.what = what; this.key = key; this.st = st; this.soft = soft;
        }
    }
    private final java.util.ArrayList<Want> wanted = new java.util.ArrayList<>();   // sempre sotto synchronized (wanted)
    private int wantIdx, wantDir = 1;         // vista che serve adesso e verso del giro (sotto lo stesso lucchetto)
    private boolean wantMoving;
    private final Runnable decodeNext = this::decodeNext;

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
            JSONObject o = readJson(new File(packDir, "meta.json"));
            return o.optJSONObject("viste") != null || (o.optInt("versione", 1) >= 7 && o.optJSONArray("viste") != null);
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
            if (o.optInt("versione", 1) >= 7 && o.optJSONArray("viste") != null) {
                readMetaHd(o);
                return;
            }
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

    /** Pacchetto 72 viste: «crop» e posizioni dei livelli sono nella cornice resa (come le targhe). */
    private void readMetaHd(JSONObject o) throws Exception {
        JSONArray va = o.getJSONArray("viste");
        hdN = va.length();
        hdStep = Math.max(1, hdN / 8);
        JSONArray cr = o.getJSONArray("crop");
        cropX = (float) cr.getDouble(0);
        cropY = (float) cr.getDouble(1);
        cropW = (float) cr.getDouble(2) - cropX;
        cropH = (float) cr.getDouble(3) - cropY;
        plate = new float[hdN][];
        plateR = new float[hdN][];
        hdOff = new float[hdN][HD_LAYERS.length][];
        hdGlowScale = (float) o.optDouble("fasciScala", 4);
        for (int i = 0; i < hdN; i++) {
            JSONObject e = va.getJSONObject(i);
            plate[i] = quad(e.optJSONObject("targaAnt"));
            plateR[i] = quad(e.optJSONObject("targaPost"));
            JSONObject lv = e.optJSONObject("livelli");
            if (lv == null) continue;
            for (int k = 0; k < HD_LAYERS.length; k++) {
                JSONArray a = lv.optJSONArray(HD_LAYERS[k]);
                if (a != null) hdOff[i][k] = new float[]{(float) a.optDouble(0), (float) a.optDouble(1)};
            }
        }
        hdBox.clear();
        hd = true;
        count = 8;                                   // i «posti» del tocco: 3/4 ant. sx, laterale sx, … , frontale
        beamPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SCREEN));
        ok = hdN >= 8 && cropW > 0;
        if (current >= count) current = 0;
        hdPos = slotIdx(current);
    }

    /** Quadrilatero della targa nella cornice resa; null se non si vede in quella vista. */
    private static float[] quad(JSONObject t) {
        if (t == null || !t.optBoolean("visible", false)) return null;
        JSONArray q = t.optJSONArray("quad");
        if (q == null || q.length() < 4) return null;
        float[] r = new float[8];
        for (int k = 0; k < 4; k++) {
            JSONArray pt = q.optJSONArray(k);
            if (pt == null) return null;
            r[k * 2] = (float) pt.optDouble(0);
            r[k * 2 + 1] = (float) pt.optDouble(1);
        }
        return r;
    }

    /** Vista del pacchetto per il «posto» 0..7: 45°, 90°, … 315° e per ultimo 0° (frontale). */
    private int slotIdx(int slot) { return ((slot + 1) * hdStep) % hdN; }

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
        if (hd) { nextHd(); return; }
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
        // 72 viste: la camera è la stessa per tutti i colori ma il ritaglio cambia (il Pebble Black riflette sul pavimento
        // per tutta la larghezza): scala e posizione si calcolano su un ritaglio fisso, così l'auto ha la stessa misura
        float x = hd ? HD_REF_X : cropX, y = hd ? HD_REF_Y : cropY, cw = hd ? HD_REF_W : cropW, ch = hd ? HD_REF_H : cropH;
        if (studio) {
            // auto più larga = 0,484 della larghezza dello schermo, centro a 0,487 w, base dei pneumatici a 0,8125 h
            float st = 0.484f * w / (ST_W * cw);
            float ox = 0.487f * w - ST_CX * cw * st, oy = 0.8125f * h - ST_BASE * ch * st;
            return new float[]{st, ox - x * st, oy - y * st};
        }
        if (fitColumns) {
            // vista di lato = 0,949–0,96 del ritaglio: larga al massimo 0,49 w, centro 0,487 w, base 0,80 h (almeno 24 px sopra i dati)
            float st = 0.484f * w / (0.949f * cw);
            return new float[]{st, 0.487f * w - 0.514f * cw * st - x * st, 0.80f * h - 0.836f * ch * st - y * st};
        }
        float s = Math.min(w / cw, h / ch) * 0.96f;
        return new float[]{s, (w - cw * s) / 2f - x * s, (h - ch * s) / 2f - y * s};
    }

    @Override
    protected void onDraw(Canvas c) {
        if (!ok) return;
        float[] L = layout();
        if (L == null) return;
        if (hd) { if (studio) drawStudio(c, L); else drawHd(c, L); return; }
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
        if ((litMask & 32) != 0) drawBrakeLights(c, L, view, alpha);
        drawPlate(c, L, plate, view, img, 1f);
        drawPlate(c, L, plateR, view, img, 1f);
        bp.setAlpha(255);
    }

    // ---- modalità studio: giro lento e trascinamento

    /** Accende la modalità studio (solo con il pacchetto 72 viste; auto ferma, 8 posti come la home, tocco = posto dopo). */
    public void setStudio(boolean on) {
        if (!hd) {             // 22/12/2026: 8 viste, senza giro, ma a schermo intero non copre le colonne (gomme)
            fitColumns = on;
            invalidate();
            return;
        }
        if (on == studio) return;
        studio = on;
        sPos = hdPos;
        sSpeed = STUDIO_SPEED;
        sTarget = sPos;
        autoOn = false;          // 20/12/2026: l'auto resta ferma
        sT = 0;
        dragging = false;
        if (on) {
            setOnClickListener(null);
            setOnLongClickListener(null);
            cache.resize(Math.max(cache.maxSize(), 28 << 20));   // 3 viste intere + 13 a mezza risoluzione + luci di 6 viste: fino a 25,8 MB (con 24 si rileggevano di continuo)
            cache.evictAll();    // le viste già lette non hanno i bordi sfumati
        }
        invalidate();
    }

    /** Azione della pressione lunga in modalità studio (il dito fermo; se si trascina l'auto non scatta). */
    public void setStudioLongPress(Runnable r) {
        studioLongPress = r;
    }

    private void cancelLong() {
        longPending = false;
        removeCallbacks(longFire);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (!studio) return super.onTouchEvent(e);
        // 20/12/2026 (l'utente): l'auto resta ferma e ha gli stessi 8 posti della home: tocco = posto dopo,
        // pressione lunga = selezioni dell'auto (niente più giro automatico né trascinamento)
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                dragging = true;
                dragX0 = e.getX();
                if (studioLongPress != null) {
                    longPending = true;
                    postDelayed(longFire, ViewConfiguration.getLongPressTimeout());
                }
                return true;
            case MotionEvent.ACTION_MOVE:
                if (longPending && Math.abs(e.getX() - dragX0) > ViewConfiguration.get(getContext()).getScaledTouchSlop()) cancelLong();
                return true;
            case MotionEvent.ACTION_UP: {
                boolean tap = dragging;     // la pressione lunga scattata mmette dragging a false
                cancelLong();
                boolean still = Math.abs(e.getX() - dragX0) <= ViewConfiguration.get(getContext()).getScaledTouchSlop();
                dragging = false;
                if (tap && still) nextStudio();
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                cancelLong();
                dragging = false;
                return true;
            default:
                return true;
        }
    }

    /** Tocco in modalità studio: l'auto va al posto dopo (uno degli 8) per la strada in avanti, poi resta ferma. */
    private void nextStudio() {
        if (!ok) return;
        current = (current + 1) % count;
        new Prefs(getContext()).setCarView(current);
        int to = slotIdx(current);
        float fwd = (((to - sPos) % hdN) + hdN) % hdN;
        sTarget = sPos + fwd;            // le viste lungo la strada le chiede drawStudio, man mano che servono
        invalidate();
    }

    private void drawStudio(Canvas c, float[] L) {
        long now = SystemClock.uptimeMillis();
        float dt = sT == 0 ? 0f : Math.min(0.05f, (now - sT) / 1000f);
        sT = now;
        if (autoOn) {
            sSpeed += (STUDIO_SPEED - sSpeed) * Math.min(1f, dt * 2.5f);
            sPos += sSpeed * dt;
            sTarget = sPos;
        } else {
            // l'auto insegue il punto del dito (o dove finisce la spinta) con una velocità massima: così segue sempre le viste
            // già decodificate e non salta; arrivata, resta ferma
            float d = sTarget - sPos;
            d -= hdN * Math.round(d / hdN);                 // strada più corta sul giro
            float step = Math.max(-STUDIO_MAX_SPEED * dt, Math.min(STUDIO_MAX_SPEED * dt, d));
            sPos += step;
            sTarget = sPos + (d - step);
            sSpeed = dt > 0 ? step / dt : 0f;
        }
        sPos = ((sPos % hdN) + hdN) % hdN;
        // vista più vicina alla posizione; al cambio, dissolvenza breve dalla vista di prima (niente «fantasma»: con il
        // trascinamento veloce si passa da una vista all'altra senza dissolvenza)
        int i0 = ((int) Math.floor(sPos + 0.5f)) % hdN;
        float moved = dt > 0 ? Math.abs(sPos - studioLastPos) / dt : 0f;
        if (moved > hdN / 2f * 20f) moved = 0f;             // salto per il giro completo (0 ↔ 71)
        studioLastPos = sPos;
        if (studioIdx < 0) studioIdx = i0;
        if (i0 != studioIdx) {
            studioPrev = moved > STUDIO_FAST ? -1 : studioIdx;
            studioIdx = i0;
            studioFadeT0 = now;
        }
        float fa = studioPrev < 0 ? 1f : Math.min(1f, (now - studioFadeT0) / (float) STUDIO_FADE_MS);
        if (fa >= 1f) studioPrev = -1;
        hdPos = studioIdx;
        float s = L[0];
        float ox = L[1] + cropX * s, oy = L[2] + cropY * s;
        // luci e targa sempre sulla vista che si vede davvero: quella di prima se la nuova non è ancora letta (o nella
        // prima metà della dissolvenza)
        boolean ready = hasImage(studioIdx);
        int shown = studioPrev >= 0 && (!ready || fa < 0.5f) && hasImage(studioPrev) ? studioPrev : ready ? studioIdx : lastIdx;
        if (shown >= 0) drawGlow(c, L, shown);
        if (studioPrev >= 0) drawIdx(c, s, ox, oy, studioPrev, 255);
        boolean drawn = drawIdx(c, s, ox, oy, studioIdx, studioPrev >= 0 ? Math.round(255 * fa) : 255);
        if (!drawn && lastBmp != null) {          // vista non ancora pronta: resta quella di prima
            m.reset();
            m.postScale(s * lastScale, s * lastScale);
            m.postTranslate(ox, oy);
            bp.setAlpha(255);
            c.drawBitmap(lastBmp, m, bp);
        }
        bp.setAlpha(255);
        if (shown >= 0) {
            drawHdLights(c, L, shown);      // luci come nella home, anche mentre l'auto gira (prima a schermo intero restava spenta)
            drawPlate(c, L, plate, shown, lastBmp, 1f / lastScale);
            drawPlate(c, L, plateR, shown, lastBmp, 1f / lastScale);
        }
        float left = sTarget - sPos;
        left -= hdN * Math.round(left / hdN);
        setWanted(i0, left < 0f ? -1 : 1, autoOn || Math.abs(left) > 0.001f);
        if (litMask != 0) for (int k = -2; k <= 3; k++) prefetchLayers(((i0 + k) % hdN + hdN) % hdN);
        // viste pronte in anticipo nel verso del giro (e una indietro per il trascinamento al contrario)
        // come nella home: tante viste a mezza risoluzione (decodifica veloce, 4 volte più leggere) davanti e dietro, e a piena
        // risoluzione solo quella corrente e le due vicine; così nel giro non si trova mai una vista ancora da decodificare
        for (int k = -6; k <= 6; k++) requestHd(((i0 + k) % hdN + hdN) % hdN, false);
        for (int k = -1; k <= 1; k++) requestHd(((i0 + k) % hdN + hdN) % hdN, true);
        // da ferma non si ridisegna di continuo (salvo vista in attesa di decodifica o dissolvenza in corso)
        boolean busy = autoOn || dragging || Math.abs(sTarget - sPos) > 0.001f || studioPrev >= 0 || !drawn;
        if (busy && getWindowVisibility() == VISIBLE) postInvalidateOnAnimation();
    }

    private boolean drawIdx(Canvas c, float s, float ox, float oy, int idx, int alpha) {
        Bitmap b = cache.get("h" + idx);
        float sc = 1f;
        if (b == null) { b = cache.get("q" + idx); sc = 2f; }
        if (b == null) return false;
        if (alpha >= 255) { lastBmp = b; lastScale = sc; lastIdx = idx; }
        bp.setAlpha(alpha);
        m.reset();
        m.postScale(s * sc, s * sc);
        m.postTranslate(ox, oy);
        c.drawBitmap(b, m, bp);
        return true;
    }

    /** La vista è già letta (a piena o a mezza risoluzione)? */
    private boolean hasImage(int idx) {
        return cache.get("h" + idx) != null || cache.get("q" + idx) != null;
    }

    // ---- pacchetto 72 viste (Blender)

    private void nextHd() {
        if (spinTo >= 0) { hdPos = spinTo; spinTo = -1; }      // nuovo tocco durante il giro: si salta alla fine
        spinFrom = hdPos;
        current = (current + 1) % count;
        new Prefs(getContext()).setCarView(current);
        spinTo = slotIdx(current);
        spinSteps = ((spinTo - spinFrom) % hdN + hdN) % hdN;
        spinT0 = SystemClock.uptimeMillis();
        setWanted(spinTo, 1, false);
        requestHd(spinTo, true);
        prefetchHd(spinTo);
        invalidate();
    }

    /** Pronte in anticipo: la vista del prossimo posto a piena risoluzione e quelle in mezzo piccole (servono solo durante il giro). */
    private void prefetchHd(int fromIdx) {
        requestHd(fromIdx, true);
        requestHd((fromIdx + hdStep) % hdN, true);
        for (int k = 1; k < hdStep; k++) requestHd((fromIdx + k) % hdN, false);
    }

    private void requestHd(int idx, boolean full) {
        final String key = (full ? "h" : "q") + idx;
        if (cache.get(key) != null || !pending.add(key)) return;
        // con la luce a terra anche in home si vedrebbe il riquadro dell'ombra
        want(new Want(idx, full ? WANT_FULL : WANT_HALF, key, studio, studio || hdOff[idx][GLOW] != null));
    }

    private void want(Want w) {
        synchronized (wanted) { wanted.add(w); }
        decoder.post(decodeNext);
    }

    /** Vista che serve adesso, verso del giro e se l'auto sta girando: decide l'ordine delle letture. */
    private void setWanted(int idx, int dir, boolean moving) {
        synchronized (wanted) {
            wantIdx = idx;
            wantDir = dir;
            wantMoving = moving;
        }
    }

    /** Toglie dalla coda le letture non ancora iniziate. */
    private void clearWanted() {
        synchronized (wanted) {
            for (Want w : wanted) pending.remove(w.key);
            wanted.clear();
        }
    }

    /** Lettura più utile fra quelle in attesa (tolta dalla coda); quelle lontane più di un posto si scartano. */
    private Want takeWanted() {
        synchronized (wanted) {
            Want best = null;
            float bestScore = 0f;
            for (int i = wanted.size() - 1; i >= 0; i--) {
                Want w = wanted.get(i);
                int ahead = (((w.idx - wantIdx) * wantDir) % hdN + hdN) % hdN, behind = hdN - ahead;
                if (ahead > hdStep && behind >= hdStep) {      // ormai superata (o troppo lontana): se serve si richiede
                    wanted.remove(i);
                    pending.remove(w.key);
                    continue;
                }
                float score = ahead <= hdStep ? ahead : hdStep + behind;
                if (w.what >= 0) score += 0.5f;                // luci: subito dopo l'auto della stessa vista
                else if (w.what == WANT_FULL) score += wantMoving ? 3 * hdStep : ahead == 0 ? -1f : 2.5f;
                if (best == null || score < bestScore) { best = w; bestScore = score; }
            }
            if (best != null) wanted.remove(best);
            return best;
        }
    }

    /** Sul thread che legge le immagini: una lettura per volta, scelta al momento. */
    private void decodeNext() {
        final Want w = takeWanted();
        if (w == null) return;
        if (w.what >= 0) {
            layerBmp(w.idx, w.what);
            post(() -> pending.remove(w.key));
            return;
        }
        final boolean full = w.what == WANT_FULL;
        final String file = "v" + fname(w.idx) + ".webp";
        Bitmap b = null;
        try {
            BitmapFactory.Options op = new BitmapFactory.Options();
            if (!full) op.inSampleSize = 2;
            op.inMutable = w.soft;
            b = BitmapFactory.decodeFile(new File(dir, file).getPath(), op);
            if (w.soft && b != null) featherShadow(b, full ? 1 : 2);
        } catch (Throwable t) {
            com.mg4.launcher.svc.Diag.error("viste.immagine", file + ": " + t);
        }
        final Bitmap fb = b;
        post(() -> {
            pending.remove(w.key);
            if (fb != null && w.st == studio) cache.put(w.key, fb);   // letta prima dello schermo intero: si rilegge
            invalidate();
        });
    }

    /**
     * 19/12/2026 (l'utente, «su certe angolazioni si vede lo stacco»): l'ombra a terra delle 72 viste arriva fino al bordo
     * dell'immagine e a schermo intero si vede il riquadro. Si sfuma a zero verso sinistra, destra e basso, sul thread
     * che legge le immagini. La sfumatura è piena sull'ombra leggera (alfa fino a 80) e sparisce in modo continuo verso i
     * pixel pieni: l'auto resta com'è e non nasce nessun contorno.
     * Fasce in pixel dell'immagine intera: 160 ai lati, 130 in basso.
     */
    private static void featherShadow(Bitmap b, int sample) {
        int w = b.getWidth(), h = b.getHeight(), side = 160 / sample, bottom = 130 / sample;
        if (w <= 2 * side || h <= bottom) return;
        int[] row = new int[w];
        float[] wx = new float[w];
        for (int x = 0; x < w; x++) wx[x] = smooth(Math.min(x, w - 1 - x) / (float) side);
        for (int y = 0; y < h; y++) {
            float wy = smooth((h - 1 - y) / (float) bottom);
            b.getPixels(row, 0, w, 0, y, w, 1);
            for (int x = 0; x < w; x++) {
                int a = row[x] >>> 24;
                if (a == 0) continue;
                float k = wx[x] * wy;
                if (k < 1f) {
                    float keep = k + (1f - k) * smooth(Math.max(0f, (a - 80) / 175f));
                    row[x] = (row[x] & 0x00FFFFFF) | (Math.round(a * keep) << 24);
                }
            }
            b.setPixels(row, 0, w, 0, y, w, 1);
        }
    }

    private static float smooth(float t) {
        return t >= 1f ? 1f : t * t * (3f - 2f * t);
    }

    private void drawHd(Canvas c, float[] L) {
        float s = L[0];
        float ox = L[1] + cropX * s, oy = L[2] + cropY * s;
        int idx = hdPos;
        boolean spinning = spinTo >= 0;
        if (spinning) {
            int k = (int) ((SystemClock.uptimeMillis() - spinT0) / HD_FRAME_MS) + 1;
            if (k >= spinSteps) { hdPos = spinTo; idx = hdPos; spinTo = -1; spinning = false; }
            else idx = (spinFrom + k) % hdN;
        }
        Bitmap b = cache.get("h" + idx);
        float sc = 1f;
        if (b == null) { b = cache.get("q" + idx); sc = 2f; }
        if (b != null) { lastBmp = b; lastScale = sc; lastIdx = idx; }
        else { b = lastBmp; sc = lastScale; }          // vista non ancora pronta: resta quella di prima
        int shown = b != null ? lastIdx : -1;          // luci e targa sulla vista che si vede davvero
        if (!spinning && shown >= 0) drawGlow(c, L, shown);
        if (b != null) {
            bp.setAlpha(255);
            m.reset();
            m.postScale(s * sc, s * sc);
            m.postTranslate(ox, oy);
            c.drawBitmap(b, m, bp);
        }
        if (spinning) { postInvalidateOnAnimation(); return; }
        setWanted(idx, 1, false);
        requestHd(idx, true);
        if (shown < 0) return;
        drawHdLights(c, L, shown);
        drawPlate(c, L, plate, shown, b, 1f / sc);
        drawPlate(c, L, plateR, shown, b, 1f / sc);
    }

    /** Fari accesi: luce nell'aria e a terra della vista idx, da disegnare prima dell'auto (che la copre). */
    private void drawGlow(Canvas c, float[] L, int idx) {
        if ((litMask & 1) != 0) drawLayer(c, L, idx, GLOW, beamPaint);
    }

    /** Luci vere sopra la vista idx (fari, fascio, frecce, retronebbia, stop): le usa la home e la scheda a schermo intero. */
    private void drawHdLights(Canvas c, float[] L, int idx) {
        if (litMask == 0) return;
        if ((litMask & 1) != 0) { drawLayer(c, L, idx, 0, bp); drawLayer(c, L, idx, hdOff[idx][GLOW] != null ? VEIL : BEAM, beamPaint); }
        if ((litMask & 4) != 0) drawLayer(c, L, idx, 2, bp);
        if ((litMask & 8) != 0) drawLayer(c, L, idx, 3, bp);
        if ((litMask & 16) != 0) drawLayer(c, L, idx, 4, bp);
        if ((litMask & 32) != 0) drawHdBrake(c, L, idx);
    }

    /** Studio: legge in sottofondo i livelli luce delle viste vicine, così nel giro non si decodifica sul thread dello schermo. */
    private void prefetchLayers(int idx) {
        for (int layer = 0; layer < HD_LAYERS.length; layer++) {
            if (layer == BEAM && hdOff[idx][GLOW] != null) continue;      // non si disegna: c'è il fascio morbido
            boolean need = layer <= BEAM || layer >= GLOW ? (litMask & 1) != 0
                    : layer == 2 ? (litMask & 36) != 0 : layer == 3 ? (litMask & 40) != 0 : (litMask & 48) != 0;
            if (!need || hdOff[idx][layer] == null) continue;
            final String key = "L" + layer + "_" + idx;
            final String pk = "p" + key;
            if (cache.get(key) != null || !pending.add(pk)) continue;
            want(new Want(idx, layer, pk, true, false));
        }
    }

    /** Livello a parte (luci accese, fascio, frecce, retronebbia): piccolo, si legge subito dal disco la prima volta. */
    private void drawLayer(Canvas c, float[] L, int idx, int layer, Paint p) {
        float[] off = hdOff[idx][layer];
        Bitmap lb = off == null ? null : layerBmp(idx, layer);
        if (lb == null) return;
        float k = layer >= GLOW ? L[0] * hdGlowScale : L[0];
        m.reset();
        m.postScale(k, k);
        m.postTranslate(L[1] + off[0] * L[0], L[2] + off[1] * L[0]);
        c.drawBitmap(lb, m, p);
    }

    private Bitmap layerBmp(int idx, int layer) {
        String key = "L" + layer + "_" + idx;
        Bitmap lb = cache.get(key);
        if (lb == null) {
            try { lb = BitmapFactory.decodeFile(new File(dir, "l_" + HD_LAYERS[layer] + "_v" + fname(idx) + ".webp").getPath()); }
            catch (Throwable t) { com.mg4.launcher.svc.Diag.error("viste.livello", key + ": " + t); }
            if (lb == null) return null;
            cache.put(key, lb);
        }
        return lb;
    }

    /** Riquadro della lamella (colonne con almeno 5 pixel pieni: scarta i pezzetti isolati); null se troppo bassa per essere una lamella. */
    private int[] lamellaBox(Bitmap lb, String key) {
        int[] r = hdBox.get(key);
        if (r != null) return r.length == 0 ? null : r;
        int w = lb.getWidth(), h = lb.getHeight();
        int[] px = new int[w * h];
        lb.getPixels(px, 0, w, 0, 0, w, h);
        int x0 = w, x1 = -1, y0 = h, y1 = -1;
        for (int x = 0; x < w; x++) {
            int n = 0;
            for (int y = 0; y < h; y++) if ((px[y * w + x] >>> 24) > 40) n++;
            if (n < 5) continue;
            for (int y = 0; y < h; y++) {
                if ((px[y * w + x] >>> 24) <= 40) continue;
                if (x < x0) x0 = x;
                x1 = x;
                if (y < y0) y0 = y;
                if (y > y1) y1 = y;
            }
        }
        r = (x1 < 0 || y1 - y0 < 12) ? new int[0] : new int[]{x0, y0, x1 + 1, y1 + 1};
        hdBox.put(key, r);
        return r.length == 0 ? null : r;
    }

    /**
     * Stop in frenata nelle 72 viste: metà bassa della lamella posteriore rossa (la metà alta resta alla freccia) nelle viste
     * con la parte posteriore visibile (da 90° a 270°) e, da dietro quasi dritto (175°-185°), il terzo stop
     * al centro (x = centro del retronebbia). Altre angolazioni: solo le lamelle.
     */
    private void drawHdBrake(Canvas c, float[] L, int idx) {
        if (idx < 18 || idx > 54) return;   // 90°-270°: fuori da qui i livelli freccia contengono anche frecce davanti e strisce laterali
        float s = L[0];
        stopTint.setAlpha(255);
        for (int layer = 2; layer <= 3; layer++) {
            float[] off = hdOff[idx][layer];
            Bitmap lb = off == null ? null : layerBmp(idx, layer);
            if (lb == null) continue;
            int[] b = lamellaBox(lb, "B" + layer + "_" + idx);
            if (b == null) continue;
            float x = L[1] + off[0] * s, y = L[2] + off[1] * s;
            m.reset();
            m.postScale(s, s);
            m.postTranslate(x, y);
            c.save();
            c.clipRect(x + b[0] * s, y + (b[1] + b[3]) / 2f * s, x + b[2] * s, y + b[3] * s);
            c.drawBitmap(lb, m, stopTint);
            c.restore();
        }
        if (idx >= 35 && idx <= 37) {
            Bitmap fog = layerBmp(idx, 4);
            if (fog == null) return;
            float cx = hdOff[idx][4][0] + fog.getWidth() / 2f - cropX;   // coordinate dell'immagine ritagliata
            drawHdThirdStop(c, L, cx);
        }
    }

    /** terzo stop delle 72 viste (misurato sulla vista da dietro, 180°): stessi tre passaggi di drawThirdStop */
    private void drawHdThirdStop(Canvas c, float[] L, float cx) {
        float s = L[0];
        hdStopPath.rewind();
        float y0 = 55, y1 = 64;   // sulla lente (misurata a 180°)   // coordinate dell'immagine ritagliata
        hdStopPath.moveTo(cx - 17, y0); hdStopPath.lineTo(cx + 17, y0); hdStopPath.lineTo(cx + 14, y1); hdStopPath.lineTo(cx - 14, y1); hdStopPath.close();
        c.save();
        c.translate(L[1] + cropX * s, L[2] + cropY * s);
        c.scale(s, s);
        stopPaint.setColor(Color.rgb(255, 40, 30));
        stopPaint.setStrokeJoin(Paint.Join.ROUND);
        stopPaint.setStyle(Paint.Style.STROKE);
        stopPaint.setStrokeWidth(10);
        stopPaint.setAlpha(40);
        c.drawPath(hdStopPath, stopPaint);
        stopPaint.setStrokeWidth(5);
        stopPaint.setAlpha(90);
        c.drawPath(hdStopPath, stopPaint);
        stopPaint.setStyle(Paint.Style.FILL);
        stopPaint.setAlpha(255);
        c.drawPath(hdStopPath, stopPaint);
        c.restore();
    }

    /**
     * Lamelle del fanale posteriore dentro i livelli freccia: {vista, 2 sinistra/3 destra, x0, y0, x1, y1} nel livello.
     * Misurate sulle immagini (pacchetto colore 0, stesso disegno negli altri colori). Nei livelli larghi le frecce
     * davanti/laterali stanno altrove: senza il riquadro si tingerebbero di rosso anche quelle.
     */
    private static final int[][] STOP_LAMELLAE = {
        {1, 2, 847, 55, 881, 119}, {2, 2, 671, 44, 783, 143}, {3, 2, 0, 0, 141, 174}, {3, 3, 0, 0, 141, 174},
        {4, 3, 37, 44, 149, 143}, {5, 3, 40, 52, 77, 120}};

    /** stop in frenata: metà bassa delle lamelle degli angoli (rosse; la metà alta resta alle frecce) e, da dietro, il terzo stop */
    private void drawBrakeLights(Canvas c, float[] L, int view, int alpha) {
        float s = L[0];
        stopTint.setAlpha(alpha);
        for (int[] e : STOP_LAMELLAE) {
            if (e[0] != view) continue;
            Bitmap lb = light(view, e[1]);
            JSONArray off = lightOff == null ? null : lightOff.optJSONArray(LIGHTS[e[1]] + "_v" + fname(view));
            if (lb == null || off == null) continue;
            float x = L[1] + (float) off.optDouble(0) * s, y = L[2] + (float) off.optDouble(1) * s;
            m.reset();
            m.postScale(s, s);
            m.postTranslate(x, y);
            c.save();
            c.clipRect(x + e[2] * s, y + (e[3] + e[5]) / 2f * s, x + e[4] * s, y + e[5] * s);   // metà bassa del riquadro
            c.drawBitmap(lb, m, stopTint);
            c.restore();
        }
        if (view == REAR_VIEW) drawThirdStop(c, L, alpha);
    }

    /** terzo stop acceso: rettangolo rosso con alone (tre passate, senza filtri di sfocatura), tutto in coordinate dell'immagine */
    private void drawThirdStop(Canvas c, float[] L, int alpha) {
        if (stopPath.isEmpty()) {
            stopPath.moveTo(641, 19); stopPath.lineTo(694, 19); stopPath.lineTo(691, 34); stopPath.lineTo(643, 34); stopPath.close();
        }
        float s = L[0];
        c.save();
        c.translate(L[1] + cropX * s, L[2] + cropY * s);
        c.scale(s, s);
        stopPaint.setColor(Color.rgb(255, 40, 30));
        stopPaint.setStrokeJoin(Paint.Join.ROUND);
        stopPaint.setStyle(Paint.Style.STROKE);
        stopPaint.setStrokeWidth(14);
        stopPaint.setAlpha(alpha * 40 / 255);
        c.drawPath(stopPath, stopPaint);
        stopPaint.setStrokeWidth(7);
        stopPaint.setAlpha(alpha * 90 / 255);
        c.drawPath(stopPath, stopPaint);
        stopPaint.setStyle(Paint.Style.FILL);
        stopPaint.setAlpha(alpha);
        c.drawPath(stopPath, stopPaint);
        c.restore();
    }

    // ---- ombra a terra

    private void drawShadow(Canvas c, float[] L, int view, int alpha) {
        float[] g = shadowGeo == null || view >= shadowGeo.length ? null : shadowGeo[view];
        float s = L[0];
        // 20 dp dal bordo della scheda: il bordo sfumato non finisce tagliato dal riquadro
        CarShadow.draw(c, g, s, L[1] + cropX * s, L[2] + cropY * s, getWidth(), getHeight(),
                20f * getResources().getDisplayMetrics().density, alpha, shadowPaint, shadowRect);
    }

    // ---- targa: disegnata sopra quella dell'immagine che si vede (anteriore o posteriore), vedi PlateArt

    private PlateArt.Painter platePainter;

    /** {@code car}: immagine della vista i, {@code scale}: suoi pixel per pixel della cornice (0,5 per quelle a mezza risoluzione). */
    private void drawPlate(Canvas c, float[] L, float[][] q, int i, Bitmap car, float scale) {
        if (q == null || i >= q.length || q[i] == null) return;
        float[] p = q[i];
        // si vede solo se è girata verso di noi (senso orario) e non di taglio
        double area = 0;
        for (int k = 0; k < 4; k++) {
            int n = (k + 1) % 4;
            area += p[k * 2] * p[n * 2 + 1] - p[n * 2] * p[k * 2 + 1];
        }
        if (area < 900) return;
        if (platePainter == null) platePainter = new PlateArt.Painter(getContext());
        float[] dst = platePainter.quad;
        float px = 0, py = 0;
        for (int k = 0; k < 4; k++) {
            dst[k * 2] = L[1] + p[k * 2] * L[0];
            dst[k * 2 + 1] = L[2] + p[k * 2 + 1] * L[0];
            px += p[k * 2] / 4;
            py += p[k * 2 + 1] / 4;
        }
        platePainter.draw(c, car, (px - cropX) * scale, (py - cropY) * scale, bp.getAlpha());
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
                if (drv.braking) mask |= 32;   // luce freno (16 resta al retronebbia delle 72 viste)
                boolean blink = drv.live || (System.currentTimeMillis() / 350) % 2 == 0;
                if (blink) {
                    if ((drv.turn & 1) != 0) mask |= 4;
                    if ((drv.turn & 2) != 0) mask |= 8;
                }
                if (hd) {       // retronebbia acceso (tasto della home): livello a parte, solo nel pacchetto 72 viste
                    com.mg4.launcher.svc.VehicleClient vc = com.mg4.launcher.svc.VehicleClient.instance;
                    if (vc != null && vc.last().rearFog == 1) mask |= 16;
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
        if (hd) { setWanted(hdPos, 1, false); prefetchHd(hdPos); }
        else if (ok) request((current + 1) % count);
    }

    @Override
    protected void onDetachedFromWindow() {
        cancelLong();
        stopPolling();
        clearWanted();
        cache.evictAll();
        lastBmp = null;
        lastIdx = -1;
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

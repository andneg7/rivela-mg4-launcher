package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.MotionEvent;
import android.view.View;

/**
 * Disegni della pagina Impostazioni › Audio (chat D, 24/11/2026): il grafico dell'equalizzatore da toccare e
 * la foto dell'MG4 dall'alto per il suono 3D e il bilanciamento, i cursori dei toni. Solo disegno e tocco: i valori li manda {@code svc/CarSound}.
 */
public final class AudioGraphs {
    private AudioGraphs() { }

    private static final int BLUE = 0xFF1F6BFF, BLUE_LIGHT = 0xFF6FA0FF, WHITE = 0xFFFFFFFF;

    /** Riceve le 5 bande quando il dito si alza dopo averne cambiata una. */
    public interface OnBands {
        void changed(int[] values);
    }

    /**
     * Equalizzatore a 5 bande (80 Hz, 500 Hz, 1 kHz, 5 kHz, 16 kHz): un cursore per banda e la curva che li unisce.
     * Si trascina un pallino su o giù; a dito alzato parte un solo comando con tutte le bande.
     */
    public static final class EqGraph extends View {
        private static final String[] HZ = {"80 Hz", "500 Hz", "1 kHz", "5 kHz", "16 kHz"};
        private final int[] values;
        private final int range;
        private final boolean active;
        private final OnBands listener;
        private final Paint grid = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG),
                fill = new Paint(Paint.ANTI_ALIAS_FLAG), knob = new Paint(Paint.ANTI_ALIAS_FLAG),
                ring = new Paint(Paint.ANTI_ALIAS_FLAG), label = new Paint(Paint.ANTI_ALIAS_FLAG),
                value = new Paint(Paint.ANTI_ALIAS_FLAG), track = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path curve = new Path(), area = new Path();
        private int dragging = -1;
        private boolean moved;

        /**
         * @param range valore massimo mostrato sopra e sotto lo zero
         * @param active false = la curva è quella salvata ma l'equalizzatore usa un preset: si vede più tenue
         */
        public EqGraph(Context c, int[] bands, int range, boolean active, OnBands l) {
            super(c);
            values = bands.clone();
            this.range = Math.max(1, range);
            this.active = active;
            listener = l;
            grid.setColor(0x33FFFFFF);
            grid.setStrokeWidth(dp(1.5f));
            grid.setPathEffect(new DashPathEffect(new float[]{dp(6), dp(6)}, 0));
            track.setColor(0x26FFFFFF);
            track.setStrokeWidth(dp(6));
            track.setStrokeCap(Paint.Cap.ROUND);
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeWidth(dp(4));
            line.setColor(active ? BLUE_LIGHT : 0x99FFFFFF);
            line.setStrokeCap(Paint.Cap.ROUND);
            fill.setStyle(Paint.Style.FILL);
            knob.setColor(WHITE);
            ring.setStyle(Paint.Style.STROKE);
            ring.setStrokeWidth(dp(4));
            ring.setColor(active ? BLUE : 0x80FFFFFF);
            label.setColor(0xD9FFFFFF);
            label.setTextSize(dp(18));
            label.setTextAlign(Paint.Align.CENTER);
            label.setTypeface(Ui.REGULAR);
            value.setColor(WHITE);
            value.setTextSize(dp(22));
            value.setTextAlign(Paint.Align.CENTER);
            value.setTypeface(Ui.MEDIUM);
            setAlpha(active ? 1f : 0.7f);
        }

        private float dp(float v) { return v * getResources().getDisplayMetrics().density; }

        private float left() { return dp(70); }
        private float right() { return getWidth() - dp(40); }
        private float top() { return dp(44); }
        private float bottom() { return getHeight() - dp(46); }

        private float xOf(int i) { return left() + (right() - left()) * i / (values.length - 1f); }
        private float yOf(float v) { return top() + (bottom() - top()) * (range - v) / (2f * range); }

        @Override
        protected void onDraw(Canvas cv) {
            float l = left(), r = right(), t = top(), b = bottom(), mid = yOf(0);
            // righe di riferimento: massimo, zero, minimo
            label.setTextAlign(Paint.Align.RIGHT);
            for (int v : new int[]{range, 0, -range}) {
                float y = yOf(v);
                cv.drawLine(l - dp(14), y, r + dp(14), y, grid);
                cv.drawText(v > 0 ? "+" + v : String.valueOf(v), l - dp(26), y + dp(6), label);
            }
            label.setTextAlign(Paint.Align.CENTER);
            // binari dei cursori
            for (int i = 0; i < values.length; i++) cv.drawLine(xOf(i), t, xOf(i), b, track);
            // curva morbida tra i punti (tratti di Bézier con le maniglie a metà strada)
            curve.reset();
            curve.moveTo(xOf(0), yOf(values[0]));
            for (int i = 1; i < values.length; i++) {
                float x0 = xOf(i - 1), x1 = xOf(i), mx = (x0 + x1) / 2f;
                curve.cubicTo(mx, yOf(values[i - 1]), mx, yOf(values[i]), x1, yOf(values[i]));
            }
            area.reset();
            area.addPath(curve);
            area.lineTo(xOf(values.length - 1), mid);
            area.lineTo(xOf(0), mid);
            area.close();
            fill.setShader(new LinearGradient(0, t, 0, b, new int[]{active ? 0x661F6BFF : 0x33FFFFFF, 0x0A1F6BFF,
                    active ? 0x661F6BFF : 0x33FFFFFF}, new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
            cv.drawPath(area, fill);
            cv.drawPath(curve, line);
            // pallini, valore sopra e frequenza sotto
            for (int i = 0; i < values.length; i++) {
                float x = xOf(i), y = yOf(values[i]);
                float rad = dp(i == dragging ? 17 : 14);
                cv.drawCircle(x, y, rad, knob);
                cv.drawCircle(x, y, rad, ring);
                int v = values[i];
                cv.drawText(v > 0 ? "+" + v : String.valueOf(v), x, t - dp(16), value);
                cv.drawText(HZ[i], x, b + dp(36), label);
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (!isEnabled()) return false;   // Spento e Auto: curva piatta, non si regola (come nell'app MG)
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN: {
                    // banda più vicina al dito
                    float step = (right() - left()) / (values.length - 1f);
                    int i = Math.round((e.getX() - left()) / step);
                    if (i < 0 || i >= values.length) return false;
                    dragging = i;
                    moved = false;
                    getParent().requestDisallowInterceptTouchEvent(true);   // la pagina non scorre mentre si trascina
                    setTo(e.getY());
                    return true;
                }
                case MotionEvent.ACTION_MOVE:
                    if (dragging >= 0) setTo(e.getY());
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (dragging >= 0) {
                        dragging = -1;
                        invalidate();
                        if (moved && e.getActionMasked() == MotionEvent.ACTION_UP && listener != null) listener.changed(values.clone());
                    }
                    return true;
                default:
                    return super.onTouchEvent(e);
            }
        }

        private void setTo(float y) {
            float v = range - (y - top()) / (bottom() - top()) * 2f * range;
            int n = Math.max(-range, Math.min(range, Math.round(v)));
            if (n != values[dragging]) {
                values[dragging] = n;
                moved = true;
            }
            invalidate();
        }
    }

    /** Riceve il valore di un cursore quando il dito si alza. */
    public interface OnValue {
        void changed(int value);
    }

    /** Cursore verticale (bassi, medi, alti): valore sopra, nome sotto, barra blu dallo zero al pallino. */
    public static final class VSlider extends View {
        private final String name;
        private final int range;
        private final OnValue listener;
        private final boolean enabled;
        private int value;
        private boolean dragging, moved;
        private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), bar = new Paint(Paint.ANTI_ALIAS_FLAG),
                zero = new Paint(Paint.ANTI_ALIAS_FLAG), knob = new Paint(Paint.ANTI_ALIAS_FLAG),
                ring = new Paint(Paint.ANTI_ALIAS_FLAG), label = new Paint(Paint.ANTI_ALIAS_FLAG),
                big = new Paint(Paint.ANTI_ALIAS_FLAG);

        /** enabled false = valore non letto: si vede «–» e non si tocca */
        public VSlider(Context c, String name, int value, int range, boolean enabled, OnValue l) {
            super(c);
            this.name = name;
            this.value = enabled ? value : 0;
            this.range = Math.max(1, range);
            this.enabled = enabled;
            listener = l;
            track.setColor(0x24FFFFFF);
            track.setStrokeWidth(dp(10));
            track.setStrokeCap(Paint.Cap.ROUND);
            bar.setColor(BLUE);
            bar.setStrokeWidth(dp(10));
            bar.setStrokeCap(Paint.Cap.ROUND);
            zero.setColor(0x73FFFFFF);
            zero.setStrokeWidth(dp(2));
            knob.setColor(WHITE);
            ring.setStyle(Paint.Style.STROKE);
            ring.setStrokeWidth(dp(5));
            ring.setColor(BLUE);
            label.setColor(0xD9FFFFFF);
            label.setTextSize(dp(19));
            label.setTextAlign(Paint.Align.CENTER);
            label.setTypeface(Ui.REGULAR);
            big.setColor(WHITE);
            big.setTextSize(dp(24));
            big.setTextAlign(Paint.Align.CENTER);
            big.setTypeface(Ui.MEDIUM);
            setAlpha(enabled ? 1f : 0.45f);
        }

        private float dp(float v) { return v * getResources().getDisplayMetrics().density; }
        private float top() { return dp(52); }
        private float bottom() { return getHeight() - dp(50); }
        private float yOf(float v) { return top() + (bottom() - top()) * (range - v) / (2f * range); }

        @Override
        protected void onDraw(Canvas cv) {
            float x = getWidth() / 2f, y0 = yOf(0), y = yOf(value);
            cv.drawLine(x, top(), x, bottom(), track);
            cv.drawLine(x - dp(18), y0, x + dp(18), y0, zero);
            if (value != 0) cv.drawLine(x, y0, x, y, bar);
            float r = dp(dragging ? 20 : 17);
            cv.drawCircle(x, y, r, knob);
            cv.drawCircle(x, y, r, ring);
            cv.drawText(enabled ? (value > 0 ? "+" + value : String.valueOf(value)) : "–", x, top() - dp(20), big);
            cv.drawText(name, x, bottom() + dp(40), label);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (!enabled) return false;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    dragging = true;
                    moved = false;
                    getParent().requestDisallowInterceptTouchEvent(true);
                    setTo(e.getY());
                    return true;
                case MotionEvent.ACTION_MOVE:
                    setTo(e.getY());
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    dragging = false;
                    invalidate();
                    if (moved && e.getActionMasked() == MotionEvent.ACTION_UP && listener != null) listener.changed(value);
                    return true;
                default:
                    return super.onTouchEvent(e);
            }
        }

        private void setTo(float y) {
            int n = Math.max(-range, Math.min(range, Math.round(range - (y - top()) / (bottom() - top()) * 2f * range)));
            if (n != value) {
                value = n;
                moved = true;
            }
            invalidate();
        }
    }

    /**
     * Cursore orizzontale per i volumi (Impostazioni › Audio › Volumi): barra blu dal minimo al pallino, valore a destra.
     * Si trascina; a dito alzato parte un solo comando.
     */
    public static final class HSlider extends View {
        private final int min, max;
        private final boolean enabled;
        private final OnValue listener;
        private int value;
        private boolean dragging, moved;
        private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), bar = new Paint(Paint.ANTI_ALIAS_FLAG),
                knob = new Paint(Paint.ANTI_ALIAS_FLAG), ring = new Paint(Paint.ANTI_ALIAS_FLAG),
                big = new Paint(Paint.ANTI_ALIAS_FLAG);

        public HSlider(Context c, int value, int min, int max, boolean enabled, OnValue l) {
            super(c);
            this.min = min;
            this.max = Math.max(min + 1, max);
            this.enabled = enabled;
            this.value = enabled ? Math.max(min, Math.min(this.max, value)) : min;
            listener = l;
            track.setColor(0x24FFFFFF);
            track.setStrokeWidth(dp(10));
            track.setStrokeCap(Paint.Cap.ROUND);
            bar.setColor(BLUE);
            bar.setStrokeWidth(dp(10));
            bar.setStrokeCap(Paint.Cap.ROUND);
            knob.setColor(WHITE);
            ring.setStyle(Paint.Style.STROKE);
            ring.setStrokeWidth(dp(5));
            ring.setColor(BLUE);
            big.setColor(WHITE);
            big.setTextSize(dp(25));
            big.setTextAlign(Paint.Align.RIGHT);
            big.setTypeface(Ui.MEDIUM);
            setAlpha(enabled ? 1f : 0.45f);
        }

        private float dp(float v) { return v * getResources().getDisplayMetrics().density; }
        private float left() { return dp(22); }
        private float right() { return getWidth() - dp(78); }
        private float xOf(int v) { return left() + (right() - left()) * (v - min) / (float) (max - min); }

        @Override
        protected void onDraw(Canvas cv) {
            float y = getHeight() / 2f, x = xOf(value);
            cv.drawLine(left(), y, right(), y, track);
            if (value > min) cv.drawLine(left(), y, x, y, bar);
            float r = dp(dragging ? 20 : 17);
            cv.drawCircle(x, y, r, knob);
            cv.drawCircle(x, y, r, ring);
            cv.drawText(enabled ? String.valueOf(value) : "–", getWidth(), y + dp(9), big);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (!enabled) return false;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    dragging = true;
                    moved = false;
                    getParent().requestDisallowInterceptTouchEvent(true);
                    setTo(e.getX());
                    return true;
                case MotionEvent.ACTION_MOVE:
                    setTo(e.getX());
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    dragging = false;
                    invalidate();
                    if (moved && e.getActionMasked() == MotionEvent.ACTION_UP && listener != null) listener.changed(value);
                    return true;
                default:
                    return super.onTouchEvent(e);
            }
        }

        private void setTo(float x) {
            int n = Math.round(min + (x - left()) / (right() - left()) * (max - min));
            n = Math.max(min, Math.min(max, n));
            if (n != value) {
                value = n;
                moved = true;
            }
            invalidate();
        }
    }

    /** Riceve il punto del bilanciamento quando il dito si alza (valori interi, 0 = centro). */
    public interface OnField {
        void changed(int balance, int fader);
    }

    /**
     * Foto vera dell'MG4 dall'alto (la stessa di Rivela Clima, già girata col muso in alto: 540×951) con la zona del
     * suono 3D, oppure, con {@link #pad}, il punto del bilanciamento da trascinare sull'abitacolo ingrandito.
     * Modi del 3D: 0 spento, 1 tutti, 2 guidatore, 3 davanti, 4 dietro.
     */
    public static final class CarPhoto extends View {
        private static final float IMG_W = 540, IMG_H = 951, CABIN_X = 270, CABIN_Y = 560;
        /** centri dei sedili nella foto girata: guida e passeggero (guida a sinistra), dietro sinistra e destra */
        private static final float FRONT_Y = 481, REAR_Y = 661, LEFT_X = 200, RIGHT_X = 340;
        private static android.graphics.Bitmap photo;

        private final int mode;
        private final boolean rhd;
        private final float zoom;
        private OnField pad;
        private String leftLabel = "", rightLabel = "";
        private int range = 7;
        private float bal, fad;
        private boolean dragging;
        private final Paint img = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG),
                glow = new Paint(Paint.ANTI_ALIAS_FLAG), wave = new Paint(Paint.ANTI_ALIAS_FLAG),
                seat = new Paint(Paint.ANTI_ALIAS_FLAG), fade = new Paint(Paint.ANTI_ALIAS_FLAG),
                knob = new Paint(Paint.ANTI_ALIAS_FLAG), ring = new Paint(Paint.ANTI_ALIAS_FLAG),
                guide = new Paint(Paint.ANTI_ALIAS_FLAG), side = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final android.graphics.Matrix m = new android.graphics.Matrix();

        public CarPhoto(Context c, int mode, boolean rhd, float zoom) {
            super(c);
            this.mode = mode;
            this.rhd = rhd;
            this.zoom = zoom;
            if (photo == null) {
                try {
                    photo = android.graphics.BitmapFactory.decodeResource(c.getResources(), com.mg4.launcher.R.drawable.audio_mg4_alto);
                } catch (RuntimeException | OutOfMemoryError e) {
                    com.mg4.launcher.svc.Diag.put("audio.errore", "foto dell'auto: " + e);
                }
            }
            wave.setStyle(Paint.Style.STROKE);
            wave.setStrokeWidth(dp(3));
            wave.setStrokeCap(Paint.Cap.ROUND);
            seat.setStyle(Paint.Style.STROKE);
            seat.setStrokeWidth(dp(3));
            seat.setColor(BLUE_LIGHT);
            fade.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN));
            knob.setColor(WHITE);
            ring.setStyle(Paint.Style.STROKE);
            ring.setStrokeWidth(dp(5));
            ring.setColor(BLUE);
            guide.setColor(0x8CFFFFFF);
            guide.setStrokeWidth(dp(1.5f));
            guide.setPathEffect(new DashPathEffect(new float[]{dp(5), dp(6)}, 0));
        }

        /** Trasforma la vista nel tappetino del bilanciamento. */
        /** scritte ai lati del tappetino, girate in verticale */
        public CarPhoto sides(String left, String right) {
            leftLabel = left;
            rightLabel = right;
            return this;
        }

        public CarPhoto pad(int balance, int fader, int range, OnField l) {
            this.range = Math.max(1, range);
            bal = balance;
            fad = fader;
            pad = l;
            return this;
        }

        private float dp(float v) { return v * getResources().getDisplayMetrics().density; }

        private float scale() { return Math.min(getWidth() / IMG_W, getHeight() / IMG_H) * zoom; }
        private float ox() { return zoom > 1f ? getWidth() / 2f - CABIN_X * scale() : (getWidth() - IMG_W * scale()) / 2f; }
        private float oy() { return zoom > 1f ? getHeight() / 2f - CABIN_Y * scale() : (getHeight() - IMG_H * scale()) / 2f; }
        private float px(float x) { return ox() + x * scale(); }
        private float py(float y) { return oy() + y * scale(); }

        @Override
        protected void onDraw(Canvas cv) {
            float s = scale(), w = getWidth(), h = getHeight();
            if (photo != null) {
                int layer = cv.saveLayer(0, 0, w, h, null);
                m.setScale(s, s);
                m.postTranslate(ox(), oy());
                cv.drawBitmap(photo, m, img);
                if (zoom > 1f) {   // ingrandita: bordi in alto e in basso sfumati
                    fade.setShader(new LinearGradient(0, 0, 0, h, new int[]{0, 0xFF000000, 0xFF000000, 0},
                            new float[]{0f, 0.12f, 0.88f, 1f}, Shader.TileMode.CLAMP));
                    cv.drawRect(0, 0, w, h, fade);
                }
                cv.restoreToCount(layer);
            }
            if (!leftLabel.isEmpty()) {
                side.setColor(0xD9FFFFFF);
                side.setTextSize(dp(17));
                side.setTypeface(Ui.MEDIUM);
                side.setTextAlign(Paint.Align.CENTER);
                side.setLetterSpacing(0.08f);
                cv.save();
                cv.rotate(-90, dp(16), h / 2f);
                cv.drawText(leftLabel, dp(16), h / 2f + dp(6), side);
                cv.restore();
                cv.save();
                cv.rotate(90, w - dp(16), h / 2f);
                cv.drawText(rightLabel, w - dp(16), h / 2f + dp(6), side);
                cv.restore();
            }
            if (pad != null) {
                drawPad(cv);
                return;
            }
            if (mode <= 0) return;
            float driverX = rhd ? RIGHT_X : LEFT_X, gx, gy, gr;
            switch (mode) {
                case 2: gx = driverX; gy = FRONT_Y - 10; gr = 190; break;
                case 3: gx = CABIN_X; gy = FRONT_Y; gr = 240; break;
                case 4: gx = CABIN_X; gy = REAR_Y; gr = 240; break;
                default: gx = CABIN_X; gy = CABIN_Y; gr = 330; break;
            }
            float cx = px(gx), cy = py(gy), rad = gr * s;
            glow.setShader(new RadialGradient(cx, cy, rad, new int[]{0xD93D7BFF, 0x591F6BFF, 0x001F6BFF},
                    new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
            cv.drawCircle(cx, cy, rad, glow);
            for (int k = 1; k <= 3; k++) {
                wave.setColor(((0xE6 - k * 0x33) << 24) | 0x9CC2FF);
                float rr = rad * (0.3f + k * 0.2f);
                r.set(cx - rr, cy - rr, cx + rr, cy + rr);
                cv.drawArc(r, 205, 130, false, wave);
                cv.drawArc(r, 25, 130, false, wave);
            }
            float[][] seats = {{LEFT_X, FRONT_Y}, {RIGHT_X, FRONT_Y}, {LEFT_X, REAR_Y}, {RIGHT_X, REAR_Y}};
            for (int i = 0; i < 4; i++) {
                boolean on = mode == 1 || (mode == 2 && i < 2 && seats[i][0] == driverX)
                        || (mode == 3 && i < 2) || (mode == 4 && i >= 2);
                if (!on) continue;
                float sx = px(seats[i][0]), sy = py(seats[i][1]);
                r.set(sx - 48 * s, sy - 62 * s, sx + 48 * s, sy + 62 * s);
                cv.drawRoundRect(r, 20 * s, 20 * s, seat);
            }
        }

        // bilanciamento: destra = valori positivi, davanti = valori positivi (da verificare in auto col log)
        private float padX() { return px(CABIN_X + bal / range * 120f); }
        private float padY() { return py(CABIN_Y - fad / range * 170f); }

        private void drawPad(Canvas cv) {
            float x = padX(), y = padY();
            cv.drawLine(px(CABIN_X - 150), y, px(CABIN_X + 150), y, guide);
            cv.drawLine(x, py(CABIN_Y - 230), x, py(CABIN_Y + 230), guide);
            glow.setShader(new RadialGradient(x, y, dp(44), new int[]{0xD93D7BFF, 0x001F6BFF}, null, Shader.TileMode.CLAMP));
            cv.drawCircle(x, y, dp(44), glow);
            float rr = dp(dragging ? 22 : 18);
            cv.drawCircle(x, y, rr, knob);
            cv.drawCircle(x, y, rr, ring);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (pad == null) return false;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    dragging = true;
                    getParent().requestDisallowInterceptTouchEvent(true);
                    moveTo(e.getX(), e.getY());
                    return true;
                case MotionEvent.ACTION_MOVE:
                    moveTo(e.getX(), e.getY());
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    dragging = false;
                    bal = Math.round(bal);
                    fad = Math.round(fad);
                    invalidate();
                    if (e.getActionMasked() == MotionEvent.ACTION_UP) pad.changed((int) bal, (int) fad);
                    return true;
                default:
                    return super.onTouchEvent(e);
            }
        }

        private void moveTo(float x, float y) {
            float s = scale();
            bal = Math.max(-range, Math.min(range, ((x - ox()) / s - CABIN_X) / 120f * range));
            fad = Math.max(-range, Math.min(range, (CABIN_Y - (y - oy()) / s) / 170f * range));
            invalidate();
        }
    }

    /** Tre barrette crescenti (livelli del volume secondo la velocità): le prime {@code on} sono piene. */
    public static final class Bars extends View {
        private final int on;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();

        public Bars(Context c, int on) {
            super(c);
            this.on = on;
        }

        @Override
        protected void onDraw(Canvas cv) {
            float d = getResources().getDisplayMetrics().density, bw = 7 * d, gap = 4 * d;
            float x = (getWidth() - (3 * bw + 2 * gap)) / 2f, b = getHeight();
            for (int i = 0; i < 3; i++) {
                float bh = (8 + i * 6) * d;
                p.setColor(i < on ? WHITE : 0x59FFFFFF);
                r.set(x, b - bh, x + bw, b);
                cv.drawRoundRect(r, 3 * d, 3 * d, p);
                x += bw + gap;
            }
        }
    }
}

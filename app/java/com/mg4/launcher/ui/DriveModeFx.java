package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;

import java.util.Random;

/**
 * Animazioni della modalità di guida intorno all'auto 2D (scheda Guida di Veicolo).
 * Due strati: {@link #back} sotto l'auto (alone, scia, anello, linee, foglie e fiocchi lontani) e {@link #front} sopra
 * (foglie e fiocchi vicini). Tutto in coordinate della cornice "home" (1600 × 800) passate da Car3DView.frameToView,
 * così gli effetti restano attaccati all'auto qualunque sia la misura della scheda.
 * Eco: alone verde che respira, foglie che salgono e scia d'energia. Normale: alone blu e anello che si allarga.
 * Sport: linee di velocità, alone rosso che pulsa, al cambio uno scatto in avanti e due lampi dei fari.
 * Neve: alone ghiaccio e fiocchi su due piani. Si ferma da sola quando la scheda non si vede.
 */
final class DriveModeFx {
    static final int NONE = 0, ECO = 1, NORMAL = 2, SPORT = 3, SNOW = 4;

    private static final int[] COLOR = {0, 0xFF3DDC97, 0xFF4DA3FF, 0xFFFF3B30, 0xFFC8E6FF};
    /** centro dell'alone a terra e direzione davanti → dietro dell'auto, nella cornice home */
    private static final float CX = 781, CY = 563, ANG = -8f;
    private static final float DX = (float) Math.cos(Math.toRadians(ANG)), DY = (float) Math.sin(Math.toRadians(ANG));
    private static final int[] LEAF = {0xFF3DDC97, 0xFF78D65A, 0xFF22AA6E};

    final View back, front;
    private final Car3DView car;
    private int mode = NONE;
    private long t0, change = -1;
    private boolean running;
    private final float[] p = new float[2];
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path leaf = new Path();
    private final RectF oval = new RectF();
    private final float[][] eco = new float[22][3], speed = new float[26][4], snow = new float[95][3];

    DriveModeFx(Context c, Car3DView car) {
        this.car = car;
        back = new Layer(c, false);
        front = new Layer(c, true);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        // foglia: due archi da -1 a 1 (larga 0,9), venatura disegnata a parte
        leaf.moveTo(-1f, 0f);
        leaf.quadTo(0f, -0.9f, 1f, 0f);
        leaf.quadTo(0f, 0.9f, -1f, 0f);
        leaf.close();
        Random r = new Random(3);
        for (float[] e : eco) { e[0] = -480 + 960 * r.nextFloat(); e[1] = r.nextFloat(); e[2] = 0.6f + 0.6f * r.nextFloat(); }
        for (float[] e : speed) { e[0] = -100 + 145 * r.nextFloat(); e[1] = r.nextFloat(); e[2] = 130 + 230 * r.nextFloat(); e[3] = 1.5f + 1.7f * r.nextFloat(); }
        for (float[] e : snow) { e[0] = r.nextFloat(); e[1] = r.nextFloat(); e[2] = 0.5f + 1.1f * r.nextFloat(); }
        t0 = SystemClock.uptimeMillis();
    }

    /** modalità letta dall'auto; il primo valore non anima il cambio (niente scatto all'apertura della scheda) */
    void setMode(int m) {
        if (m == mode) return;
        if (mode != NONE && m != NONE) change = SystemClock.uptimeMillis();
        mode = m;
        tick();
    }

    void setRunning(boolean r) {
        if (r == running) return;
        running = r;
        if (!r) {
            car.setTranslationX(0);
            car.setTranslationY(0);
            car.setFxLights(0);
        }
        tick();
    }

    private void tick() {
        back.invalidate();
        front.invalidate();
    }

    private float now() { return (SystemClock.uptimeMillis() - t0) / 1000f; }

    private float since() { return change < 0 ? 99f : (SystemClock.uptimeMillis() - change) / 1000f; }

    /** punto della cornice (+ spostamento lungo l'auto e in verticale, in px della cornice) → vista */
    private boolean at(float along, float side, float up) {
        float fx = CX + along * DX - side * DY, fy = CY + along * DY + side * DX - up;
        return car.frameToView(fx, fy, p);
    }

    private static int alpha(int col, float a) {
        int al = Math.max(0, Math.min(255, Math.round(255 * a)));
        return (col & 0x00FFFFFF) | (al << 24);
    }

    // gradiente dell'alone: uno per colore, creato una volta (prima: uno nuovo a ogni fotogramma); l'intensità che
    // cambia (respiro, battito) si dà con la trasparenza del pennello
    private final android.util.SparseArray<RadialGradient> glowShader = new android.util.SparseArray<>();

    /** alone ellittico sfumato sotto l'auto */
    private void glow(Canvas c, float s, int col, float a, float rx, float ry) {
        if (!at(0, 0, 0)) return;
        RadialGradient g = glowShader.get(col);
        if (g == null) {
            g = new RadialGradient(0, 0, 1f, new int[]{alpha(col, 1f), alpha(col, 0.55f), alpha(col, 0)},
                    new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
            glowShader.put(col, g);
        }
        fill.setShader(g);
        fill.setAlpha(Math.max(0, Math.min(255, Math.round(255 * a))));
        c.save();
        c.translate(p[0], p[1]);
        c.rotate(ANG);
        c.scale(rx * s, ry * s);
        c.drawCircle(0, 0, 1f, fill);
        c.restore();
        fill.setShader(null);
        fill.setAlpha(255);
    }

    private void drawLeaf(Canvas c, float x, float y, float r, float rot, int col, float a) {
        c.save();
        c.translate(x, y);
        c.rotate(rot);
        c.scale(r, r);
        fill.setColor(alpha(col, 0.9f * a));
        c.drawPath(leaf, fill);
        c.restore();
        double k = Math.toRadians(rot);
        float cx = (float) Math.cos(k), sy = (float) Math.sin(k);
        line.setStrokeWidth(1.2f);
        line.setColor(alpha(0xFF0F462D, 0.8f * a));
        c.drawLine(x - 1.25f * r * cx, y - 1.25f * r * sy, x + 0.9f * r * cx, y + 0.9f * r * sy, line);
    }

    private void drawFlake(Canvas c, float x, float y, float r, float a) {
        int col = alpha(0xFFEBF5FF, a);
        if (r < 3.5f) {
            fill.setColor(col);
            c.drawCircle(x, y, r, fill);
            return;
        }
        line.setColor(col);
        line.setStrokeWidth(Math.max(1.5f, r * 0.28f));
        for (int k = 0; k < 3; k++) {
            double g = Math.toRadians(k * 60 + 20);
            float dx = (float) (r * Math.cos(g)), dy = (float) (r * Math.sin(g));
            c.drawLine(x - dx, y - dy, x + dx, y + dy, line);
        }
    }

    private void paint(Canvas c, boolean top, int w, int h) {
        if (mode == NONE || !car.frameToView(0, 0, p)) return;
        float s = car.viewScale();
        float t = now(), dt = since();
        int col = COLOR[mode];
        switch (mode) {
            case ECO: {
                if (!top) {
                    float b = 0.5f - 0.5f * (float) Math.cos(2 * Math.PI * t / 4);
                    glow(c, s, col, 0.18f + 0.22f * b, 520, 87);
                    // scia d'energia: tre gocce che scorrono sotto l'auto dal retro verso davanti
                    for (int k = 0; k < 3; k++) {
                        float v = (t / 3f + k / 3f) % 1f;
                        if (!at(480 - 960 * v, 0, 0)) continue;
                        fill.setColor(alpha(col, 0.45f * (float) Math.sin(Math.PI * v)));
                        c.save();
                        c.translate(p[0], p[1]);
                        c.rotate(ANG);
                        oval.set(-66 * s, -11 * s, 66 * s, 11 * s);
                        c.drawOval(oval, fill);
                        c.restore();
                    }
                }
                for (int k = 0; k < eco.length; k++) {
                    if ((k % 2 == 0) != top) continue;      // metà davanti all'auto, metà dietro
                    float[] e = eco[k];
                    float u = (e[1] + t * 0.2f * e[2]) % 1f;
                    if (!at(e[0] + u * 175, 0, -44 + u * 420)) continue;
                    float x = p[0] + 20 * s * (float) Math.sin(2 * Math.PI * (u * 1.5f + e[1]));
                    float rot = 40 * (float) Math.sin(2 * Math.PI * (u + e[1])) + k * 37 + u * 120;
                    drawLeaf(c, x, p[1], (14 + 8 * e[2]) * s, rot, LEAF[k % 3], (float) Math.sin(Math.PI * u));
                }
                break;
            }
            case NORMAL: {
                if (top) break;
                glow(c, s, col, 0.3f, 500, 78);
                if (!at(0, 0, 0)) break;
                line.setStrokeWidth(3f);
                for (int k = 0; k < 2; k++) {
                    float u = (t / 2.5f + k * 0.5f) % 1f;
                    line.setColor(alpha(col, 0.82f * (1 - u)));
                    float rx = (480 + 290 * u) * s, ry = (72 + 50 * u) * s;
                    c.save();
                    c.translate(p[0], p[1]);
                    c.rotate(ANG);
                    oval.set(-rx, -ry, rx, ry);
                    c.drawOval(oval, line);
                    c.restore();
                }
                break;
            }
            case SPORT: {
                if (top) break;
                float b = (float) Math.pow(Math.max(0, Math.sin(2 * Math.PI * t * 1.5)), 3);
                glow(c, s, col, 0.3f + 0.25f * b, 530, 89);
                line.setStrokeWidth(3f);
                for (float[] e : speed) {
                    float u = (e[1] + t * e[3]) % 1f;
                    float along = -780 + 1890 * u;
                    if (!at(along, e[0] * 2.4f, 67)) continue;
                    float x = p[0], y = p[1];
                    line.setColor(alpha(col, 0.9f * (float) Math.sin(Math.PI * u)));
                    c.drawLine(x, y, x - e[2] * s * DX, y - e[2] * s * DY, line);
                }
                break;
            }
            case SNOW: {
                if (!top) {
                    float b = 0.5f - 0.5f * (float) Math.cos(2 * Math.PI * t / 5);
                    glow(c, s, col, 0.22f + 0.1f * b, 520, 89);
                }
                for (float[] e : snow) {
                    boolean near = e[2] > 1.2f;
                    if (near != top) continue;
                    float u = (e[1] + t * (near ? 0.16f : 0.12f) * e[2]) % 1f;
                    float x = e[0] * w + (near ? 20 : 14) * s * (float) Math.sin(2 * Math.PI * (u * (near ? 1.5f : 2f) + e[1]));
                    float y = u * h;
                    if (near) drawFlake(c, x, y, (3 + 4 * (e[2] - 1.2f)) * s * 1.1f, 0.86f);
                    else drawFlake(c, x, y, (1.5f + 2.5f * e[2]) * s * 1.1f, 0.67f * Math.min(1f, e[2]));
                }
                break;
            }
        }
        // cambio verso Sport: scatto in avanti dell'auto (0,5 s) e due lampi dei fari
        if (!top) {
            float kick = mode == SPORT && dt < 0.5f ? (float) Math.sin(Math.PI * dt / 0.5f) * 15 * s : 0;
            car.setTranslationX(-kick * DX);
            car.setTranslationY(-kick * DY);
            car.setFxLights(mode == SPORT && (dt < 0.15f || (dt > 0.3f && dt < 0.45f)) ? 1 : 0);
        }
    }

    private final class Layer extends View {
        private final boolean top;

        Layer(Context c, boolean top) {
            super(c);
            this.top = top;
            setWillNotDraw(false);
        }

        @Override
        protected void onDraw(Canvas c) {
            if (!running || mode == NONE) return;
            paint(c, top, getWidth(), getHeight());
            if (isShown()) postInvalidateDelayed(33);   // circa 30 immagini al secondo, solo mentre si vede
        }
    }
}

package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/** 1.0.1.110: icona del meteo disegnata (sole, luna, nuvole, pioggia, neve, temporale, nebbia) dal codice WMO. */
public final class WeatherIcon extends View {
    private int code;
    private boolean day = true;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();

    public WeatherIcon(Context c) {
        super(c);
    }

    public void set(int code, boolean day) {
        this.code = code;
        this.day = day;
        invalidate();
    }

    private static final int SUN = 0xFFFFC53D, MOON = 0xFFE8EAF2, CLOUD = 0xFFF2F4F8, CLOUD_DARK = 0xFFAEB6C4,
            RAIN = 0xFF4FA3FF, SNOW = 0xFFFFFFFF, BOLT = 0xFFFFD43B;

    @Override
    protected void onDraw(Canvas c) {
        float s = Math.min(getWidth(), getHeight());
        c.save();
        c.translate((getWidth() - s) / 2f, (getHeight() - s) / 2f);
        c.scale(s / 100f, s / 100f);
        int k = code;
        boolean clear = k == 0 || k == 1, partly = k == 2, overcast = k == 3, fog = k == 45 || k == 48;
        boolean drizzle = k >= 51 && k <= 57, rain = (k >= 61 && k <= 67) || (k >= 80 && k <= 82);
        boolean snow = (k >= 71 && k <= 77) || k == 85 || k == 86, storm = k >= 95;
        if (clear) {
            body(c, 50, 50, 1f);
            if (k == 1) cloud(c, 58, 66, 0.55f, CLOUD);
        } else if (partly) {
            body(c, 38, 38, 0.78f);
            cloud(c, 56, 62, 0.85f, CLOUD);
        } else if (overcast) {
            cloud(c, 40, 44, 0.7f, CLOUD_DARK);
            cloud(c, 54, 58, 0.95f, CLOUD);
        } else if (fog) {
            cloud(c, 50, 42, 0.85f, CLOUD_DARK);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeWidth(5);
            p.setColor(CLOUD);
            for (int i = 0; i < 3; i++) c.drawLine(20 + i * 6, 70 + i * 10, 80 - i * 4, 70 + i * 10, p);
        } else {
            cloud(c, 50, 44, 0.95f, storm ? CLOUD_DARK : CLOUD);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            if (rain || drizzle) {
                p.setColor(RAIN);
                p.setStrokeWidth(drizzle ? 4 : 5.5f);
                int n = drizzle ? 3 : 4;
                for (int i = 0; i < n; i++) {
                    float x = 30 + i * (40f / (n - 1));
                    c.drawLine(x + 4, 70, x - 2, drizzle ? 80 : 88, p);
                }
            }
            if (snow) {
                p.setStyle(Paint.Style.FILL);
                p.setColor(SNOW);
                for (int i = 0; i < 4; i++) c.drawCircle(30 + i * 13.3f, 76 + (i % 2) * 9, 4.2f, p);
            }
            if (storm) {
                p.setStyle(Paint.Style.FILL);
                p.setColor(BOLT);
                path.reset();
                path.setFillType(Path.FillType.WINDING);
                path.moveTo(54, 60); path.lineTo(40, 82); path.lineTo(50, 82); path.lineTo(44, 98);
                path.lineTo(64, 74); path.lineTo(53, 74); path.lineTo(60, 60); path.close();
                c.drawPath(path, p);
            }
        }
        c.restore();
    }

    /** sole (giorno) o luna (notte) */
    private void body(Canvas c, float cx, float cy, float k) {
        p.setStyle(Paint.Style.FILL);
        if (day) {
            p.setColor(SUN);
            c.drawCircle(cx, cy, 17 * k, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeWidth(5 * k);
            for (int i = 0; i < 8; i++) {
                double a = Math.PI / 4 * i;
                float r1 = 25 * k, r2 = 33 * k;
                c.drawLine(cx + (float) Math.cos(a) * r1, cy + (float) Math.sin(a) * r1, cx + (float) Math.cos(a) * r2, cy + (float) Math.sin(a) * r2, p);
            }
        } else {
            p.setColor(MOON);
            path.reset();
            path.setFillType(Path.FillType.WINDING);
            path.addCircle(cx, cy, 22 * k, Path.Direction.CW);
            Path cut = new Path();
            cut.addCircle(cx + 11 * k, cy - 8 * k, 19 * k, Path.Direction.CW);
            path.op(cut, Path.Op.DIFFERENCE);
            c.drawPath(path, p);
        }
    }

    /** nuvola centrata in (cx, cy) */
    private void cloud(Canvas c, float cx, float cy, float k, int col) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(col);
        path.reset();
        // 1.0.1.132: reset() non cambia la regola di riempimento: dopo la luna (path.op) restava EVEN_ODD e dove i cerchi
        // della nuvola si sovrappongono uscivano dei buchi a scacchi (icona della notte nuvolosa)
        path.setFillType(Path.FillType.WINDING);
        path.addCircle(cx - 14 * k, cy + 4 * k, 13 * k, Path.Direction.CW);
        path.addCircle(cx + 2 * k, cy - 6 * k, 18 * k, Path.Direction.CW);
        path.addCircle(cx + 18 * k, cy + 4 * k, 13 * k, Path.Direction.CW);
        path.addRoundRect(new RectF(cx - 27 * k, cy + 2 * k, cx + 31 * k, cy + 17 * k), 8 * k, 8 * k, Path.Direction.CW);
        c.drawPath(path, p);
    }
}

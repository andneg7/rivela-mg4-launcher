package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

import java.util.HashMap;
import java.util.Map;

/**
 * 1.0.1.102: icone della pagina App in stile proprio (ispirato a One UI): tessera a superellisse ("squircle")
 * con sfumatura del colore dell'app, riflesso chiaro in alto e simbolo bianco. Ogni app dell'auto ha il suo
 * colore; per le app installate il colore si ricava dall'icona originale (vedi IconStyler.accent).
 * I colori sono nostri: niente colori o forme dei marchi (le app video hanno tutte lo stesso viola).
 */
public final class AppIcon {
    private AppIcon() { }

    private static final Map<String, int[]> COLORS = new HashMap<>();

    private static void c(String icon, int base, int light) {
        COLORS.put(icon, new int[]{base, light});
    }

    static {
        c("car", 0xFF3E7BFA, 0xFF6FA0FF);
        c("battery_health", 0xFF2E9E6A, 0xFF5CD49A);   // 1.0.1.125: Batteria (Energia › Batteria)
        c("fan", 0xFF10A9CF, 0xFF4FD3F0);
        c("bolt", 0xFF18B46B, 0xFF5BE09A);
        c("chart", 0xFF0E9F8E, 0xFF43D2BF);
        c("phone", 0xFF22A84A, 0xFF5CD67E);
        c("radio", 0xFFF2762E, 0xFFFFA766);
        c("music", 0xFFEE3F6E, 0xFFFF7C9C);
        c("play", 0xFF7B4DE8, 0xFFA584FF);
        c("video", 0xFF9147D6, 0xFFC083FF);
        c("cam360", 0xFF4E5BEA, 0xFF8592FF);
        c("gear", 0xFF6B7385, 0xFF9AA3B5);
        c("nav", 0xFF168DE8, 0xFF5AB8FF);
        c("route", 0xFF1A9E77, 0xFF55D4A9);
        c("wave", 0xFFD2427F, 0xFFFF84B8);
        c("cloud", 0xFF2A93E0, 0xFF79C3FF);
        c("book", 0xFFC9871A, 0xFFF2B851);
        c("info", 0xFF3B82C4, 0xFF7DB7EC);
        c("user", 0xFF5F6BD8, 0xFF949EFF);
        c("sos", 0xFFE5484D, 0xFFFF8A8D);
        c("android_settings", 0xFF5B6B7F, 0xFF8C9BB0);
        c("folder", 0xFFE2A41B, 0xFFF7C95A);
        c("tasks", 0xFF4A6CF0, 0xFF86A0FF);
    }

    /** Colori (base, chiaro) per un'icona disegnata da noi; grigio se il nome non è in elenco. */
    public static int[] colorsFor(Context c, int iconRes) {
        String name = "";
        try {
            name = c.getResources().getResourceEntryName(iconRes);
        } catch (Throwable ignored) {
        }
        if (name.startsWith("ic_")) name = name.substring(3);
        int[] v = COLORS.get(name);
        return v != null ? v : new int[]{0xFF6B7385, 0xFF9AA3B5};
    }

    /** Coppia (base, chiaro) da un colore qualsiasi: base resa abbastanza piena da reggere il simbolo bianco. */
    public static int[] fromAccent(int accent) {
        float[] hsv = new float[3];
        Color.colorToHSV(accent, hsv);
        if (hsv[1] < 0.12f) {   // icona grigia o bianca: grigio ardesia
            return new int[]{0xFF6B7385, 0xFF9AA3B5};
        }
        hsv[1] = Math.max(0.55f, Math.min(0.85f, hsv[1]));
        hsv[2] = Math.max(0.62f, Math.min(0.86f, hsv[2]));
        int base = Color.HSVToColor(hsv);
        float[] l = hsv.clone();
        l[1] = hsv[1] * 0.62f;
        l[2] = Math.min(1f, hsv[2] + 0.16f);
        return new int[]{base, Color.HSVToColor(l)};
    }

    /** Superellisse di esponente 4,2 inscritta nel rettangolo (stessa forma per tessere e ritagli). */
    public static Path squircle(float left, float top, float w, float h) {
        Path p = new Path();
        int steps = 96;
        double n = 4.2;
        for (int i = 0; i < steps; i++) {
            double a = 2 * Math.PI * i / steps, cs = Math.cos(a), sn = Math.sin(a);
            double x = Math.pow(Math.abs(cs), 2 / n) * Math.signum(cs), y = Math.pow(Math.abs(sn), 2 / n) * Math.signum(sn);
            float px = left + (float) (0.5 + 0.5 * x) * w, py = top + (float) (0.5 + 0.5 * y) * h;
            if (i == 0) p.moveTo(px, py);
            else p.lineTo(px, py);
        }
        p.close();
        return p;
    }

    /** Tessera colorata: sfumatura in diagonale dal chiaro alla base, riflesso in alto. */
    public static final class Tile extends Drawable {
        private final int base, light;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), shine = new Paint(Paint.ANTI_ALIAS_FLAG);
        private Path path = new Path();

        public Tile(int base, int light) {
            this.base = base;
            this.light = light;
        }

        @Override
        protected void onBoundsChange(Rect b) {
            float w = b.width(), h = b.height();
            path = squircle(b.left, b.top, w, h);
            // 160°: dall'alto a sinistra (chiaro) verso il basso a destra (base), base piena dal 62%
            fill.setShader(new LinearGradient(b.left + w * 0.33f, b.top, b.left + w * 0.67f, b.bottom,
                    new int[]{light, base, base}, new float[]{0f, 0.62f, 1f}, Shader.TileMode.CLAMP));
            shine.setShader(new LinearGradient(0, b.top, 0, b.top + h * 0.45f, 0x47FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
        }

        @Override
        public void draw(Canvas c) {
            c.drawPath(path, fill);
            c.drawPath(path, shine);
        }

        @Override
        public void getOutline(Outline o) {
            try {
                o.setConvexPath(path);
            } catch (Throwable e) {   // per sicurezza: se la forma non fosse accettata, rettangolo arrotondato
                Rect b = getBounds();
                o.setRoundRect(b, b.width() * 0.3f);
            }
            o.setAlpha(1f);
        }

        @Override public void setAlpha(int a) { fill.setAlpha(a); shine.setAlpha(a); }

        @Override public void setColorFilter(ColorFilter cf) { fill.setColorFilter(cf); }

        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}

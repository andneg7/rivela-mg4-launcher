package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BlurMaskFilter;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;

import java.io.InputStream;

/**
 * 21/11/2026: una scheda della modalità di guida in Veicolo › Guida (richiesta dell'utente, come nell'app MG nuova):
 * fondo scuro con una sfumatura del colore della modalità che sale dall'angolo in basso a sinistra, il nome in alto
 * e la nostra auto piccola in basso a destra (immagine della home, nel colore scelto). La scheda scelta si illumina
 * (bordo bianco e alone del suo colore); con le scelte bloccate le altre sono sbiadite.
 * 25/11/2026 (utente 08:49): il bordo non è più una linea netta ma una luce sfumata (linea sfocata).
 * 02/12/2026 (utente): la scheda scelta si vedeva poco; ora ha una linea bianca netta di 3 dp + filo del colore e alone pieno.
 */
final class DriveModeCards extends View {
    private static Bitmap thumb;
    private static String thumbKey;

    private final String label;
    private final int color;
    private boolean selected;
    private final Paint base = new Paint(Paint.ANTI_ALIAS_FLAG), glow = new Paint(Paint.ANTI_ALIAS_FLAG),
            edge = new Paint(Paint.ANTI_ALIAS_FLAG), tx = new Paint(Paint.ANTI_ALIAS_FLAG),
            bp = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF r = new RectF(), ir = new RectF();
    private BlurMaskFilter softOff;

    DriveModeCards(Context c, String label, int color, int carColorIdx, boolean blackRoof) {
        super(c);
        this.label = label;
        this.color = color;
        setLayerType(LAYER_TYPE_SOFTWARE, null);   // alone (setShadowLayer)
        edge.setStyle(Paint.Style.STROKE);
        tx.setTypeface(Ui.MEDIUM);
        tx.setColor(0xFFFFFFFF);
        loadThumb(c, carColorIdx, blackRoof);
    }

    private static synchronized void loadThumb(Context c, int color, boolean roof) {
        String key = "home_" + color + "_" + (com.mg4.launcher.svc.CarRims.roofFor(c, color, roof) ? 1 : 0) + com.mg4.launcher.svc.CarRims.suffix(c, color);   // _xp / _17: cerchi scelti (svc/CarRims)
        if (key.equals(thumbKey) && thumb != null) return;
        thumbKey = key;
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inSampleSize = 2;   // l'immagine della home è larga ~1000: basta la metà
        try (InputStream in = c.getAssets().open("car2d/" + key + ".webp")) {
            thumb = BitmapFactory.decodeStream(in, null, o);
        } catch (Exception e) {
            thumb = null;
        }
    }

    private float dp(float v) { return Ui.dp(getContext(), v); }

    void setSelected2(boolean on) {
        if (on == selected) return;
        selected = on;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight(), pad = dp(8), rad = dp(20);
        r.set(pad, pad, w - pad, h - pad);
        // alone del colore attorno alla scheda scelta
        if (selected) {
            glow.setColor(0xFF000000 | color);
            glow.setShadowLayer(dp(8), 0, 0, 0xFF000000 | color);   // alone pieno (era 0xCC)
            c.drawRoundRect(r, rad, rad, glow);
            glow.clearShadowLayer();
        }
        // fondo scuro
        base.setShader(null);
        base.setColor(selected ? 0xF0182440 : 0xD9101A33);
        c.drawRoundRect(r, rad, rad, base);
        // sfumatura del colore: dall'angolo in basso a sinistra verso l'alto a destra
        int a1 = selected ? 0xE6 : 0xA6, a2 = selected ? 0x59 : 0x33;
        base.setShader(new LinearGradient(r.left, r.bottom, r.right, r.top,
                new int[]{(a1 << 24) | color, (a2 << 24) | color, 0x00000000 | color}, new float[]{0f, 0.45f, 1f},
                Shader.TileMode.CLAMP));
        c.drawRoundRect(r, rad, rad, base);
        // luce morbida dietro l'auto
        base.setShader(new RadialGradient(r.right - r.width() * 0.32f, r.bottom - r.height() * 0.22f, r.width() * 0.45f,
                (selected ? 0x66000000 : 0x33000000) | color, 0x00000000 | color, Shader.TileMode.CLAMP));
        c.drawRoundRect(r, rad, rad, base);
        base.setShader(null);
        // auto piccola in basso a destra
        Bitmap b = thumb;
        if (b != null) {
            float th = r.height() * 0.62f, tw = th * b.getWidth() / b.getHeight();
            if (tw > r.width() * 0.78f) { tw = r.width() * 0.78f; th = tw * b.getHeight() / b.getWidth(); }
            ir.set(r.right - tw - dp(6), r.bottom - th - dp(4), r.right - dp(6), r.bottom - dp(4));
            c.save();
            c.clipRect(r);
            c.drawBitmap(b, null, ir, bp);
            c.restore();
        }
        // nome della modalità
        tx.setTextSize(dp(20));
        tx.setFakeBoldText(selected);
        c.drawText(label, r.left + dp(14), r.top + dp(14) - tx.ascent(), tx);
        // bordo: scheda scelta = linea netta bianca di 3 dp (tutta dentro la scheda, così si vede anche col tema giorno)
        // più un filo del colore della modalità all'esterno; le altre restano con la luce sfocata sottile
        if (selected) {
            float in = dp(1.5f);
            ir.set(r.left + in, r.top + in, r.right - in, r.bottom - in);
            edge.setMaskFilter(null);
            edge.setStrokeWidth(dp(3f));
            edge.setColor(0xFFFFFFFF);
            c.drawRoundRect(ir, rad - in, rad - in, edge);
            edge.setStrokeWidth(dp(1.5f));
            edge.setColor(0xFF000000 | color);
            c.drawRoundRect(r, rad, rad, edge);
            return;
        }
        if (softOff == null) softOff = new BlurMaskFilter(dp(1.5f), BlurMaskFilter.Blur.NORMAL);
        edge.setMaskFilter(softOff);
        edge.setStrokeWidth(dp(1.5f));
        edge.setColor(0x2EFFFFFF);
        c.drawRoundRect(r, rad, rad, edge);
        edge.setMaskFilter(null);
    }
}

package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

/** Barre disegnate (riscritto da capo il 19/11/2026): oggi solo la barra di avanzamento a pillola. */
public final class Bars {
    private Bars() {}

    /**
     * Barra a pillola (batteria, avanzamento del brano): pista chiara, parte piena del colore scelto e, se serve, una
     * tacca verticale (es. il limite di ricarica). Valore 0..1; zero o negativo = nessuna parte piena.
     */
    public static final class Progress extends View {
        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint tickPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int trackBase;
        private float level;
        private float tick = -1;

        public Progress(Context c) {
            super(c);
        }

        public void setColors(int trackColor, int fillColor) {
            trackBase = trackColor;
            fillPaint.setColor(fillColor);
            tickPaint.setColor((fillColor & 0x00FFFFFF) | 0xA0000000);
            invalidate();
        }

        public void setValue(float v) {
            if (v == level) return;
            level = v;
            invalidate();
        }

        /** posizione della tacca 0..1 (fuori da 0..1 = nessuna tacca) */
        public void setLimit(float l) {
            tick = l;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float width = getWidth(), height = getHeight(), radius = height / 2f;
            // la pista segue la tinta della notte della home (bianca di giorno, azzurrina di notte)
            trackPaint.setColor(NewHomeView.tint(trackBase));
            canvas.drawRoundRect(0, 0, width, height, radius, radius, trackPaint);
            if (level > 0) {
                float end = Math.max(height, width * Math.min(level, 1f));   // mai più corta di un cerchio
                canvas.drawRoundRect(0, 0, end, height, radius, radius, fillPaint);
            }
            if (tick > 0 && tick < 1) {
                float x = width * tick, half = 1.5f;
                canvas.drawRect(x - half, -0.6f * height, x + half, 1.6f * height, tickPaint);
            }
        }
    }
}

package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/**
 * 30/11/2026 (l'utente, Chat T): QR per scaricare sul telefono l'app «Rivela Notifiche» dal link pubblico di
 * Google Drive. Niente librerie: la matrice è calcolata una volta fuori dall'auto (QR versione 5, correzione M,
 * 37 × 37 moduli) e qui si disegnano solo i quadratini, su fondo bianco con il margine di 4 moduli che serve
 * alla fotocamera. Se cambia il link (file nuovo su Drive) va rifatta la matrice.
 */
public final class QrView extends View {
    /** Il link codificato nella matrice (stesso file Drive a ogni versione nuova dell'app del telefono). */
    public static final String URL = "https://github.com/andneg7/rivela-mg4-launcher/raw/main/releases/telefono/RivelaNotifiche.apk";

    private static final String[] MATRIX = {
            "1111111011001010101110110110001111111",
            "1000001011100100111001110100001000001",
            "1011101000101101100000010110001011101",
            "1011101011000101111110111111001011101",
            "1011101000000111001100100011101011101",
            "1000001001101000011100101010001000001",
            "1111111010101010101010101010101111111",
            "0000000010000101010110111001100000000",
            "1011011100111011001101011010001001011",
            "1110100101100101011111110100110101110",
            "1001111110101100111000110100100101000",
            "0010110101111110101000000110000101100",
            "0110101000010101010010111110011011111",
            "1101110001110001100100001111101111011",
            "1100011101001000010111101100110010110",
            "1011100110000110100111010010100110000",
            "1010111110010101001100100001000011100",
            "0011100001101000001000001111010001111",
            "0100111111001010000010000111101101011",
            "1100100101100001110000110000011110010",
            "1000111111111101111101110011110111001",
            "0101100001100010101111110000000001000",
            "1110111010011010001011011010110100010",
            "0001100011001000001100110100001011100",
            "0100111010110010110011101011111000111",
            "0000110000111100001001001100111111111",
            "0110101110011010011111000110001001110",
            "1010000110001111000001101001111011001",
            "0000101101010000001001100100111111110",
            "0000000011101001001010111100100010101",
            "1111111010000111001000001010101010111",
            "1000001010111111111010001001100010000",
            "1011101001000101100010010110111111000",
            "1011101011010101101111010011111011011",
            "1011101010011011001000111001001011000",
            "1000001001100001001000000111110111100",
            "1111111011110010010110101100010011011"
    };
    /** margine bianco attorno al codice, in moduli (lo chiede lo standard QR) */
    private static final int QUIET = 4;

    private final int cell;
    private final Paint dark = new Paint();
    private final Paint light = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();

    /** @param cellPx lato di un modulo in px (intero: i quadratini restano netti) */
    public QrView(Context c, int cellPx) {
        super(c);
        cell = Math.max(1, cellPx);
        dark.setColor(0xFF000000);
        light.setColor(0xFFFFFFFF);
        setContentDescription("QR Rivela Notifiche");
    }

    /** lato totale in px, margine compreso */
    public int side() {
        return (MATRIX.length + 2 * QUIET) * cell;
    }

    @Override
    protected void onMeasure(int w, int h) {
        setMeasuredDimension(side(), side());
    }

    @Override
    protected void onDraw(Canvas canvas) {
        box.set(0, 0, side(), side());
        canvas.drawRoundRect(box, cell * 2f, cell * 2f, light);
        int o = QUIET * cell;
        for (int y = 0; y < MATRIX.length; y++) {
            String row = MATRIX[y];
            for (int x = 0; x < row.length(); x++) {
                if (row.charAt(x) == '1')
                    canvas.drawRect(o + x * cell, o + y * cell, o + (x + 1) * cell, o + (y + 1) * cell, dark);
            }
        }
    }
}

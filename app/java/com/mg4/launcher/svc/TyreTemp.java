package com.mg4.launcher.svc;

/**
 * 02/12/2026 (chat B, l'utente «Pannello gomme»): temperatura delle gomme resa leggibile.
 * L'auto la dà a scatti di 2 °C (nei log 20–30/11 solo valori pari) e ogni tanto balla di 4 °C in pochi secondi
 * o manda un valore finto (30 °C su tutte e 4 le gomme, poi di nuovo 6/6/8/8). Qui si fa la media delle ultime
 * letture (una ogni 5 s, circa 1 minuto) e si scartano i valori finti.
 */
public final class TyreTemp {
    /** letture nella media: 12 × 5 s = 1 minuto */
    static final int WINDOW = 12;
    /** salto (°C) rispetto alla media oltre il quale una lettura è sospetta */
    static final float JUMP = 12f;
    /** quante letture sospette di fila bastano per credere che sia un cambio vero */
    static final int CONFIRM = 3;
    /** valori fuori da questo intervallo non sono temperature di una gomma */
    static final int MIN_C = -40, MAX_C = 100;

    private final float[][] hist = new float[4][WINDOW];
    private final int[] count = new int[4];
    private int next;
    private int suspect;
    private final float[] out = {Float.NaN, Float.NaN, Float.NaN, Float.NaN};

    /**
     * Aggiunge una lettura grezza (AS, AD, PS, PD; Integer.MIN_VALUE = non letta) e dà le medie.
     * @return le 4 medie in °C (NaN dove non c'è ancora niente); l'array è sempre lo stesso
     */
    public synchronized float[] add(int[] raw) {
        boolean ok = raw != null && raw.length >= 4;
        for (int i = 0; ok && i < 4; i++) ok = raw[i] >= MIN_C && raw[i] <= MAX_C;
        if (!ok) return out;
        boolean fresh = count[0] == 0;
        // primo valore dopo l'avvio: 30/30/30/30 è il valore finto visto nei log
        if (fresh && raw[0] == 30 && raw[1] == 30 && raw[2] == 30 && raw[3] == 30) return out;
        if (!fresh) {
            boolean jump = false;
            for (int i = 0; i < 4; i++) if (Math.abs(raw[i] - out[i]) >= JUMP) jump = true;
            if (jump && ++suspect < CONFIRM) return out;   // valore finto: si salta
            if (jump) reset();                             // cambio vero: si riparte da qui
        }
        suspect = 0;
        for (int i = 0; i < 4; i++) {
            hist[i][next] = raw[i];
            if (count[i] < WINDOW) count[i]++;
        }
        next = (next + 1) % WINDOW;
        for (int i = 0; i < 4; i++) {
            float sum = 0;
            for (int j = 0; j < count[i]; j++) sum += hist[i][j];
            out[i] = sum / count[i];
        }
        return out;
    }

    private void reset() {
        for (int i = 0; i < 4; i++) count[i] = 0;
        next = 0;
    }
}

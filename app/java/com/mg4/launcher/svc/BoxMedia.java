package com.mg4.launcher.svc;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.SystemClock;
import android.util.Base64;

/**
 * Brano che sta suonando sul box del tester (Rivela Ponte Box, app a parte sul box Android): il servizio CarPlay
 * dell'auto riceve dal box solo titolo e artista, e il box ha anche durata, posizione e copertina.
 * Il box li manda sul cavo come {@code RIVELA-MEDIA|1} (ogni secondo) e {@code RIVELA-COVER|1} (copertina JPEG);
 * {@link CableProbe} li passa qui. {@link MediaClient} li usa per la scheda Media solo se il titolo è quello della
 * sessione CarPlay (così non si mescola la copertina di un brano con il titolo di un altro) e se l'interruttore
 * «Copertina e avanzamento dal box» è acceso. Senza il ponte non arriva niente e non cambia niente.
 */
public final class BoxMedia {
    private BoxMedia() { }

    /** dopo tanti secondi senza messaggi il box si considera muto (spento o cavo staccato) */
    private static final long STALE_MS = 5_000;
    private static final int MAX_COVER_BYTES = 60_000;

    private static volatile boolean enabled = true;
    private static volatile String id = "", title = "", artist = "";
    private static volatile long durationMs = -1, positionMs = -1, receivedAt;
    private static volatile int state;
    private static volatile float speed;
    private static volatile String coverId = "";
    private static volatile Bitmap cover;
    private static int count;

    /** dall'interruttore e all'avvio: acceso di serie, senza ponte non fa niente */
    public static void setEnabled(boolean on) {
        enabled = on;
    }

    /** dal thread dell'ascolto del cavo ({@link CableProbe}); true se il messaggio era del media */
    static boolean onMessage(String msg) {
        boolean state1 = msg.startsWith("RIVELA-MEDIA|1");
        boolean cover1 = msg.startsWith("RIVELA-COVER|1");
        if (!state1 && !cover1) return false;
        try {
            if (state1) readState(msg);
            else readCover(msg);
        } catch (RuntimeException e) {
            Diag.error("cavo.media", e.toString());
        }
        return true;
    }

    private static String field(String msg, String key) {
        String k = "\n" + key + "=";
        int i = msg.indexOf(k);
        if (i < 0) return "";
        int from = i + k.length(), to = msg.indexOf('\n', from);
        return (to < 0 ? msg.substring(from) : msg.substring(from, to)).trim();
    }

    private static long num(String s, long def) {
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            return def;   // campo mancante o rovinato: si usa il valore di riserva
        }
    }

    private static void readState(String msg) {
        String newId = field(msg, "id");
        title = field(msg, "title");
        artist = field(msg, "artist");
        durationMs = num(field(msg, "duration_ms"), -1);
        positionMs = num(field(msg, "position_ms"), -1);
        int oldState = state;
        state = (int) num(field(msg, "state"), 0);
        if (state != oldState) Diag.put("cavo.media.stato", "stato dal box " + oldState + " → " + state + " · «" + title + "»");
        try {
            speed = Float.parseFloat(field(msg, "speed"));
        } catch (NumberFormatException e) {
            speed = 0;   // velocità non letta: posizione ferma
        }
        if (!newId.equals(id)) {
            id = newId;
            Diag.put("cavo.media", "brano dal box: «" + title + "» " + artist + " · durata " + durationMs + " ms · pos "
                    + positionMs + " ms · stato " + state + " · app " + field(msg, "app"));
        }
        receivedAt = SystemClock.elapsedRealtime();
        Diag.putQuiet("cavo.media.conteggio", ++count);
    }

    private static void readCover(String msg) {
        String cid = field(msg, "id");
        if (cid.equals(coverId) && cover != null) return;   // già presa
        String b64 = field(msg, "jpg");
        byte[] raw = Base64.decode(b64, Base64.DEFAULT);
        if (raw.length == 0 || raw.length > MAX_COVER_BYTES) return;
        Bitmap b = BitmapFactory.decodeByteArray(raw, 0, raw.length);
        if (b == null) {
            Diag.put("cavo.media", "copertina dal box non leggibile (" + raw.length + " byte)");
            return;
        }
        cover = b;
        coverId = cid;
        Diag.put("cavo.media", "copertina dal box " + b.getWidth() + "x" + b.getHeight() + " (" + raw.length + " byte)");
    }

    private static boolean fresh() {
        return enabled && receivedAt != 0 && SystemClock.elapsedRealtime() - receivedAt <= STALE_MS;
    }

    private static boolean same(String carTitle) {
        return !carTitle.isEmpty() && carTitle.trim().equalsIgnoreCase(title);
    }

    /** durata del brano dal box, solo se è lo stesso brano della sessione dell'auto; -1 altrimenti */
    public static long durationFor(String carTitle) {
        return fresh() && same(carTitle) ? durationMs : -1;
    }

    /**
     * Play/pausa dal box per questo brano: 1 = suona (stato 3), 0 = non suona (pausa, fermo, ecc.), -1 = non si sa
     * (ponte spento o muto, dati vecchi, brano diverso). 12/12: la sessione CarPlay dell'auto col box resta su
     * «suona» anche dopo la pausa, il box dice lo stato vero.
     */
    public static int playingFor(String carTitle) {
        if (!fresh() || !same(carTitle)) return -1;
        return state == 3 ? 1 : 0;
    }

    /** posizione dal box portata avanti fino a ora, -1 se non disponibile */
    public static long positionFor(String carTitle) {
        if (!fresh() || !same(carTitle) || positionMs < 0) return -1;
        long p = positionMs;
        if (state == 3 && speed > 0) p += (long) ((SystemClock.elapsedRealtime() - receivedAt) * speed);
        return durationMs > 0 ? Math.min(p, durationMs) : p;
    }

    /** copertina dal box per questo brano (stesso titolo e stesso id), null se non c'è */
    public static Bitmap coverFor(String carTitle) {
        Bitmap c = cover;
        return fresh() && same(carTitle) && c != null && coverId.equals(id) ? c : null;
    }
}

package com.mg4.launcher.svc;

import android.content.Context;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.RemoteException;

/**
 * Impostazioni audio dell'auto (chat D, 24/11/2026). Studio del firmware R67 (SaicAdapterService, SDK
 * {@code com.saicmotor.sdk.systemsettings}): le impostazioni del suono stanno nel servizio
 * {@code com.saicmotor.service.systemsettings/.SettingsService}, azione {@code …ISmartSoundService}. Lo stesso servizio
 * già usato da {@link NetPriority} per i dati della SIM.
 * <p>
 * Comandi usati (numero della transazione AIDL):
 * <ul>
 *   <li>20/21 silenzio dei posti dietro, 7/8 loudness, 9/10 subwoofer, 15/16 effetto 3D, 17/18/19 bilanciamento e davanti/dietro,
 *   22/23 volume secondo la velocità, 26/27 equalizzatore preimpostato, 28/29 equalizzatore utente (5 bande:
 *   80 Hz, 500 Hz, 1 kHz, 5 kHz, 16 kHz), 30/31 toni (bassi, medi, alti).</li>
 * </ul>
 * Gamme lette in auto il 24/11: 0..14 con 7 al centro per toni, bande e bilanciamento ({@link #CENTER}). Dopo ogni
 * cambio si rilegge tutto. Nel log: {@code audio.letto}, {@code audio.cambio},
 * {@code audio.errore}.
 */
public final class CarSound {
    private CarSound() { }

    private static final String PKG = "com.saicmotor.service.systemsettings";
    private static final String CLS = "com.saicmotor.service.systemsettings.SettingsService";
    private static final String ACTION = "com.saicmotor.service.systemsettings.ISmartSoundService";
    /** il token è quello dell'AIDL dell'SDK, non l'azione del servizio */
    private static final String IFACE = "com.saicmotor.sdk.systemsettings.ISmartSoundService";

    private static final int GET_LOUDNESS = 7, SET_LOUDNESS = 8;
    private static final int GET_SUBWOOFER = 9, SET_SUBWOOFER = 10;
    private static final int GET_3D = 15, SET_3D = 16;
    /** «Rear Seat Silent Mode»: spegne gli altoparlanti dietro */
    private static final int GET_REAR_QUIET = 20, SET_REAR_QUIET = 21;
    private static final int GET_BALANCE = 17, GET_FADER = 18, SET_FIELD = 19;
    private static final int GET_SPEED_VOL = 22, SET_SPEED_VOL = 23;
    private static final int GET_EQ = 26, SET_EQ = 27;
    private static final int GET_USER_BAND = 28, SET_USER_BAND = 29;
    private static final int GET_TONE = 30, SET_TONE = 31;
    // voci della schermata audio MG ancora mancanti (24/11 sera): suoni dei tasti, audio più basso quando parla la
    // voce, suoneria, volumi (getVolume/setVolume per tipo: 0 multimedia, 1 telefono, 2 voce)
    private static final int GET_BEEP = 1, SET_BEEP = 2, GET_DUCK = 3, SET_DUCK = 4, GET_RING = 5, SET_RING = 6;
    private static final int GET_INFO_VOL = 11, SET_INFO_VOL = 12, GET_VOICE_VOL = 13;
    private static final int GET_VOLUME = 40, SET_VOLUME = 41;
    /** tipi di volume dell'app MG e il terzo valore che l'app MG manda con setVolume */
    public static final int VOL_MEDIA = 0, VOL_PHONE = 1, VOL_VOICE = 2;
    private static final int VOLUME_FLAG = 101;
    /** massimi dell'app MG (integers.xml): multimedia e telefono 32, voce e segnali 16; segnali minimo 2 */
    public static final int MEDIA_MAX = 32, VOICE_MAX = 16, INFO_MIN = 2;

    /** Equalizzatore preimpostato (costanti PRESET_EQ_* del firmware). */
    public static final int EQ_OFF = 0, EQ_SMART = 1, EQ_CLASSIC = 2, EQ_POP = 3, EQ_VOCAL = 4, EQ_JAZZ = 5, EQ_ROCK = 6, EQ_USER = 7;
    /** Volume secondo la velocità (costanti SVC_LEVEL_* del firmware): spento, basso, medio, alto. */
    public static final int SPEED_VOL_MAX = 3;
    /**
     * Effetto 3D Arkamys («Arkamys 3D Sound» nelle impostazioni MG: Spento, Tutti, Guidatore). Valori del firmware
     * SOUND_STAGE_*: 0 spento, 1 tutti, 2 guidatore; 3 davanti e 4 dietro esistono nelle costanti ma l'MG4 non li
     * mostra. Il «subwoofer» (9/10) è il subwoofer virtuale di Arkamys.
     */
    public static final int STAGE_MAX = 4;

    /** Valori letti dall'auto. Un campo a {@link #NONE} non è stato letto. */
    public static final class State {
        public int eq = NONE, bass = NONE, mid = NONE, treble = NONE, effect3d = NONE, speedVol = NONE;
        public int balance = NONE, fader = NONE;
        /** 80 Hz, 500 Hz, 1 kHz, 5 kHz, 16 kHz; null = non letto */
        public int[] bands;
        /** -1 non letto, 0 spento, 1 acceso */
        public int loudness = -1, subwoofer = -1, rearQuiet = -1;
        /** -1 non letto, 0 spento, 1 acceso: suoni dei tasti, audio più basso con la voce, suoneria */
        public int beep = -1, duck = -1, ring = -1;
        /** volumi: multimedia e telefono 0..32, voce 0..16, segnali dell'auto 2..16 */
        public int volMedia = NONE, volPhone = NONE, volVoice = NONE, volInfo = NONE;
        public long at;
        public String error = "";

        public boolean ok() { return at > 0 && error.isEmpty(); }
    }

    public static final int NONE = Integer.MIN_VALUE;

    /**
     * Gamma vera (log dall'auto 24/11 12:43): toni, bande e bilanciamento vanno da 0 a 14, 7 = centro/piatto.
     * Fuori gamma i toni danno IllegalArgumentException e il bilanciamento è rifiutato; le bande invece sono accettate
     * anche negative senza controllo, quindi qui tutto si limita a 0..14 prima di mandarlo.
     */
    public static final int MIN = 0, MAX = 14, CENTER = 7;

    private static int clamp(int v) { return Math.max(MIN, Math.min(MAX, v)); }

    private static ServiceLink link;
    private static HandlerThread thread;
    private static Handler worker;
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static volatile State last = new State();

    public static State last() { return last; }

    /** Collega il servizio (dall'apertura della pagina Audio). */
    public static synchronized void start(Context c) {
        if (link == null) {
            link = new ServiceLink(c, "audio", ServiceLink.byComponent(PKG, CLS, ACTION));
        }
        if (thread == null) {
            thread = new HandlerThread("mg4-audio");
            thread.start();
            worker = new Handler(thread.getLooper());
        }
        link.start();
    }

    /** Lascia il servizio e ferma il thread (alla chiusura della pagina o delle impostazioni). */
    public static synchronized void stop() {
        if (link != null) link.stop();
        if (thread != null) {
            worker.removeCallbacksAndMessages(null);
            thread.quitSafely();
            thread = null;
            worker = null;
        }
        main.removeCallbacksAndMessages(null);
    }

    /** Rilegge tutto in sottofondo; {@code done} sul thread principale. */
    public static void refresh(Runnable done) {
        run(() -> {
            last = readAll();
            Diag.put("audio.letto", describe(last));
        }, done);
    }

    // ---------------------------------------------------------------- cambi

    public static void setEq(int preset, Runnable done) {
        change("equalizzatore", String.valueOf(preset), b -> callSet(b, SET_EQ, p -> p.writeInt(preset)), done);
    }

    /** bassi, medi, alti insieme (il firmware li manda in un solo oggetto) */
    public static void setTones(int bassRaw, int midRaw, int trebleRaw, Runnable done) {
        int bass = clamp(bassRaw), mid = clamp(midRaw), treble = clamp(trebleRaw);
        change("toni", bass + "/" + mid + "/" + treble, b -> callSet(b, SET_TONE, p -> {
            p.writeInt(1);   // oggetto presente
            p.writeInt(bass);
            p.writeInt(mid);
            p.writeInt(treble);
        }), done);
    }

    public static void setBands(int[] v, Runnable done) {
        if (v == null || v.length != 5) return;
        int[] w = v.clone();
        for (int i = 0; i < w.length; i++) w[i] = clamp(w[i]);
        change("bande", w[0] + "/" + w[1] + "/" + w[2] + "/" + w[3] + "/" + w[4], b -> callSet(b, SET_USER_BAND, p -> {
            p.writeInt(1);
            for (int x : w) p.writeInt(x);
        }), done);
    }

    /**
     * Curva dell'equalizzatore dal grafico. Se c'era un preset, prima passa a «Utente» (le bande valgono solo lì),
     * poi manda le 5 bande.
     */
    public static void setUserCurve(int[] v, boolean switchToUser, Runnable done) {
        if (v == null || v.length != 5) return;
        int[] w = v.clone();
        for (int i = 0; i < w.length; i++) w[i] = clamp(w[i]);
        change("curva", (switchToUser ? "utente, " : "") + w[0] + "/" + w[1] + "/" + w[2] + "/" + w[3] + "/" + w[4], b -> {
            if (switchToUser && !callSet(b, SET_EQ, p -> p.writeInt(EQ_USER))) return false;
            return callSet(b, SET_USER_BAND, p -> {
                p.writeInt(1);
                for (int x : w) p.writeInt(x);
            });
        }, done);
    }

    public static void set3d(int type, Runnable done) {
        change("3D", String.valueOf(type), b -> callSet(b, SET_3D, p -> p.writeInt(type)), done);
    }

    public static void setLoudness(boolean on, Runnable done) {
        change("loudness", on ? "acceso" : "spento", b -> callSet(b, SET_LOUDNESS, p -> p.writeInt(on ? 1 : 0)), done);
    }

    public static void setSubwoofer(boolean on, Runnable done) {
        change("subwoofer", on ? "acceso" : "spento", b -> callSet(b, SET_SUBWOOFER, p -> p.writeInt(on ? 1 : 0)), done);
    }

    public static void setRearQuiet(boolean on, Runnable done) {
        change("silenzio dietro", on ? "acceso" : "spento", b -> callSet(b, SET_REAR_QUIET, p -> p.writeInt(on ? 1 : 0)), done);
    }

    /** balance 0 = sinistra … 14 = destra (da verificare); fader 0 = tutto davanti (= «Silenzio dietro») … 14 = dietro */
    public static void setBeep(boolean on, Runnable done) {
        change("suoni dei tasti", on ? "acceso" : "spento", b -> callSet(b, SET_BEEP, p -> p.writeInt(on ? 1 : 0)), done);
    }

    public static void setDuck(boolean on, Runnable done) {
        change("audio più basso con la voce", on ? "acceso" : "spento", b -> callSet(b, SET_DUCK, p -> p.writeInt(on ? 1 : 0)), done);
    }

    public static void setRing(boolean on, Runnable done) {
        change("suoneria", on ? "acceso" : "spento", b -> callSet(b, SET_RING, p -> p.writeInt(on ? 1 : 0)), done);
    }

    /** multimedia, telefono o voce (VOL_*), come l'app MG: setVolume(tipo, valore, 101) */
    public static void setVolume(int type, int value, Runnable done) {
        int max = type == VOL_VOICE ? VOICE_MAX : MEDIA_MAX;
        int v = Math.max(0, Math.min(max, value));
        String what = type == VOL_MEDIA ? "volume multimedia" : type == VOL_PHONE ? "volume telefono" : "volume voce";
        change(what, String.valueOf(v), b -> callSet(b, SET_VOLUME, p -> {
            p.writeInt(type);
            p.writeInt(v);
            p.writeInt(VOLUME_FLAG);
        }), done);
    }

    /** segnali acustici dell'auto 2..16 (l'app MG non scende sotto 2) */
    public static void setInfoVolume(int value, Runnable done) {
        int v = Math.max(INFO_MIN, Math.min(VOICE_MAX, value));
        change("volume segnali", String.valueOf(v), b -> callSet(b, SET_INFO_VOL, p -> p.writeInt(v)), done);
    }

    public static void setField(int balanceRaw, int faderRaw, Runnable done) {
        int balance = clamp(balanceRaw), fader = clamp(faderRaw);
        change("bilanciamento", balance + "/" + fader, b -> callSet(b, SET_FIELD, p -> {
            p.writeInt(balance);
            p.writeInt(fader);
        }), done);
    }

    public static void setSpeedVol(int level, Runnable done) {
        change("volume e velocità", String.valueOf(level), b -> callSet(b, SET_SPEED_VOL, p -> p.writeInt(level)), done);
    }

    // ---------------------------------------------------------------- interno

    private interface Setter {
        boolean apply(IBinder b) throws RemoteException;
    }

    private static void change(String what, String value, Setter s, Runnable done) {
        run(() -> {
            IBinder b = waitBinder();
            String res;
            if (b == null) {
                res = "servizio non collegato";
                Diag.put("audio.errore", what + " " + value + ": " + res);
            } else {
                try {
                    link.lastCall = "audio " + what;
                    res = s.apply(b) ? "ok" : "rifiutato";
                } catch (RemoteException | RuntimeException e) {
                    res = "errore " + e;
                    Diag.error("audio.errore", what + " " + value + ": " + e);
                }
            }
            Diag.put("audio.cambio", what + " → " + value + " (" + res + ")");
            last = readAll();
            Diag.put("audio.letto", describe(last));
        }, done);
    }

    private static boolean callSet(IBinder b, int code, Rpc.Args args) throws RemoteException {
        Integer r = Rpc.call(b, IFACE, code, args, Parcel::readInt);
        return r != null && r != 0;
    }

    private static void run(Runnable job, Runnable done) {
        Handler w;
        synchronized (CarSound.class) { w = worker; }
        if (w == null) {
            Diag.put("audio.errore", "pagina audio non aperta");
            return;
        }
        w.post(() -> {
            job.run();
            if (done != null) main.post(done);
        });
    }

    /** aspetta il collegamento fino a 3 s (la pagina può chiedere i valori appena aperta) */
    private static IBinder waitBinder() {
        ServiceLink l = link;
        for (int i = 0; i < 30 && l != null; i++) {
            IBinder b = l.binder();
            if (b != null) return b;
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                return null;
            }
        }
        return null;
    }

    private static State readAll() {
        State s = new State();
        IBinder b = waitBinder();
        if (b == null) {
            s.error = link != null && link.fragile() ? "servizio protetto" : "servizio non collegato";
            s.at = System.currentTimeMillis();
            return s;
        }
        StringBuilder err = new StringBuilder();
        s.eq = readInt(b, GET_EQ, "equalizzatore", err);
        s.effect3d = readInt(b, GET_3D, "3D", err);
        s.speedVol = readInt(b, GET_SPEED_VOL, "volume e velocità", err);
        s.balance = readInt(b, GET_BALANCE, "bilanciamento", err);
        s.fader = readInt(b, GET_FADER, "davanti/dietro", err);
        int v = readInt(b, GET_LOUDNESS, "loudness", err);
        s.loudness = v == NONE ? -1 : v != 0 ? 1 : 0;
        v = readInt(b, GET_SUBWOOFER, "subwoofer", err);
        s.subwoofer = v == NONE ? -1 : v != 0 ? 1 : 0;
        v = readInt(b, GET_REAR_QUIET, "silenzio dietro", err);
        s.rearQuiet = v == NONE ? -1 : v != 0 ? 1 : 0;
        v = readInt(b, GET_BEEP, "suoni dei tasti", err);
        s.beep = v == NONE ? -1 : v != 0 ? 1 : 0;
        v = readInt(b, GET_DUCK, "audio più basso con la voce", err);
        s.duck = v == NONE ? -1 : v != 0 ? 1 : 0;
        v = readInt(b, GET_RING, "suoneria", err);
        s.ring = v == NONE ? -1 : v != 0 ? 1 : 0;
        s.volMedia = readVolume(b, VOL_MEDIA, "volume multimedia", err);
        s.volPhone = readVolume(b, VOL_PHONE, "volume telefono", err);
        s.volVoice = readInt(b, GET_VOICE_VOL, "volume voce", err);
        s.volInfo = readInt(b, GET_INFO_VOL, "volume segnali", err);
        try {
            int[] t = Rpc.call(b, IFACE, GET_TONE, Rpc.NONE, p -> Rpc.readNullable(p, q -> new int[]{q.readInt(), q.readInt(), q.readInt()}));
            if (t != null) {
                s.bass = t[0];
                s.mid = t[1];
                s.treble = t[2];
            } else err.append("toni vuoti; ");
        } catch (RemoteException | RuntimeException e) {
            err.append("toni: ").append(e).append("; ");
        }
        try {
            s.bands = Rpc.call(b, IFACE, GET_USER_BAND, Rpc.NONE, p -> Rpc.readNullable(p,
                    q -> new int[]{q.readInt(), q.readInt(), q.readInt(), q.readInt(), q.readInt()}));
            if (s.bands == null) err.append("bande vuote; ");
        } catch (RemoteException | RuntimeException e) {
            err.append("bande: ").append(e).append("; ");
        }
        // un errore su un solo valore non blocca la pagina: va nel log e quel valore resta «non letto»
        if (err.length() > 0) Diag.put("audio.errore", err.toString());
        s.at = System.currentTimeMillis();
        return s;
    }

    private static int readVolume(IBinder b, int type, String what, StringBuilder err) {
        try {
            Integer r = Rpc.call(b, IFACE, GET_VOLUME, p -> p.writeInt(type), Parcel::readInt);
            return r == null ? NONE : r;
        } catch (RemoteException | RuntimeException e) {
            err.append(what).append(": ").append(e).append("; ");
            return NONE;
        }
    }

    private static int readInt(IBinder b, int code, String what, StringBuilder err) {
        try {
            return Rpc.callInt(b, IFACE, code);
        } catch (RemoteException | RuntimeException e) {
            err.append(what).append(": ").append(e).append("; ");
            return NONE;
        }
    }

    private static String describe(State s) {
        if (!s.error.isEmpty()) return s.error;
        StringBuilder sb = new StringBuilder();
        sb.append("EQ ").append(n(s.eq))
                .append(", toni ").append(n(s.bass)).append('/').append(n(s.mid)).append('/').append(n(s.treble))
                .append(", bande ");
        if (s.bands == null) sb.append('-');
        else for (int i = 0; i < s.bands.length; i++) sb.append(i == 0 ? "" : "/").append(s.bands[i]);
        sb.append(", 3D ").append(n(s.effect3d))
                .append(", loudness ").append(s.loudness)
                .append(", subwoofer ").append(s.subwoofer)
                .append(", silenzio dietro ").append(s.rearQuiet)
                .append(", tasti ").append(s.beep).append(", voce abbassa ").append(s.duck).append(", suoneria ").append(s.ring)
                .append(", volumi ").append(n(s.volMedia)).append('/').append(n(s.volPhone)).append('/').append(n(s.volVoice))
                .append('/').append(n(s.volInfo))
                .append(", bilanciamento ").append(n(s.balance)).append('/').append(n(s.fader))
                .append(", velocità ").append(n(s.speedVol));
        return sb.toString();
    }

    private static String n(int v) { return v == NONE ? "-" : String.valueOf(v); }
}

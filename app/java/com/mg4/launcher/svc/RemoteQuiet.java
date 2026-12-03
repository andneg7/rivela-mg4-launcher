package com.mg4.launcher.svc;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

/**
 * Clima o riscaldamento acceso da remoto (app MG): l'unità si accende a schermo nero e la sorgente audio riparte da
 * sola (la radio suona nell'auto vuota). Con l'opzione «Silenzio con il clima da remoto» il launcher mette in pausa
 * l'audio finché qualcuno usa davvero l'auto, e non fa il recupero del DAB.
 *
 * Avvio da remoto: motivo di accensione dell'unità 5 (CarPowerManager, BOOT_REASON_REMOTE_START) oppure la proprietà
 * SENSOR_REMOTELY_START_CAR_STATE dell'auto maggiore di 0. Fine (e ripresa dell'audio messo in pausa da qui): auto
 * avviata (accensione RUN), auto in movimento, oppure un tocco sullo schermo. Tutti i valori finiscono nel log
 * («remoto.*») per verificare i segnali dell'auto.
 *
 * Chat D, 17/11/2026: nei log dell'utente il motivo di accensione non si legge mai (SecurityException CAR_POWER) e
 * SENSOR_REMOTELY_START_CAR_STATE è sempre 0, quindi il silenzio non partiva. Aggiunto un terzo segnale: clima acceso
 * prima che l'auto sia stata avviata (l'MG4 accende il clima solo in READY o da remoto). Per trovare il segnale giusto
 * dell'auto, una volta per accensione: tutte le proprietà dell'auto lette all'avvio dell'unità e di nuovo al primo
 * avvio dell'auto (accensione 2); nel log ({@code remoto.differenze}) quelle cambiate.
 *
 * Chat N, 23/11/2026: la pausa funzionava solo con la radio. Con Bluetooth e musica online la sorgente risultava
 * «ferma» anche mentre suonava (log del 23/11 alle 08:14 e 13:53), quindi non si fermava nulla. Ora, mentre il
 * silenzio è attivo, anche il volume multimedia dell'auto va a zero (come durante l'ascolto della voce): vale per
 * qualsiasi sorgente. Il volume di prima resta salvato nelle preferenze e si rimette alla fine del silenzio, oppure
 * alla prossima accensione normale se l'unità si spegne prima.
 *
 * Chat D, 24/11/2026: il 24/11 alle 08:13 il silenzio è scattato con l'utente in auto (clima rimasto acceso
 * dall'ultima guida, auto non ancora in READY): volume a zero e radio rimessa in pausa ogni 5 s per circa 5 minuti,
 * mentre l'utente premeva DAB. Ora: il «clima acceso prima dell'avvio» conta solo con l'auto chiusa a chiave
 * (chiusura centralizzata 2) e mai dopo averla vista aperta in questa accensione; il silenzio finisce anche con un
 * tasto qualsiasi (volante, pannello), oltre che con READY, movimento, tocco o volume girato (chat N). Correzione
 * unica del 24/11 sera (assegnata dall'utente): il cambio di sorgente non conta più, perché la radio parte da sola.
 */
public final class RemoteQuiet {
    private static final int REMOTE_START_STATE = 557847906;   // SENSOR_REMOTELY_START_CAR_STATE (YF VHAL)
    private static final long TICK_MS = 2000;
    /**
     * Nel primo minuto dall'avvio del launcher si controlla ogni mezzo secondo (24/11/2026, chat N): la radio parte circa
     * 30 s dopo l'accensione dell'unità e con un controllo ogni 2 s si sentivano 2–3 s di audio (log del 24/11, 08:13 e
     * 18:00). Poi si torna a ogni 2 s.
     */
    private static final long FAST_TICK_MS = 500, FAST_FOR_MS = 60_000;
    private static long startedAt;

    private static volatile boolean active;
    private static boolean ended, pausedByUs, seenRun;
    private static int bootReason = -1;
    private static long lastPause;
    private static Context app;
    private static MediaClient media;
    private static Handler h;
    private static String lastSig = "";
    private static java.util.Map<Integer, String> bootProps;
    private static long bootPropsAt;
    private static boolean propsAsked, diffDone;
    /** volumi dell'auto (gruppo multimedia), per il silenzio che vale con ogni sorgente */
    private static QuickControls qc;
    /** volume multimedia di prima (0..1) salvato mentre il silenzio lo tiene a zero; assente = non toccato */
    private static final String KEY_VOLUME = "silenzioRemotoVolume";
    /** chiusura centralizzata vista aperta (0) in questa accensione dell'unità: qualcuno è salito, non è da remoto */
    private static boolean seenUnlocked;
    /** tasti fisici (volante e pannello) mentre il silenzio è attivo */
    private static android.content.BroadcastReceiver keys;

    private RemoteQuiet() { }

    /** true mentre l'auto è accesa da remoto (clima) e nessuno la sta usando. */
    public static boolean active() { return active; }

    public static synchronized void start(Context c, MediaClient m) {
        if (h != null) return;
        app = c.getApplicationContext();
        media = m;
        qc = new QuickControls(app);   // si collega ai volumi dell'auto: pronto al primo silenzio
        h = new Handler(Looper.getMainLooper());
        startedAt = android.os.SystemClock.uptimeMillis();
        h.post(RemoteQuiet::tick);   // subito: prima si spegne, meno audio si sente
    }

    private static boolean enabled() {
        return app.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE).getBoolean("silenzioRemoto", true);
    }

    /**
     * Volume girato dal volante o dalla manopola (VolumeWatcher, flag FROM_KEY; il nostro volume a zero arriva senza):
     * qualcuno è in auto, il silenzio finisce come col tocco. Arriva sul thread del binder: si passa al principale.
     */
    public static void userVolumeKey() {
        Handler hh = h;
        if (hh == null || !active) return;
        hh.post(() -> {
            if (active) finish("volume girato dal volante o dalla manopola");
            ended = true;
        });
    }

    /** Tocco sullo schermo: qualcuno sta usando l'auto. */
    public static void userTouched() {
        if (active) finish("tocco sullo schermo");
        ended = true;
    }

    private static void tick() {
        try {
            CarProps cp = VehicleClient.carProps();
            if (bootReason < 0 && cp != null) {
                bootReason = cp.bootReason();
                if (bootReason >= 0) Diag.put("remoto.motivoAccensione", bootReason + (bootReason == 5 ? " (avvio da remoto)"
                        : bootReason == 1 ? " (utente)" : bootReason == 2 ? " (sblocco)" : bootReason == 3 ? " (timer)" : bootReason == 4 ? " (porta)" : ""));
            }
            int rs = cp == null ? Integer.MIN_VALUE : cp.getIntQuiet(REMOTE_START_STATE);
            VehicleClient vc = VehicleClient.instance;
            VehicleClient.State s = vc == null ? null : vc.last();
            int ign = s == null || !s.connected ? -1 : s.ignition;
            float v = VehicleClient.speedKmh();
            int hvac = s == null || !s.connected ? -1 : s.hvacPower;
            String sig = "stato remoto " + (rs == Integer.MIN_VALUE ? "n.d." : String.valueOf(rs)) + " · accensione " + ign
                    + " · motivo " + bootReason + " · clima " + hvac + " · marcia " + (s == null ? -1 : s.gear);
            if (!propsAsked && cp != null && cp.ready()) {
                propsAsked = true;
                snapshot(null);
            }
            if (ign == 2 && !diffDone && bootProps != null) {
                diffDone = true;
                snapshot(bootProps);
            }
            if (ign == 2) seenRun = true;   // dopo che l'auto è stata avviata il motivo di accensione non conta più
            // clima acceso (hvacPower 1) senza che l'auto sia mai stata avviata da quando l'unità è accesa: da remoto
            // chiusura centralizzata (2 chiusa, 0 aperta): da remoto l'auto resta chiusa; letta solo quando serve
            Integer lock = null;
            if (hvac == 1 && !seenRun && ign != 2 && !seenUnlocked && vc != null) {
                try {
                    lock = vc.doorLockRaw();
                } catch (RuntimeException e) {
                    Diag.put("remoto.chiusura", "non letta: " + e);
                }
                if (lock != null && lock == 0) seenUnlocked = true;
            }
            sig += " · chiusura " + (lock == null ? (seenUnlocked ? "vista aperta" : "n.d.") : String.valueOf(lock));
            boolean climaRemoto = hvac == 1 && !seenRun && ign != 2 && !seenUnlocked && lock != null && lock == 2;
            if (!sig.equals(lastSig)) { lastSig = sig; Diag.put("remoto.segnali", sig); }
            boolean remote = (rs != Integer.MIN_VALUE && rs > 0) || (bootReason == 5 && !seenRun && ign != 2) || climaRemoto;
            if (!remote) ended = false;   // finito l'avvio da remoto: al prossimo si ricomincia
            // volume ancora salvato a silenzio finito (non leggibile alla fine) o da un silenzio interrotto (unità spenta
            // prima della fine): si rimette appena si legge
            if (!active && (ended || !remote) && ign >= 0) restoreVolume(ended ? "fine del silenzio" : "accensione normale dopo un silenzio interrotto");
            boolean moving = !Float.isNaN(v) && v > 3f;
            // il cambio di sorgente NON chiude il silenzio: la radio dell'auto parte da sola ~30 s dopo l'accensione
            // dell'unità (trovato dalla chat N); contano solo le azioni di una persona (tasto, volume, tocco)
            if (active && (ign == 2 || moving || !remote || !enabled())) {
                finish(ign == 2 ? "auto avviata" : moving ? "auto in movimento" : !remote ? "avvio da remoto finito" : "opzione spenta");
            } else if (!active && remote && !ended && ign != 2 && !moving && enabled()) {
                active = true;
                listenKeys(true);
                Diag.put("remoto.silenzio", "attivo: clima acceso da remoto, audio in pausa (" + (climaRemoto ? "clima acceso prima dell'avvio" : rs > 0 ? "stato remoto " + rs : "motivo 5") + ")");
            }
            if (active) muteVolume();
            if (active && media != null && System.currentTimeMillis() - lastPause > 5000) {
                if (media.pauseIfPlaying()) {   // anche se la sorgente riparte da sola più tardi
                    pausedByUs = true;
                    lastPause = System.currentTimeMillis();
                    Diag.put("remoto.pausa", "sorgente messa in pausa");
                }
            }
        } catch (Throwable e) {
            Diag.error("remoto", e.toString());
        }
        h.postDelayed(RemoteQuiet::tick,
                android.os.SystemClock.uptimeMillis() - startedAt < FAST_FOR_MS ? FAST_TICK_MS : TICK_MS);
    }

    /**
     * Legge in un thread tutte le proprietà dell'auto (solo lettura). Senza {@code before}: le tiene come «all'avvio
     * dell'unità». Con {@code before}: scrive nel log quelle cambiate da allora.
     */
    private static void snapshot(java.util.Map<Integer, String> before) {
        new Thread(() -> {
            try {
                java.util.Map<Integer, String> now = readAll();
                if (before == null) {
                    bootProps = now;
                    bootPropsAt = System.currentTimeMillis();
                    Diag.put("remoto.istantanea", now.size() + " proprietà dell'auto lette all'accensione dell'unità");
                    return;
                }
                StringBuilder sb = new StringBuilder();
                int n = 0;
                for (java.util.Map.Entry<Integer, String> e : now.entrySet()) {
                    String old = before.get(e.getKey());
                    if (old == null || old.equals(e.getValue())) continue;
                    if (++n > 150) continue;
                    sb.append('\n').append(e.getKey()).append(" (0x").append(Integer.toHexString(e.getKey())).append("): ")
                            .append(old).append(" → ").append(e.getValue());
                }
                Diag.put("remoto.differenze", n + " proprietà cambiate tra l'accensione dell'unità e l'avvio dell'auto ("
                        + (System.currentTimeMillis() - bootPropsAt) / 1000 + " s dopo)" + (n > 150 ? ", mostrate le prime 150" : "") + sb);
            } catch (Throwable e) {
                Diag.error("remoto.differenze", e.toString());
            }
        }, "remoto-proprieta").start();
    }

    private static Object car;

    /** Tutte le proprietà intere, booleane e decimali dell'auto (prima area di ciascuna), col proprio collegamento. */
    private static java.util.Map<Integer, String> readAll() throws Exception {
        java.util.Map<Integer, String> out = new java.util.TreeMap<>();
        Class<?> carCls = Class.forName("android.car.Car");
        if (car == null) {
            car = carCls.getMethod("createCar", Context.class, android.content.ServiceConnection.class).invoke(null, app,
                    new android.content.ServiceConnection() {
                        @Override public void onServiceConnected(android.content.ComponentName n, android.os.IBinder b) { }
                        @Override public void onServiceDisconnected(android.content.ComponentName n) { car = null; }
                    });
            carCls.getMethod("connect").invoke(car);
        }
        Object pm = null;
        for (int i = 0; i < 20 && pm == null; i++) {
            try {
                pm = carCls.getMethod("getCarManager", String.class).invoke(car, "property");
            } catch (Throwable e) {
                Thread.sleep(250);   // non ancora collegato
            }
        }
        if (pm == null) throw new IllegalStateException("gestore delle proprietà non disponibile");
        java.util.List<?> cfgs = (java.util.List<?>) pm.getClass().getMethod("getPropertyList").invoke(pm);
        java.lang.reflect.Method gi = pm.getClass().getMethod("getIntProperty", int.class, int.class);
        java.lang.reflect.Method gb = pm.getClass().getMethod("getBooleanProperty", int.class, int.class);
        java.lang.reflect.Method gf = pm.getClass().getMethod("getFloatProperty", int.class, int.class);
        for (Object cfg : cfgs) {
            try {
                int id = (Integer) cfg.getClass().getMethod("getPropertyId").invoke(cfg);
                int[] areas = (int[]) cfg.getClass().getMethod("getAreaIds").invoke(cfg);
                int area = areas != null && areas.length > 0 ? areas[0] : 0;
                int type = id & 0x00FF0000;
                Object v = type == 0x00400000 ? gi.invoke(pm, id, area) : type == 0x00200000 ? gb.invoke(pm, id, area)
                        : type == 0x00600000 ? gf.invoke(pm, id, area) : null;
                if (v != null) out.put(id, String.valueOf(v));
            } catch (Throwable ignored) {
                // proprietà non leggibile (permesso o non disponibile): si salta
            }
        }
        return out;
    }

    /** volte che il volume è stato rimesso a zero perché era risalito, in questo silenzio (per il log) */
    private static int reMuted;

    /**
     * Volume multimedia a zero, salvando quello di prima (una volta per silenzio; si riprova finché non si legge).
     * 24/11/2026: se durante il silenzio il volume risale (l'auto lo rimette ripartendo con una sorgente), si rimette a
     * zero; il valore salvato resta quello di prima del silenzio.
     */
    private static void muteVolume() {
        if (qc == null) return;
        float v = qc.volume(android.media.AudioManager.STREAM_MUSIC);
        if (v < 0) return;   // volumi dell'auto non ancora collegati: al prossimo giro
        if (prefs().contains(KEY_VOLUME)) {
            if (v > 0.02f) {
                qc.setVolume(android.media.AudioManager.STREAM_MUSIC, 0f);
                if (++reMuted <= 5) Diag.put("remoto.volume", "risalito a " + Math.round(v * 100) + " %: di nuovo a zero (" + reMuted + ")");
            }
            return;
        }
        reMuted = 0;
        prefs().edit().putFloat(KEY_VOLUME, v).commit();
        if (v > 0.001f) qc.setVolume(android.media.AudioManager.STREAM_MUSIC, 0f);
        Diag.put("remoto.volume", "multimedia a zero (era " + Math.round(v * 100) + " %)");
    }

    /** Rimette il volume multimedia salvato, se nessuno l'ha alzato nel frattempo. */
    private static void restoreVolume(String why) {
        if (qc == null || !prefs().contains(KEY_VOLUME)) return;
        float before = prefs().getFloat(KEY_VOLUME, -1f);
        float now = qc.volume(android.media.AudioManager.STREAM_MUSIC);
        if (now < 0) return;   // non ancora leggibile: si riprova al prossimo giro
        prefs().edit().remove(KEY_VOLUME).commit();
        if (now > 0.02f) {
            Diag.put("remoto.volume", "già alzato a " + Math.round(now * 100) + " %: lasciato (" + why + ")");
            return;
        }
        if (before > 0.001f) qc.setVolume(android.media.AudioManager.STREAM_MUSIC, before);
        Diag.put("remoto.volume", "rimesso " + Math.round(before * 100) + " % (" + why + ")");
    }

    private static android.content.SharedPreferences prefs() {
        return app.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE);
    }

    /** Tasti fisici mentre il silenzio è attivo: chi preme un tasto è in auto. */
    private static void listenKeys(boolean on) {
        if (app == null) return;
        if (on && keys == null) {
            keys = new android.content.BroadcastReceiver() {
                @Override
                public void onReceive(Context c, android.content.Intent i) {
                    if (active) finish("tasto premuto (" + i.getAction() + ")");
                }
            };
            android.content.IntentFilter f = new android.content.IntentFilter(MediaClient.HARD_KEY_ACTION);
            f.addAction(VoceTasto.ACTION_HARDKEY);
            try {
                app.registerReceiver(keys, f);
            } catch (RuntimeException e) {
                Diag.put("remoto.tasti", "ascolto non partito: " + e);
                keys = null;
            }
        } else if (!on && keys != null) {
            try {
                app.unregisterReceiver(keys);
            } catch (IllegalArgumentException e) {
                // già tolto: niente da fare
            }
            keys = null;
        }
    }

    private static void finish(String why) {
        active = false;
        listenKeys(false);
        ended = true;
        Diag.put("remoto.silenzio", "finito: " + why + (pausedByUs ? " · audio ripreso" : ""));
        restoreVolume(why);
        if (pausedByUs && media != null) {
            pausedByUs = false;
            if (!why.startsWith("opzione")) media.resumeIfPaused();
        }
    }
}

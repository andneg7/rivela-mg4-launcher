package com.mg4.launcher.svc;

import android.content.Context;
import android.media.AudioManager;
import android.media.AudioPlaybackConfiguration;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Parcel;
import android.view.KeyEvent;

import com.mg4.launcher.ui.VolumeBar;

import java.util.HashSet;
import java.util.Set;

/**
 * Volume della musica dal joystick destro del volante (23/12/2026, l'utente: «pillola in alto»). Il tasto su/giù
 * (KEYCODE_SWC_UP/DOWN, 297/298) si ferma nel servizio di accessibilità e il volume lo scriviamo noi nel servizio audio
 * dell'auto (ISmartSoundService, setVolume con terzo valore 0): così l'auto non apre la sua barra e noi mostriamo solo
 * la pillola di {@link VolumeBar}. Provato in auto con l'app «Prova Volume» (23/12 01:24).
 * <p>Il tasto resta dell'auto, con le barre di prima, quando il volume da cambiare non è quello della musica (chiamata,
 * navigatore o voce che parla), quando il joystick è sul quadro, a volume zero (muto o silenzio da remoto) e se il
 * servizio non risponde. La manopola non passa da qui: l'auto non la consegna al servizio di accessibilità.
 * <p>Log: {@code volume.volante}.
 */
public final class WheelVolume {
    private static final String PKG = "com.saicmotor.service.systemsettings";
    private static final String CLS = "com.saicmotor.service.systemsettings.SettingsService";
    private static final String ACTION = "com.saicmotor.service.systemsettings.ISmartSoundService";
    private static final String IFACE = "com.saicmotor.sdk.systemsettings.ISmartSoundService";
    private static final int GET_VOLUME = 40, SET_VOLUME = 41;
    /** terzo valore di setVolume: 0 = nessuna barra (l'app MG manda 101 e la barra si apre) */
    private static final int NO_BAR = 0;
    private static final int KEY_UP = 297, KEY_DOWN = 298, SWC_NORMAL = 0, UNKNOWN = -1;

    private static ServiceLink link;
    private static HandlerThread thread;
    private static Handler worker;
    /** ultimo volume della musica noto: letto al collegamento, dopo ogni nostro scatto e a ogni avviso dell'auto */
    private static volatile int known = UNKNOWN;
    /** tasti presi alla pressione: si prende anche il loro rilascio (solo thread principale) */
    private static final Set<Integer> taken = new HashSet<>();
    private static String lastPass = "";

    private WheelVolume() {}

    /** dal servizio di accessibilità, a utente sbloccato */
    public static synchronized void start(Context c) {
        if (link != null) return;
        thread = new HandlerThread("mg4-volume-volante");
        thread.start();
        worker = new Handler(thread.getLooper());
        final Handler w = worker;
        link = new ServiceLink(c, "volumeVolante", ServiceLink.byComponent(PKG, CLS, ACTION));
        link.setOnConnected(() -> w.post(WheelVolume::read));
        link.start();
    }

    public static synchronized void stop() {
        if (link == null) return;
        link.stop();
        link = null;
        worker.removeCallbacksAndMessages(null);
        worker = null;
        thread.quitSafely();
        thread = null;
        known = UNKNOWN;
        taken.clear();
    }

    /** il volume della musica è cambiato, da chiunque (VolumeWatcher) */
    static void changed() {
        Handler w;
        synchronized (WheelVolume.class) { w = worker; }
        if (w != null) w.post(WheelVolume::read);
    }

    /** thread principale; true = tasto nostro, non prosegue verso l'auto */
    static boolean onKey(Context c, KeyEvent e) {
        int code = e.getKeyCode();
        if (code != KEY_UP && code != KEY_DOWN) return false;
        if (e.getAction() == KeyEvent.ACTION_UP) return taken.remove(code);
        if (e.getAction() != KeyEvent.ACTION_DOWN) return taken.contains(code);
        // ripetizioni del tasto tenuto premuto: seguono la prima pressione
        boolean ours = e.getRepeatCount() > 0 ? taken.contains(code) : takes(c);
        if (!ours) {
            taken.remove(code);
            return false;
        }
        Handler w;
        synchronized (WheelVolume.class) { w = worker; }
        if (w == null) return false;
        taken.add(code);
        Context app = c.getApplicationContext();
        int delta = code == KEY_UP ? 1 : -1;
        w.post(() -> step(app, delta));
        return true;
    }

    private static boolean takes(Context c) {
        String why = whyNot(c);
        if (why != null && !why.equals(lastPass)) Diag.put("volume.volante", "lasciato all'auto: " + why);
        lastPass = why == null ? "" : why;
        return why == null;
    }

    /** null = lo scatto è nostro; altrimenti il motivo per cui resta all'auto */
    private static String whyNot(Context c) {
        IBinder b = binder();
        if (b == null) return "servizio audio non collegato";
        if (known <= 0) return known == 0 ? "volume a zero" : "volume non letto";
        if (RemoteQuiet.active()) return "silenzio da remoto";
        if (VolumeBar.quietApp(c)) return "app senza barra davanti";
        int mode = VehicleClient.swcNow();
        if (mode != SWC_NORMAL) return "joystick in modo " + mode;
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return "audio di Android assente";
        if (am.getMode() != AudioManager.MODE_NORMAL) return "chiamata o suoneria";
        // la chiamata Bluetooth dell'auto può non cambiare il modo audio di Android: vale anche l'elenco HFP
        if (!PhoneCalls.current().isEmpty()) return "chiamata dal telefono";
        for (AudioPlaybackConfiguration p : am.getActivePlaybackConfigurations()) {
            int u = p.getAudioAttributes().getUsage();
            // 2/3 chiamata, 6 suoneria, 11 guida vocale, 12 navigatore, 16 assistente: l'auto regola quel volume
            if (u == 2 || u == 3 || u == 6 || u == 11 || u == 12 || u == 16) return "suona l'uso " + u;
        }
        return null;
    }

    private static IBinder binder() {
        ServiceLink l;
        synchronized (WheelVolume.class) { l = link; }
        return l == null ? null : l.binder();
    }

    // ---- thread di lavoro

    private static void read() {
        IBinder b = binder();
        if (b == null) {
            known = UNKNOWN;
            return;
        }
        try {
            Integer v = Rpc.call(b, IFACE, GET_VOLUME, p -> p.writeInt(CarSound.VOL_MEDIA), Parcel::readInt);
            known = v == null ? UNKNOWN : v;
        } catch (Exception e) {
            known = UNKNOWN;   // i prossimi tasti restano all'auto
            Diag.error("volume.volante", "lettura: " + e);
        }
    }

    private static void step(Context app, int delta) {
        read();
        int from = known;
        if (from < 0) return;
        int to = Math.max(0, Math.min(CarSound.MEDIA_MAX, from + delta));
        if (to != from) {
            try {
                Integer ok = Rpc.call(binder(), IFACE, SET_VOLUME, p -> {
                    p.writeInt(CarSound.VOL_MEDIA);
                    p.writeInt(to);
                    p.writeInt(NO_BAR);
                }, Parcel::readInt);
                if (ok == null || ok == 0) {
                    known = UNKNOWN;
                    Diag.error("volume.volante", "scrittura di " + to + " rifiutata");
                    return;
                }
            } catch (Exception e) {
                known = UNKNOWN;
                Diag.error("volume.volante", "scrittura di " + to + ": " + e);
                return;
            }
            known = to;
        }
        Diag.put("volume.volante", from + " → " + to);
        VolumeBar.showSmall(app, to, CarSound.MEDIA_MAX);
    }
}

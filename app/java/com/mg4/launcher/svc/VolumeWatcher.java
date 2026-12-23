package com.mg4.launcher.svc;

import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.os.Binder;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Parcel;

import java.util.ArrayList;
import java.util.List;

/**
 * Scatti del volume dell'auto (nato il 21/11/2026, chat B, come sonda «VolumeProbe»; nome cambiato il 22/11/2026):
 * dal 21/11 fa comparire la barra del volume di Rivela ({@link com.mg4.launcher.ui.VolumeBar}) e scrive nel log.
 * <ul>
 * <li>{@code volume.cambio}: ogni cambio di volume, dal servizio audio dell'auto (callback dei gruppi volume, registrata
 * con un Binder scritto a mano: su Android 9 è {@code ICarVolumeCallback.onGroupVolumeChanged(groupId, flags)}) e dalla
 * trasmissione {@code android.media.VOLUME_CHANGED_ACTION}; gruppo, valore e flag (1 = mostra la barra) quando si
 * leggono.</li>
 * </ul>
 * 23/11/2026 (chat B): tolte le parti di sola diagnosi, a diagnosi finita (log del 21/11): le fotografie delle finestre
 * a ogni scatto ({@code dumpsys window}, log {@code volume.finestra}) e la ricerca dei componenti «volume»
 * ({@code volume.componenti}); il nome dei gruppi si legge una volta al collegamento con l'auto.
 */
public final class VolumeWatcher {
    private static final String CB_DESC = "android.car.media.ICarVolumeCallback";
    private static volatile boolean started;
    /** per la barra del volume Rivela (chat A, 21/11/2026) */
    private static Context appCtx;
    private static Handler bg;
    private static Object car, audio;
    /** gruppi del media, del navigatore e del telefono, letti una volta al collegamento; -1 se non noti */
    private static volatile int[] knownGroups = {-1, -1, -1};
    private static int seq;

    private VolumeWatcher() {}

    public static void start(Context c) {
        if (started) return;
        started = true;
        final Context app = c.getApplicationContext();
        appCtx = app;
        HandlerThread t = new HandlerThread("mg4-sonda-volume");
        t.start();
        bg = new Handler(t.getLooper());
        bg.post(() -> connectCar(app));
        // trasmissione di Android (flussi): arriva anche quando cambia il volume di un flusso
        try {
            IntentFilter f = new IntentFilter("android.media.VOLUME_CHANGED_ACTION");
            app.registerReceiver(new BroadcastReceiver() {
                @Override
                public void onReceive(Context ctx, Intent i) {
                    int stream = i.getIntExtra("android.media.EXTRA_VOLUME_STREAM_TYPE", -1);
                    int v = i.getIntExtra("android.media.EXTRA_VOLUME_STREAM_VALUE", -1);
                    int prev = i.getIntExtra("android.media.EXTRA_PREV_VOLUME_STREAM_VALUE", -1);
                    changed("android flusso " + stream + " · " + prev + " → " + v);
                    // emulatore (demo): senza l'auto la barra si prova con i tasti del volume di Android
                    if (stream == 3 && Demo.wanted(ctx)) {
                        android.media.AudioManager am = (android.media.AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
                        int max = am == null ? 15 : am.getStreamMaxVolume(3);
                        com.mg4.launcher.ui.VolumeBar.show(ctx, 0, v, max, 1, false);
                    }
                }
            }, f, null, bg);
        } catch (Throwable e) {
            Diag.put("volume.cambio", "trasmissione non registrata: " + e.getClass().getSimpleName());
        }
    }

    // ---- servizio audio dell'auto

    private static void connectCar(Context app) {
        try {
            final Class<?> carCls = Class.forName("android.car.Car");
            ServiceConnection conn = new ServiceConnection() {
                @Override public void onServiceConnected(ComponentName n, IBinder b) { bg.post(() -> register(carCls)); }
                @Override public void onServiceDisconnected(ComponentName n) { audio = null; }
            };
            car = carCls.getMethod("createCar", Context.class, ServiceConnection.class).invoke(null, app, conn);
            carCls.getMethod("connect").invoke(car);
        } catch (Throwable e) {
            Diag.put("volume.cambio", "auto non collegata: " + cause(e));
        }
    }

    private static void register(Class<?> carCls) {
        try {
            audio = carCls.getMethod("getCarManager", String.class).invoke(car, "audio");
            if (audio == null) { Diag.put("volume.cambio", "gestore audio dell'auto assente"); return; }
            readGroups();
            IBinder cb = new Binder() {
                @Override
                protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
                    if (code == INTERFACE_TRANSACTION) { reply.writeString(CB_DESC); return true; }
                    try {
                        data.enforceInterface(CB_DESC);
                        List<Integer> a = new ArrayList<>();
                        int avail = data.dataAvail();
                        while (data.dataAvail() >= 4 && a.size() < 8) a.add(data.readInt());
                        // 21/11 sera: su SWI68 l'ordine non è (gruppo, flag) (arrivava «gruppo 4097 · flag 1»,
                        // 4097 = 0x1001 = SHOW_UI + FROM_KEY): si scrivono il codice e gli interi grezzi, poi per
                        // ognuno il volume del gruppo con quel numero se è un gruppo valido
                        StringBuilder sb = new StringBuilder("auto codice ").append(code).append(" · byte ").append(avail)
                                .append(" · interi ").append(a);
                        StringBuilder hex = new StringBuilder();
                        for (int x : a) hex.append(hex.length() == 0 ? "" : ",").append("0x").append(Integer.toHexString(x));
                        sb.append(" (").append(hex).append(')');
                        // 21/11 sera (log 21:19): formato SWI68 = (gruppo, flag, terzo sempre 1); gruppo 0 = media,
                        // flag 0x1001 = SHOW_UI + FROM_KEY, uguale per volante e manopola
                        // barra del volume Rivela: (gruppo, flag, uso), solo se l'auto chiede di mostrare la barra
                        if (code == 1 && a.size() >= 2 && (a.get(1) & 1) != 0 && appCtx != null) {
                            int[] vm = groupValue(a.get(0));
                            com.mg4.launcher.ui.VolumeBar.show(appCtx, a.get(0), vm[0], vm[1], a.size() >= 3 ? a.get(2) : -1, false);
                        }
                        if (code == 1 && a.size() >= 2) {
                            WheelVolume.changed();
                            int g = a.get(0), fl = a.get(1);
                            // 24/11/2026 (chat N): volume girato dal volante o dalla manopola = qualcuno è in auto
                            if ((fl & 0x1000) != 0) RemoteQuiet.userVolumeKey();
                            sb.append(" → gruppo ").append(g).append(' ').append(groupName(g)).append(" = ").append(groupVolume(g))
                                    .append(" · flag 0x").append(Integer.toHexString(fl))
                                    .append((fl & 1) != 0 ? " SHOW_UI" : "").append((fl & 0x1000) != 0 ? " FROM_KEY" : "");
                            if (a.size() >= 3) sb.append(" · terzo ").append(a.get(2));
                        }
                        changed(sb.toString());
                    } catch (Throwable e) {
                        Diag.put("volume.cambio", "callback illeggibile: " + cause(e));
                    }
                    return true;
                }
            };
            boolean ok = false;
            try {
                audio.getClass().getMethod("registerVolumeCallback", IBinder.class).invoke(audio, cb);
                ok = true;
            } catch (NoSuchMethodException e) {
                // Android 10+: il metodo pubblico vuole un'altra classe; si passa dal servizio interno
                java.lang.reflect.Field f = audio.getClass().getDeclaredField("mService");
                f.setAccessible(true);
                Object svc = f.get(audio);
                svc.getClass().getMethod("registerVolumeCallback", IBinder.class).invoke(svc, cb);
                ok = true;
            }
            Diag.put("volume.ascolto", ok ? "callback dei gruppi volume registrata" : "callback non registrata");
        } catch (Throwable e) {
            Diag.put("volume.ascolto", "callback non registrata: " + cause(e));
        }
    }

    /** usi principali (media 1, navigatore 12, telefono 2) e nomi dei loro gruppi */
    private static final int[] USAGES = {1, 12, 2};
    private static final String[] USAGE_NAMES = {"(media)", "(navigatore)", "(telefono)"};

    /** una volta al collegamento: il gruppo di ogni uso principale, se il servizio lo dice */
    private static void readGroups() {
        int[] g = {-1, -1, -1};
        for (int i = 0; i < USAGES.length; i++) {
            try {
                g[i] = (Integer) audio.getClass().getMethod("getVolumeGroupIdForUsage", int.class).invoke(audio, USAGES[i]);
            } catch (Throwable ignored) {
                // metodo assente o uso sconosciuto su questa unità: il gruppo resta senza nome nel log
            }
        }
        knownGroups = g;
    }

    /** nome del gruppo dal suo uso principale, dai gruppi letti al collegamento */
    private static String groupName(int g) {
        int[] k = knownGroups;
        for (int i = 0; i < k.length; i++) if (k[i] == g && g >= 0) return USAGE_NAMES[i];
        return "";
    }

    /** {valore, massimo} del gruppo; -1 se non letti */
    private static int[] groupValue(int g) {
        Object m = audio;
        if (m == null) return new int[]{-1, -1};
        try {
            int v = (Integer) m.getClass().getMethod("getGroupVolume", int.class).invoke(m, g);
            int max = (Integer) m.getClass().getMethod("getGroupMaxVolume", int.class).invoke(m, g);
            return new int[]{v, max};
        } catch (Throwable e) {
            return new int[]{-1, -1};
        }
    }

    private static String groupVolume(int g) {
        Object m = audio;
        if (m == null) return "?";
        try {
            int v = (Integer) m.getClass().getMethod("getGroupVolume", int.class).invoke(m, g);
            int max = (Integer) m.getClass().getMethod("getGroupMaxVolume", int.class).invoke(m, g);
            return v + "/" + max;
        } catch (Throwable e) {
            return "?";
        }
    }

    // ---- a ogni cambio: una riga nel log

    private static void changed(String what) {
        seq++;
        Diag.put("volume.cambio", "#" + seq + " " + what);
    }

    private static String cause(Throwable e) {
        Throwable c = e instanceof java.lang.reflect.InvocationTargetException && e.getCause() != null ? e.getCause() : e;
        return c.getClass().getSimpleName() + (c.getMessage() != null ? " " + c.getMessage() : "");
    }
}

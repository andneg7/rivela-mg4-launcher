package com.mg4.launcher.svc;

import android.bluetooth.BluetoothAdapter;
import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.net.wifi.WifiManager;
import android.provider.Settings;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * Versione privata: comandi del pannello rapido (swipe dal bordo in alto), come il pannello del launcher MG.
 * <ul>
 *   <li>luminosità e volumi: impostazioni e volumi di Android (il launcher ha i permessi di sistema);</li>
 *   <li>Wi-Fi, Bluetooth: comandi di Android; hotspot: stato letto, il tocco apre la pagina di Android;</li>
 *   <li>dati mobili: interruttore MG «Intrattenimento online» del servizio impostazioni MG;</li>
 *   <li>schermo spento: lo stesso ordine che il SystemUI riceve dal suo interruttore (com.saicmotor.screen.off);</li>
 *   <li>spegni auto: proprietà 0x2140d70f = 2, come il pulsante del pannello originale; solo da fermo;</li>
 *   <li>ESC: VehicleControlManager dell'SDK SAIC caricato dal launcher originale (getEspSwitch / setEspSwitch).</li>
 * </ul>
 * AUTO HOLD e MG Pilot: i nomi dei comandi non sono ancora noti; {@link #diagnose} scrive nel log i metodi dei gestori
 * dell'SDK per trovarli (solo lettura dei nomi, nessun comando).
 */
public final class QuickControls {
    private static final String LEGACY_LAUNCHER = "com.saicmotor.hmi.launcher";
    private static final String CONTROL_CLASS = "com.saicmotor.sdk.vehiclesettings.manager.VehicleControlManager";
    private static final String SETTING_CLASS = "com.saicmotor.sdk.vehiclesettings.manager.VehicleSettingManager";
    private static final int POWER_MODE = 557897487;   // 0x2140d70f: 2 = spegni (SystemUI originale)

    /** Volumi del pannello: multimedia, voce del navigatore, telefono. */
    public static final int[] STREAMS = {AudioManager.STREAM_MUSIC, AudioManager.STREAM_NOTIFICATION, AudioManager.STREAM_VOICE_CALL};

    private final Context ctx;
    private volatile Object control;

    public QuickControls(Context c) {
        ctx = c.getApplicationContext();
        connectAudio();
    }

    // ---- luminosità --------------------------------------------------------------------------

    /** 0..1, -1 se non leggibile. */
    public float brightness() {
        try {
            return Settings.System.getInt(ctx.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS) / 255f;
        } catch (Exception e) {
            return -1;
        }
    }

    public void setBrightness(float v) {
        try {
            if (Settings.System.getInt(ctx.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE, 0) != Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL) {
                Settings.System.putInt(ctx.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
                Diag.put("pannello.luminosità", "modo automatico spento dal pannello");
            }
            Settings.System.putInt(ctx.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, Math.max(5, Math.min(255, Math.round(v * 255))));
        } catch (Exception e) {
            Diag.put("pannello.luminosità", "errore: " + e);
        }
    }

    // ---- volumi ------------------------------------------------------------------------------

    // I volumi dell'auto non sono i flussi di Android (tutti al massimo 15/15 e senza effetto): li regola il
    // CarAudioService con i "gruppi volume". Multimedia = USAGE_MEDIA (1), navigatore = guida (12), telefono = voce (2).
    private static final int[] USAGES = {1, 12, 2};
    private final int[] group = {-1, -1, -1};
    private volatile Object audioMgr;
    private Object carObj;

    private int slot(int stream) {
        for (int i = 0; i < STREAMS.length; i++) if (STREAMS[i] == stream) return i;
        return -1;
    }

    /** Collegamento al gestore audio dell'auto (in background: il pannello lo trova pronto alla prima apertura). */
    public synchronized void connectAudio() {
        if (carObj != null) return;
        try {
            final Class<?> carCls = Class.forName("android.car.Car");
            android.content.ServiceConnection conn = new android.content.ServiceConnection() {
                @Override public void onServiceConnected(android.content.ComponentName n, android.os.IBinder b) {
                    new Thread(() -> readGroups(carCls), "mg4-volumi").start();
                }
                @Override public void onServiceDisconnected(android.content.ComponentName n) {
                    audioMgr = null;
                    synchronized (QuickControls.this) { carObj = null; }
                }
            };
            carObj = carCls.getMethod("createCar", Context.class, android.content.ServiceConnection.class).invoke(null, ctx, conn);
            carCls.getMethod("connect").invoke(carObj);
        } catch (Throwable t) {
            Diag.put("pannello.volumiAuto", "non disponibile: " + t.getClass().getSimpleName());
        }
    }

    private void readGroups(Class<?> carCls) {
        try {
            Object m = carCls.getMethod("getCarManager", String.class).invoke(carObj, "audio");
            if (m == null) { Diag.put("pannello.volumiAuto", "gestore audio dell'auto assente"); return; }
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < USAGES.length; i++) {
                group[i] = (Integer) m.getClass().getMethod("getVolumeGroupIdForUsage", int.class).invoke(m, USAGES[i]);
                int g = group[i];
                sb.append(i == 0 ? "" : " · ").append(new String[]{"media", "navigatore", "telefono"}[i]).append(" gruppo ").append(g);
                if (g >= 0) {
                    sb.append(" ").append((Integer) m.getClass().getMethod("getGroupVolume", int.class).invoke(m, g))
                      .append("/").append((Integer) m.getClass().getMethod("getGroupMaxVolume", int.class).invoke(m, g));
                }
            }
            audioMgr = m;
            Diag.put("pannello.volumiAuto", sb.toString());
        } catch (Throwable t) {
            Throwable c = t instanceof java.lang.reflect.InvocationTargetException && t.getCause() != null ? t.getCause() : t;
            Diag.put("pannello.volumiAuto", "errore: " + c.getClass().getSimpleName() + (c.getMessage() != null ? " " + c.getMessage() : ""));
        }
    }

    private int[] range(Object m, int g) throws Exception {
        int lo = (Integer) m.getClass().getMethod("getGroupMinVolume", int.class).invoke(m, g);
        int hi = (Integer) m.getClass().getMethod("getGroupMaxVolume", int.class).invoke(m, g);
        return new int[]{lo, hi};
    }

    public float volume(int stream) {
        int i = slot(stream);
        Object m = audioMgr;
        if (m != null && i >= 0 && group[i] >= 0) {
            try {
                int[] r = range(m, group[i]);
                int v = (Integer) m.getClass().getMethod("getGroupVolume", int.class).invoke(m, group[i]);
                return r[1] > r[0] ? (v - r[0]) / (float) (r[1] - r[0]) : -1;
            } catch (Throwable ignored) { /* volume del gruppo non leggibile: -1 = non noto */ }
        }
        return -1;   // senza il volume reale dell'auto la barra resta spenta
    }

    public void setVolume(int stream, float v) {
        int i = slot(stream);
        Object m = audioMgr;
        if (m == null || i < 0 || group[i] < 0) return;
        try {
            int[] r = range(m, group[i]);
            int idx = r[0] + Math.round(Math.max(0, Math.min(1, v)) * (r[1] - r[0]));
            m.getClass().getMethod("setGroupVolume", int.class, int.class, int.class).invoke(m, group[i], idx, 0);
        } catch (Throwable t) {
            Throwable c = t instanceof java.lang.reflect.InvocationTargetException && t.getCause() != null ? t.getCause() : t;
            Diag.put("pannello.volume" + stream, "errore: " + c.getClass().getSimpleName() + (c.getMessage() != null ? " " + c.getMessage() : ""));
        }
    }

    // ---- connessioni -------------------------------------------------------------------------

    public boolean wifiOn() {
        try {
            return ((WifiManager) ctx.getSystemService(Context.WIFI_SERVICE)).isWifiEnabled();
        } catch (Exception e) {
            return false;
        }
    }

    @SuppressWarnings("deprecation")
    public void setWifi(boolean on) {
        try {
            ((WifiManager) ctx.getSystemService(Context.WIFI_SERVICE)).setWifiEnabled(on);
        } catch (Exception e) {
            Diag.put("pannello.wifi", "errore: " + e);
        }
    }

    public boolean btOn() {
        BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
        return a != null && a.isEnabled();
    }

    public void setBt(boolean on) {
        try {
            BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
            if (a == null) return;
            if (on) a.enable();
            else a.disable();
        } catch (Exception e) {
            Diag.put("pannello.bluetooth", "errore: " + e);
        }
    }

    /** Hotspot acceso (metodo nascosto di WifiManager). */
    public boolean hotspotOn() {
        try {
            WifiManager w = (WifiManager) ctx.getSystemService(Context.WIFI_SERVICE);
            Method m = w.getClass().getMethod("isWifiApEnabled");
            return (Boolean) m.invoke(w);
        } catch (Throwable e) {
            return false;
        }
    }

    /** Pagina dell'hotspot di Android (con il suo interruttore). */
    public void openHotspot() {
        Intent i = new Intent().setClassName("com.android.settings", "com.android.settings.Settings$TetherSettingsActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            ctx.startActivity(i);
        } catch (Exception e) {
            try {
                ctx.startActivity(new Intent(Settings.ACTION_WIRELESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Exception ignored) {
                // nessuna schermata delle impostazioni di rete: il tasto non fa niente
            }
        }
    }

    // ---- dati mobili (01/12/2026) ------------------------------------------------------------
    // L'unità non ha una rete mobile di Android (il 4G è la rete cablata tbox0 della T-Box): TelephonyManager non serve.
    // L'interruttore è quello di Impostazioni MG › Gestione del traffico dati («Intrattenimento online», APN2 della
    // T-Box), nel servizio impostazioni MG che il launcher legge già all'avvio (NetPriority, log rete.datiMobili).
    // Codici dell'AIDL presi dal firmware R67 (IDataUsageService$Stub): setDataEnabled(boolean) = 3, getDataEnabled() = 4.

    private static final String DATA_PKG = "com.saicmotor.service.systemsettings";
    private static final String DATA_ACTION = DATA_PKG + ".IDataUsageService";
    private static final String DATA_TOKEN = "com.saicmotor.sdk.systemsettings.IDataUsageService";
    private static final int DATA_SET = 3, DATA_GET = 4;

    private interface BinderCall {
        void run(android.os.IBinder b) throws Exception;
    }

    /** Dati mobili: 1 accesi, 0 spenti, null se il servizio MG non risponde. Bloccante (fino a 3 s): mai dal thread principale. */
    public Integer mobileData() {
        final int[] v = {-1};
        boolean ok = dataCall("lettura", b -> {
            android.os.Parcel d = android.os.Parcel.obtain(), r = android.os.Parcel.obtain();
            try {
                d.writeInterfaceToken(DATA_TOKEN);
                b.transact(DATA_GET, d, r, 0);
                r.readException();
                v[0] = r.readInt();
            } finally {
                d.recycle();
                r.recycle();
            }
        });
        return ok && (v[0] == 0 || v[0] == 1) ? v[0] : null;
    }

    /** Accende o spegne i dati mobili; false se il comando non è arrivato al servizio. Bloccante, come {@link #mobileData}. */
    public boolean setMobileData(boolean on) {
        boolean ok = dataCall("comando", b -> {
            android.os.Parcel d = android.os.Parcel.obtain(), r = android.os.Parcel.obtain();
            try {
                d.writeInterfaceToken(DATA_TOKEN);
                d.writeInt(on ? 1 : 0);
                b.transact(DATA_SET, d, r, 0);
                r.readException();
            } finally {
                d.recycle();
                r.recycle();
            }
        });
        if (ok) Diag.put("pannello.datiMobili", "comando " + (on ? "accendi" : "spegni") + " inviato");
        return ok;
    }

    /** Collega il servizio impostazioni MG, fa una chiamata e lo scollega sempre. */
    private boolean dataCall(String what, BinderCall call) {
        final java.util.concurrent.CountDownLatch ready = new java.util.concurrent.CountDownLatch(1);
        final android.os.IBinder[] got = new android.os.IBinder[1];
        android.content.ServiceConnection conn = new android.content.ServiceConnection() {
            @Override public void onServiceConnected(android.content.ComponentName n, android.os.IBinder b) {
                got[0] = b;
                ready.countDown();
            }
            @Override public void onServiceDisconnected(android.content.ComponentName n) { }
        };
        Intent i = new Intent(DATA_ACTION).setComponent(new android.content.ComponentName(DATA_PKG, DATA_PKG + ".SettingsService"));
        boolean bound = false;
        try {
            bound = ctx.bindService(i, conn, Context.BIND_AUTO_CREATE);
            if (!bound) {
                Diag.put("pannello.datiMobili", what + ": servizio impostazioni MG non trovato");
                return false;
            }
            if (!ready.await(3, java.util.concurrent.TimeUnit.SECONDS) || got[0] == null) {
                Diag.put("pannello.datiMobili", what + ": il servizio impostazioni MG non risponde in 3 s");
                return false;
            }
            call.run(got[0]);
            return true;
        } catch (Throwable e) {
            Diag.put("pannello.datiMobili", what + ": " + e);
            return false;
        } finally {
            if (bound) {
                try {
                    ctx.unbindService(conn);
                } catch (Throwable e) {
                    Diag.put("pannello.datiMobili", "scollegamento: " + e);
                }
            }
        }
    }

    // ---- schermo e auto ----------------------------------------------------------------------

    /** Spegne lo schermo centrale come l'interruttore originale (un tocco o un tasto lo riaccendono). */
    public void screenOff() {
        try {
            Intent i = new Intent("com.saicmotor.screen.off").putExtra("pid", android.os.Process.myPid())
                    .putExtra("showTime", false).putExtra("theme", 0);
            ctx.sendBroadcast(i);
            Diag.put("pannello.schermo", "spento " + new java.util.Date());
        } catch (Exception e) {
            Diag.put("pannello.schermo", "errore: " + e);
        }
    }

    /** Spegne l'auto (solo da fermo); false se rifiutato. */
    public boolean powerOff(CarProps props) {
        float v = VehicleClient.speedKmh();
        if (Float.isNaN(v) || v > 1f) {
            Diag.put("pannello.spegniAuto", "rifiutato: velocità " + v);
            return false;
        }
        boolean ok = props != null && props.setIntArea(POWER_MODE, 0, 2);
        Diag.put("pannello.spegniAuto", ok ? "inviato" : "non inviato");
        return ok;
    }

    /** ESC attivo (true), spento (false) o null se l'auto non risponde (canale diretto del servizio veicolo). */
    public Boolean escActive() {
        VehicleClient v = VehicleClient.instance;
        return v == null ? null : v.espActive();
    }

    /** Il comando è una pressione (valore 1), come l'interruttore del menu MG. */
    public boolean toggleEsc() {
        VehicleClient v = VehicleClient.instance;
        return v != null && v.pressEsp();
    }

    /** AUTO HOLD acceso (true), spento (false) o null se l'auto non risponde. */
    public Boolean autoHoldOn() {
        VehicleClient v = VehicleClient.instance;
        return v == null ? null : v.autoHoldOn();
    }

    public boolean setAutoHold(boolean on) {
        VehicleClient v = VehicleClient.instance;
        return v != null && v.setAutoHold(on);
    }

    /**
     * Assistente vocale, solo lettura: posizione dei quattro finestrini come la dà l'SDK dell'auto (per capire i valori
     * prima di provare i comandi). Non muove niente.
     */
    public String finestrini() {
        Object ctl = control();
        if (ctl == null) return "gestore dell'auto assente";
        StringBuilder sb = new StringBuilder();
        for (String m : new String[]{"getDriveWindow", "getPassengerWindow", "getLeftRearWindow", "getRightRearWindow"}) {
            try {
                sb.append(m.substring(3)).append(' ').append(ctl.getClass().getMethod(m).invoke(ctl)).append(" · ");
            } catch (Throwable e) {
                Throwable c = e.getCause() != null ? e.getCause() : e;
                sb.append(m.substring(3)).append(' ').append(c.getClass().getSimpleName()).append(" · ");
            }
        }
        return sb.toString();
    }

    private long controlTried;

    /** Gestore ESC; se il primo tentativo fallisce (servizi non ancora pronti) si riprova dopo 15 s. */
    private synchronized Object control() {
        if (control == null && android.os.SystemClock.uptimeMillis() - controlTried > 15000) {
            controlTried = android.os.SystemClock.uptimeMillis();
            control = sdkManager(CONTROL_CLASS);
        }
        return control;
    }

    /** Gestore dell'SDK SAIC preso dal launcher originale (codice del suo pacchetto). */
    private Object sdkManager(String className) {
        try {
            Context lc = ctx.createPackageContext(LEGACY_LAUNCHER, Context.CONTEXT_INCLUDE_CODE | Context.CONTEXT_IGNORE_SECURITY);
            Class<?> cls = lc.getClassLoader().loadClass(className);
            Object inst = null;
            try {
                inst = cls.getMethod("getInstance").invoke(null);
            } catch (Throwable ignored) {
                // classe senza getInstance(): si prova il costruttore
            }
            for (Method m : cls.getMethods()) {
                if (!m.getName().equals("init") || m.getParameterTypes().length != 2 || !Context.class.isAssignableFrom(m.getParameterTypes()[0]))
                    continue;
                Class<?> lt = m.getParameterTypes()[1];
                if (!lt.isInterface()) break;   // ascoltatore che non si può simulare: niente init
                Object listener = java.lang.reflect.Proxy.newProxyInstance(lt.getClassLoader(), new Class<?>[]{lt}, (p, mm, a) -> {
                    // metodi di Object e valori predefiniti: la libreria non deve mai ricevere un null dove aspetta un numero
                    switch (mm.getName()) {
                        case "hashCode": return System.identityHashCode(p);
                        case "equals": return a != null && a.length == 1 && a[0] == p;
                        case "toString": return "mg4-launcher";
                        default: break;
                    }
                    Class<?> r = mm.getReturnType();
                    if (r == boolean.class) return false;
                    if (r == int.class) return 0;
                    if (r == long.class) return 0L;
                    if (r == float.class) return 0f;
                    if (r == double.class) return 0d;
                    if (r == short.class) return (short) 0;
                    if (r == byte.class) return (byte) 0;
                    if (r == char.class) return (char) 0;
                    return null;
                });
                try {
                    m.invoke(null, ctx, listener);
                } catch (Throwable e) {
                    Diag.put("pannello.sdk." + cls.getSimpleName(), "init: " + (e.getCause() != null ? e.getCause() : e));
                }
                break;
            }
            if (inst == null) {
                try {
                    inst = cls.getMethod("getInstance").invoke(null);
                } catch (Throwable ignored) {
                    // classe senza getInstance(): resta null
                }
            }
            return inst;
        } catch (Throwable e) {
            Diag.put("pannello.sdk", className.substring(className.lastIndexOf('.') + 1) + ": " + e);
            return null;
        }
    }

    /**
     * Diagnostica (solo lettura): nomi dei metodi dei gestori VehicleControl / VehicleSetting dell'SDK e volumi di
     * Android, per trovare AUTO HOLD e MG Pilot e capire quale volume è la voce del navigatore.
     */
    public void diagnose() {
        new Thread(() -> {
            try {
                for (String cn : new String[]{CONTROL_CLASS, SETTING_CLASS}) {
                    String key = "diag.sdk." + cn.substring(cn.lastIndexOf('.') + 1);
                    try {
                        Context lc = ctx.createPackageContext(LEGACY_LAUNCHER, Context.CONTEXT_INCLUDE_CODE | Context.CONTEXT_IGNORE_SECURITY);
                        Class<?> cls = lc.getClassLoader().loadClass(cn);
                        List<String> names = new ArrayList<>();
                        for (Method m : cls.getDeclaredMethods()) {
                            StringBuilder s = new StringBuilder(m.getName()).append('(');
                            Class<?>[] p = m.getParameterTypes();
                            for (int i = 0; i < p.length; i++) s.append(i == 0 ? "" : ",").append(p[i].getSimpleName());
                            names.add(s.append(')').toString());
                        }
                        java.util.Collections.sort(names);
                        Diag.put(key, names.size() + " metodi: " + android.text.TextUtils.join(" ", names));
                    } catch (Throwable e) {
                        Diag.put(key, "non trovato: " + e);
                    }
                }
                AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
                StringBuilder v = new StringBuilder();
                for (int s = 0; s <= 10; s++) {
                    try {
                        v.append(s).append('=').append(am.getStreamVolume(s)).append('/').append(am.getStreamMaxVolume(s)).append(' ');
                    } catch (Throwable ignored) {
                        // flusso audio che l'auto non ha: saltato (solo diagnosi)
                    }
                }
                Diag.put("diag.volumi", v.toString().trim());
                Diag.put("diag.luminosità", brightness() < 0 ? "non leggibile" : String.valueOf(Math.round(brightness() * 255)));
            } catch (Throwable e) {
                Diag.put("diag.pannello", "errore: " + e);
            }
        }, "mg4-diag-pannello").start();
    }
}

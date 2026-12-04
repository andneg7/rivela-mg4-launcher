package com.mg4.launcher.svc;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * 1.0.1.151: telefono «in attesa» per leggere il dongle OBD (idea dell'utente, 15/11). Con il telefono collegato in
 * vivavoce la radio dell'auto quasi mai riesce a collegarsi al dongle (log del 13/11: errore 133). Per il tempo della
 * lettura il telefono si stacca: per vivavoce (HFP), musica Bluetooth (A2DP) e messaggi (MAP) la priorità del telefono
 * va a «spento» (così non si ricollega da solo) e il collegamento si chiude; finita la lettura la priorità torna com'era
 * e si chiede al telefono di ricollegarsi.
 * Sicurezze: mai durante una chiamata; al massimo 90 s, poi il telefono si riammette comunque; quello che si è cambiato
 * si scrive nelle preferenze prima di farlo, e al riavvio del launcher ({@link #restoreIfPending}) si rimette a posto.
 * Le funzioni per priorità e collegamento sono nascoste in Android 9: si chiamano per nome e servono i permessi
 * BLUETOOTH_PRIVILEGED / BLUETOOTH_ADMIN (firma di sistema). Se l'unità non li concede, non si tocca niente e il log lo dice.
 */
public final class PhoneHold {
    private PhoneHold() { }

    public interface Done { void done(boolean ok, String message); }

    // profili Bluetooth di Android 9 (costanti nascoste di BluetoothProfile)
    private static final int A2DP_SINK = 11, HEADSET_CLIENT = 16, MAP_CLIENT = 18;
    private static final int[] PROFILES = {HEADSET_CLIENT, A2DP_SINK, MAP_CLIENT};
    private static final String[] NAMES = {"vivavoce", "musica", "messaggi"};
    private static final int PRIORITY_OFF = 0, PRIORITY_ON = 100;
    private static final long MAX_HOLD_MS = 90_000;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final BluetoothProfile[] proxies = new BluetoothProfile[PROFILES.length];
    private static volatile boolean held;
    private static Context app;

    private static SharedPreferences sp(Context c) { return c.getSharedPreferences("telefono_attesa", Context.MODE_PRIVATE); }

    private static boolean it() { return com.mg4.launcher.L.it(); }

    /** Stacca il telefono; cb sul thread principale: ok = telefono staccato (o già non collegato). */
    public static void hold(Context ctx, Done cb) {
        app = ctx.getApplicationContext();
        if (!PhoneCalls.current().isEmpty()) {
            cb.done(false, it() ? "Chiamata in corso: riprova dopo" : "Call in progress: try again later");
            return;
        }
        String perms = "privilegiato " + granted("android.permission.BLUETOOTH_PRIVILEGED") + " · admin " + granted("android.permission.BLUETOOTH_ADMIN");
        Diag.put("telefonoAttesa.permessi", perms);
        BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
        if (a == null || !a.isEnabled()) {
            cb.done(false, it() ? "Bluetooth spento" : "Bluetooth is off");
            return;
        }
        withProxies(a, () -> new Thread(() -> {
            List<String> saved = new ArrayList<>();
            String err = null;
            int touched = 0;
            try {
                for (int i = 0; i < PROFILES.length; i++) {
                    BluetoothProfile p = proxies[i];
                    if (p == null) continue;
                    for (BluetoothDevice d : p.getConnectedDevices()) {
                        Object pr = call(p, "getPriority", d);
                        int old = pr instanceof Integer ? (Integer) pr : PRIORITY_ON;
                        saved.add(PROFILES[i] + "|" + d.getAddress() + "|" + old);
                        // prima si scrive, poi si cambia: se il launcher si chiude a metà, al riavvio si rimette a posto
                        sp(app).edit().putString("salvati", android.text.TextUtils.join(";", saved)).commit();
                        Object r1 = call(p, "setPriority", d, PRIORITY_OFF);
                        Object r2 = call(p, "disconnect", d);
                        Diag.put("telefonoAttesa." + NAMES[i], d.getAddress().substring(Math.max(0, d.getAddress().length() - 5))
                                + " · priorità " + old + " → 0 (" + r1 + ") · scollegato (" + r2 + ")");
                        touched++;
                    }
                }
                if (touched > 0) {
                    held = true;
                    MAIN.postDelayed(SAFETY, MAX_HOLD_MS);
                    // si aspetta che il vivavoce sia davvero staccato (al massimo 8 s)
                    long end = System.currentTimeMillis() + 8000;
                    while (PhoneCalls.phoneConnected() && System.currentTimeMillis() < end) Thread.sleep(250);
                    if (PhoneCalls.phoneConnected()) err = it() ? "Il telefono non si è staccato" : "The phone did not disconnect";
                }
            } catch (SecurityException e) {
                err = (it() ? "L'auto non permette di staccare il telefono" : "The car does not allow disconnecting the phone");
                Diag.error("telefonoAttesa", "permesso negato: " + e.getMessage());
            } catch (Throwable e) {
                Throwable t = e instanceof java.lang.reflect.InvocationTargetException && e.getCause() != null ? e.getCause() : e;
                err = (it() ? "Telefono non staccato: " : "Phone not disconnected: ") + t.getClass().getSimpleName();
                Diag.error("telefonoAttesa", String.valueOf(t));
            }
            Diag.put("telefonoAttesa", err == null ? "telefono in attesa (" + touched + " collegamenti chiusi)" : "non riuscito: " + err);
            final String fe = err;
            MAIN.post(() -> {
                if (fe != null) release(app);
                cb.done(fe == null, fe);
            });
        }, "mg4-telefono-attesa").start());
    }

    /** Riammette il telefono: priorità com'era e richiesta di ricollegarsi. Si può chiamare sempre (senza attesa non fa niente). */
    public static void release(Context ctx) {
        app = ctx.getApplicationContext();
        MAIN.removeCallbacks(SAFETY);
        final String s = sp(app).getString("salvati", "");
        held = false;
        if (s.isEmpty()) return;
        BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
        if (a == null) return;
        withProxies(a, () -> new Thread(() -> {
            boolean allOk = true;
            for (String e : s.split(";")) {
                try {
                    String[] f = e.split("\\|");
                    int prof = Integer.parseInt(f[0]), old = Integer.parseInt(f[2]);
                    BluetoothProfile p = proxyFor(prof);
                    if (p == null) { allOk = false; continue; }
                    BluetoothDevice d = a.getRemoteDevice(f[1]);
                    Object r1 = call(p, "setPriority", d, old > 0 ? old : PRIORITY_ON);
                    Object r2 = call(p, "connect", d);
                    Diag.put("telefonoAttesa.ripristino." + prof, "priorità → " + (old > 0 ? old : PRIORITY_ON) + " (" + r1 + ") · ricollego (" + r2 + ")");
                } catch (Throwable t) {
                    allOk = false;
                    Diag.error("telefonoAttesa.ripristino", String.valueOf(t));
                }
            }
            if (allOk) sp(app).edit().remove("salvati").commit();
            Diag.put("telefonoAttesa", allOk ? "telefono riammesso" : "riammissione incompleta: si riprova al prossimo avvio");
        }, "mg4-telefono-ripristino").start());
    }

    /** All'avvio del launcher: se un'attesa non era stata chiusa (launcher fermato a metà), si rimette tutto a posto. */
    public static void restoreIfPending(Context ctx) {
        if (!sp(ctx).getString("salvati", "").isEmpty()) {
            Diag.put("telefonoAttesa", "attesa rimasta aperta: riammetto il telefono");
            release(ctx);
        }
    }

    private static final Runnable SAFETY = () -> {
        if (!held || app == null) return;
        Diag.put("telefonoAttesa", "90 s passati: riammetto il telefono");
        release(app);
    };

    // ---- profili e funzioni nascoste

    private static BluetoothProfile proxyFor(int prof) {
        for (int i = 0; i < PROFILES.length; i++) if (PROFILES[i] == prof) return proxies[i];
        return null;
    }

    /** Apre i profili che mancano e poi esegue r (sul thread principale), al massimo dopo 3 s. */
    private static void withProxies(BluetoothAdapter a, Runnable r) {
        final int[] waiting = {0};
        final boolean[] ran = {false};
        final Runnable once = () -> { if (!ran[0]) { ran[0] = true; r.run(); } };
        for (int i = 0; i < PROFILES.length; i++) {
            if (proxies[i] != null) continue;
            final int k = i;
            waiting[0]++;
            boolean ok;
            try {
                ok = a.getProfileProxy(app, new BluetoothProfile.ServiceListener() {
                    @Override public void onServiceConnected(int profile, BluetoothProfile proxy) {
                        proxies[k] = proxy;
                        if (--waiting[0] == 0) MAIN.post(once);
                    }

                    @Override public void onServiceDisconnected(int profile) { proxies[k] = null; }
                }, PROFILES[i]);
            } catch (Throwable t) {
                ok = false;
            }
            if (!ok) waiting[0]--;
        }
        if (waiting[0] <= 0) MAIN.post(once);
        else MAIN.postDelayed(once, 3000);
    }

    private static Object call(Object target, String name, Object... args) throws Exception {
        Class<?>[] types = new Class<?>[args.length];
        for (int i = 0; i < args.length; i++) types[i] = args[i] instanceof Integer ? int.class : args[i].getClass();
        Method m = target.getClass().getMethod(name, types);
        return m.invoke(target, args);
    }

    private static String granted(String perm) {
        return app != null && app.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED ? "sì" : "no";
    }
}

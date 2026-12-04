package com.mg4.launcher.svc;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * Chat D, 18/11/2026: i telefoni Bluetooth dell'auto per la schermata Bluetooth del launcher (al posto di quella MG).
 * Elenco dei telefoni abbinati con lo stato di vivavoce (HFP, l'auto fa da «vivavoce») e musica (A2DP, l'auto fa da
 * «cassa»), Collega / Scollega / Togli dall'elenco, Bluetooth acceso o spento, nome dell'auto.
 * Le funzioni per collegare e scollegare sono nascoste in Android 9: si chiamano per nome, con BLUETOOTH_PRIVILEGED
 * (firma di sistema). Sono le stesse già provate dalla lettura OBD (log: «privilegiato sì», 25 volte riuscito), ma
 * scritte qui a parte per non toccare il file della chat B. Log: {@code bt.schermata.*}.
 */
public final class BtDevices {
    private BtDevices() { }

    /** Profili Bluetooth di Android 9 (costanti nascoste di BluetoothProfile): vivavoce e musica dal telefono. */
    private static final int HEADSET_CLIENT = 16, A2DP_SINK = 11;
    private static final int[] PROFILES = {HEADSET_CLIENT, A2DP_SINK};
    private static final int PRIORITY_ON = 100;

    public static final class Phone {
        public String name, address;
        public boolean handsfree, music;   // collegato per vivavoce / per musica
        public boolean connecting;

        public boolean connected() { return handsfree || music; }
    }

    public interface Done { void done(boolean ok); }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final BluetoothProfile[] proxies = new BluetoothProfile[PROFILES.length];
    private static Context app;

    private static BluetoothAdapter adapter() { return BluetoothAdapter.getDefaultAdapter(); }

    public static boolean enabled() {
        BluetoothAdapter a = adapter();
        return a != null && a.isEnabled();
    }

    public static String carName() {
        BluetoothAdapter a = adapter();
        try {
            return a == null ? "" : String.valueOf(a.getName());
        } catch (Throwable e) {
            return "";
        }
    }

    /** Apre i due profili (una volta sola); r parte sul thread principale quando sono pronti, al massimo dopo 3 s. */
    public static void prepare(Context c, Runnable r) {
        app = c.getApplicationContext();
        BluetoothAdapter a = adapter();
        final int[] waiting = {0};
        final boolean[] ran = {false};
        final Runnable once = () -> { if (!ran[0]) { ran[0] = true; r.run(); } };
        if (a != null && a.isEnabled()) {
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
        }
        if (waiting[0] <= 0) MAIN.post(once);
        else MAIN.postDelayed(once, 3000);
    }

    /** Telefoni abbinati, prima quelli collegati. Da chiamare fuori dal thread principale. */
    public static List<Phone> list() {
        List<Phone> out = new ArrayList<>();
        BluetoothAdapter a = adapter();
        if (a == null || !a.isEnabled()) return out;
        try {
            for (BluetoothDevice d : a.getBondedDevices()) {
                Phone p = new Phone();
                p.address = d.getAddress();
                String n = d.getName();
                p.name = n == null || n.trim().isEmpty() ? d.getAddress() : n.trim();
                p.handsfree = state(proxies[0], d) == BluetoothProfile.STATE_CONNECTED;
                p.music = state(proxies[1], d) == BluetoothProfile.STATE_CONNECTED;
                p.connecting = state(proxies[0], d) == BluetoothProfile.STATE_CONNECTING
                        || state(proxies[1], d) == BluetoothProfile.STATE_CONNECTING;
                out.add(p);
            }
        } catch (Throwable e) {
            Diag.error("bt.schermata.elenco", e.toString());
        }
        out.sort((x, y) -> Boolean.compare(y.connected(), x.connected()));
        return out;
    }

    private static int state(BluetoothProfile p, BluetoothDevice d) {
        try {
            return p == null ? -1 : p.getConnectionState(d);
        } catch (Throwable e) {
            return -1;
        }
    }

    /** Collega il telefono (vivavoce e musica); prima scollega un altro telefono eventualmente collegato. */
    public static void connect(String address, Done cb) {
        work("collega", cb, () -> {
            BluetoothAdapter a = adapter();
            BluetoothDevice target = a.getRemoteDevice(address);
            for (BluetoothDevice d : a.getBondedDevices()) {
                if (d.getAddress().equals(address)) continue;
                for (BluetoothProfile p : proxies) {
                    if (p != null && p.getConnectionState(d) == BluetoothProfile.STATE_CONNECTED) call(p, "disconnect", d);
                }
            }
            boolean any = false;
            StringBuilder sb = new StringBuilder(mask(address));
            for (int i = 0; i < PROFILES.length; i++) {
                BluetoothProfile p = proxies[i];
                if (p == null) continue;
                Object pr = call(p, "getPriority", target);
                if (pr instanceof Integer && (Integer) pr < PRIORITY_ON) call(p, "setPriority", target, PRIORITY_ON);
                Object r = call(p, "connect", target);
                any |= Boolean.TRUE.equals(r);
                sb.append(i == 0 ? " · vivavoce " : " · musica ").append(r);
            }
            Diag.put("bt.schermata.collega", sb.toString());
            return any;
        });
    }

    /** Scollega vivavoce e musica (la priorità non cambia: al prossimo avvio l'auto lo ricollega come sempre). */
    public static void disconnect(String address, Done cb) {
        work("scollega", cb, () -> {
            BluetoothDevice d = adapter().getRemoteDevice(address);
            boolean any = false;
            StringBuilder sb = new StringBuilder(mask(address));
            for (int i = 0; i < PROFILES.length; i++) {
                if (proxies[i] == null) continue;
                Object r = call(proxies[i], "disconnect", d);
                any |= Boolean.TRUE.equals(r);
                sb.append(i == 0 ? " · vivavoce " : " · musica ").append(r);
            }
            Diag.put("bt.schermata.scollega", sb.toString());
            return any;
        });
    }

    /** Toglie il telefono dall'elenco dei telefoni abbinati (sul telefono va tolta anche l'auto). */
    public static void forget(String address, Done cb) {
        work("togli", cb, () -> {
            Object r = call(adapter().getRemoteDevice(address), "removeBond");
            Diag.put("bt.schermata.togli", mask(address) + " · " + r);
            return Boolean.TRUE.equals(r);
        });
    }

    @SuppressWarnings("deprecation")
    public static void setEnabled(boolean on, Done cb) {
        work(on ? "accendi" : "spegni", cb, () -> {
            boolean r = on ? adapter().enable() : adapter().disable();
            Diag.put("bt.schermata.interruttore", (on ? "acceso" : "spento") + " · " + r);
            if (!on) for (int i = 0; i < proxies.length; i++) proxies[i] = null;
            return r;
        });
    }

    private interface Job { boolean run() throws Exception; }

    private static void work(String what, Done cb, Job j) {
        new Thread(() -> {
            boolean ok = false;
            try {
                if (adapter() == null) throw new IllegalStateException("Bluetooth non disponibile");
                ok = j.run();
            } catch (Throwable e) {
                Diag.error("bt.schermata." + what, e.toString());
            }
            final boolean r = ok;
            MAIN.post(() -> cb.done(r));
        }, "mg4-bt-" + what).start();
    }

    private static Object call(Object target, String name, Object... args) throws Exception {
        Class<?>[] types = new Class<?>[args.length];
        for (int i = 0; i < args.length; i++) types[i] = args[i] instanceof Integer ? int.class : args[i].getClass();
        Method m = target.getClass().getMethod(name, types);
        return m.invoke(target, args);
    }

    /** Nel log solo le ultime cifre dell'indirizzo del telefono. */
    private static String mask(String address) {
        return address == null || address.length() < 5 ? "?" : "…" + address.substring(address.length() - 5);
    }
}

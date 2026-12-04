package com.mg4.launcher.svc;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Handler;
import android.os.Looper;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Chat D, 20/11/2026: abbinare un telefono nuovo dal launcher (anteprima approvata dall'utente 20/11 23:52), al posto
 * dell'abbinamento dell'app Telefono MG. Mentre la schermata è aperta:
 * <ul>
 *   <li>l'auto è <b>visibile</b> per 2 minuti (allungabili): il telefono la trova col nome dell'auto;</li>
 *   <li>l'auto <b>cerca</b> i telefoni vicini con il Bluetooth aperto, per abbinarli da qui («Abbina» = createBond);</li>
 *   <li>la <b>richiesta di abbinamento</b> (codice da confermare) arriva qui; la si ferma prima che arrivi ad altre app,
 *       così non compaiono due finestre (si vede nel log se è riuscito);</li>
 *   <li>lo <b>stato</b> dell'abbinamento (riuscito / non riuscito).</li>
 * </ul>
 * Chiudendo, la visibilità torna com'era. Funzioni nascoste di Android 9 chiamate per nome, con BLUETOOTH_PRIVILEGED.
 * Log: {@code bt.abbina.*} (indirizzi dei telefoni solo nelle ultime cifre).
 */
public final class BtPairing {
    /** Varianti della richiesta (costanti nascoste di BluetoothDevice). */
    public static final int VARIANT_PIN = 0, VARIANT_PASSKEY = 1, VARIANT_CONFIRM = 2, VARIANT_CONSENT = 3,
            VARIANT_DISPLAY_PASSKEY = 4, VARIANT_DISPLAY_PIN = 5;
    private static final int SCAN_CONNECTABLE_DISCOVERABLE = 23;
    public static final int VISIBLE_S = 120;

    public static final class Found {
        public String address, name;
        public int rssi;

        /** Tacche del segnale, da 1 (lontano) a 4 (a pochi passi). */
        public int bars() {
            if (rssi == Short.MIN_VALUE) return 1;
            return rssi > -60 ? 4 : rssi > -70 ? 3 : rssi > -80 ? 2 : 1;
        }
    }

    public interface Listener {
        void found(List<Found> phones);

        /** Richiesta di abbinamento: key = codice (−1 se non c'è). */
        void request(String address, String name, int variant, int key);

        /** BOND_BONDING, BOND_BONDED o BOND_NONE (non riuscito / annullato). */
        void bond(String address, String name, int state);

        void searching(boolean on);
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static Context app;
    private static Listener listener;
    private static BroadcastReceiver receiver;
    private static int prevScanMode = -1;
    private static long visibleUntil;
    private static final Map<String, Found> found = new LinkedHashMap<>();
    private static final Runnable rescan = BtPairing::discover;

    private static BroadcastReceiver watcher;
    private static Context watchCtx;

    private BtPairing() { }

    /**
     * Chat T, 01/12/2026 (l'utente «Voglio la nostra grafica»): sempre in ascolto, dal thread principale, accanto ad
     * {@link CableProbe#start}. Una richiesta di abbinamento che arriva fuori dalla schermata «Abbina» (telefono che si
     * riabbina, MG4Link che chiede l'abbinamento) si ferma prima della finestra MG e si mostra in
     * {@link com.mg4.launcher.ui.BtPairPopup}. Con la schermata aperta la gestisce lei (priorità più alta, la ferma prima).
     */
    public static void watch(Context c) {
        if (watcher != null) return;
        final Context ac = c.getApplicationContext();
        watchCtx = ac;
        watcher = new BroadcastReceiver() {
            @Override public void onReceive(Context ctx, Intent i) {
                try {
                    handleWatch(ac, i, this);
                } catch (Throwable e) {
                    Diag.error("bt.finestra.evento", e.toString());
                }
            }
        };
        IntentFilter f = new IntentFilter();
        f.addAction(BluetoothDevice.ACTION_PAIRING_REQUEST);
        f.addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
        f.setPriority(IntentFilter.SYSTEM_HIGH_PRIORITY - 2);   // dopo la schermata «Abbina», prima dell'app Telefono MG
        ac.registerReceiver(watcher, f);
        Diag.put("bt.finestra.ascolto", "pronto");
    }

    /** dal thread principale, accanto ad {@link CableProbe#stop} */
    public static void unwatch() {
        com.mg4.launcher.ui.BtPairPopup.close();
        if (watcher == null || watchCtx == null) return;
        try {
            watchCtx.unregisterReceiver(watcher);
        } catch (Throwable e) {
            Diag.put("bt.finestra.ascolto", "chiusura: " + e.getClass().getSimpleName());
        }
        watcher = null;
    }

    private static void handleWatch(Context ac, Intent i, BroadcastReceiver br) {
        if (listener != null) return;   // schermata «Abbina» aperta: ci pensa lei
        String act = i.getAction();
        BluetoothDevice d = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
        if (d == null) return;
        if (BluetoothDevice.ACTION_PAIRING_REQUEST.equals(act)) {
            int variant = i.getIntExtra(BluetoothDevice.EXTRA_PAIRING_VARIANT, -1);
            int key = i.getIntExtra(BluetoothDevice.EXTRA_PAIRING_KEY, -1);
            // prima la nostra finestra: se non si può aprire, la richiesta resta alla finestra MG
            boolean shown = com.mg4.launcher.ui.BtPairPopup.show(ac, d.getAddress(), name(d), variant, key);
            boolean stopped = false;
            if (shown && br.isOrderedBroadcast()) {
                br.abortBroadcast();   // niente finestra MG
                stopped = true;
            }
            Diag.put("bt.finestra.richiesta", mask(d.getAddress()) + " «" + d.getName() + "» · variante " + variant
                    + (key >= 0 ? " · codice presente" : "") + (shown ? " · finestra nostra" : " · finestra MG")
                    + (shown ? (stopped ? " · fermata per le altre app" : " · non fermabile") : ""));
        } else if (BluetoothDevice.ACTION_BOND_STATE_CHANGED.equals(act)) {
            int st = i.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.BOND_NONE);
            int prev = i.getIntExtra(BluetoothDevice.EXTRA_PREVIOUS_BOND_STATE, BluetoothDevice.BOND_NONE);
            if (st == BluetoothDevice.BOND_NONE && prev != BluetoothDevice.BOND_BONDING) return;   // non è un abbinamento finito
            if (st == BluetoothDevice.BOND_BONDING) return;
            Diag.put("bt.finestra.esito", mask(d.getAddress()) + " · " + (st == BluetoothDevice.BOND_BONDED ? "abbinato" : "non riuscito"));
            com.mg4.launcher.ui.BtPairPopup.bond(d.getAddress(), name(d), st);
        }
    }

    private static BluetoothAdapter adapter() { return BluetoothAdapter.getDefaultAdapter(); }

    /** Apre l'abbinamento: false se il Bluetooth non c'è o è spento. */
    public static boolean start(Context c, Listener l) {
        BluetoothAdapter a = adapter();
        if (a == null || !a.isEnabled()) return false;
        stop();
        app = c.getApplicationContext();
        listener = l;
        found.clear();
        receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context ctx, Intent i) {
                try {
                    handle(i, this);
                } catch (Throwable e) {
                    Diag.error("bt.abbina.evento", e.toString());
                }
            }
        };
        IntentFilter f = new IntentFilter();
        f.addAction(BluetoothDevice.ACTION_FOUND);
        f.addAction(BluetoothAdapter.ACTION_DISCOVERY_STARTED);
        f.addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED);
        f.addAction(BluetoothDevice.ACTION_PAIRING_REQUEST);
        f.addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
        f.setPriority(IntentFilter.SYSTEM_HIGH_PRIORITY - 1);   // prima delle altre app per la richiesta di abbinamento
        app.registerReceiver(receiver, f);
        try {
            prevScanMode = a.getScanMode();
        } catch (Throwable e) {
            prevScanMode = -1;
        }
        setVisible(VISIBLE_S);
        discover();
        return true;
    }

    public static void stop() {
        MAIN.removeCallbacks(rescan);
        if (receiver != null && app != null) {
            try {
                app.unregisterReceiver(receiver);
            } catch (Throwable ignored) {
            }
        }
        receiver = null;
        listener = null;
        BluetoothAdapter a = adapter();
        if (a == null) return;
        try {
            a.cancelDiscovery();
        } catch (Throwable ignored) {
        }
        if (prevScanMode >= 0 && prevScanMode != SCAN_CONNECTABLE_DISCOVERABLE) {
            Object r = call(a, "setScanMode", prevScanMode);
            Diag.put("bt.abbina.visibile", "chiuso: visibilità di prima (" + prevScanMode + ") · " + r);
        }
        prevScanMode = -1;
        visibleUntil = 0;
    }

    /** L'auto resta visibile ai telefoni per altri {@code seconds} secondi. */
    public static void setVisible(int seconds) {
        BluetoothAdapter a = adapter();
        if (a == null) return;
        Object r = call(a, "setScanMode", SCAN_CONNECTABLE_DISCOVERABLE, seconds);
        if (!Boolean.TRUE.equals(r)) {   // altre versioni: tempo e modo separati
            call(a, "setDiscoverableTimeout", seconds);
            r = call(a, "setScanMode", SCAN_CONNECTABLE_DISCOVERABLE);
        }
        visibleUntil = System.currentTimeMillis() + seconds * 1000L;
        Diag.put("bt.abbina.visibile", "visibile per " + seconds + " s come «" + a.getName() + "» · " + r + " · modo " + a.getScanMode());
    }

    /** Millisecondi di visibilità rimasti (0 se finita). */
    public static long visibleLeft() {
        BluetoothAdapter a = adapter();
        boolean disc = a != null && a.getScanMode() == SCAN_CONNECTABLE_DISCOVERABLE;
        return disc ? Math.max(0, visibleUntil - System.currentTimeMillis()) : 0;
    }

    private static void discover() {
        BluetoothAdapter a = adapter();
        if (a == null || listener == null) return;
        try {
            if (!a.isDiscovering()) {
                boolean ok = a.startDiscovery();
                if (!ok) Diag.put("bt.abbina.ricerca", "non partita");
            }
        } catch (Throwable e) {
            Diag.error("bt.abbina.ricerca", e.toString());
        }
    }

    /** Abbina dall'auto il telefono scelto nell'elenco. */
    public static boolean pair(String address) {
        BluetoothAdapter a = adapter();
        if (a == null) return false;
        MAIN.removeCallbacks(rescan);
        try {
            a.cancelDiscovery();   // la ricerca rallenta l'abbinamento
            boolean ok = a.getRemoteDevice(address).createBond();
            Diag.put("bt.abbina.avvio", mask(address) + " · " + ok);
            return ok;
        } catch (Throwable e) {
            Diag.error("bt.abbina.avvio", e.toString());
            return false;
        }
    }

    /** Risposta alla richiesta di abbinamento: conferma (o PIN 0000 per i telefoni vecchi) oppure rifiuto. */
    public static void answer(String address, int variant, boolean accept) {
        BluetoothAdapter a = adapter();
        if (a == null) return;
        BluetoothDevice d = a.getRemoteDevice(address);
        Object r;
        if (!accept) {
            r = variant == VARIANT_PIN ? call(d, "cancelPairingUserInput") : call(d, "setPairingConfirmation", false);
            call(d, "cancelBondProcess");
        } else if (variant == VARIANT_PIN) {
            r = call(d, "setPin", (Object) "0000".getBytes());
        } else {
            r = call(d, "setPairingConfirmation", true);
        }
        Diag.put("bt.abbina.risposta", mask(address) + " · " + (accept ? "confermato" : "annullato") + " · variante " + variant + " · " + r);
        if (!accept) MAIN.postDelayed(rescan, 1500);
    }

    // ---- eventi ----

    private static void handle(Intent i, BroadcastReceiver br) {
        String act = i.getAction();
        BluetoothDevice d = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
        Listener l = listener;
        if (l == null) return;
        if (BluetoothAdapter.ACTION_DISCOVERY_STARTED.equals(act)) {
            l.searching(true);
        } else if (BluetoothAdapter.ACTION_DISCOVERY_FINISHED.equals(act)) {
            l.searching(false);
            MAIN.removeCallbacks(rescan);
            MAIN.postDelayed(rescan, 3000);   // si ricomincia finché la schermata è aperta
        } else if (BluetoothDevice.ACTION_FOUND.equals(act) && d != null) {
            if (d.getBondState() == BluetoothDevice.BOND_BONDED || d.getName() == null || d.getName().trim().isEmpty()) return;
            BluetoothClass bc = i.getParcelableExtra(BluetoothDevice.EXTRA_CLASS);
            int major = bc == null ? BluetoothClass.Device.Major.UNCATEGORIZED : bc.getMajorDeviceClass();
            if (major != BluetoothClass.Device.Major.PHONE && major != BluetoothClass.Device.Major.UNCATEGORIZED) return;
            Found f = new Found();
            f.address = d.getAddress();
            f.name = d.getName().trim();
            f.rssi = i.getShortExtra(BluetoothDevice.EXTRA_RSSI, Short.MIN_VALUE);
            found.put(f.address, f);
            List<Found> list = new ArrayList<>(found.values());
            list.sort((x, y) -> Integer.compare(y.rssi, x.rssi));
            l.found(list);
        } else if (BluetoothDevice.ACTION_PAIRING_REQUEST.equals(act) && d != null) {
            int variant = i.getIntExtra(BluetoothDevice.EXTRA_PAIRING_VARIANT, -1);
            int key = i.getIntExtra(BluetoothDevice.EXTRA_PAIRING_KEY, -1);
            boolean stopped = false;
            if (br.isOrderedBroadcast()) {
                br.abortBroadcast();   // niente seconda finestra del codice dall'app Telefono MG
                stopped = true;
            }
            Diag.put("bt.abbina.richiesta", mask(d.getAddress()) + " «" + d.getName() + "» · variante " + variant
                    + (key >= 0 ? " · codice presente" : "") + (stopped ? " · fermata per le altre app" : " · non fermabile"));
            l.request(d.getAddress(), name(d), variant, key);
        } else if (BluetoothDevice.ACTION_BOND_STATE_CHANGED.equals(act) && d != null) {
            int st = i.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.BOND_NONE);
            int prev = i.getIntExtra(BluetoothDevice.EXTRA_PREVIOUS_BOND_STATE, BluetoothDevice.BOND_NONE);
            if (st == BluetoothDevice.BOND_NONE && prev != BluetoothDevice.BOND_BONDING) return;   // non è un abbinamento finito
            Diag.put("bt.abbina.esito", mask(d.getAddress()) + " «" + d.getName() + "» · "
                    + (st == BluetoothDevice.BOND_BONDED ? "abbinato" : st == BluetoothDevice.BOND_BONDING ? "in corso" : "non riuscito"));
            if (st == BluetoothDevice.BOND_BONDED) {
                found.remove(d.getAddress());
                MAIN.removeCallbacks(rescan);
                final String addr = d.getAddress();
                // di solito l'auto collega da sola vivavoce e musica; se dopo 6 s non l'ha fatto, li colleghiamo noi
                MAIN.postDelayed(() -> BtDevices.prepare(app, () -> new Thread(() -> {
                    for (BtDevices.Phone p : BtDevices.list()) if (p.address.equals(addr) && !p.connected()) BtDevices.connect(addr, ok -> { });
                }, "mg4-bt-dopo-abbina").start()), 6000);
            }
            l.bond(d.getAddress(), name(d), st);
        }
    }

    private static String name(BluetoothDevice d) {
        String n = d.getName();
        return n == null || n.trim().isEmpty() ? d.getAddress() : n.trim();
    }

    private static Object call(Object target, String method, Object... args) {
        try {
            Class<?>[] types = new Class<?>[args.length];
            for (int k = 0; k < args.length; k++) {
                Object a = args[k];
                types[k] = a instanceof Integer ? int.class : a instanceof Boolean ? boolean.class : a.getClass();
            }
            Method m = target.getClass().getMethod(method, types);
            return m.invoke(target, args);
        } catch (Throwable e) {
            Throwable t = e instanceof java.lang.reflect.InvocationTargetException && e.getCause() != null ? e.getCause() : e;
            return "errore " + t.getClass().getSimpleName() + (t.getMessage() == null ? "" : ": " + t.getMessage());
        }
    }

    private static String mask(String address) {
        return address == null || address.length() < 5 ? "?" : "…" + address.substring(address.length() - 5);
    }
}

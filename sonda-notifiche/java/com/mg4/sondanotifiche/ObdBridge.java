package com.mg4.sondanotifiche;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.content.pm.PackageManager;
import android.util.Base64;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;

/**
 * Ponte OBD (v10, passo 1; nato come «echo» di prova nella v9): il telefono tiene il dongle OBD Bluetooth LE e gira
 * all'auto i comandi ELM327, così la radio non apre più il dongle e il telefono non va staccato dall'auto.
 * <p>
 * Canale: RFCOMM sul legame telefono–auto, l'auto si collega (client) e il telefono ascolta (server). Righe di testo:
 * <ul>
 * <li>{@code OPEN <indirizzo>} → {@code OK} o {@code ERR <motivo>}: collega il dongle (GATT, notifiche accese);</li>
 * <li>{@code CMD <ms> <comando>} → {@code RSP <risposta in base64>} o {@code ERR <motivo>}: un comando, fino al «>»;</li>
 * <li>{@code BYE} → {@code OK}: stacca il dongle (si stacca anche quando l'auto chiude il canale);</li>
 * <li>altre righe → {@code ECO <riga>} (prova della v9, per misurare il ritardo).</li>
 * </ul>
 * Doppia guardia: anche qui passano solo i comandi di lettura ({@link #allowed}), come nel launcher. Il dongle si apre solo
 * quando l'auto lo chiede e si chiude a fine lettura. Interruttore nella schermata (spento di serie).
 */
final class ObdBridge {
    /** deve restare uguale a Obd.BRIDGE_UUID nel launcher */
    static final UUID BRIDGE_UUID = UUID.fromString("7a3f0c52-1d6e-4b8a-9f40-4f4244454348");
    static final String KEY_ON = "obdEco";   // stessa chiave della v9: l'interruttore resta com'era
    private static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    private static final String[] KNOWN = {"0000fff0", "0000ffe0", "000018f0", "e7810a71"};
    private static final String[] AT_OK = {"ATZ", "ATWS", "ATE0", "ATL0", "ATS0", "ATH0", "ATH1", "ATI", "AT@1", "ATRV",
            "ATDP", "ATDPN", "ATSP0", "ATSP6", "ATAT1", "ATST64", "ATSTC8", "ATS1", "ATCAF1", "ATCRA7ED"};
    private static final int MAX_LINE = 200;

    /** ultimo esito in parole semplici, mostrato nella schermata */
    static volatile String status = "spento";
    private static Thread worker;
    private static volatile BluetoothServerSocket server;
    private static volatile boolean running;
    private static Context app;

    private ObdBridge() { }

    static boolean enabled(Context c) {
        return c.getSharedPreferences(CarLink.PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ON, false);
    }

    static void setEnabled(Context c, boolean on) {
        c.getSharedPreferences(CarLink.PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ON, on).apply();
        apply(c);
    }

    /** accende o spegne l'ascolto secondo l'interruttore (chiamato anche quando l'app riparte) */
    static synchronized void apply(Context c) {
        app = c.getApplicationContext();
        if (enabled(c)) start(); else stop();
    }

    private static synchronized void start() {
        if (running) return;
        running = true;
        worker = new Thread(ObdBridge::loop, "obd-ponte");
        worker.start();
    }

    static synchronized void stop() {
        running = false;
        BluetoothServerSocket s = server;
        server = null;
        if (s != null) {
            try {
                s.close();
            } catch (IOException e) {
                // già chiuso
            }
        }
        if (worker != null) worker.interrupt();
        worker = null;
        status = "spento";
    }

    private static void loop() {
        while (running) {
            BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
            if (a == null || !a.isEnabled()) {
                status = "Bluetooth del telefono spento";
                if (!pause(15000)) return;
                continue;
            }
            BluetoothServerSocket ss;
            try {
                ss = a.listenUsingRfcommWithServiceRecord("RivelaOBD", BRIDGE_UUID);
            } catch (IOException | RuntimeException e) {
                status = "ascolto non riuscito: " + e.getMessage();
                if (!pause(10000)) return;
                continue;
            }
            server = ss;
            if (status.equals("spento")) status = "pronto, in attesa dell'auto";
            try {
                while (running) {
                    BluetoothSocket s = ss.accept();   // si sblocca con close() da stop()
                    serve(s);
                }
            } catch (IOException e) {
                if (running) status = "ascolto interrotto: " + e.getMessage();
            } finally {
                try {
                    ss.close();
                } catch (IOException e) {
                    // già chiuso
                }
            }
            if (!pause(2000)) return;
        }
    }

    /** una lettura dell'auto: righe di comando finché l'auto non chiude; il dongle si stacca sempre alla fine */
    private static void serve(BluetoothSocket s) {
        Dongle d = null;
        int cmds = 0;
        try {
            InputStream in = s.getInputStream();
            OutputStream out = s.getOutputStream();
            StringBuilder sb = new StringBuilder();
            int ch;
            while ((ch = in.read()) >= 0) {
                if (ch != '\n') {
                    if (sb.length() < MAX_LINE) sb.append((char) ch);
                    continue;
                }
                String line = sb.toString().trim();
                sb.setLength(0);
                String reply;
                if (line.startsWith("OPEN ")) {
                    if (d != null) d.close();
                    d = new Dongle(line.substring(5).trim());
                    try {
                        d.open();
                        reply = "OK";
                        status = clock() + " · dongle collegato per l'auto";
                    } catch (Exception e) {
                        d.close();
                        d = null;
                        reply = "ERR " + oneLine(e);
                        status = clock() + " · dongle non collegato: " + oneLine(e);
                    }
                } else if (line.startsWith("CMD ")) {
                    String[] p = line.substring(4).split(" ", 2);
                    if (d == null || p.length < 2) {
                        reply = "ERR dongle non aperto";
                    } else if (!allowed(p[1])) {
                        reply = "ERR comando bloccato dal telefono: " + p[1];
                    } else {
                        try {
                            long ms = Math.min(10000, Math.max(500, Long.parseLong(p[0])));
                            reply = "RSP " + Base64.encodeToString(d.cmd(p[1], ms).getBytes(StandardCharsets.US_ASCII), Base64.NO_WRAP);
                            cmds++;
                        } catch (Exception e) {
                            reply = "ERR " + oneLine(e);
                        }
                    }
                } else if (line.equals("BYE")) {
                    if (d != null) d.close();
                    d = null;
                    reply = "OK";
                } else {
                    reply = "ECO " + line;
                }
                out.write((reply + "\n").getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
        } catch (IOException e) {
            // l'auto ha chiuso il canale (fine lettura o auto spenta): previsto, si chiude sotto
        } finally {
            if (d != null) d.close();
            if (cmds > 0) status = clock() + " · lettura dell'auto: " + cmds + " comandi";
            try {
                s.close();
            } catch (IOException e) {
                // già chiuso
            }
        }
    }

    /** Solo lettura, come Obd.allowed nel launcher. */
    static boolean allowed(String cmd) {
        String c = cmd.replace(" ", "").toUpperCase(Locale.ROOT);
        if (c.startsWith("AT")) {
            for (String a : AT_OK) if (c.equals(a)) return true;
            return false;
        }
        if (!c.matches("[0-9A-F]+")) return false;
        if (c.startsWith("01") || c.startsWith("09")) return c.length() >= 2 && c.length() <= 6;
        if (c.startsWith("22")) return c.length() == 6;
        return false;
    }

    /** Il dongle Bluetooth LE: collegamento GATT, canale seriale (una caratteristica che notifica e una che scrive). */
    private static final class Dongle extends BluetoothGattCallback {
        private final String addr;
        private final Object lock = new Object();
        private final StringBuilder in = new StringBuilder();
        private BluetoothGatt gatt;
        private BluetoothGattCharacteristic rx, tx;
        private volatile int state = BluetoothProfile.STATE_DISCONNECTED;
        private volatile int failStatus = -1;
        private volatile boolean servicesOk, descOk, writeOk;

        Dongle(String addr) {
            this.addr = addr.toUpperCase(Locale.ROOT);
        }

        void open() throws Exception {
            BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
            if (a == null || !a.isEnabled()) throw new Exception("Bluetooth del telefono spento");
            if (!BluetoothAdapter.checkBluetoothAddress(addr)) throw new Exception("indirizzo del dongle non valido");
            BluetoothDevice dev = find(a);
            gatt = dev.connectGatt(app, false, this, BluetoothDevice.TRANSPORT_LE);
            if (gatt == null) throw new Exception("collegamento rifiutato dal telefono");
            waitFor(() -> state == BluetoothProfile.STATE_CONNECTED || failStatus >= 0, 15000,
                    "il dongle non risponde (acceso? aperto da un'altra app?)");
            if (state != BluetoothProfile.STATE_CONNECTED) throw new Exception("errore Bluetooth " + failStatus);
            gatt.discoverServices();
            waitFor(() -> servicesOk, 8000, "servizi del dongle non letti");
            pick();
            if (!gatt.setCharacteristicNotification(rx, true)) throw new Exception("notifiche del dongle rifiutate");
            BluetoothGattDescriptor dsc = rx.getDescriptor(CCCD);
            if (dsc != null) {
                boolean notify = (rx.getProperties() & BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0;
                dsc.setValue(notify ? BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE : BluetoothGattDescriptor.ENABLE_INDICATION_VALUE);
                descOk = false;
                gatt.writeDescriptor(dsc);
                waitFor(() -> descOk, 5000, "notifiche del dongle non confermate");
            }
        }

        /**
         * Breve ricerca del dongle (se c'è il permesso di posizione): un dongle mai visto dal telefono a volte non si collega
         * col solo indirizzo. Senza permesso o senza ricerca si prova direttamente con l'indirizzo.
         */
        private BluetoothDevice find(BluetoothAdapter a) {
            BluetoothLeScanner sc = a.getBluetoothLeScanner();
            boolean perm = app.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
            if (sc == null || !perm) return a.getRemoteDevice(addr);
            final BluetoothDevice[] seen = new BluetoothDevice[1];
            ScanCallback cb = new ScanCallback() {
                @Override public void onScanResult(int type, ScanResult r) {
                    if (seen[0] == null && addr.equalsIgnoreCase(r.getDevice().getAddress())) {
                        seen[0] = r.getDevice();
                        wake();
                    }
                }
            };
            try {
                sc.startScan(null, new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb);
                waitFor(() -> seen[0] != null, 6000, "");
            } catch (Exception e) {
                // non visto in 6 s o ricerca rifiutata: si prova lo stesso con l'indirizzo
            } finally {
                try {
                    sc.stopScan(cb);
                } catch (RuntimeException e) {
                    // ricerca già ferma
                }
            }
            return seen[0] != null ? seen[0] : a.getRemoteDevice(addr);
        }

        private void pick() throws Exception {
            BluetoothGattService best = null;
            java.util.List<BluetoothGattService> order = new java.util.ArrayList<>();
            for (BluetoothGattService sv : gatt.getServices()) {
                for (String k : KNOWN) if (sv.getUuid().toString().startsWith(k) && best == null) best = sv;
            }
            if (best != null) order.add(best);
            order.addAll(gatt.getServices());
            for (BluetoothGattService sv : order) {
                BluetoothGattCharacteristic n = null, w = null;
                for (BluetoothGattCharacteristic ch : sv.getCharacteristics()) {
                    int p = ch.getProperties();
                    if (n == null && (p & (BluetoothGattCharacteristic.PROPERTY_NOTIFY | BluetoothGattCharacteristic.PROPERTY_INDICATE)) != 0) n = ch;
                    if (w == null && (p & (BluetoothGattCharacteristic.PROPERTY_WRITE | BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE)) != 0) w = ch;
                }
                if (n != null && w != null) {
                    rx = n;
                    tx = w;
                    return;
                }
            }
            throw new Exception("il dispositivo non sembra un dongle OBD");
        }

        String cmd(String command, long timeout) throws Exception {
            synchronized (lock) { in.setLength(0); }
            byte[] b = (command + "\r").getBytes(StandardCharsets.US_ASCII);
            boolean noResp = (tx.getProperties() & BluetoothGattCharacteristic.PROPERTY_WRITE) == 0;
            tx.setWriteType(noResp ? BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE : BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
            for (int i = 0; i < b.length; i += 20) {
                tx.setValue(java.util.Arrays.copyOfRange(b, i, Math.min(b.length, i + 20)));
                writeOk = false;
                if (!gatt.writeCharacteristic(tx)) throw new Exception("scrittura rifiutata: " + command);
                waitFor(() -> writeOk, 3000, "scrittura non confermata: " + command);
            }
            waitFor(() -> { synchronized (lock) { return in.indexOf(">") >= 0; } }, timeout, "nessuna risposta a " + command);
            synchronized (lock) { return in.toString(); }
        }

        private interface Cond {
            boolean ok();
        }

        private void waitFor(Cond cond, long ms, String error) throws Exception {
            long end = System.currentTimeMillis() + ms;
            while (!cond.ok()) {
                if (state == BluetoothProfile.STATE_DISCONNECTED && servicesOk) throw new Exception("il dongle si è scollegato");
                if (System.currentTimeMillis() >= end) throw new Exception(error);
                synchronized (lock) { lock.wait(100); }
            }
        }

        void close() {
            BluetoothGatt g = gatt;
            gatt = null;
            if (g == null) return;
            try {
                g.disconnect();
            } catch (RuntimeException e) {
                // già scollegato
            }
            try {
                g.close();
            } catch (RuntimeException e) {
                // già chiuso
            }
        }

        private void wake() {
            synchronized (lock) { lock.notifyAll(); }
        }

        @Override public void onConnectionStateChange(BluetoothGatt g, int st, int newState) {
            state = newState;
            if (newState != BluetoothProfile.STATE_CONNECTED && st != BluetoothGatt.GATT_SUCCESS) failStatus = st;
            wake();
        }

        @Override public void onServicesDiscovered(BluetoothGatt g, int st) {
            servicesOk = st == BluetoothGatt.GATT_SUCCESS;
            wake();
        }

        @Override public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int st) {
            descOk = true;
            wake();
        }

        @Override public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic ch, int st) {
            writeOk = true;
            wake();
        }

        @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic ch) {
            byte[] v = ch.getValue();
            if (v == null) return;
            synchronized (lock) {
                if (in.length() < 4096) in.append(new String(v, StandardCharsets.US_ASCII));
                lock.notifyAll();
            }
        }
    }

    private static String oneLine(Exception e) {
        String m = e.getMessage() == null ? e.toString() : e.getMessage();
        return m.replace('\n', ' ');
    }

    private static boolean pause(long ms) {
        try {
            Thread.sleep(ms);
            return running;
        } catch (InterruptedException e) {
            return false;
        }
    }

    private static String clock() {
        return new java.text.SimpleDateFormat("HH:mm:ss", Locale.ITALY).format(new java.util.Date());
    }
}

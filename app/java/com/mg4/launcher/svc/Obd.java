package com.mg4.launcher.svc;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * 1.0.1.115 – dongle OBD, fase 1: prova di collegamento a un dongle ELM327 Bluetooth LE (es. Maclean MCE200).
 * Scritto da zero sulla documentazione dei comandi ELM327 e sulle API Bluetooth LE di Android.
 *
 * Fa solo questo, su richiesta dalle impostazioni: cerca i dongle vicini, si collega a quello scelto, legge versione e
 * tensione della batteria a 12 V e scrive tutto nel log ({@code obd.*}); poi si scollega.
 *
 * Sicurezza:
 * <ul>
 *   <li><b>solo lettura</b>: passano solo i comandi di impostazione dell'ELM327 in elenco e, per le fasi successive, le
 *   richieste di lettura (servizi 01, 09 e 22). Tutto il resto (cancellazione errori, scritture, sessioni diagnostiche…)
 *   viene bloccato prima di partire e scritto nel log;</li>
 *   <li><b>solo ad auto accesa</b> (accensione = 2): se l'accensione cambia durante la prova il collegamento si chiude
 *   entro mezzo secondo, così a auto chiusa non c'è mai traffico sulla presa OBD (niente allarme).</li>
 * </ul>
 *
 * 1.0.1.118 – fase 2, esplorazione: dopo versione e 12 V legge in sola lettura (servizio 22) i valori della centralina
 * della batteria di trazione e li scrive nel log, grezzi e decodificati ({@code obd.bms.*}, {@code obd.batteria}).
 * Nessun valore viene ancora mostrato. Indirizzi e scale sono quelli pubblicati dalla comunità (modulo MG di OVMS,
 * licenza MIT: usato solo come riferimento per i dati, il codice è nostro). Se il primo collegamento non riesce
 * (errore Bluetooth 133, frequente su Android) si riprova da soli dopo 2 secondi.
 */
public final class Obd {
    public interface Listener {
        /** sul thread principale: testo per la riga delle impostazioni; {@code done} = prova finita */
        void update(String text, boolean done);
    }

    public static final class Found {
        public final String name, address;
        public final int rssi;

        Found(String name, String address, int rssi) {
            this.name = name;
            this.address = address;
            this.rssi = rssi;
        }
    }

    public interface OnFound {
        void found(List<Found> list, String error);
    }

    private static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    /** servizi seriali usati dai dongle ELM327 Bluetooth LE più comuni (prima scelta; altrimenti si cerca la coppia giusta) */
    private static final String[] KNOWN = {"0000fff0", "0000ffe0", "000018f0", "e7810a71"};
    /** comandi dell'ELM327 ammessi (impostazione e informazioni: nessuno parla con le centraline dell'auto) */
    private static final String[] AT_OK = {"ATZ", "ATWS", "ATE0", "ATL0", "ATS0", "ATH0", "ATH1", "ATI", "AT@1", "ATRV",
            "ATDP", "ATDPN", "ATSP0", "ATSP6", "ATAT1", "ATST64", "ATSTC8", "ATS1", "ATCAF1", "ATCRA7ED"};

    /**
     * Fase 2: letture della centralina batteria (richiesta a tutte le centraline, 7DF; risponde la batteria da 7ED).
     * {codice, nome nel log}. Niente VIN: il log resta anonimo.
     */
    private static final String[][] BMS = {
            {"015B", "soc"}, {"22B041", "bus"}, {"22B042", "pacco"}, {"22B043", "corrente"}, {"22B046", "socGrezzo"},
            {"22B047", "errori"}, {"22B048", "stato"}, {"22B056", "temperatura"}, {"22B05C", "liquido"},
            {"22B058", "cellaMax"}, {"22B059", "cellaMin"}, {"22B061", "soh"}, {"22B001", "blocco1"}};
    private static final String BMS_RX = "7ED";

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final int ATTEMPTS = 4;
    private static volatile boolean busy;
    public static volatile String lastResult = "";
    /** l'ultima prova passava dal telefono ed è fallita: «Leggi ora» ripiega sul collegamento diretto */
    private static volatile boolean bridgeFailed;

    // ------------------------------------------------------------------ ultima lettura della batteria (scheda Energia › Batteria)

    /** Ultima lettura della centralina batteria; i valori mancanti sono NaN. */
    public static final class Battery {
        public long time;
        public double soh = Double.NaN, cellMin = Double.NaN, cellMax = Double.NaN, pack = Double.NaN, current = Double.NaN,
                temp = Double.NaN, coolant = Double.NaN, errors = Double.NaN;
        public String dongle = "";

        public boolean hasCells() { return !Double.isNaN(cellMin) && !Double.isNaN(cellMax); }
    }

    private static final List<Runnable> batteryListeners = new ArrayList<>();
    private static Battery cached;

    /** sul thread principale, a ogni nuova lettura */
    public static void addBatteryListener(Runnable r) { synchronized (batteryListeners) { batteryListeners.add(r); } }

    public static void removeBatteryListener(Runnable r) { synchronized (batteryListeners) { batteryListeners.remove(r); } }

    /** null se non c'è mai stata una lettura */
    public static synchronized Battery lastBattery(Context c) {
        if (cached != null) return cached;
        String s = sp(c).getString("obdBatteria", "");
        if (s.isEmpty()) return null;
        try {
            String[] p = s.split("\\|", -1);
            Battery b = new Battery();
            b.time = Long.parseLong(p[0]);
            b.soh = num(p[1]); b.cellMin = num(p[2]); b.cellMax = num(p[3]); b.pack = num(p[4]); b.current = num(p[5]);
            b.temp = num(p[6]); b.coolant = num(p[7]); b.errors = num(p[8]);
            b.dongle = p.length > 9 ? p[9] : "";
            cached = b;
            return b;
        } catch (Exception e) {
            return null;
        }
    }

    private static double num(String s) { return s.isEmpty() ? Double.NaN : Double.parseDouble(s); }

    private static String str(Map<String, Double> v, String k) { Double d = v.get(k); return d == null ? "" : String.valueOf(d); }

    static synchronized void saveBattery(Context c, Map<String, Double> v) {
        long now = System.currentTimeMillis();
        String s = now + "|" + str(v, "soh") + "|" + str(v, "cellaMin") + "|" + str(v, "cellaMax") + "|" + str(v, "pacco") + "|"
                + str(v, "corrente") + "|" + str(v, "temperatura") + "|" + str(v, "liquido") + "|" + str(v, "errori") + "|"
                + deviceName(c).replace("|", " ");
        sp(c).edit().putString("obdBatteria", s).apply();
        cached = null;
        lastBattery(c);
        MAIN.post(() -> {
            List<Runnable> l;
            synchronized (batteryListeners) { l = new ArrayList<>(batteryListeners); }
            for (Runnable r : l) r.run();
        });
    }

    // ------------------------------------------------------------------ lettura automatica a ogni accensione

    /**
     * 18/11/2026 (ordine dell'utente): lettura automatica all'accensione spenta. Nei log del 18/11 riusciva 1 volta su 5:
     * a 0 s la radio risponde «133» mentre ricollega il telefono, e il telefono arriva dopo 1–7 s. Resta solo «Leggi ora».
     */
    private static final boolean AUTO_READ = false;
    private static boolean autoStarted;
    private static volatile boolean autoRunning;
    private static boolean phoneLogged;
    private static int tripTries;
    private static long onSince, nextTry;

    /**
     * Una lettura da sola a ogni accensione, subito (1.0.1.123), prima che il telefono si colleghi all'auto: con il telefono
     * collegato la radio non riesce a collegarsi al dongle. Poi il dongle resta libero. Si ricontrolla ogni secondo.
     */
    public static void startAuto(Context ctx) {
        if (autoStarted) return;
        autoStarted = true;
        final Context c = ctx.getApplicationContext();
        PhoneHold.restoreIfPending(c);   // 1.0.1.151: telefono rimasto «in attesa» (launcher fermato durante «Leggi ora»)
        if (!AUTO_READ) {
            Diag.put("obd.automatica", "spenta: solo letture a mano («Leggi ora»)");
            return;
        }
        MAIN.postDelayed(new Runnable() {
            @Override public void run() {
                try {
                    long now = android.os.SystemClock.elapsedRealtime();
                    if (!carOn()) {
                        onSince = 0;
                        tripTries = 0;
                        nextTry = 0;
                        phoneLogged = false;
                    } else {
                        if (onSince == 0) {
                            onSince = now;
                            nextTry = now;   // 1.0.1.123: subito, prima che il telefono si colleghi all'auto
                        }
                        boolean phone = PhoneCalls.phoneConnected();
                        if (phone && !phoneLogged) {
                            phoneLogged = true;
                            Diag.put("obd.telefono", "collegato all'auto " + (now - onSince) / 1000 + " s dopo l'accensione");
                        }
                        if (tripTries < 3 && nextTry > 0 && now >= nextTry && !busy && !deviceAddress(c).isEmpty()) {
                            if (phone) {
                                // la radio non regge telefono + dongle: niente tentativi in questo viaggio
                                tripTries = 3;
                                Diag.put("obd.automatica", "saltata: telefono già collegato (" + (now - onSince) / 1000 + " s dopo l'accensione)");
                            } else {
                                tripTries++;
                                nextTry = now + 30000;
                                Diag.put("obd.automatica", "lettura all'accensione, prova " + tripTries + " di 3, "
                                        + (now - onSince) / 1000 + " s dopo l'accensione");
                                autoRunning = true;
                                test(c, (t, done) -> {
                                    if (!done) return;
                                    autoRunning = false;
                                    if (t.startsWith(it() ? "Collegato" : "Connected")) nextTry = 0;   // fatto per questo viaggio
                                });
                            }
                        }
                    }
                } catch (Throwable e) {
                    Diag.error("obd.automatica", e.toString());
                }
                MAIN.postDelayed(this, 1000);
            }
        }, 1000);
    }

    private Obd() { }

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE);
    }

    public static String deviceName(Context c) { return sp(c).getString("obdNome", ""); }

    public static String deviceAddress(Context c) { return sp(c).getString("obdIndirizzo", ""); }

    public static void setDevice(Context c, String name, String address) {
        sp(c).edit().putString("obdNome", name).putString("obdIndirizzo", address).apply();
        Diag.put("obd.dongle", name + " (" + tail(address) + ")");
    }

    public static boolean busy() { return busy; }

    public static boolean bridgeFailed() { return bridgeFailed; }

    /** deve restare uguale a ObdBridge.BRIDGE_UUID nell'app del telefono (Rivela Notifiche v10) */
    static final UUID BRIDGE_UUID = UUID.fromString("7a3f0c52-1d6e-4b8a-9f40-4f4244454348");

    /**
     * Ponte OBD (l'utente 11/12/2026, passo 1): il dongle lo tiene il telefono (Rivela Notifiche) e la radio gli parla via
     * RFCOMM sul legame già esistente, così il telefono resta collegato all'auto. Interruttore in Sistema › Avanzate ›
     * Dongle OBD, spento di serie: spento, tutto come prima (collegamento diretto e telefono staccato con PhoneHold).
     */
    public static boolean viaPhone(Context c) { return sp(c).getBoolean("obdPonte", false); }

    public static void setViaPhone(Context c, boolean on) {
        sp(c).edit().putBoolean("obdPonte", on).apply();
        Diag.put("obd.ponte", on ? "acceso: il dongle passa dal telefono" : "spento: collegamento diretto");
    }

    /** Solo lettura: true se il comando può partire. */
    static boolean allowed(String cmd) {
        String c = cmd.replace(" ", "").toUpperCase(Locale.ROOT);
        if (c.startsWith("AT")) {
            for (String a : AT_OK) if (c.equals(a)) return true;
            return false;
        }
        // richieste di lettura OBD (per le fasi successive): 01 dati attuali, 09 informazioni del veicolo,
        // 22 lettura per identificatore. Solo cifre esadecimali, lunghezza da richiesta.
        if (!c.matches("[0-9A-F]+")) return false;
        if (c.startsWith("01") || c.startsWith("09")) return c.length() >= 2 && c.length() <= 6;
        if (c.startsWith("22")) return c.length() == 6;
        return false;
    }

    private static boolean carOn() {
        VehicleClient vc = VehicleClient.instance;
        VehicleClient.State s = vc == null ? null : vc.last();
        return s != null && s.connected && s.ignition == 2;
    }

    private static String tail(String address) {
        return address == null || address.length() < 5 ? String.valueOf(address) : "…" + address.substring(address.length() - 5);
    }

    private static boolean it() { return com.mg4.launcher.L.it(); }

    private static void grantLocation(Context c) {
        try {
            if (c.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                android.content.pm.PackageManager pm = c.getPackageManager();
                pm.getClass().getMethod("grantRuntimePermission", String.class, String.class, android.os.UserHandle.class)
                        .invoke(pm, c.getPackageName(), android.Manifest.permission.ACCESS_FINE_LOCATION, android.os.Process.myUserHandle());
            }
        } catch (Throwable e) {
            Diag.error("obd.permesso", e.toString());
        }
    }

    // ------------------------------------------------------------------ ricerca

    /** Cerca per 8 secondi i dispositivi Bluetooth LE con un nome; quelli che sembrano dongle OBD vengono per primi. */
    @SuppressWarnings("MissingPermission")
    public static void scan(Context ctx, OnFound cb) {
        final Context c = ctx.getApplicationContext();
        grantLocation(c);
        BluetoothAdapter ad = BluetoothAdapter.getDefaultAdapter();
        if (ad == null || !ad.isEnabled()) {
            MAIN.post(() -> cb.found(new ArrayList<>(), it() ? "Bluetooth spento" : "Bluetooth is off"));
            return;
        }
        BluetoothLeScanner sc = ad.getBluetoothLeScanner();
        if (sc == null) {
            MAIN.post(() -> cb.found(new ArrayList<>(), it() ? "Bluetooth LE non disponibile" : "Bluetooth LE not available"));
            return;
        }
        final Map<String, Found> seen = new LinkedHashMap<>();
        final ScanCallback call = new ScanCallback() {
            @Override
            public void onScanResult(int type, ScanResult r) {
                BluetoothDevice d = r.getDevice();
                String n = r.getScanRecord() != null ? r.getScanRecord().getDeviceName() : null;
                if (n == null) n = d.getName();
                if (n == null || n.trim().isEmpty()) return;
                synchronized (seen) { seen.put(d.getAddress(), new Found(n.trim(), d.getAddress(), r.getRssi())); }
            }

            @Override
            public void onScanFailed(int code) {
                Diag.put("obd.ricerca", "non riuscita (codice " + code + ")");
            }
        };
        try {
            sc.startScan(null, new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), call);
        } catch (Throwable e) {
            Diag.error("obd.ricerca", e.toString());
            MAIN.post(() -> cb.found(new ArrayList<>(), e.getClass().getSimpleName()));
            return;
        }
        MAIN.postDelayed(() -> {
            try { sc.stopScan(call); } catch (Throwable ignored) { }
            List<Found> obd = new ArrayList<>(), other = new ArrayList<>();
            synchronized (seen) {
                for (Found f : seen.values()) (looksObd(f.name) ? obd : other).add(f);
            }
            obd.addAll(other);
            StringBuilder sb = new StringBuilder();
            for (Found f : obd) sb.append(sb.length() == 0 ? "" : ", ").append(f.name).append(' ').append(f.rssi).append("dBm");
            Diag.put("obd.ricerca", obd.size() + " trovati: " + sb);
            cb.found(obd, null);
        }, 8000);
    }

    private static boolean looksObd(String n) {
        String s = n.toUpperCase(Locale.ROOT);
        return s.contains("OBD") || s.contains("ELM") || s.contains("V-LINK") || s.contains("VLINK") || s.contains("VEEPEAK")
                || s.contains("IOS-VLINK") || s.contains("MACLEAN") || s.contains("KONNWEI") || s.contains("CAR");
    }

    // ------------------------------------------------------------------ prova di collegamento

    /** Prova completa (thread a parte): collegamento, versione, tensione 12 V, poi si scollega. */
    public static void test(Context ctx, Listener l) {
        test(ctx, l, false);
    }

    /** {@code direct}: senza passare dal telefono anche col ponte acceso (ripiego, col telefono già staccato). */
    public static void test(Context ctx, Listener l, boolean direct) {
        final Context c = ctx.getApplicationContext();
        if (busy) {
            post(l, autoRunning ? (it() ? "Lettura automatica in corso, attendi…" : "Automatic reading in progress, please wait…")
                    : (it() ? "Prova già in corso…" : "Test already running…"), true);
            return;
        }
        bridgeFailed = false;
        String addr = deviceAddress(c);
        if (addr.isEmpty()) {
            post(l, it() ? "Prima cerca e scegli il dongle" : "Search and choose the dongle first", true);
            return;
        }
        if (!carOn()) {
            post(l, it() ? "Accendi l'auto: con l'auto spenta il launcher non usa la presa OBD" : "Switch the car on first", true);
            Diag.put("obd.collegamento", "non provato: auto spenta");
            return;
        }
        // ponte acceso ma telefono non collegato: la radio è libera, si legge direttamente
        final boolean bridge = !direct && viaPhone(c) && PhoneCalls.phoneConnected();
        if (!bridge && PhoneCalls.phoneConnected()) {
            // 1.0.1.123: col telefono collegato la radio rifiuta il collegamento al dongle (log 13/11, 12 tentativi su 12)
            post(l, it() ? "Con il telefono collegato la radio non riesce a collegarsi al dongle: usa «Leggi ora» in Energia › Batteria"
                    : "With the phone connected the car radio cannot connect to the dongle: use «Read now» in Energy › Battery", true);
            Diag.put("obd.collegamento", "non provato: telefono collegato all'auto");
            return;
        }
        busy = true;
        grantLocation(c);   // la ricerca Bluetooth LE prima del collegamento chiede il permesso di posizione
        new Thread(() -> {
            String res = "";
            try {
                // 1.0.1.120: col telefono collegato all'auto il collegamento al dongle può richiedere più tempo
                // (log del 13/11: riesce e fallisce a caso). Fino a 4 tentativi, pause di 2, 4 e 8 s; ogni tentativo
                // parte da una breve ricerca del dongle (findNow).
                // col ponte bastano 2 tentativi: se il telefono non risponde si passa prima al collegamento diretto
                final int attempts = bridge ? 2 : ATTEMPTS;
                for (int attempt = 1; attempt <= attempts; attempt++) {
                    Session s = new Session(c, addr, l, attempt, bridge);
                    try {
                        res = s.run();
                        if (attempt > 1) Diag.put("obd.tentativi", "collegato al tentativo " + attempt + " di " + attempts);
                        break;
                    } catch (Exception e) {
                        String m = e.getMessage() == null ? e.toString() : e.getMessage();
                        if (!bridge && PhoneCalls.phoneConnected()) {
                            res = it() ? "Il telefono si è collegato all'auto: lettura interrotta, riprova con «Leggi ora»"
                                    : "The phone connected to the car: reading stopped, try «Read now» again";
                            Diag.put("obd.collegamento", "interrotto: si è collegato il telefono (" + m + ")");
                            break;
                        }
                        if (attempt < attempts && !s.everConnected && carOn()) {
                            long pause = 2000L << (attempt - 1);
                            Diag.put("obd.nuovoTentativo", "tentativo " + attempt + " non riuscito (" + m + "): riprovo fra "
                                    + pause / 1000 + " s · " + android.text.format.DateFormat.format("HH:mm:ss", System.currentTimeMillis()));
                            post(l, it() ? "Riprovo il collegamento (" + (attempt + 1) + " di " + attempts + ")…"
                                    : "Retrying (" + (attempt + 1) + " of " + attempts + ")…", false);
                            s.close();
                            Thread.sleep(pause);
                            continue;
                        }
                        bridgeFailed = bridge && carOn();
                        res = (it() ? "Non riuscito: " : "Failed: ") + m;
                        Diag.put("obd.collegamento", "errore · " + m);
                    } finally {
                        s.close();
                    }
                    break;
                }
            } catch (InterruptedException ignored) {
            } finally {
                busy = false;
            }
            lastResult = res;
            post(l, res, true);
        }, "mg4-obd").start();
    }

    private static void post(Listener l, String text, boolean done) {
        MAIN.post(() -> l.update(text, done));
    }

    /** Un collegamento: tutte le attese hanno un tempo massimo; l'accensione si ricontrolla a ogni attesa. */
    private static final class Session extends BluetoothGattCallback {
        private final Context c;
        private final String addr;
        private final Listener l;
        private final Object lock = new Object();
        private BluetoothGatt gatt;
        private BluetoothGattCharacteristic rx, tx;
        private volatile int state = BluetoothProfile.STATE_DISCONNECTED;
        private volatile boolean servicesOk, descOk, writeOk;
        volatile boolean everConnected;
        /** esito d'errore del collegamento (es. 133) prima di essere mai stati collegati: si smette di aspettare */
        volatile int failStatus = -1;
        private final StringBuilder in = new StringBuilder();

        private final int attempt;
        /** ponte OBD: i comandi passano dal telefono (canale RFCOMM) invece che dal collegamento diretto al dongle */
        private final boolean bridge;
        private android.bluetooth.BluetoothSocket link;
        private java.io.InputStream linkIn;
        private java.io.OutputStream linkOut;

        Session(Context c, String addr, Listener l, int attempt, boolean bridge) {
            this.attempt = attempt;
            this.bridge = bridge;
            this.c = c;
            this.addr = addr;
            this.l = l;
        }

        @SuppressWarnings("MissingPermission")
        String run() throws Exception {
            BluetoothAdapter ad = BluetoothAdapter.getDefaultAdapter();
            if (ad == null || !ad.isEnabled()) throw new Exception(it() ? "Bluetooth spento" : "Bluetooth is off");
            if (bridge) openBridge(ad);
            else openDirect(ad);
            Diag.put("obd.collegamento", "ok · " + Obd.deviceName(c) + (bridge ? " · tramite il telefono" : ""));
            post(l, it() ? "Collegato, leggo il dongle…" : "Connected, reading…", false);
            setup("ATZ", 5000);
            setup("ATE0", 3000);
            setup("ATL0", 3000);
            setup("ATS0", 3000);
            String ver = clean(setup("ATI", 3000));
            String desc = clean(setup("AT@1", 3000));
            String volt = clean(setup("ATRV", 3000));
            Diag.put("obd.versione", ver + (desc.isEmpty() || desc.equals("?") ? "" : " · " + desc));
            Diag.put("obd.12v", volt);
            post(l, it() ? "Leggo la batteria…" : "Reading the battery…", false);
            int got = readBms();
            return (it() ? "Collegato ✓ · " : "Connected ✓ · ") + (ver.isEmpty() ? "?" : ver) + " · 12 V: " + (volt.isEmpty() ? "?" : volt)
                    + (it() ? " · batteria: " + got + " valori" : " · battery: " + got + " values");
        }

        /** collegamento diretto della radio al dongle Bluetooth LE (com'era prima del ponte) */
        @SuppressWarnings("MissingPermission")
        private void openDirect(BluetoothAdapter ad) throws Exception {
            // 1.0.1.121: prima una breve ricerca solo di questo dongle, poi il collegamento subito, col dispositivo appena
            // visto. Senza ricerca recente la radio sbaglia il tipo di indirizzo dei dongle economici (errore 133):
            // nei log del 13/11 riusciva solo «Prova» premuto subito dopo «Cerca».
            post(l, it() ? "Cerco il dongle…" : "Looking for the dongle…", false);
            BluetoothDevice d = findNow(ad, 8000);
            if (d == null) throw new Exception(it() ? "dongle non visto nella ricerca (spento o collegato a un altro dispositivo?)"
                    : "dongle not seen (off or connected to another device?)");
            post(l, it() ? "Collegamento al dongle…" : "Connecting…", false);
            gatt = d.connectGatt(c, false, this, BluetoothDevice.TRANSPORT_LE);
            if (gatt == null) throw new Exception(it() ? "collegamento rifiutato" : "connection refused");
            waitFor(() -> state == BluetoothProfile.STATE_CONNECTED || failStatus >= 0, 20000, it() ? "il dongle non risponde (acceso? collegato al telefono?)" : "dongle not answering");
            if (state != BluetoothProfile.STATE_CONNECTED)
                throw new Exception((it() ? "errore Bluetooth " : "Bluetooth error ") + failStatus);
            gatt.discoverServices();
            waitFor(() -> servicesOk, 8000, it() ? "servizi del dongle non letti" : "services not read");
            pickChannels();
            if (!gatt.setCharacteristicNotification(rx, true)) throw new Exception(it() ? "notifiche non attivate" : "notifications refused");
            BluetoothGattDescriptor dsc = rx.getDescriptor(CCCD);
            if (dsc != null) {
                boolean notify = (rx.getProperties() & BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0;
                dsc.setValue(notify ? BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE : BluetoothGattDescriptor.ENABLE_INDICATION_VALUE);
                descOk = false;
                gatt.writeDescriptor(dsc);
                waitFor(() -> descOk, 5000, it() ? "notifiche non confermate" : "notifications not confirmed");
            }
        }

        /**
         * Ponte OBD: la radio si collega (client RFCOMM) al telefono collegato all'auto, che apre il dongle. Si provano i
         * dispositivi Bluetooth collegati: risponde quello con Rivela Notifiche e il ponte acceso (prova in auto 11/12:
         * apertura 423 ms, giro medio 157 ms).
         */
        @SuppressWarnings("MissingPermission")
        private void openBridge(BluetoothAdapter ad) throws Exception {
            post(l, it() ? "Collegamento al telefono…" : "Connecting to the phone…", false);
            for (BluetoothDevice d : ad.getBondedDevices()) {
                if (!isConnected(d)) continue;
                android.bluetooth.BluetoothSocket s = null;
                try {
                    ad.cancelDiscovery();
                    s = d.createRfcommSocketToServiceRecord(BRIDGE_UUID);
                    long t0 = System.currentTimeMillis();
                    s.connect();
                    link = s;
                    linkIn = s.getInputStream();
                    linkOut = s.getOutputStream();
                    Diag.put("obd.ponte.telefono", "…" + d.getAddress().substring(12) + " · " + (System.currentTimeMillis() - t0) + " ms");
                    break;
                } catch (java.io.IOException e) {
                    // telefono senza Rivela Notifiche v10 o col ponte spento: si prova il prossimo dispositivo collegato
                    Diag.put("obd.ponte.errore", "…" + d.getAddress().substring(12) + " · " + e.getMessage());
                    if (s != null) try { s.close(); } catch (java.io.IOException ignored) { }
                }
            }
            if (link == null) throw new Exception(it() ? "il telefono non risponde: in Rivela Notifiche è acceso «Ponte OBD»?"
                    : "the phone is not answering: is «OBD bridge» on in Rivela Notifiche?");
            post(l, it() ? "Il telefono apre il dongle…" : "The phone is opening the dongle…", false);
            long t0 = System.currentTimeMillis();
            String r = bridgeLine("OPEN " + addr, 40000);
            if (r == null || !r.equals("OK"))
                throw new Exception((it() ? "dal telefono: " : "from the phone: ") + (r == null ? (it() ? "nessuna risposta" : "no answer")
                        : r.startsWith("ERR ") ? r.substring(4) : r));
            everConnected = true;
            Diag.put("obd.ponte.dongle", "aperto dal telefono in " + (System.currentTimeMillis() - t0) + " ms");
        }

        /** {@code BluetoothDevice.isConnected()} è nascosto: per reflection (targetSdk 28 lo permette) */
        private boolean isConnected(BluetoothDevice d) {
            try {
                return Boolean.TRUE.equals(BluetoothDevice.class.getMethod("isConnected").invoke(d));
            } catch (ReflectiveOperationException | RuntimeException e) {
                Diag.put("obd.ponte.errore", "isConnected non disponibile: " + e);
                return false;
            }
        }

        /** manda una riga al telefono e aspetta la risposta; dopo ms chiude il canale, così la lettura si sblocca */
        private String bridgeLine(String line, long ms) throws Exception {
            linkOut.write((line + "\n").getBytes(StandardCharsets.UTF_8));
            linkOut.flush();
            final android.bluetooth.BluetoothSocket s = link;
            Thread guard = new Thread(() -> {
                try {
                    Thread.sleep(ms);
                    s.close();
                } catch (InterruptedException | java.io.IOException e) {
                    // risposta arrivata prima (interrotto) oppure canale già chiuso
                }
            }, "mg4-obd-ponte");
            guard.start();
            try {
                StringBuilder sb = new StringBuilder();
                int ch;
                while ((ch = linkIn.read()) >= 0 && ch != '\n' && sb.length() < 16384) sb.append((char) ch);
                return ch < 0 && sb.length() == 0 ? null : sb.toString();
            } catch (java.io.IOException e) {
                throw new Exception(it() ? "il telefono non risponde" : "the phone is not answering");
            } finally {
                guard.interrupt();
            }
        }

        /**
         * Letture della centralina batteria. 1.0.1.120: le risposte arrivano anche in ritardo (dopo il «NO DATA» della
         * domanda), quindi si raccolgono tutte quelle della batteria (7ED) e si riconoscono dal codice, non dall'ordine.
         * Torna quanti valori hanno risposto; salva la lettura per la scheda Energia › Batteria.
         */
        private int readBms() throws Exception {
            setup("ATSP6", 3000);     // CAN 11 bit, 500 kbit/s (niente ricerca automatica)
            setup("ATH1", 3000);      // intestazioni: si vede quale centralina risponde
            setup("ATS1", 3000);      // spazi tra i byte
            setup("ATCAF1", 3000);    // l'ELM327 ricompone le risposte lunghe
            setup("ATCRA7ED", 3000);  // ascolta solo la centralina batteria (le altre non riempiono più le risposte)
            setup("ATAT1", 3000);
            setup("ATSTC8", 3000);    // attesa massima 800 ms per risposta
            Map<String, byte[]> got = new LinkedHashMap<>();
            Map<String, String> raws = new LinkedHashMap<>();
            // Una risposta mancata non butta la lettura: si va avanti e al secondo giro si richiede solo quello che manca.
            // Tre comandi di fila senza risposta = collegamento perso: si lascia stare e la lettura non si salva.
            int silent = 0;
            for (int pass = 0; pass < 2; pass++) {
                for (String[] q : BMS) {
                    if (got.containsKey(q[0])) continue;
                    String full;
                    try {
                        full = cmd(q[0], 5000);
                        silent = 0;
                    } catch (Exception e) {
                        if (!carOn()) throw e;   // auto spenta: basta traffico sulla presa OBD
                        Diag.put("obd.senzaRisposta", q[0] + " · giro " + (pass + 1) + " · " + e.getMessage());
                        if (++silent >= 3) throw e;
                        continue;
                    }
                    String raw = clean(full);
                    raws.put(q[0], raw.length() > 160 ? raw.substring(0, 160) + "…" : raw);
                    for (byte[] m : messages(full)) {
                        String key = key(m);
                        if (key != null) got.put(key, java.util.Arrays.copyOfRange(m, key.length() / 2, m.length));
                    }
                }
            }
            Map<String, Double> v = new LinkedHashMap<>();
            int n = 0;
            for (String[] q : BMS) {
                byte[] d = got.get(q[0]);
                String dec = d == null ? "" : decode(q[1], d, v);
                if (d != null) n++;
                Diag.put("obd.bms." + q[1], q[0] + " → " + raws.getOrDefault(q[0], "-") + (d == null ? " (nessuna risposta)" : " = " + (dec.isEmpty() ? hex(d) : dec)));
            }
            byte[] err = got.get("22B047");
            if (err != null && err.length > 0) v.put("errori", (double) (err[0] & 0xFF));
            Diag.put("obd.batteria", summary(v, n));
            if (n == 0) throw new Exception(it() ? "la batteria non ha risposto" : "no answer from the battery");
            // il SoH cambia in mesi: se stavolta manca si tiene l'ultimo letto, da cui dipende la capacità nei consumi
            Battery last = lastBattery(c);
            if (!v.containsKey("soh") && last != null && !Double.isNaN(last.soh)) v.put("soh", last.soh);
            saveBattery(c, v);
            return n;
        }

        /** comando di impostazione o informazione: se non risponde si ripete una volta */
        private String setup(String command, long timeout) throws Exception {
            try {
                return cmd(command, timeout);
            } catch (Exception e) {
                if (!carOn()) throw e;
                Diag.put("obd.senzaRisposta", command + " · " + e.getMessage());
                return cmd(command, timeout);
            }
        }

        private static String hex(byte[] d) {
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format(Locale.ROOT, "%02X ", b & 0xFF));
            return sb.toString().trim();
        }

        /** codice della risposta positiva («22B061», «015B»), o null per risposte negative o sconosciute */
        static String key(byte[] m) {
            if (m.length >= 3 && (m[0] & 0xFF) == 0x62) return String.format(Locale.ROOT, "22%02X%02X", m[1] & 0xFF, m[2] & 0xFF);
            if (m.length >= 2 && (m[0] & 0xFF) == 0x41) return String.format(Locale.ROOT, "01%02X", m[1] & 0xFF);
            return null;
        }

        /**
         * Messaggi completi della centralina batteria in una risposta dell'ELM327. Con le intestazioni accese ogni riga
         * è «7ED 05 62 B0 61 25 4E»; le risposte lunghe sono «7ED 10 LL …» seguite da «7ED 21 …», «7ED 22 …».
         */
        static List<byte[]> messages(String raw) {
            List<byte[]> out = new ArrayList<>();
            java.io.ByteArrayOutputStream b = null;
            int want = 0;
            for (String line : raw.replace(">", "").split("[\r\n]+")) {
                String[] t = line.trim().split(" +");
                if (t.length < 2 || !t[0].equals(BMS_RX)) continue;
                int[] x = new int[t.length - 1];
                try {
                    for (int i = 1; i < t.length; i++) x[i - 1] = Integer.parseInt(t[i], 16);
                } catch (NumberFormatException e) {
                    continue;
                }
                int pci = x[0] >> 4;
                if (pci == 0) {                        // in un solo pezzo
                    int len = x[0] & 0xF;
                    if (len == 0 || x.length < 1 + len) continue;
                    byte[] m = new byte[len];
                    for (int i = 0; i < len; i++) m[i] = (byte) x[1 + i];
                    out.add(m);
                    b = null;
                } else if (pci == 1 && x.length > 1) {  // primo pezzo di una risposta lunga
                    want = ((x[0] & 0xF) << 8) | x[1];
                    b = new java.io.ByteArrayOutputStream();
                    for (int i = 2; i < x.length && b.size() < want; i++) b.write(x[i]);
                } else if (pci == 2 && b != null) {     // pezzi successivi
                    for (int i = 1; i < x.length && b.size() < want; i++) b.write(x[i]);
                }
                if (b != null && want > 0 && b.size() >= want) {
                    out.add(b.toByteArray());
                    b = null;
                }
            }
            return out;
        }

        private static int u16(byte[] d) { return d.length >= 2 ? ((d[0] & 0xFF) << 8) | (d[1] & 0xFF) : -1; }

        private static String f(String fmt, double x) { return String.format(Locale.ROOT, fmt, x); }

        /** Scale pubblicate per la MG4, verificate sulla nostra auto il 13/11 (SoC 60 % come sul quadro). */
        static String decode(String name, byte[] d, Map<String, Double> v) {
            if (d.length == 0) return "";
            int w = u16(d);
            switch (name) {
                case "soc": v.put("soc", (d[0] & 0xFF) * 100.0 / 255); return f("%.1f %%", v.get("soc"));
                case "bus": if (w < 0) return ""; v.put("bus", w / 4.0); return f("%.1f V", w / 4.0);
                case "pacco": if (w < 0) return ""; v.put("pacco", w / 4.0); return f("%.1f V", w / 4.0);
                case "corrente": if (w < 0) return ""; v.put("corrente", (w - 40000) / 40.0); return f("%.1f A", (w - 40000) / 40.0);
                case "socGrezzo": if (w < 0) return ""; v.put("socGrezzo", w / 10.0); return f("%.1f %%", w / 10.0);
                case "temperatura": v.put("temperatura", (d[0] & 0xFF) * 0.5 - 40); return f("%.1f °C", v.get("temperatura"));
                case "liquido": v.put("liquido", (d[0] & 0xFF) * 0.5 - 40); return f("%.1f °C", v.get("liquido"));
                case "cellaMax": if (w < 0) return ""; v.put("cellaMax", w / 1000.0); return f("%.3f V", w / 1000.0);
                case "cellaMin": if (w < 0) return ""; v.put("cellaMin", w / 1000.0); return f("%.3f V", w / 1000.0);
                case "soh": if (w < 0 || w > 11000) return ""; v.put("soh", w / 100.0); return f("%.2f %%", w / 100.0);
                case "errori": return d[0] == 0 ? "nessuno" : "codice " + (d[0] & 0xFF);
                case "blocco1":
                    if (d.length < 6) return "";
                    return f("%.3f", (u16(d) / 2000.0) + 1) + "–" + f("%.3f V", ((((d[2] & 0xFF) << 8) | (d[3] & 0xFF)) / 2000.0) + 1)
                            + " · " + f("%.1f", (d[4] & 0xFF) * 0.5 - 40) + "–" + f("%.1f °C", (d[5] & 0xFF) * 0.5 - 40);
                default: return "";
            }
        }

        private static String summary(Map<String, Double> v, int got) {
            if (got == 0) return "nessuna risposta dalla centralina batteria (7ED)";
            StringBuilder sb = new StringBuilder(got + "/" + BMS.length + " risposte");
            if (v.containsKey("soh")) sb.append(" · SoH ").append(f("%.1f %%", v.get("soh")));
            if (v.containsKey("soc")) sb.append(" · SoC ").append(f("%.1f %%", v.get("soc")));
            if (v.containsKey("socGrezzo")) sb.append(" (grezzo ").append(f("%.1f %%", v.get("socGrezzo"))).append(')');
            if (v.containsKey("pacco")) sb.append(" · ").append(f("%.1f V", v.get("pacco")));
            if (v.containsKey("corrente")) sb.append(" · ").append(f("%.1f A", v.get("corrente")));
            if (v.containsKey("cellaMin") && v.containsKey("cellaMax"))
                sb.append(" · celle ").append(f("%.3f", v.get("cellaMin"))).append("–").append(f("%.3f V", v.get("cellaMax")));
            if (v.containsKey("temperatura")) sb.append(" · batteria ").append(f("%.1f °C", v.get("temperatura")));
            if (v.containsKey("liquido")) sb.append(" · liquido ").append(f("%.1f °C", v.get("liquido")));
            if (v.containsKey("errori")) sb.append(" · errori ").append(v.get("errori") == 0 ? "nessuno" : String.valueOf(v.get("errori").intValue()));
            return sb.toString();
        }

        /** Ricerca Bluetooth LE solo del dongle scelto; si ferma appena lo vede. null se non compare entro il tempo. */
        @SuppressWarnings("MissingPermission")
        private BluetoothDevice findNow(BluetoothAdapter ad, long ms) throws Exception {
            BluetoothLeScanner sc = ad.getBluetoothLeScanner();
            if (sc == null) return ad.getRemoteDevice(addr);
            final BluetoothDevice[] seen = new BluetoothDevice[1];
            final int[] rssi = new int[1];
            ScanCallback cb = new ScanCallback() {
                @Override
                public void onScanResult(int type, ScanResult r) {
                    if (seen[0] == null && addr.equalsIgnoreCase(r.getDevice().getAddress())) {
                        seen[0] = r.getDevice();
                        rssi[0] = r.getRssi();
                        wake();
                    }
                }
            };
            long t0 = System.currentTimeMillis();
            // 1.0.1.122: senza filtro per indirizzo (sulla radio il filtro non vede mai il dongle: log 14:20); il
            // controllo dell'indirizzo si fa nel callback, come in «Cerca», che il dongle lo trova sempre
            try {
                sc.startScan(null, new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb);
            } catch (Throwable e) {
                Diag.error("obd.ricercaRapida", e.toString());
                return ad.getRemoteDevice(addr);
            }
            try {
                waitFor(() -> seen[0] != null, ms, "");
            } catch (Exception e) {
                if (!carOn()) throw e;   // auto spenta: si esce
            } finally {
                try { sc.stopScan(cb); } catch (Throwable ignored) { }
            }
            Diag.put("obd.ricercaRapida", seen[0] == null ? "tentativo " + attempt + ": dongle non visto in " + ms / 1000 + " s"
                    : "tentativo " + attempt + ": visto in " + (System.currentTimeMillis() - t0) + " ms, " + rssi[0] + " dBm");
            if (seen[0] != null) Thread.sleep(300);   // un attimo tra la fine della ricerca e il collegamento
            return seen[0];
        }

        /** canali seriali: prima i servizi noti, altrimenti il primo servizio con una caratteristica che notifica e una che scrive */
        private void pickChannels() throws Exception {
            StringBuilder sb = new StringBuilder();
            BluetoothGattService best = null;
            for (BluetoothGattService sv : gatt.getServices()) {
                String u = sv.getUuid().toString();
                sb.append(u, 0, 8).append('[');
                for (BluetoothGattCharacteristic ch : sv.getCharacteristics()) sb.append(ch.getUuid().toString(), 4, 8).append(':').append(props(ch)).append(' ');
                sb.append("] ");
                for (String k : KNOWN) if (u.startsWith(k) && best == null) best = sv;
            }
            Diag.put("obd.servizi", sb.toString().trim());
            List<BluetoothGattService> order = new ArrayList<>();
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
                    Diag.put("obd.canali", sv.getUuid().toString().substring(0, 8) + " · ricevo " + n.getUuid().toString().substring(4, 8)
                            + " · scrivo " + w.getUuid().toString().substring(4, 8));
                    return;
                }
            }
            throw new Exception(it() ? "il dispositivo scelto non sembra un dongle OBD" : "the chosen device does not look like an OBD dongle");
        }

        private static String props(BluetoothGattCharacteristic ch) {
            int p = ch.getProperties();
            return ((p & BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0 ? "N" : "") + ((p & BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0 ? "I" : "")
                    + ((p & BluetoothGattCharacteristic.PROPERTY_WRITE) != 0 ? "W" : "") + ((p & BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0 ? "w" : "")
                    + ((p & BluetoothGattCharacteristic.PROPERTY_READ) != 0 ? "R" : "");
        }

        /** Manda un comando (se ammesso) e aspetta il prompt «>» dell'ELM327. */
        @SuppressWarnings("MissingPermission")
        private String cmd(String command, long timeout) throws Exception {
            if (!allowed(command)) {
                Diag.put("obd.bloccato", command + " (non è una lettura)");
                throw new Exception((it() ? "comando bloccato: " : "command blocked: ") + command);
            }
            if (bridge) {
                if (!carOn()) throw new Exception(it() ? "auto spenta: collegamento chiuso" : "car switched off: disconnected");
                String r = bridgeLine("CMD " + timeout + " " + command, timeout + 3000);
                if (r != null && r.startsWith("RSP "))
                    return new String(android.util.Base64.decode(r.substring(4), android.util.Base64.DEFAULT), StandardCharsets.US_ASCII);
                throw new Exception(r != null && r.startsWith("ERR ") ? r.substring(4) : (it() ? "nessuna risposta a " : "no answer to ") + command);
            }
            synchronized (lock) { in.setLength(0); }
            byte[] b = (command + "\r").getBytes(StandardCharsets.US_ASCII);
            boolean noResp = (tx.getProperties() & BluetoothGattCharacteristic.PROPERTY_WRITE) == 0;
            tx.setWriteType(noResp ? BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE : BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
            for (int i = 0; i < b.length; i += 20) {
                byte[] part = java.util.Arrays.copyOfRange(b, i, Math.min(b.length, i + 20));
                tx.setValue(part);
                writeOk = false;
                if (!gatt.writeCharacteristic(tx)) throw new Exception((it() ? "scrittura rifiutata: " : "write refused: ") + command);
                waitFor(() -> writeOk, 3000, (it() ? "scrittura non confermata: " : "write not confirmed: ") + command);
            }
            waitFor(() -> { synchronized (lock) { return in.indexOf(">") >= 0; } }, timeout,
                    (it() ? "nessuna risposta a " : "no answer to ") + command);
            synchronized (lock) { return in.toString(); }
        }

        private static String clean(String r) {
            return r == null ? "" : r.replace(">", "").replace("\r", " ").replace("\n", " ").replaceAll("\\s+", " ").trim();
        }

        private interface Cond {
            boolean ok();
        }

        /** aspetta una condizione; ogni mezzo secondo ricontrolla che l'auto sia ancora accesa */
        private void waitFor(Cond cond, long ms, String error) throws Exception {
            long end = System.currentTimeMillis() + ms, nextCar = 0;
            while (!cond.ok()) {
                long now = System.currentTimeMillis();
                if (now >= nextCar) {
                    if (!carOn()) {
                        Diag.put("obd.collegamento", "chiuso: auto spenta durante la prova");
                        throw new Exception(it() ? "auto spenta: collegamento chiuso" : "car switched off: disconnected");
                    }
                    nextCar = now + 500;
                }
                if (state == BluetoothProfile.STATE_DISCONNECTED && gatt != null && servicesOk)
                    throw new Exception(it() ? "il dongle si è scollegato" : "the dongle disconnected");
                if (now >= end) throw new Exception(error);
                synchronized (lock) { lock.wait(100); }
            }
        }

        @SuppressWarnings("MissingPermission")
        void close() {
            android.bluetooth.BluetoothSocket s = link;
            link = null;
            if (s != null) {
                // il telefono stacca il dongle anche se «BYE» non arriva (canale chiuso)
                try { linkOut.write("BYE\n".getBytes(StandardCharsets.UTF_8)); linkOut.flush(); } catch (java.io.IOException ignored) { }
                try { s.close(); } catch (java.io.IOException ignored) { }
            }
            BluetoothGatt g = gatt;
            gatt = null;
            if (g == null) return;
            try { g.disconnect(); } catch (Throwable ignored) { }
            try { g.close(); } catch (Throwable ignored) { }
        }

        private void wake() {
            synchronized (lock) { lock.notifyAll(); }
        }

        @Override
        public void onConnectionStateChange(BluetoothGatt g, int status, int newState) {
            state = newState;
            if (newState == BluetoothProfile.STATE_CONNECTED) everConnected = true;
            else if (status != BluetoothGatt.GATT_SUCCESS && !everConnected) failStatus = status;
            if (status != BluetoothGatt.GATT_SUCCESS) Diag.put("obd.stato", "stato " + newState + " · esito " + status);
            wake();
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt g, int status) {
            servicesOk = status == BluetoothGatt.GATT_SUCCESS;
            wake();
        }

        @Override
        public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int status) {
            descOk = true;
            wake();
        }

        @Override
        public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic ch, int status) {
            writeOk = true;
            wake();
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic ch) {
            byte[] v = ch.getValue();
            if (v == null) return;
            synchronized (lock) {
                if (in.length() < 4096) in.append(new String(v, StandardCharsets.US_ASCII));
                lock.notifyAll();
            }
        }
    }
}

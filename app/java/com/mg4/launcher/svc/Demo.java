package com.mg4.launcher.svc;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.List;

/**
 * Versione privata: modalita' demo per l'emulatore di Android Studio.
 *
 * Sull'emulatore non ci sono i servizi dell'auto: invece di mostrare la schermata "firmware sbagliato", il launcher
 * parte con dati finti (autonomia, clima, radio, chiavetta USB con cartelle) e i pulsanti rispondono. Sull'auto vera
 * questa classe non viene mai usata (vedi wanted()). Titoli, cartelle e stazioni sono inventati.
 * <p>24/11/2026 (utente 21:59, «dati fake dell'auto … tutti gli scenari»): quattro scenari da scegliere con il pannello
 * nascosto (pressione lunga sulla barra delle schede di Energia, solo in demo): 1 in guida, 2 in carica a casa (AC),
 * 3 colonnina rapida (DC), 4 parcheggiata; più «Riempi lo storico» con un mese di ricariche finte. Velocità, marcia,
 * tensione e corrente della batteria arrivano a {@link VehicleClient} e quindi a {@link EnergyMonitor}, che li conta come
 * sull'auto vera. In demo consumi e ricariche vanno in file a parte (demo-consumi.txt, demo-ricariche.txt), mai in quelli
 * veri; niente V2C e niente log inviati. Luoghi, operatori e prezzi sono inventati.
 */
public final class Demo {

    /** True solo sull'emulatore (stesso controllo usato per non inviare log). */
    public static boolean wanted(Context c) {
        String why = Firmware.notACar(c);
        return why != null && why.startsWith("emulatore");
    }

    /** scenari del pannello */
    public static final int SC_DRIVE = 1, SC_HOME_AC = 2, SC_DC = 3, SC_PARKED = 4;
    /** in carica a casa la demo va 20 volte più veloce del vero (a 7 kW un punto di batteria vuole 5 minuti) */
    private static final float AC_SPEEDUP = 20f;
    /** posizioni inventate: casa e la colonnina rapida (lontane più di 250 m: la colonnina è «fuori casa») */
    public static final double[] HOME_POS = {45.6512, 8.7934}, DC_POS = {45.5871, 9.0466};
    public static final String DC_OPERATOR = "Ionity";

    private static volatile Demo current;

    /** la demo in corso, null sull'auto vera */
    public static Demo current() {
        return current;
    }

    /** quante volte più veloce del vero va la ricarica (1 sull'auto vera e in DC) */
    public static float chargeSpeedup() {
        Demo d = current;
        return d != null && d.charging && !d.dcCharge ? AC_SPEEDUP : 1f;
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private VehicleClient.Listener vl;
    private MediaClient.Listener ml;
    private boolean running;

    // ---- auto ----
    private float soc = 76.6f;
    private int range = 341, acTemp = 22, fan = 3, seatL = 2, seatR = 0, wheel = 1, rearFog = 0, frontFog = -1;
    private int ac = 1, auto = 0, loop = 1, lka = 1, opd = 0, pedal = 1, chargeLimitCode = 4, currentLimit = 3, chargeLock = 1;
    private boolean charging, dcCharge;
    // ---- scenari (24/11/2026) ----
    private int scenario = SC_PARKED, gear = 1, lock = DoorLock.LOCK_CLOSED, driveStep;
    private float speed, packV = 386f, packA = 0.9f, chargeKwNow;
    private long stepUntil;
    private volatile VehicleClient.State last;
    /** profilo della guida: velocità da raggiungere (km/h) e per quanti secondi tenerla */
    private static final int[][] DRIVE = {{0, 8}, {50, 25}, {30, 10}, {70, 30}, {110, 45}, {90, 20}, {50, 15}, {0, 10},
            {40, 20}, {80, 35}, {60, 15}};

    // ---- media ----
    private int source = MediaClient.SRC_USB;
    private boolean playing = true;
    private final List<MediaClient.Station> stations = new ArrayList<>();
    private MediaClient.Station station;
    private final List<MediaClient.Track> library = new ArrayList<>();
    private List<MediaClient.Track> queue = new ArrayList<>();
    private int qIndex;
    private long pos = 87_000;
    private int usbMode = 2;

    public Demo() {
        current = this;
        String[][] st = {{"Radio Zeta", "87900"}, {"Onda Blu", "89300"}, {"RTL Demo", "102500"}, {"Radio Lago", "96800"},
                {"Nord Est FM", "91700"}, {"Classica Viva", "100300"}};
        for (int i = 0; i < st.length; i++) {
            MediaClient.Station s = new MediaClient.Station();
            s.band = MediaClient.BAND_FM;
            s.name = st[i][0];
            s.khz = Integer.parseInt(st[i][1]);
            s.key = "demo" + i;
            s.index = i;
            stations.add(s);
        }
        station = stations.get(0);
        // chiavetta finta: cartelle e brani inventati
        add("/storage/usb0/Viaggio/Estate", "Band Demo", "Album di prova", new String[]{"Partenza all'alba", "Strada di sera",
                "Luci sul lago", "Galleria", "Vento di maestrale", "Ultima uscita"}, new int[]{192, 228, 245, 176, 213, 261});
        add("/storage/usb0/Viaggio/Estate/Notturni", "Trio Lunare", "Notturni", new String[]{"Casello", "Rientro", "Fari lontani",
                "Autogrill", "Ultimo semaforo", "Garage", "Silenzio", "Mattino", "Fine corsa"},
                new int[]{182, 310, 204, 199, 241, 187, 222, 256, 173});
        add("/storage/usb0/Viaggio/Inverno", "Gruppo Neve", "Passi di montagna", new String[]{"Tornanti", "Galaverna", "Rifugio",
                "Discesa"}, new int[]{233, 198, 251, 207});
        add("/storage/usb0/Musica/Rock", "I Pistoni", "Quattro cilindri", new String[]{"Accensione", "Terza marcia", "Fuori giri",
                "Rettilineo", "Box"}, new int[]{205, 189, 232, 274, 166});
        add("/storage/usb0/Musica/Jazz", "Quartetto Seriale", "Swing di città", new String[]{"Semaforo verde", "Piazza grande",
                "Pioggia leggera"}, new int[]{301, 287, 264});
        add("/storage/usb0/Musica/Pop", "Coro Elettrico", "Batteria carica", new String[]{"Ricarica veloce", "Ottanta per cento",
                "Colonnina", "Kilowatt", "Pieno di luce", "Autonomia", "Zero emissioni"}, new int[]{198, 211, 187, 205, 223, 194, 239});
        add("/storage/usb0/Classica", "Orchestra Demo", "Concerto per strada", new String[]{"Preludio", "Andante", "Scherzo",
                "Finale"}, new int[]{342, 421, 268, 389});
        add("/storage/usb0", "Band Demo", "", new String[]{"Sigla iniziale"}, new int[]{42});
        queue = folderTracks("/storage/usb0/Viaggio/Estate");
        qIndex = 1;
    }

    private void add(String folder, String artist, String album, String[] names, int[] secs) {
        for (int i = 0; i < names.length; i++) {
            MediaClient.Track t = new MediaClient.Track();
            t.id = library.size() + 1;
            t.name = names[i];
            t.artist = artist;
            t.album = album;
            t.duration = secs[i] * 1000L;
            t.path = folder + "/" + String.format(java.util.Locale.ROOT, "%02d", i + 1) + " " + names[i] + ".mp3";
            t.playerType = 2;
            library.add(t);
        }
    }

    private List<MediaClient.Track> folderTracks(String folder) {
        List<MediaClient.Track> r = new ArrayList<>();
        for (MediaClient.Track t : library) if (t.folder().equals(folder)) r.add(t);
        return r;
    }

    public void setVehicleListener(VehicleClient.Listener l) {
        vl = l;
    }

    public void setMediaListener(MediaClient.Listener l) {
        ml = l;
    }

    public void start() {
        if (running) return;
        running = true;
        main.post(tick);
    }

    public void stop() {
        running = false;
        main.removeCallbacks(tick);
    }

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            if (playing && source == MediaClient.SRC_USB && !queue.isEmpty()) {
                pos += 1000;
                if (pos >= queue.get(qIndex).duration) next(true);
            }
            step();
            deliver();
            main.postDelayed(this, 1000);
        }
    };

    private void deliver() {
        VehicleClient.State st = vehicle();
        last = st;
        if (vl != null) vl.onVehicleState(st);
        if (ml != null) ml.onMediaState(media());
    }

    private void soon() {
        main.removeCallbacks(deliverNow);
        main.postDelayed(deliverNow, 120);
    }

    private final Runnable deliverNow = this::deliver;

    // ---- scenari (24/11/2026) ------------------------------------------------------------------

    /** un secondo di demo: velocità, potenza della batteria, carica */
    private void step() {
        long now = android.os.SystemClock.elapsedRealtime();
        if (scenario == SC_DRIVE) {
            gear = 4;
            if (now >= stepUntil) {
                driveStep = (driveStep + 1) % DRIVE.length;
                stepUntil = now + DRIVE[driveStep][1] * 1000L;
            }
            float target = DRIVE[driveStep][0];
            float before = speed;
            // accelera fino a 5 km/h al secondo, frena fino a 7; un po' di ondeggiamento a velocità costante
            float d = target - speed;
            speed = d > 0 ? Math.min(target, speed + 5f) : Math.max(target, speed - 7f);
            if (speed > 5f && Math.abs(d) < 1f) speed = Math.max(0f, speed + (float) (Math.random() * 2 - 1));
            float v = speed / 3.6f, a = (speed - before) / 3.6f;              // m/s e m/s²
            float kw = 0.35f + (ac == 1 ? 0.9f : 0f) + 0.02f * speed + 0.0000105f * speed * speed * speed + 1.7f * a * v;
            if (kw < -40f) kw = -40f;                                         // recupero in frenata
            setPower(kw);
            soc = Math.max(5f, soc - kw / 3600f / ChargeHistory.USABLE_KWH * 100f);
        } else {
            speed = 0f;
            gear = 1;
            if (charging) {
                chargeKwNow = dcCharge ? dcCurve(soc) : 7.2f - (float) (Math.random() * 0.2);
                soc += chargeKwNow * chargeSpeedup() / 3600f / ChargeHistory.USABLE_KWH * 100f;
                setPower(-chargeKwNow * 1.02f);                                // in carica la corrente entra
                if (soc >= chargeLimit()) {                                    // arrivata al limite: finisce
                    soc = chargeLimit();
                    charging = false;
                    chargeKwNow = 0f;
                }
            } else {
                setPower(0.35f + (float) (Math.random() * 0.05));               // accessori a auto ferma
            }
        }
        range = Math.round(soc * 4.45f);
    }

    /** potenza della ricarica rapida: sale fino a 135 kW verso il 40 %, poi cala (curva tipica della MG4) */
    private static float dcCurve(float soc) {
        float kw = soc < 40f ? 95f + soc : 135f - (soc - 40f) * 2.4f;
        return Math.max(30f, kw + (float) (Math.random() * 2 - 1));
    }

    private float chargeLimit() {
        return 40 + chargeLimitCode * 10;
    }

    /** tensione e corrente del pacco per una potenza (kW, positiva in scarica), come le legge EnergyMonitor */
    private void setPower(float kw) {
        packV = 360f + soc * 0.4f;
        packA = kw * 1000f / packV;
    }

    public int scenario() {
        return scenario;
    }

    /** scelta dal pannello */
    public void setScenario(int sc) {
        scenario = sc;
        charging = false;
        dcCharge = false;
        chargeKwNow = 0f;
        if (sc == SC_DRIVE) {
            driveStep = 0;
            stepUntil = 0;
        } else if (sc == SC_HOME_AC || sc == SC_DC) {
            // si parte abbastanza sotto il limite da vedere la carica salire
            if (soc > chargeLimit() - (sc == SC_DC ? 40 : 12)) soc = sc == SC_DC ? 22f : chargeLimit() - 12;
            charging = true;
            dcCharge = sc == SC_DC;
        }
        Diag.put("demo.scenario", String.valueOf(sc));
        soon();
    }

    /** posizione dell'auto (la ricarica rapida è alla colonnina, il resto a casa) */
    public double[] position() {
        return dcCharge || scenario == SC_DC ? DC_POS.clone() : HOME_POS.clone();
    }

    /** stato per VehicleClient.last(): l'ultimo consegnato */
    public VehicleClient.State state() {
        VehicleClient.State s = last;
        return s != null ? s : vehicle();
    }

    public float speed() {
        return speed;
    }

    public int gear() {
        return gear;
    }

    public int doorLock() {
        return lock;
    }

    /** serratura delle portiere: come setDoorLock dell'auto (1 chiudi, 2 apri) */
    public void setDoorLock(int cmd) {
        lock = cmd == DoorLock.CMD_LOCK ? DoorLock.LOCK_CLOSED : DoorLock.LOCK_OPEN;
        soon();
    }

    /** «Riempi lo storico»: un mese di ricariche finte (casa, fuori casa, rapide, a pagamento e gratis) */
    public void fillHistory() {
        ChargeHistory.demoFill(HOME_POS, DC_POS, DC_OPERATOR);
    }

    // ---- stato finto ---------------------------------------------------------------------------

    private VehicleClient.State vehicle() {
        VehicleClient.State s = new VehicleClient.State();
        s.connected = true;
        s.soc = soc;
        s.rangeKm = range;
        s.chargingStatus = charging ? (dcCharge ? 10 : 1) : 0;
        s.chargeKw = charging ? chargeKwNow : 0;
        s.predictMinutes = charging ? Math.max(1, Math.round((chargeLimit() - soc) / 100f * ChargeHistory.USABLE_KWH
                / Math.max(1f, chargeKwNow) * 60f)) : -1;
        s.batteryV = packV;
        s.batteryA = packA;
        s.gear = gear;
        s.ignition = 1;
        s.chargeLimitCode = chargeLimitCode;
        s.chargeLimit = 40 + chargeLimitCode * 10;
        s.currentLimit = currentLimit;
        s.chargeControl = charging ? 1 : 2;
        s.chargeLock = chargeLock;
        s.bmsAvailable = true;
        s.distUnit = 0;
        s.loopMode = loop;
        s.acTemp = acTemp;
        s.hvacPower = 1;
        s.acOn = ac;
        s.autoOn = auto;
        s.defrostOn = 0;
        s.seatLeft = seatL;
        s.seatRight = seatR;
        s.wheelHeat = wheel;
        s.tireBar = new float[]{2.5f, 2.5f, 2.4f, 2.5f};
        s.insideTemp = 21.5f;
        s.rearFog = rearFog;
        s.frontFog = frontFog;
        s.lka = lka;
        s.opd = opd;
        s.pedal = pedal;
        s.fanLevel = fan;
        s.outsideTemp = 12f;
        return s;
    }

    private MediaClient.State media() {
        MediaClient.State s = new MediaClient.State();
        s.sources.add(MediaClient.SRC_RADIO);
        s.sources.add(MediaClient.SRC_USB);
        s.sources.add(MediaClient.SRC_BT);
        s.sources.add(MediaClient.SRC_ONLINE);
        s.source = source;
        s.playing = playing;
        s.favorites.addAll(stations);
        s.stations.addAll(stations);
        if (source == MediaClient.SRC_RADIO) {
            s.radioBand = MediaClient.BAND_FM;
            s.radioFreq = String.format(java.util.Locale.ITALY, "%.1f", station.khz / 1000f);
            s.radioUnit = "MHz";
            s.stationKey = station.key;
            s.title = station.name;
            s.subtitle = "La radio della demo";
        } else if (source == MediaClient.SRC_USB && !queue.isEmpty()) {
            MediaClient.Track t = queue.get(qIndex);
            s.title = t.title();
            s.subtitle = t.album.isEmpty() ? t.artist : t.artist + " · " + t.album;
            s.durationMs = t.duration;
            s.positionMs = pos;
            s.usbPath = t.path;
            s.usbMode = usbMode;
        } else {
            s.title = "Nessun brano";
            s.subtitle = "Sorgente non disponibile nella demo";
        }
        return s;
    }

    // ---- comandi dalla home --------------------------------------------------------------------

    public List<MediaClient.Track> usbLibrary() {
        return new ArrayList<>(library);
    }

    public void playUsb(List<MediaClient.Track> list, int index) {
        if (list.isEmpty()) return;
        queue = new ArrayList<>(list);
        qIndex = Math.max(0, Math.min(index, queue.size() - 1));
        pos = 0;
        playing = true;
        source = MediaClient.SRC_USB;
        soon();
    }

    public void seekUsb(long ms) {
        pos = Math.max(0, ms);
        soon();
    }

    public void setUsbMode(int mode) {
        usbMode = mode;
        soon();
    }

    private void next(boolean forward) {
        if (queue.isEmpty()) return;
        if (usbMode == 1 && forward) { pos = 0; return; }
        if (usbMode == 3) qIndex = (int) (Math.random() * queue.size());
        else qIndex = (qIndex + (forward ? 1 : queue.size() - 1)) % queue.size();
        pos = 0;
    }

    /** Comandi dell'auto. */
    public void vehicle(String what, int value) {
        switch (what) {
            case "temp": acTemp = Math.max(17, Math.min(33, value)); break;
            case "fan": fan = Math.max(0, Math.min(11, value)); break;
            case "ac": ac = ac == 1 ? 0 : 1; break;
            case "auto": auto = auto == 1 ? 0 : 1; break;
            case "recirc": loop = (loop + 1) % 3; break;
            case "seatL": seatL = (seatL + 1) % 4; break;
            case "seatR": seatR = (seatR + 1) % 4; break;
            case "wheel": wheel = wheel == 1 ? 0 : 1; break;
            case "rearFog": rearFog = rearFog == 1 ? 0 : 1; break;
            case "lka": lka = lka == 1 ? 0 : 1; break;
            case "opd": opd = opd == 1 ? 0 : 1; break;
            case "pedal": pedal = pedal == 1 ? 0 : pedal == 0 ? 2 : 1; break;   // Comfort (1) → Medium (0) → Sport (2)
            case "limit": chargeLimitCode = value; break;
            case "current": currentLimit = value; break;
            case "charge":
                charging = value == 1;
                dcCharge = false;
                if (charging) scenario = SC_HOME_AC;
                break;
            case "unlock": chargeLock = 2; break;
            default: break;
        }
        soon();
    }

    /** Comandi media. */
    public void media(String what, int value) {
        switch (what) {
            case "source": source = value; break;
            case "cycle": {
                int[] order = {MediaClient.SRC_RADIO, MediaClient.SRC_USB, MediaClient.SRC_BT, MediaClient.SRC_ONLINE};
                int i = 0;
                for (int k = 0; k < order.length; k++) if (order[k] == source) i = k;
                source = order[(i + (value >= 0 ? 1 : order.length - 1)) % order.length];
                break;
            }
            case "playpause": playing = !playing; break;
            case "next":
            case "prev":
                if (source == MediaClient.SRC_RADIO) {
                    int i = stations.indexOf(station);
                    station = stations.get((i + (what.equals("next") ? 1 : stations.size() - 1)) % stations.size());
                } else if (what.equals("prev") && pos > 3000) pos = 0;
                else next(what.equals("next"));
                break;
            default: break;
        }
        soon();
    }

    public void tune(MediaClient.Station st) {
        for (MediaClient.Station s : stations) if (s.key.equals(st.key)) station = s;
        source = MediaClient.SRC_RADIO;
        playing = true;
        soon();
    }
}

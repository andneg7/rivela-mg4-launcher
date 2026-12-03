package com.mg4.launcher.svc;

import android.content.Context;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.RemoteException;
import android.os.SystemClock;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Servizio veicolo SAIC ({@code com.saicmotor.service.vehicle}), riscritto da capo il 20/11/2026.
 * <p>Il servizio è un «hub»: gli si chiede per nome il servizio che serve (ricarica, clima, impostazioni, condizioni,
 * comandi) e si parla con quello. I codici delle chiamate vengono da vehiclesettingservice_eh32_eu_P e dalle app MG
 * originali (Clima, Impostazioni veicolo, Gestione ricarica, SystemUI), raccolti qui sotto per servizio.
 * <p><b>Letture.</b> Ogni 2 s con il launcher a schermo; con il launcher nascosto si fermano, oppure continuano ogni
 * 10 s se ABRP è acceso (così ABRP non riceve dati vecchi). Ogni giro produce uno {@link State} nuovo.
 * <p><b>Comandi.</b> Vanno sulla stessa coda delle letture e dopo ognuno si rilegge. Subito dopo un tocco l'auto
 * risponde ancora col valore vecchio: per {@value #HOLD_MS} ms si mostra quello previsto ({@link #held}).
 * <p>Le proprietà che il servizio SAIC non dà (gomme, ricarica programmata, velocità, validità della temperatura
 * esterna) arrivano dal CarService tramite {@link CarProps}.
 */
public final class VehicleClient {

    // ================================================================== servizi e codici

    private static final String HUB_PKG = "com.saicmotor.service.vehicle";
    private static final String HUB_ACTION = "com.saicmotor.service.vehicle.VehicleService";
    private static final String HUB_IFACE = "com.saicmotor.sdk.vehiclesettings.IHubService";
    /** IHubService.getService(nome) */
    private static final int HUB_GET = 1;

    /** nomi dei servizi da chiedere all'hub */
    private static final String CHARGING = "vehiclecharging", AIR = "aircondition", SETTING = "vehiclesetting",
            CONDITION = "vehiclecondition", CONTROL = "vehiclecontrol";

    /** IVehicleChargingService: batteria, ricarica, V2L, consumi */
    private static final class Chg {
        static final String IFACE = "com.saicmotor.sdk.vehiclesettings.IVehicleChargingService";
        static final int SOC = 3, RANGE = 4, PREDICT_MIN = 5, AMPS = 7, STATUS = 9;
        /** corrente AC: 1..4 = 6 A, 8 A, 16 A, Max (0 non disponibile) */
        static final int CURRENT_LIMIT = 11, SET_CURRENT_LIMIT = 12;
        /** limite di ricarica: codice 1..7 = 40..100 % */
        static final int LIMIT = 13, SET_LIMIT = 14;
        /** blocco della presa (setChargingLockSwitch): 1 bloccata, 2 sbloccata, 0 non letta */
        static final int LOCK = 15, SET_LOCK = 16;
        /** avvia/ferma: 1 avvia, 2 ferma, 3 in preparazione */
        static final int CONTROL = 17, SET_CONTROL = 18;
        static final int SOC_VALID = 29, RANGE_VALID = 30;
        /** V2L: minuti rimasti, limite (codice 0..7 = 10..80 %), avvia/ferma, stato */
        static final int DISCHARGE_MIN = 41, DISCHARGE_LIMIT = 43, SET_DISCHARGE_LIMIT = 44,
                DISCHARGE_CONTROL = 46, SET_DISCHARGE_CONTROL = 47, DISCHARGE_STATUS = 48;
        static final int VOLTS = 64;
        /** consumi dell'auto (come Impostazioni veicolo › Consumi): clima e accessori e totale, dalla ricarica e dall'accensione */
        static final int ACC_CHARGE = 73, ACC_START = 74, TOT_CHARGE = 75, TOT_START = 76;
        /** unità del quadro: 0 km, 1 miglia */
        static final int DIST_UNIT = 82;
    }

    /** IAirConditionService: come l'app Clima originale, i tasti si «premono» con il valore 1 */
    private static final class Air {
        static final String IFACE = "com.saicmotor.sdk.vehiclesettings.IAirConditionService";
        static final int POWER_ON = 5, POWER_OFF = 6, PRESS_AUTO = 7, PRESS_AC = 8, PRESS_LOOP = 9, PRESS_ECON = 13;
        /** direzione dell'aria: codice 0..6 */
        static final int SET_BLOWER = 14;
        static final int SET_FAN = 15;
        /** riscaldamento dei sedili: premi (giro 0 → 3 → 2 → 1 → 0) e spegni; volante: premi */
        static final int PRESS_DRV_SEAT = 33, DRV_SEAT_OFF = 35, PRESS_PSG_SEAT = 37, PSG_SEAT_OFF = 39, PRESS_WHEEL = 52;
        static final int SET_DRV_TEMP = 41;
        static final int FRONT_DEFROST_ON = 48, FRONT_DEFROST_OFF = 49, REAR_DEFROST_ON = 50, REAR_DEFROST_OFF = 51;
        static final int POWER = 53, AUTO = 54, AC = 55;
        /** ricircolo: 0 interno, 1 aria esterna, 2 automatico, -1 non supportato */
        static final int LOOP = 56;
        static final int ECON = 57, BLOWER = 58, FAN = 59, FAN_MAX = 60, FAN_MIN = 61;
        /** sedili 0..3 (4 non disponibile), volante 0 spento / 3 acceso */
        static final int DRV_SEAT = 77, PSG_SEAT = 79, WHEEL = 94;
        static final int DRV_TEMP = 81;
        /** temperatura esterna (decimale; -10000 non disponibile) */
        static final int OUT_TEMP = 88;
        static final int FRONT_DEFROST = 92, REAR_DEFROST = 93;
    }

    /** IVehicleSettingService: le voci delle Impostazioni veicolo (fendinebbia come la barra di stato originale) */
    private static final class Opt {
        static final String IFACE = "com.saicmotor.sdk.vehiclesettings.IVehicleSettingService";
        /** volume dell'aria in AUTO: 2 basso, 1 medio, 0 alto */
        static final int AUTO_AIR = 3, SET_AUTO_AIR = 4;
        /** assistente di guida: 1 ACC, 2 TJA, 4 spento */
        static final int ACC_TJA = 81, SET_ACC_TJA = 82;
        /** mantenimento corsia: 0 non disponibile, 1 spento, 2 LDW, 3 LDP, 4 LKA, 5 ELK */
        static final int LKA = 83, SET_LKA = 84, LKA_FAILURE = 91, LAST_LKA = 147;
        /** pedale del freno: 1 Comfort, 0 Medium, 2 Sport */
        static final int PEDAL = 135, SET_PEDAL = 136;
        /** One Pedal Drive: 1 acceso; blocco: 1 in carica, 2 sistema, 3 condizioni */
        static final int OPD = 163, SET_OPD = 164, OPD_INHIBIT = 165;
        /** AUTO HOLD: si legge 0 spento, 1 e 2 acceso; si scrive 1 accendi, 2 spegni */
        static final int AUTOHOLD = 174, SET_AUTOHOLD = 175;
        static final int REAR_FOG = 178, SET_REAR_FOG = 179, FRONT_FOG = 187, SET_FRONT_FOG = 188;
    }

    /** IVehicleConditionService: stato e configurazione dell'auto */
    private static final class Cond {
        static final String IFACE = "com.saicmotor.sdk.vehiclesettings.IVehicleConditionService";
        /** accensione: 2 = avviata (RUN) */
        static final int IGNITION = 4;
        /** marcia: 1 P, 3 N */
        static final int GEAR = 5;
        /** 1 = assistenza corsia assente (-1 vale come presente, come l'originale) */
        static final int LDWS_CONFIG = 31;
        /** 0 = One Pedal presente (-1 vale come assente) */
        static final int ONE_PEDAL_CONFIG = 41;
        /** 0 = fendinebbia anteriori presenti */
        static final int FRONT_FOG_CONFIG = 45;
        /** 1 = batteria (BMS) pronta a ricevere comandi */
        static final int BMS_READY = 56;
        /** funzione dei tasti del volante: 0 normale, 1 menu del quadro */
        static final int SWC = 73;
        /*
         * 25/11/2026: i codici 66–69 (tagliando) rispondono valori di partenza (10000 km fissi), non l'avviso del quadro:
         * lettura tolta su richiesta dell'utente. Il 70 (resetCarMileageInfo) AZZERA l'avviso: MAI chiamarlo.
         * Tabella completa in docs/codici-tagliando.md.
         */
    }

    /** IVehicleControlService: serratura ed ESC */
    private static final class Ctl {
        static final String IFACE = "com.saicmotor.sdk.vehiclesettings.IVehicleControlService";
        /** chiusura centralizzata: si legge (2 chiusa, 0 aperta) e si comanda con setDoorLock */
        static final int DOOR_LOCK = 3, SET_DOOR_LOCK = 4;
        static final int ESP = 19, PRESS_ESP = 20;
    }

    // ================================================================== valori pubblici

    public static final int CTRL_START = 1, CTRL_STOP = 2, CTRL_PREPARING = 3;
    /** correnti di ricarica AC ammesse dall'auto (codici 1..4) */
    public static final String[] CURRENT_LABELS = {"6 A", "8 A", "16 A", "Max"};
    /** ventola: 0 spenta, 1..11 (letti dall'auto), 15 automatica */
    public static final int FAN_OFF = 0, FAN_AUTO = 15;
    /** temperatura del clima: 17 = LO, 33 = HI */
    public static final int TEMP_MIN = 17, TEMP_MAX = 33;
    /** volume dell'aria in AUTO */
    public static final int AUTO_AIR_LOW = 2, AUTO_AIR_MID = 1, AUTO_AIR_HIGH = 0;

    /** quanto a lungo un valore appena comandato prevale sulle letture (che arrivano in ritardo) */
    private static final long HOLD_MS = 4000;
    private static final long FG_MS = 2000, BG_MS = 10_000;

    /** fotografia dello stato del veicolo, una per giro di letture */
    public static final class State {
        /** servizio dell'auto raggiunto: senza, tutti i valori restano «non letti» (-1) */
        public boolean connected;
        // ---- batteria e ricarica: stato SAIC (codici, vedi ChargeText), minuti alla fine, potenza
        public int chargingStatus = -1, predictMinutes = -1;
        public float chargeKw = 0;
        /** potenza che ENTRA nella batteria (kW, 0 se esce): corrente negativa, come in ricarica da cavo */
        public float chargeInKw = 0;
        /** percentuale e autonomia in km */
        public float soc = -1;
        public int rangeKm = -1;
        /** corrente (con segno) e tensione del pacco */
        public float batteryA = Float.NaN, batteryV = Float.NaN;
        /** limite in % e codice 1..7 */
        public int chargeLimit = -1, chargeLimitCode = -1;
        /** corrente AC 1..4 (6 A, 8 A, 16 A, Max), 0 non disponibile */
        public int currentLimit = -1;
        /** 1 in carica, 2 fermo, 3 in preparazione; lo stesso per il V2L */
        public int chargeControl = -1, dischargeControl = -1;
        /** limite di scarica V2L in %, minuti di scarica, stato della scarica */
        public int dischargeLimit = -1, dischargeMinutes = -1, dischargeStatus = -1;
        public boolean bmsAvailable;
        /** unità del quadro: 0 km, 1 miglia */
        public int distUnit = -1;
        /** presa di ricarica: 1 bloccata, 2 sbloccata, 0/-1 non letta */
        public int chargeLock = -1;
        /** consumi dell'auto: clima e accessori / totale, dall'ultima ricarica e dall'accensione (NaN se non letti) */
        public float accCharge = Float.NaN, totCharge = Float.NaN, accStart = Float.NaN, totStart = Float.NaN;
        // ---- marcia e accensione
        /** 1 = P, 3 = N; -1 non letta */
        public int gear = -1;
        /** 2 = avviata; -1 non letta */
        public int ignition = -1;
        // ---- clima
        /** °C, 17 = LO, 33 = HI */
        public int acTemp = -1;
        public int hvacPower = -1;
        /** 1 acceso, 0 spento, -1 sconosciuto */
        public int acOn = -1, autoOn = -1, defrostOn = -1, econOn = -1, rearDefrostOn = -1;
        /** direzione dell'aria 0..6 (0 viso, 1 viso+piedi, 2 piedi, 3 vetro+piedi, 4 vetro, 5 tutte, 6 vetro+viso), 7 automatica */
        public int blowerMode = -1;
        /** ricircolo: 0 interno, 1 esterno, 2 auto, -1 non supportato */
        public int loopMode = -1;
        /** volume dell'aria in AUTO (0 alto, 1 medio, 2 basso), letto solo col clima in AUTO */
        public int autoAir = -1;
        /** ventola: 0 spenta, 1..max, 15 automatica */
        public int fanLevel = -1;
        public int fanMin = 1, fanMax = 11;
        /** sedili 0..3 e volante (1 acceso, 0 spento); -1 non disponibile */
        public int seatLeft = -1, seatRight = -1, wheelHeat = -1;
        public float outsideTemp = -10000f;
        public float insideTemp = Float.NaN;
        /** gomme in bar: anteriore sinistra, anteriore destra, posteriore sinistra, posteriore destra */
        public float[] tireBar = {Float.NaN, Float.NaN, Float.NaN, Float.NaN};
        /** temperatura delle gomme in °C (media di circa 1 minuto, stesso ordine di tireBar); NaN se non nota */
        public float[] tireTemp = {Float.NaN, Float.NaN, Float.NaN, Float.NaN};
        // ---- luci e assistenza alla guida
        /** 1 acceso, 0 spento, -1 non disponibile */
        public int rearFog = -1, frontFog = -1;
        public boolean hasFrontFog;
        /** mantenimento corsia acceso/spento e modo grezzo dell'auto */
        public int lka = -1, lkaMode = -1;
        /** assistente di guida: 1 ACC, 2 TJA, 4 spento; -1 non disponibile */
        public int accTja = -1;
        /** pedale del freno: 1 Comfort, 0 Medium, 2 Sport; -1 non disponibile */
        public int pedal = -1;
        /** One Pedal Drive (1 acceso, 0 spento, -1 non disponibile) e motivo del blocco (0 nessuno) */
        public int opd = -1;
        public int opdInhibit;
    }

    public interface Listener {
        void onVehicleState(State s);
    }

    // ================================================================== stato interno

    /** istanza dell'app (pannello a tendina, assistente, ABRP…) */
    public static volatile VehicleClient instance;
    /** funzione dei tasti del volante letta per ultima (MIN_VALUE = mai letta) */
    public static volatile int swcFunction = Integer.MIN_VALUE;
    private static volatile CarProps sharedProps;

    private final Context app;
    private final ServiceLink hub;
    private final Map<String, IBinder> services = new HashMap<>();
    private final HandlerThread thread = new HandlerThread("mg4-vehicle");
    private final Handler ui = new Handler(Looper.getMainLooper());
    private Handler worker;
    private volatile Demo demo;
    private Listener listener;
    private volatile State last = new State();
    private volatile boolean running, background;

    /** comandi del clima in attesa di partire e valori da mostrare nel frattempo */
    private volatile int sendTemp = -1, sendFan = -1;
    private volatile int shownTemp = -1, shownFan = -1;
    private volatile long tempShownUntil, fanShownUntil;
    private int fanMin = 1, fanMax = 11;
    private boolean fanRangeKnown;
    /** configurazioni lette una volta sola */
    private int distUnit = -1, frontFogConfig = Integer.MIN_VALUE;
    private int ldwsConfig = Integer.MIN_VALUE, onePedalConfig = Integer.MIN_VALUE;
    private final ArrayDeque<String> swcChanges = new ArrayDeque<>();
    /** valori previsti dopo un tocco: codice di lettura → {valore, scadenza} */
    private final Map<Integer, long[]> predictions = new HashMap<>();
    /** livello del sedile cercato da {@link #stepSeat} (un tocco più recente lo sostituisce) */
    private volatile int seatGoalLeft = -1, seatGoalRight = -1;

    public VehicleClient(Context c) {
        app = c.getApplicationContext();
        instance = this;
        hub = new ServiceLink(c, "veicolo", ServiceLink.byAction(HUB_PKG, HUB_ACTION));
        hub.setOnConnected(() -> {
            forgetAll();
            if (worker != null) worker.post(this::poll);
        });
    }

    /** emulatore: i comandi vanno alla demo */
    public void setDemo(Demo d) {
        demo = d;
    }

    public void setListener(Listener l) {
        listener = l;
    }

    public State last() {
        Demo d = demo;
        if (d != null) return d.state();   // emulatore: lo stato finto (24/11/2026, scenari della demo)
        return last;
    }

    /** la demo dell'emulatore, null sull'auto vera */
    public Demo demo() {
        return demo;
    }

    // ================================================================== giro delle letture

    public void start() {
        if (running) return;
        running = true;
        if (worker == null) {
            thread.start();
            worker = new Handler(thread.getLooper());
        }
        hub.start();
        worker.post(tick);
    }

    public void stop() {
        if (worker != null) worker.removeCallbacksAndMessages(LOOP_TOKEN);   // pressioni del ricircolo in attesa
        loopFixing = false;
        pause(false);
        hub.stop();
    }

    /** launcher nascosto: letture ferme, oppure ogni 10 s se ABRP è acceso (resta collegato ai servizi) */
    public void pause() {
        pause(true);
    }

    private void pause(boolean keepForAbrp) {
        running = false;
        if (worker == null) return;
        worker.removeCallbacks(tick);
        if (keepForAbrp && Abrp.running()) {
            background = true;
            Diag.put("veicolo.letture", "in secondo piano ogni 10 s (ABRP acceso, launcher non visibile)");
            worker.postDelayed(tick, BG_MS);
        } else if (background) {
            background = false;
            Diag.put("veicolo.letture", "ferme (launcher non visibile)");
        }
    }

    public void resume() {
        if (worker == null || running) return;
        running = true;
        if (background) Diag.put("veicolo.letture", "a schermo ogni 2 s");
        background = false;
        worker.removeCallbacks(tick);
        worker.post(tick);
    }

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!running && background && !Abrp.running()) {
                background = false;
                Diag.put("veicolo.letture", "ferme (ABRP spento, launcher non visibile)");
                return;
            }
            if (!running && !background) return;
            poll();
            // pausa e ripresa possono arrivare durante poll(): una sola copia in coda
            if (running || background) {
                worker.removeCallbacks(this);
                worker.postDelayed(this, running ? FG_MS : BG_MS);
            }
        }
    };

    /** il servizio con quel nome, chiesto all'hub e tenuto finché è vivo; null se l'hub non è collegato */
    private IBinder service(String name) throws RemoteException {
        synchronized (services) {
            IBinder known = services.get(name);
            if (known != null && known.isBinderAlive()) return known;
        }
        IBinder h = hub.binder();
        if (h == null) return null;
        IBinder fresh = Rpc.callBinder(h, HUB_IFACE, HUB_GET, p -> p.writeString(name));
        synchronized (services) {
            services.put(name, fresh);
        }
        return fresh;
    }

    private void forget(String... names) {
        synchronized (services) {
            for (String n : names) services.remove(n);
        }
    }

    private void forgetAll() {
        synchronized (services) {
            services.clear();
        }
    }

    /** limite di ricarica dal codice del servizio: 1 = 40 % … 5 = 80 % (salute della batteria) … 7 = 100 % */
    static int limitPercent(int code) {
        return code >= 1 && code <= 7 ? (code + 3) * 10 : -1;
    }

    /** un giro di letture: ricarica, clima e auto dal servizio (se collegato), poi le proprietà; lo stato va alla UI */
    private void poll() {
        State s = new State();
        boolean linked = hub.isConnected();
        s.connected = linked;
        if (linked) {
            readCharging(s);
            readAir(s);
            readCar(s);
        }
        readCarProps(s);
        last = s;
        ui.post(() -> deliver(s));
    }

    private void deliver(State s) {
        Listener l = listener;
        if (l != null) l.onVehicleState(s);
    }

    private void readCharging(State s) {
        try {
            IBinder c = service(CHARGING);
            if (c == null) return;
            long now = SystemClock.uptimeMillis();
            s.soc = Rpc.callFloat(c, Chg.IFACE, Chg.SOC);
            s.rangeKm = Rpc.callInt(c, Chg.IFACE, Chg.RANGE);
            s.chargingStatus = Rpc.callInt(c, Chg.IFACE, Chg.STATUS);
            int minutes = Rpc.callInt(c, Chg.IFACE, Chg.PREDICT_MIN);
            s.predictMinutes = minutes >= 1023 ? -1 : minutes;   // 1023 (0x3FF) = non disponibile, non 17 h
            int limitCode = Rpc.callInt(c, Chg.IFACE, Chg.LIMIT);
            s.chargeLimit = limitPercent(limitCode);
            s.chargeLimitCode = limitCode >= 1 && limitCode <= 7 ? limitCode : -1;
            s.dischargeStatus = Rpc.callInt(c, Chg.IFACE, Chg.DISCHARGE_STATUS);
            float amps = Rpc.callFloat(c, Chg.IFACE, Chg.AMPS), volts = Rpc.callFloat(c, Chg.IFACE, Chg.VOLTS);
            s.batteryA = amps;
            s.batteryV = volts;
            s.chargeKw = Math.abs(amps * volts) / 1000f;
            s.chargeInKw = Math.max(0f, -amps * volts) / 1000f;   // 03/12: in ricarica la corrente è negativa, in scarica positiva
            readChargeCommands(c, s, now);
            try {
                s.accCharge = Rpc.callFloat(c, Chg.IFACE, Chg.ACC_CHARGE);
                s.totCharge = Rpc.callFloat(c, Chg.IFACE, Chg.TOT_CHARGE);
                s.accStart = Rpc.callFloat(c, Chg.IFACE, Chg.ACC_START);
                s.totStart = Rpc.callFloat(c, Chg.IFACE, Chg.TOT_START);
                Diag.put("consumi.auto", "dalla ricarica: clima e accessori " + s.accCharge + " / totale " + s.totCharge
                        + " · dall'accensione: " + s.accStart + " / " + s.totStart);
            } catch (Exception e) {
                Diag.put("consumi.auto", "non letti: " + e);
            }
            // le due letture «valido» restano nello stesso ordine di prima
            boolean socValid = Rpc.callBool(c, Chg.IFACE, Chg.SOC_VALID);
            Diag.put("veicolo.soc", s.soc + " (valido " + socValid + ")");
            boolean rangeValid = Rpc.callBool(c, Chg.IFACE, Chg.RANGE_VALID);
            Diag.put("veicolo.autonomia", s.rangeKm + " (valido " + rangeValid + ")");
            // ricarica e V2L nel log
            Diag.put("veicolo.statoRicarica", s.chargingStatus);
            Diag.put("veicolo.statoScarica(V2L)", s.dischargeStatus);
            Diag.put("veicolo.limiteRicarica", "codice " + limitCode + " = " + s.chargeLimit + "%");
            Diag.put("veicolo.minutiRicarica", s.predictMinutes);
            Diag.putQuiet("veicolo.correnteA/tensioneV", amps + " / " + volts);
        } catch (Exception e) {
            Diag.error("ricarica", e.toString());
            forget(CHARGING);
        }
    }

    /** comandi della Gestione ricarica (corrente, limite, avvia/ferma, V2L, presa): un errore qui non ferma il resto */
    private void readChargeCommands(IBinder c, State s, long now) {
        try {
            int current = Rpc.callInt(c, Chg.IFACE, Chg.CURRENT_LIMIT);
            s.currentLimit = held(Chg.CURRENT_LIMIT, current >= 0 && current <= 4 ? current : -1, now);
            int limit = held(Chg.LIMIT, s.chargeLimitCode, now);
            if (limit >= 1 && limit != s.chargeLimitCode) {
                s.chargeLimitCode = limit;
                s.chargeLimit = limitPercent(limit);
            }
            s.chargeControl = held(Chg.CONTROL, Rpc.callInt(c, Chg.IFACE, Chg.CONTROL), now);
            s.dischargeControl = held(Chg.DISCHARGE_CONTROL, Rpc.callInt(c, Chg.IFACE, Chg.DISCHARGE_CONTROL), now);
            int v2lCode = held(Chg.DISCHARGE_LIMIT, Rpc.callInt(c, Chg.IFACE, Chg.DISCHARGE_LIMIT), now);
            s.dischargeLimit = v2lCode >= 0 && v2lCode <= 7 ? (v2lCode + 1) * 10 : -1;
            if (isDischarging(s.chargingStatus)) s.dischargeMinutes = Rpc.callInt(c, Chg.IFACE, Chg.DISCHARGE_MIN);
            if (distUnit < 0) distUnit = Rpc.callInt(c, Chg.IFACE, Chg.DIST_UNIT);
            s.distUnit = distUnit;
            s.chargeLock = held(Chg.LOCK, Rpc.callInt(c, Chg.IFACE, Chg.LOCK), now);
            Diag.put("ricarica.comandi", "corrente " + current + " · avvia/ferma " + s.chargeControl + " · V2L " + s.dischargeControl
                    + " · limite V2L " + v2lCode + " · unità quadro " + distUnit + " · blocco presa " + s.chargeLock);
        } catch (Exception e) {
            Diag.error("ricarica.comandi", e.toString());
        }
    }

    private void readAir(State s) {
        try {
            IBinder a = service(AIR);
            if (a == null) return;
            flushClimate(a);
            if (!fanRangeKnown) {
                int low = Rpc.callInt(a, Air.IFACE, Air.FAN_MIN), high = Rpc.callInt(a, Air.IFACE, Air.FAN_MAX);
                if (low >= 1 && high > low && high < FAN_AUTO) {
                    fanMin = low;
                    fanMax = high;
                }
                fanRangeKnown = true;
                Diag.put("clima.ventolaMinMax", low + " / " + high);
            }
            long now = SystemClock.uptimeMillis();
            int temp = Rpc.callInt(a, Air.IFACE, Air.DRV_TEMP), fan = Rpc.callInt(a, Air.IFACE, Air.FAN);
            s.acTemp = now < tempShownUntil && shownTemp > 0 ? shownTemp : temp;
            s.fanLevel = now < fanShownUntil && shownFan >= 0 ? shownFan : fan;
            s.fanMin = fanMin;
            s.fanMax = fanMax;
            s.hvacPower = Rpc.callInt(a, Air.IFACE, Air.POWER);
            float outside = Rpc.callFloat(a, Air.IFACE, Air.OUT_TEMP);
            // valore segnato non valido dall'auto (come il SystemUI) o -40 di «nessun dato»: non si mostra
            int validity = outsideValidity;
            boolean hide = validity == 1 || outside <= -39.5f;
            s.outsideTemp = hide ? -10000f : outside;
            Diag.put("clima.tempEsterna", outside + (validity == Integer.MIN_VALUE ? "" : " · validità "
                    + (validity == 0 ? "ok" : validity == 1 ? "NON valida" : String.valueOf(validity))) + (hide ? " → nascosta" : ""));
            Diag.put("clima.tempGuidatore", temp + (s.acTemp != temp ? " (richiesta " + s.acTemp + ")" : ""));
            Diag.put("clima.ventola", fan + (s.fanLevel != fan ? " (richiesta " + s.fanLevel + ")" : ""));
            Diag.put("clima.accensione", s.hvacPower);
            s.acOn = held(Air.AC, Rpc.callInt(a, Air.IFACE, Air.AC), now);
            s.autoOn = held(Air.AUTO, Rpc.callInt(a, Air.IFACE, Air.AUTO), now);
            s.defrostOn = held(Air.FRONT_DEFROST, Rpc.callInt(a, Air.IFACE, Air.FRONT_DEFROST), now);
            try {
                int loop = Rpc.callInt(a, Air.IFACE, Air.LOOP);
                boolean known = loop >= 0 && loop <= 2;   // 0 interno, 1 esterno, 2 auto
                s.loopMode = held(Air.LOOP, known ? loop : -1, now);
                Diag.put("clima.ricircolo", loop + " (0 interno, 1 esterno, 2 auto, -1 non supportato)");
                keepLoop(s.hvacPower, s.autoOn, loop, now);
            } catch (Exception e) {
                Diag.error("clima.ricircolo", e.toString());
                s.loopMode = -1;
            }
            Diag.put("clima.ac/auto/sbrinamento", s.acOn + " / " + s.autoOn + " / " + s.defrostOn);
            try {
                int eco = Rpc.callInt(a, Air.IFACE, Air.ECON), rear = Rpc.callInt(a, Air.IFACE, Air.REAR_DEFROST);
                int blower = Rpc.callInt(a, Air.IFACE, Air.BLOWER);
                s.econOn = held(Air.ECON, eco == 0 || eco == 1 ? eco : -1, now);
                s.rearDefrostOn = held(Air.REAR_DEFROST, rear == 0 || rear == 1 ? rear : -1, now);
                s.blowerMode = held(Air.BLOWER, blower >= 0 && blower <= 7 ? blower : -1, now);
                Diag.put("clima.eco/lunotto/direzione", eco + " / " + rear + " / " + blower);
            } catch (Exception e) {
                Diag.error("clima.eco/lunotto/direzione", e.toString());
            }
            s.autoAir = s.autoOn == 1 ? autoAirVolume() : -1;   // per l'avviso quando cambia (anche dal clima MG)
            int left = Rpc.callInt(a, Air.IFACE, Air.DRV_SEAT), right = Rpc.callInt(a, Air.IFACE, Air.PSG_SEAT);
            int wheel = Rpc.callInt(a, Air.IFACE, Air.WHEEL);
            s.seatLeft = held(Air.DRV_SEAT, left >= 0 && left <= 3 ? left : -1, now);
            s.seatRight = held(Air.PSG_SEAT, right >= 0 && right <= 3 ? right : -1, now);
            s.wheelHeat = held(Air.WHEEL, wheel == 3 ? 1 : wheel == 0 ? 0 : -1, now);
            Diag.put("clima.sedili sx/dx · volante", left + " / " + right + " · " + wheel);
            int guessL = predicted(Air.DRV_SEAT, Integer.MIN_VALUE), guessR = predicted(Air.PSG_SEAT, Integer.MIN_VALUE);
            if (guessL != Integer.MIN_VALUE) Diag.put("clima.sedileSx", "tocco, previsto " + guessL + ", letto dall'auto " + left);
            if (guessR != Integer.MIN_VALUE) Diag.put("clima.sedileDx", "tocco, previsto " + guessR + ", letto dall'auto " + right);
        } catch (Exception e) {
            Diag.error("clima", e.toString());
            forget(AIR);
        }
    }

    private void readCar(State s) {
        try {
            if (frontFogConfig == Integer.MIN_VALUE) {
                IBinder cond = service(CONDITION);
                if (cond != null) {
                    frontFogConfig = Rpc.callInt(cond, Cond.IFACE, Cond.FRONT_FOG_CONFIG);
                    Diag.put("luci.fendinebbiaAnterioriConfig", frontFogConfig);
                }
            }
            IBinder cond = service(CONDITION);
            if (cond != null) {
                try {
                    s.gear = Rpc.callInt(cond, Cond.IFACE, Cond.GEAR);
                    s.ignition = Rpc.callInt(cond, Cond.IFACE, Cond.IGNITION);
                    Diag.put("veicolo.accensione", s.ignition + (s.ignition == 2 ? " (avviato)" : ""));
                    Diag.put("veicolo.marcia", s.gear + (s.gear == 1 ? " (P)" : s.gear == 3 ? " (N)" : ""));
                } catch (Exception e) {
                    Diag.put("veicolo.marcia", "non letta: " + e);
                }
                int bms = Rpc.callInt(cond, Cond.IFACE, Cond.BMS_READY);
                s.bmsAvailable = bms == 1;
                Diag.put("ricarica.bmsDisponibile", bms);
                noteSwc(cond);
            }
            IBinder opt = service(SETTING);
            if (opt != null) {
                long now = SystemClock.uptimeMillis();
                s.rearFog = held(Opt.REAR_FOG, Rpc.callInt(opt, Opt.IFACE, Opt.REAR_FOG), now);
                s.hasFrontFog = frontFogConfig == 0;
                if (s.hasFrontFog) s.frontFog = held(Opt.FRONT_FOG, Rpc.callInt(opt, Opt.IFACE, Opt.FRONT_FOG), now);
                Diag.put("luci.fendinebbia ant/post", s.frontFog + " / " + s.rearFog);
                readAssist(opt, s, now);
            }
        } catch (Exception e) {
            Diag.error("luci", e.toString());
            forget(SETTING, CONDITION);
        }
    }

    /** funzione dei tasti del volante: nel log i cambi con l'ora (ultimi 8) */
    private void noteSwc(IBinder cond) {
        try {
            int swc = Rpc.callInt(cond, Cond.IFACE, Cond.SWC);
            if (swc == swcFunction) return;
            swcFunction = swc;
            swcChanges.addFirst(new SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(new Date()) + " → " + swc);
            while (swcChanges.size() > 8) swcChanges.removeLast();
            Diag.put("volante.modoSwc", swc);
            Diag.put("volante.modoSwcElenco", android.text.TextUtils.join("\n", swcChanges));
        } catch (Exception e) {
            Diag.put("volante.modoSwc", "errore " + e);
        }
    }

    /** mantenimento corsia e One Pedal (configurazione letta una volta, senza configurazione niente pulsante), ACC/TJA e pedale */
    private void readAssist(IBinder opt, State s, long now) throws Exception {
        if (ldwsConfig == Integer.MIN_VALUE || onePedalConfig == Integer.MIN_VALUE) {
            IBinder cond = service(CONDITION);
            if (cond == null) return;
            int lane = Rpc.callInt(cond, Cond.IFACE, Cond.LDWS_CONFIG), pedal = Rpc.callInt(cond, Cond.IFACE, Cond.ONE_PEDAL_CONFIG);
            ldwsConfig = lane == -1 ? 4 : lane;
            onePedalConfig = pedal == -1 ? 1 : pedal;
            Diag.put("assistenza.config", "LDWS " + lane + ", One Pedal " + pedal);
        }
        if (ldwsConfig != 1) {
            int mode = Rpc.callInt(opt, Opt.IFACE, Opt.LKA);
            s.lkaMode = mode;
            s.lka = held(Opt.LKA, mode == 1 ? 0 : mode >= 2 && mode <= 5 ? 1 : -1, now);
        }
        if (onePedalConfig == 0) {
            int v = Rpc.callInt(opt, Opt.IFACE, Opt.OPD);
            s.opd = held(Opt.OPD, v == 1 || v == 0 ? v : -1, now);
            s.opdInhibit = Rpc.callInt(opt, Opt.IFACE, Opt.OPD_INHIBIT);
        }
        try {
            int assist = Rpc.callInt(opt, Opt.IFACE, Opt.ACC_TJA);
            s.accTja = held(Opt.ACC_TJA, assist == 1 || assist == 2 || assist == 4 ? assist : -1, now);
            int brake = Rpc.callInt(opt, Opt.IFACE, Opt.PEDAL);
            s.pedal = held(Opt.PEDAL, brake >= 0 && brake <= 2 ? brake : -1, now);
            Diag.put("assistenza.guida", "ACC/TJA " + assist + ", pedale " + brake);
        } catch (Exception e) {
            Diag.put("assistenza.guida", "non leggibile: " + e);
        }
        Diag.put("assistenza.stato", "LKA " + s.lka + " (modo " + s.lkaMode + "), OPD " + s.opd + " (blocco " + s.opdInhibit + ")");
    }

    // ================================================================== proprietà dal CarService

    private CarProps props;
    private long propsReadAt;
    private final float[] tires = {Float.NaN, Float.NaN, Float.NaN, Float.NaN};
    private final TyreTemp tireTemps = new TyreTemp();
    /** validità della temperatura esterna (0 valida, 1 non valida, MIN_VALUE non letta) */
    private volatile int outsideValidity = Integer.MIN_VALUE;

    /** il lettore del CarService condiviso (null finché il servizio veicolo non l'ha creato) */
    public static CarProps carProps() {
        return sharedProps;
    }

    /** gomme, validità dell'esterna e ricarica programmata: ogni 5 s */
    private void readCarProps(State s) {
        if (props == null) {
            props = new CarProps(app);
            props.connect();
            sharedProps = props;
        }
        long now = SystemClock.uptimeMillis();
        if (props.ready() && now - propsReadAt > 5000) {
            propsReadAt = now;
            int[] ids = {CarProps.TIRE_FL, CarProps.TIRE_FR, CarProps.TIRE_RL, CarProps.TIRE_RR};
            StringBuilder raw = new StringBuilder();
            for (int i = 0; i < ids.length; i++) {
                int v = props.getInt(ids[i]);
                tires[i] = CarProps.toBar(v);
                raw.append(i == 0 ? "" : " / ").append(v == Integer.MIN_VALUE ? "?" : String.valueOf(v));
            }
            Diag.put("pneumatici (grezzo AS/AD/PS/PD)", raw);
            // 24/11/2026 (utente 22:15, prova): temperature e stato delle gomme. Nel firmware R67 ci sono
            // (CarSensorManager.ID_TIRE_TEMP_* e ID_TIRE_IN_*_STATE, stessa famiglia della pressione), ma non si sa se
            // l'auto le riempie: solo lettura, solo nel log. «?» = proprietà non in elenco o non leggibile.
            Diag.put("pneumatici.temperatura (grezzo AS/AD/PS/PD)", rawList(TIRE_TEMP_IDS));
            int[] tempRaw = new int[4];
            for (int i = 0; i < 4; i++) tempRaw[i] = props.getIntQuiet(TIRE_TEMP_IDS[i]);
            float[] tempAvg = tireTemps.add(tempRaw);
            Diag.put("pneumatici.temperatura.media (°C AS/AD/PS/PD)", String.format(java.util.Locale.US, "%.1f / %.1f / %.1f / %.1f",
                    tempAvg[0], tempAvg[1], tempAvg[2], tempAvg[3]));
            Diag.put("pneumatici.stato (grezzo AS/AD/PS/PD)", rawList(TIRE_STATE_IDS));
            outsideValidity = props.getIntQuiet(CarProps.HVAC_TEMPERATURE_OUTCARV);
            readPlan();
        }
        System.arraycopy(tires, 0, s.tireBar, 0, tires.length);
        synchronized (tireTemps) { s.tireTemp = tireTemps.add(null).clone(); }
    }

    /** temperature e stato delle gomme (AS, AD, PS, PD) dal firmware R67: solo per la prova nel log */
    private static final int[] TIRE_TEMP_IDS = {0x2140155B, 0x2140155C, 0x2140155D, 0x2140155E},
            TIRE_STATE_IDS = {0x21401557, 0x21401558, 0x21401559, 0x2140155A};

    private String rawList(int[] ids) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < ids.length; i++) {
            int v = props.getIntQuiet(ids[i]);
            b.append(i == 0 ? "" : " / ").append(v == Integer.MIN_VALUE ? "?" : String.valueOf(v));
        }
        return b.toString();
    }

    /** ricarica programmata: stato (1 sì, 2 no, 3 sì fino al limite) e orari in minuti dalla mezzanotte; -1 non letti */
    public volatile int planCtrl = -1, planStart = -1, planStop = -1;

    private void readPlan() {
        int none = Integer.MIN_VALUE;
        int ctrl = props.getIntQuiet(CarProps.RESER_CTRL);
        int startH = props.getIntQuiet(CarProps.RESER_ST_HOUR), startM = props.getIntQuiet(CarProps.RESER_ST_MIN);
        int stopH = props.getIntQuiet(CarProps.RESER_SP_HOUR), stopM = props.getIntQuiet(CarProps.RESER_SP_MIN);
        planCtrl = ctrl == none ? -1 : ctrl;
        planStart = startH == none || startM == none ? -1 : startH * 60 + startM;
        planStop = stopH == none || stopM == none ? -1 : stopH * 60 + stopM;
        Diag.put("ricarica.programma", "stato " + planCtrl + " · inizio " + planStart + " · fine " + planStop);
    }

    /** ricarica programmata: 1 attiva, 2 spenta, 3 attiva e prosegue fino al limite */
    public void setPlanCtrl(int v) {
        if (worker == null || v < 1 || v > 3) return;
        planCtrl = v;
        worker.post(() -> {
            CarProps p = sharedProps;
            boolean ok = p != null && p.setInt(CarProps.RESER_CTRL, v);
            Diag.put("ricarica.programma.scrive", "stato " + v + (ok ? " ok" : " rifiutato"));
        });
    }

    /** ora di inizio o di fine (minuti dalla mezzanotte); come l'app MG, 50 ms dopo si riscrive lo stato */
    public void setPlanTime(boolean start, int minutes) {
        if (worker == null) return;
        int at = Math.floorMod(minutes, 1440);
        if (start) planStart = at;
        else planStop = at;
        worker.post(() -> {
            CarProps p = sharedProps;
            if (p == null) return;
            boolean ok = p.setInt(start ? CarProps.RESER_ST_HOUR : CarProps.RESER_SP_HOUR, at / 60)
                    & p.setInt(start ? CarProps.RESER_ST_MIN : CarProps.RESER_SP_MIN, at % 60);
            Diag.put("ricarica.programma.scrive", (start ? "inizio " : "fine ") + at / 60 + ":" + at % 60 + (ok ? " ok" : " rifiutato"));
            worker.postDelayed(() -> {
                int ctrl = p.getIntQuiet(CarProps.RESER_CTRL);
                if (ctrl != Integer.MIN_VALUE) p.setInt(CarProps.RESER_CTRL, ctrl);
            }, 50);
        });
    }

    /** velocità in km/h (NaN se non leggibile): la specifica dice m/s ma il VHAL SAIC dà già km/h */
    public static float speedKmh() {
        VehicleClient vc = instance;
        Demo d = vc == null ? null : vc.demo;
        if (d != null) return d.speed();   // emulatore: velocità della demo
        CarProps p = sharedProps;
        if (p == null) return Float.NaN;
        float v = p.getFloat(CarProps.PERF_VEHICLE_SPEED);
        return Float.isNaN(v) ? Float.NaN : Math.abs(v);
    }

    /** parcheggiata: in P (se la marcia si legge) e ferma; senza marcia basta sotto 1 km/h; senza dati no */
    public static boolean parked() {
        VehicleClient vc = instance;
        State s = vc == null ? null : vc.last();
        int gear = s == null || !s.connected ? -1 : s.gear;
        float speed = speedKmh();
        if (gear >= 0 && gear != 1) return false;
        if (!Float.isNaN(speed) && speed >= 2f) return false;
        if (gear == 1) return true;
        return !Float.isNaN(speed) && speed < 1f;
    }

    /** ferma (sotto 3 km/h, o velocità ignota): le impostazioni di guida si cambiano solo così */
    public static boolean stopped() {
        float v = speedKmh();
        return Float.isNaN(v) || v < 3f;
    }

    // ================================================================== letture e comandi singoli (da un thread di lavoro)

    private interface Call<T> {
        T on(IBinder service) throws Exception;
    }

    /**
     * Una chiamata a un servizio. Senza servizio dà {@code missing}; con un errore dimentica il servizio, scrive
     * {@code errorKey = errorPrefix + errore} nel log (se errorKey non è null) e dà {@code failed}.
     */
    private <T> T call(String name, T missing, T failed, String errorKey, String errorPrefix, Call<T> work) {
        try {
            IBinder b = service(name);
            return b == null ? missing : work.on(b);
        } catch (Exception e) {
            if (errorKey != null) Diag.put(errorKey, errorPrefix + e);
            forget(name);
            return failed;
        }
    }

    /** funzione attuale dei tasti del volante (0 normale, 1 menu del quadro), letta subito; se non riesce l'ultima nota */
    public static int swcNow() {
        VehicleClient v = instance;
        if (v == null) return swcFunction;
        try {
            IBinder cond = v.service(CONDITION);
            if (cond != null) swcFunction = Rpc.callInt(cond, Cond.IFACE, Cond.SWC);
        } catch (Throwable ignored) {
            // resta l'ultimo valore
        }
        return swcFunction;
    }

    /** ESC acceso (true), spento (false) o null se il servizio non risponde */
    public Boolean espActive() {
        try {
            IBinder b = service(CONTROL);
            if (b == null) {
                Diag.put("pannello.esc", "servizio vehiclecontrol assente");
                return null;
            }
            int v = Rpc.callInt(b, Ctl.IFACE, Ctl.ESP);
            Diag.put("pannello.esc.lettura", String.valueOf(v));
            return v == 1 ? Boolean.TRUE : v == 0 || v == 2 ? Boolean.FALSE : null;
        } catch (Exception e) {
            Diag.put("pannello.esc", "errore lettura: " + e);
            forget(CONTROL);
            return null;
        }
    }

    /** pressione dell'interruttore ESC, come il menu MG */
    public boolean pressEsp() {
        return call(CONTROL, false, false, "pannello.esc", "errore: ", b -> {
            Rpc.call(b, Ctl.IFACE, Ctl.PRESS_ESP, p -> p.writeInt(1));
            Diag.put("pannello.esc", "pressione inviata " + new Date());
            return true;
        });
    }

    /** chiusura centralizzata, valore grezzo (2 chiusa, 0 aperta; vedi DoorLock) o null */
    public Integer doorLockRaw() {
        Demo d = demo;
        if (d != null) return d.doorLock();
        return call(CONTROL, null, null, "portiere.serratura.errore", "", b -> Rpc.callInt(b, Ctl.IFACE, Ctl.DOOR_LOCK));
    }

    /** setDoorLock(value) una volta ({@link DoorLock}): null se il servizio ha risposto, altrimenti l'errore */
    public String setDoorLockRaw(int value) {
        Demo d = demo;
        if (d != null) { d.setDoorLock(value); return null; }
        try {
            IBinder b = service(CONTROL);
            if (b == null) return "servizio vehiclecontrol assente";
            Rpc.call(b, Ctl.IFACE, Ctl.SET_DOOR_LOCK, p -> p.writeInt(value));
            return null;
        } catch (Exception e) {
            forget(CONTROL);
            return String.valueOf(e);
        }
    }

    /** marcia letta adesso (1 = P) o null */
    public Integer gearNow() {
        Demo d = demo;
        if (d != null) return d.gear();
        return call(CONDITION, null, null, null, "", b -> Rpc.callInt(b, Cond.IFACE, Cond.GEAR));
    }

    /** volume dell'aria in AUTO (0 alto, 1 medio, 2 basso) o -1 */
    public int autoAirVolume() {
        if (demo != null) return AUTO_AIR_MID;
        return call(SETTING, -1, -1, "clima.autoAria", "errore lettura: ", b -> {
            int v = Rpc.callInt(b, Opt.IFACE, Opt.AUTO_AIR);
            Diag.put("clima.autoAria.lettura", String.valueOf(v));
            return v >= 0 && v <= 2 ? v : -1;
        });
    }

    /** imposta il volume dell'aria in AUTO (0 alto, 1 medio, 2 basso) */
    public boolean setAutoAirVolume(int v) {
        if (v < 0 || v > 2) return false;
        if (demo != null) return true;
        return call(SETTING, false, false, "clima.autoAria", "errore: ", b -> {
            Rpc.call(b, Opt.IFACE, Opt.SET_AUTO_AIR, p -> p.writeInt(v));
            Diag.put("clima.autoAria", "impostato " + (v == AUTO_AIR_LOW ? "basso" : v == AUTO_AIR_MID ? "medio" : "alto"));
            return true;
        });
    }

    /** scheda Veicolo: una voce delle Impostazioni veicolo con il suo codice; MIN_VALUE se non risponde */
    public int settingGet(int code) {
        if (demo != null) return Integer.MIN_VALUE;
        return call(SETTING, Integer.MIN_VALUE, Integer.MIN_VALUE, "veicolo.lettura", code + ": ", b -> Rpc.callInt(b, Opt.IFACE, code));
    }

    /** scheda Veicolo: scrittura di una voce (codice e valore come le Impostazioni veicolo) */
    public boolean settingSet(int code, int value) {
        if (demo != null) return false;
        return call(SETTING, false, false, "veicolo.scrittura", code + " = " + value + ": ", b -> {
            Rpc.call(b, Opt.IFACE, code, p -> p.writeInt(value));
            Diag.put("veicolo.scrittura", code + " = " + value + " · " + new SimpleDateFormat("HH:mm:ss", Locale.ITALY).format(new Date()));
            return true;
        });
    }

    /** AUTO HOLD acceso, spento o null */
    public Boolean autoHoldOn() {
        return call(SETTING, null, null, "pannello.autohold", "errore lettura: ", b -> {
            int v = Rpc.callInt(b, Opt.IFACE, Opt.AUTOHOLD);
            Diag.put("pannello.autohold.lettura", String.valueOf(v));
            return v == 0 ? Boolean.FALSE : v == 1 || v == 2 ? Boolean.TRUE : null;
        });
    }

    public boolean setAutoHold(boolean on) {
        return call(SETTING, false, false, "pannello.autohold", "errore: ", b -> {
            Rpc.call(b, Opt.IFACE, Opt.SET_AUTOHOLD, p -> p.writeInt(on ? 1 : 2));
            Diag.put("pannello.autohold", (on ? "acceso" : "spento") + " " + new Date());
            return true;
        });
    }

    // ================================================================== valori previsti dopo un tocco

    /** il valore previsto finché è valido e l'auto non lo conferma, poi quello letto */
    private int held(int readCode, int read, long now) {
        synchronized (predictions) {
            long[] p = predictions.get(readCode);
            if (p == null) return read;
            if (now < p[1] && read != p[0]) return (int) p[0];
            predictions.remove(readCode);
            return read;
        }
    }

    /** il valore previsto ancora valido, oppure {@code otherwise} */
    private int predicted(int readCode, int otherwise) {
        synchronized (predictions) {
            long[] p = predictions.get(readCode);
            return p != null && SystemClock.uptimeMillis() < p[1] ? (int) p[0] : otherwise;
        }
    }

    private void expect(int readCode, int value) {
        synchronized (predictions) {
            predictions.put(readCode, new long[]{value, SystemClock.uptimeMillis() + HOLD_MS});
        }
    }

    // ================================================================== comandi

    private interface Work {
        void run() throws Exception;
    }

    /**
     * Un comando sulla coda di lavoro e poi una lettura. {@code first}: in testa alla coda (non aspetta la lettura in
     * corso). Un errore va nel log con {@code what}; con {@code forgetOnError} il servizio si richiede all'hub.
     */
    private void command(boolean first, String what, String forgetOnError, Work work) {
        if (worker == null) return;
        Runnable job = job(what, forgetOnError, work);
        if (first) worker.postAtFrontOfQueue(job);
        else worker.post(job);
    }

    private Runnable job(String what, String forgetOnError, Work work) {
        return () -> {
            try {
                work.run();
            } catch (Exception e) {
                Diag.error(what, e.toString());
                if (forgetOnError != null) forget(forgetOnError);
            }
            poll();
        };
    }

    /** temperatura lato guida (17..33); il valore richiesto resta a schermo per qualche secondo */
    public void setDriverTemp(int celsius) {
        if (demo != null) {
            demo.vehicle("temp", celsius);
            return;
        }
        int t = Math.max(TEMP_MIN, Math.min(TEMP_MAX, celsius));
        shownTemp = t;
        tempShownUntil = SystemClock.uptimeMillis() + HOLD_MS;
        sendTemp = t;
        sendClimateSoon();
    }

    /**
     * Ventola: 0 spenta, min..max, 15 automatica. L'auto non accetta la ventola a 0 (la rimette a 1): come l'app MG,
     * «OFF» vuol dire spegnere il clima.
     */
    public void setFanLevel(int level) {
        if (demo != null) {
            demo.vehicle("fan", level);
            return;
        }
        // automatica e OFF passano come sono, gli altri livelli restano fra il minimo e il massimo dell'auto
        boolean special = level == FAN_AUTO || level == FAN_OFF;
        int fan = special ? level : Math.min(fanMax, Math.max(fanMin, level));
        fanShownUntil = SystemClock.uptimeMillis() + HOLD_MS;
        shownFan = fan;
        if (fan != FAN_OFF) {
            sendFan = fan;
            sendClimateSoon();
            return;
        }
        Diag.put("clima.ventolaOff", "ventola OFF → spengo il clima");
        setHvacPower(false);
    }

    /** temperatura e ventola in attesa: partono subito, senza una lettura che riscriva lo schermo */
    private void sendClimateSoon() {
        if (worker == null) return;
        worker.post(() -> {
            try {
                IBinder a = service(AIR);
                if (a != null) flushClimate(a);
            } catch (Exception e) {
                Diag.error("clima.comando", e.toString());
                forget(AIR);
            }
        });
    }

    private void flushClimate(IBinder a) throws RemoteException {
        int t = sendTemp;
        if (t > 0) {
            sendTemp = -1;
            Rpc.call(a, Air.IFACE, Air.SET_DRV_TEMP, p -> p.writeInt(t));
        }
        int f = sendFan;
        if (f >= 0) {
            sendFan = -1;
            Rpc.call(a, Air.IFACE, Air.SET_FAN, p -> p.writeInt(f));
        }
    }

    public void setHvacPower(boolean on) {
        command(false, "clima.accensione", null, () -> {
            IBinder a = service(AIR);
            if (a != null) Rpc.call(a, Air.IFACE, on ? Air.POWER_ON : Air.POWER_OFF, Rpc.NONE);
        });
    }

    /** un tasto a commutazione (valore 1 = «premuto»): si prevede subito lo stato opposto */
    private void toggle(String name, String iface, int pressCode, int readCode, int current, String what) {
        if (worker == null) return;
        if (current == 0 || current == 1) expect(readCode, 1 - current);
        command(false, what, name, () -> {
            IBinder b = service(name);
            if (b != null) Rpc.call(b, iface, pressCode, p -> p.writeInt(1));
            Diag.put("comando.ultimo", what + " · inviato (prima " + current + ")" + (b == null ? " · servizio assente" : ""));
        });
    }

    public void toggleAc() {
        if (demo != null) {
            demo.vehicle("ac", 0);
            return;
        }
        toggle(AIR, Air.IFACE, Air.PRESS_AC, Air.AC, last.acOn, "clima.ac");
    }

    public void toggleAuto() {
        if (demo != null) {
            demo.vehicle("auto", 0);
            return;
        }
        toggle(AIR, Air.IFACE, Air.PRESS_AUTO, Air.AUTO, last.autoOn, "clima.auto");
    }

    /** ECO del clima (premuto: l'auto lo accende o lo spegne) */
    public void toggleEcon() {
        toggle(AIR, Air.IFACE, Air.PRESS_ECON, Air.ECON, last.econOn, "clima.eco");
    }

    public void toggleRearFog() {
        if (demo != null) {
            demo.vehicle("rearFog", 0);
            return;
        }
        toggle(SETTING, Opt.IFACE, Opt.SET_REAR_FOG, Opt.REAR_FOG, last.rearFog, "luci.retronebbia");
    }

    /** sbrinamento del parabrezza: comandi separati per accendere e spegnere */
    public void toggleFrontDefrost() {
        if (worker == null) return;
        boolean on = last.defrostOn == 1;
        expect(Air.FRONT_DEFROST, on ? 0 : 1);
        command(false, "clima.sbrinamento", null, () -> {
            IBinder a = service(AIR);
            if (a != null) Rpc.call(a, Air.IFACE, on ? Air.FRONT_DEFROST_OFF : Air.FRONT_DEFROST_ON, Rpc.NONE);
        });
    }

    /** lunotto termico acceso ↔ spento */
    public void toggleRearDefrost() {
        if (worker == null) return;
        boolean on = last.rearDefrostOn == 1;
        expect(Air.REAR_DEFROST, on ? 0 : 1);
        command(false, "clima.lunotto", null, () -> {
            IBinder a = service(AIR);
            if (a != null) Rpc.call(a, Air.IFACE, on ? Air.REAR_DEFROST_OFF : Air.REAR_DEFROST_ON, Rpc.NONE);
            Diag.put("comando.ultimo", "clima.lunotto · " + (on ? "spento" : "acceso"));
        });
    }

    /**
     * Direzione dell'aria: si accende o si spegne una delle tre (0 vetro, 1 viso, 2 piedi) e si manda il codice 0..6
     * dell'auto. Almeno una resta accesa, come sul clima originale: se si spegnerebbero tutte, non si manda niente.
     */
    public void toggleDirection(int which) {
        if (worker == null) return;
        boolean[] on = directions(last.blowerMode);
        on[which] = !on[which];
        int mode = blowerCode(on[0], on[1], on[2]);
        if (mode < 0) return;
        expect(Air.BLOWER, mode);
        command(false, "clima.direzione", null, () -> {
            IBinder a = service(AIR);
            if (a != null) Rpc.call(a, Air.IFACE, Air.SET_BLOWER, p -> p.writeInt(mode));
            Diag.put("comando.ultimo", "clima.direzione · " + mode);
        });
    }

    /** codice dell'auto per vetro/viso/piedi accesi (-1 se nessuna è accesa) */
    private static int blowerCode(boolean glass, boolean face, boolean feet) {
        for (int code = 0; code <= 6; code++) {
            boolean[] d = directions(code);
            if (d[0] == glass && d[1] == face && d[2] == feet) return code;
        }
        return -1;
    }

    /** per i codici 0..6 dell'auto: bit 4 vetro, 2 viso, 1 piedi */
    private static final int[] DIRECTION_BITS = {0b010, 0b011, 0b001, 0b101, 0b100, 0b111, 0b110};

    /** direzioni accese {vetro, viso, piedi} dal codice dell'auto (7 = automatica: nessuna segnata) */
    public static boolean[] directions(int mode) {
        int b = mode >= 0 && mode < DIRECTION_BITS.length ? DIRECTION_BITS[mode] : 0;
        return new boolean[]{(b & 4) != 0, (b & 2) != 0, (b & 1) != 0};
    }

    /**
     * Ricircolo: il tasto dell'auto fa Interno → Esterno → Auto; con il clima spento solo Interno ↔ Esterno (log di
     * un tester del 18/11): la previsione segue l'auto.
     */
    public void toggleRecirc() {
        if (demo != null) {
            demo.vehicle("recirc", 0);
            return;
        }
        if (worker == null) return;
        int cur = predicted(Air.LOOP, last.loopMode);
        if (cur < 0) return;
        boolean climateOn = last.hvacPower == 1;
        int next = cur == 0 ? 1 : cur == 1 && climateOn ? 2 : 0;
        expect(Air.LOOP, next);
        command(false, "clima.ricircolo", null, () -> {
            IBinder a = service(AIR);
            if (a != null) Rpc.call(a, Air.IFACE, Air.PRESS_LOOP, p -> p.writeInt(1));
            Diag.put("clima.ricircoloComando", "cambia (era " + cur + ", previsto " + next + ", clima " + (climateOn ? "acceso" : "spento") + ")");
        });
    }

    // ---- ricircolo che resta com'era quando si accende l'AUTO (23/11/2026, chat N)

    /** ultima scelta del ricircolo col clima acceso (0 interno, 1 esterno, 2 auto; -1 non ancora vista) */
    private int wantedLoop = -1;
    /** AUTO alla lettura precedente (0 anche col clima spento; -1 prima lettura) */
    private int lastAuto = -1;
    /** fino a quando un cambio del ricircolo è opera dell'AUTO appena acceso, non una scelta dell'utente */
    private long autoLoopUntil;
    /** ricircolo in corso di correzione: le letture intermedie non contano come scelta */
    private volatile boolean loopFixing;
    /** segno dei passi in coda, per toglierli in {@link #stop()} */
    private static final Object LOOP_TOKEN = new Object();
    /** pausa tra una pressione e la rilettura: l'auto risponde in circa un secondo (log 20/11 00:48) */
    private static final long LOOP_STEP_MS = 1100;
    /** pressioni al massimo: con tre modi due bastano da qualsiasi punto del giro, la terza è di scorta */
    private static final int LOOP_MAX_PRESSES = 3;

    /**
     * L'auto, accendendo l'AUTO (dalla «A», riaccendendo il clima in AUTO, da Born o dal clima di serie), mette sempre
     * il ricircolo su «auto» (log 14/11 12:10 e 20/11 00:45). Con l'interruttore Impostazioni › Sistema › «Ricircolo
     * con l'AUTO» acceso (di serie) si ricorda l'ultima scelta fatta col clima acceso e, se l'AUTO l'ha cambiata, la si
     * rimette. Sul thread di lavoro, dentro il poll; {@code loop} è il valore letto dall'auto.
     */
    private void keepLoop(int power, int auto, int loop, long now) {
        if (power == 1 && auto == 1 && lastAuto == 0) autoLoopUntil = now + 6000;
        lastAuto = power == 1 ? auto : 0;
        if (power != 1 || loop < 0 || loop > 2 || loopFixing) return;
        if (now >= autoLoopUntil) {
            wantedLoop = loop;   // scelta dell'utente (anche «auto», che poi si lascia com'è)
            return;
        }
        if (loop == wantedLoop || (wantedLoop != 0 && wantedLoop != 1)) return;
        autoLoopUntil = 0;
        if (!keepLoopEnabled()) {
            Diag.put("clima.ricircoloAuto", "AUTO acceso: ricircolo lasciato all'auto (interruttore spento)");
            return;
        }
        loopFixing = true;
        expect(Air.LOOP, wantedLoop);   // a schermo resta subito la scelta di prima
        fixLoop(wantedLoop, loop, 0);
    }

    private boolean keepLoopEnabled() {
        try {
            return new com.mg4.launcher.ui.Prefs(app).keepLoopOnAuto();
        } catch (Exception e) {
            Diag.error("clima.ricircoloAuto", "impostazione non letta: " + e);
            return true;
        }
    }

    /**
     * Un passo verso {@code target}: il tasto del ricircolo fa un giro (sulla nostra auto auto → interno → esterno, su
     * altre versioni l'ordine cambia), quindi non si preme «a memoria»: si preme una volta, si rilegge dopo
     * {@link #LOOP_STEP_MS} e si ripete finché il valore è quello giusto, al massimo {@link #LOOP_MAX_PRESSES} volte.
     */
    private void fixLoop(int target, int read, int presses) {
        Handler w = worker;
        if (w == null) {
            loopFixing = false;
            return;
        }
        String name = target == 0 ? "interno" : "esterno";
        if (read == target) {
            Diag.put("clima.ricircoloAuto", "AUTO acceso: ricircolo rimesso " + name + " (" + presses
                    + (presses == 1 ? " pressione)" : " pressioni)"));
            loopFixing = false;
            return;
        }
        if (presses >= LOOP_MAX_PRESSES || read < 0) {
            Diag.error("clima.ricircoloAuto", "AUTO acceso: ricircolo " + name + " NON rimesso (letto " + read
                    + " dopo " + presses + " pressioni)");
            loopFixing = false;
            return;
        }
        try {
            IBinder a = service(AIR);
            if (a == null) throw new IllegalStateException("servizio del clima assente");
            Rpc.call(a, Air.IFACE, Air.PRESS_LOOP, p -> p.writeInt(1));
        } catch (Exception e) {
            Diag.error("clima.ricircoloAuto", e.toString());
            loopFixing = false;
            return;
        }
        expect(Air.LOOP, target);
        w.postAtTime(() -> {
            int now;
            try {
                IBinder a = service(AIR);
                now = a == null ? -1 : Rpc.callInt(a, Air.IFACE, Air.LOOP);
            } catch (Exception e) {
                Diag.error("clima.ricircoloAuto", "rilettura: " + e);
                now = -1;
            }
            fixLoop(target, now, presses + 1);
        }, LOOP_TOKEN, SystemClock.uptimeMillis() + LOOP_STEP_MS);
    }

    // ---- sedili e volante

    /** sedile: ogni tocco è un «premuto» e l'auto fa il suo giro spento → 3 → 2 → 1 → spento */
    public void pressSeatLeft() {
        if (demo != null) {
            demo.vehicle("seatL", 0);
            return;
        }
        pressSeat(Air.PRESS_DRV_SEAT, Air.DRV_SEAT, last.seatLeft, "clima.sedileSx");
    }

    public void pressSeatRight() {
        if (demo != null) {
            demo.vehicle("seatR", 0);
            return;
        }
        pressSeat(Air.PRESS_PSG_SEAT, Air.PSG_SEAT, last.seatRight, "clima.sedileDx");
    }

    /** con tocchi rapidi si parte dall'ultimo livello previsto: ogni tocco avanza di un passo */
    private void pressSeat(int pressCode, int readCode, int read, String what) {
        int cur = predicted(readCode, read);
        if (cur >= 0) {
            int next = cur == 0 ? 3 : cur - 1;
            expect(readCode, next);
            Diag.put(what, "tocco, previsto " + next + ", letto dall'auto " + read);
        }
        pressNow(pressCode, what);
    }

    /** un «premuto» al clima, in testa alla coda (le pressioni sono uguali: l'ordine tra due in attesa non conta) */
    private void pressNow(int pressCode, String what) {
        command(true, what, null, () -> {
            IBinder a = service(AIR);
            if (a != null) Rpc.call(a, Air.IFACE, pressCode, p -> p.writeInt(1));
            Diag.put("comando.ultimo", what + " · inviato" + (a == null ? " · servizio assente" : ""));
        });
    }

    /**
     * Sedile al livello successivo nell'ordine spento → 1 → 2 → 3 → spento. L'auto conosce solo «premuto» (giro
     * 0 → 3 → 2 → 1 → 0) e «spegni»: per salire si preme più volte, a distanza, controllando il livello ogni volta.
     */
    public void stepSeat(boolean driver) {
        if (worker == null) return;
        int readCode = driver ? Air.DRV_SEAT : Air.PSG_SEAT;
        int cur = predicted(readCode, driver ? last.seatLeft : last.seatRight);
        if (cur < 0) return;
        int goal = (cur + 1) % 4;
        expect(readCode, goal);
        setSeatGoal(driver, goal);
        String what = driver ? "clima.sedileSx" : "clima.sedileDx";
        Runnable job = job(what, null, () -> {
            IBinder a = service(AIR);
            if (a == null) return;
            int level = Rpc.callInt(a, Air.IFACE, readCode), presses = 0;
            if (goal == 0) {
                Rpc.call(a, Air.IFACE, driver ? Air.DRV_SEAT_OFF : Air.PSG_SEAT_OFF, Rpc.NONE);
            } else {
                while (level != goal && presses < 4 && seatGoal(driver) == goal) {
                    Rpc.call(a, Air.IFACE, driver ? Air.PRESS_DRV_SEAT : Air.PRESS_PSG_SEAT, p -> p.writeInt(1));
                    presses++;
                    Thread.sleep(450);
                    level = Rpc.callInt(a, Air.IFACE, readCode);
                }
            }
            Diag.put("comando.ultimo", what + " · livello " + goal + " · pressioni " + presses + " · letto " + level);
        });
        worker.post(() -> {
            if (seatGoal(driver) == goal) job.run();   // altrimenti superato da un tocco più recente
        });
    }

    /** pressione lunga sul sedile: spento subito, senza fare il giro dei livelli */
    public void seatOff(boolean driver) {
        if (demo != null) {
            demo.vehicle(driver ? "seatL" : "seatR", 0);
            return;
        }
        if (worker == null) return;
        expect(driver ? Air.DRV_SEAT : Air.PSG_SEAT, 0);
        setSeatGoal(driver, 0);
        String what = driver ? "clima.sedileSx" : "clima.sedileDx";
        command(true, what, null, () -> {
            IBinder a = service(AIR);
            if (a != null) Rpc.call(a, Air.IFACE, driver ? Air.DRV_SEAT_OFF : Air.PSG_SEAT_OFF, Rpc.NONE);
            Diag.put("comando.ultimo", what + " · spento (pressione lunga)" + (a == null ? " · servizio assente" : ""));
        });
    }

    private int seatGoal(boolean driver) {
        return driver ? seatGoalLeft : seatGoalRight;
    }

    private void setSeatGoal(boolean driver, int level) {
        if (driver) seatGoalLeft = level;
        else seatGoalRight = level;
    }

    /** livello da mostrare subito dopo un tocco (previsto finché l'auto non conferma) */
    public int seatShown(boolean driver) {
        return driver ? predicted(Air.DRV_SEAT, last.seatLeft) : predicted(Air.PSG_SEAT, last.seatRight);
    }

    /** volante da mostrare subito dopo un tocco (0 spento, 1 acceso, -1 non noto) */
    public int wheelShown() {
        return predicted(Air.WHEEL, last.wheelHeat);
    }

    /** volante acceso ↔ spento (l'auto usa 3 per acceso) */
    public void toggleWheelHeat() {
        if (demo != null) {
            demo.vehicle("wheel", 0);
            return;
        }
        int cur = predicted(Air.WHEEL, last.wheelHeat);
        if (cur >= 0) expect(Air.WHEEL, cur > 0 ? 0 : 1);
        pressNow(Air.PRESS_WHEEL, "clima.volante");
    }

    // ---- assistenza alla guida

    // ---- ricarica

    /** stati di ricarica SAIC che vogliono dire «in carica» (normale, bilanciamento, rapida, wireless) */
    public static boolean isCharging(int st) {
        return st == 1 || st == 3 || st == 10 || st == 11 || st == 16;
    }

    /**
     * Come {@link #isCharging(int)} ma con il controllo della corrente per lo stato 11: 11 è anche «adattatore V2L
     * collegato» (03/12/2026, log 18:40: stato 5→11 alla spina, corrente +2,7 A = l'auto che consuma, non una ricarica).
     * Con l'11 si carica solo se la corrente entra nella batteria (negativa).
     */
    public static boolean isCharging(State s) {
        if (s == null) return false;
        if (s.chargingStatus == 11) {
            boolean in = s.batteryA < -1.0f;   // NaN = non letta: non è ricarica
            if (!in && !v2lPlugLogged) {
                v2lPlugLogged = true;
                Diag.put("v2l.collegato", "stato 11 con corrente " + (s.batteryA >= 0 ? "in uscita" : "non letta")
                        + ": adattatore V2L, non una ricarica");
            }
            if (in) v2lPlugLogged = false;
            return in;
        }
        v2lPlugLogged = false;
        return isCharging(s.chargingStatus);
    }

    private static boolean v2lPlugLogged;

    /** V2L in scarica */
    public static boolean isDischarging(int st) {
        return st == 13;
    }

    /**
     * Cosa è collegato, per il pulsante avvia/ferma (come le due schede della Gestione ricarica): 2 presa V2L
     * (11 collegato, 13 in scarica, 14 sospeso, 15 finito), 1 cavo di ricarica (1-4, 6-10), 0 niente.
     */
    public static int plugMode(State s) {
        switch (s.chargingStatus) {
            case 13: case 14: case 15:
                return 2;
            case 11:
                // 11 vale per tutti e due: con potenza in entrata è il cavo di ricarica
                return s.chargeInKw > 0.3f ? 1 : 2;   // conta solo la potenza che entra (03/12: V2L fermo = auto che consuma)
            case 1: case 2: case 3: case 4: case 6: case 7: case 8: case 9: case 10:
                return 1;
            default:
                return 0;
        }
    }

    /** limite di ricarica: codice 1..7 (40..100 %) */
    public void setChargeLimitCode(int code) {
        if (demo != null) {
            demo.vehicle("limit", code);
            return;
        }
        if (code < 1 || code > 7) return;
        chargeCommand(Chg.LIMIT, code, Chg.SET_LIMIT, code, "ricarica.limite → " + limitPercent(code) + "%");
    }

    /** corrente AC: codice 1..4 (6 A, 8 A, 16 A, Max) */
    public void setCurrentLimit(int code) {
        if (demo != null) {
            demo.vehicle("current", code);
            return;
        }
        if (code < 1 || code > 4) return;
        chargeCommand(Chg.CURRENT_LIMIT, code, Chg.SET_CURRENT_LIMIT, code, "ricarica.corrente → " + CURRENT_LABELS[code - 1]);
    }

    /** avvia o ferma la ricarica (cavo collegato) */
    public void setCharging(boolean start) {
        if (demo != null) {
            demo.vehicle("charge", start ? 1 : 0);
            return;
        }
        chargeCommand(Chg.CONTROL, CTRL_PREPARING, Chg.SET_CONTROL, start ? CTRL_START : CTRL_STOP, "ricarica." + (start ? "avvia" : "ferma"));
    }

    /** limite di scarica V2L in % (10..80 a passi di 10): codice = % / 10 − 1 */
    public void setDischargeLimit(int pct) {
        int code = pct / 10 - 1;
        if (code < 0 || code > 7) return;
        chargeCommand(Chg.DISCHARGE_LIMIT, code, Chg.SET_DISCHARGE_LIMIT, code, "v2l.limite → " + pct + "%");
    }

    /** avvia o ferma la scarica V2L */
    public void setDischarging(boolean start) {
        chargeCommand(Chg.DISCHARGE_CONTROL, CTRL_PREPARING, Chg.SET_DISCHARGE_CONTROL, start ? CTRL_START : CTRL_STOP,
                "v2l." + (start ? "avvia" : "ferma"));
    }

    private void chargeCommand(int readCode, int shown, int writeCode, int value, String what) {
        if (worker == null) return;
        expect(readCode, shown);
        command(false, what, null, () -> {
            IBinder c = service(CHARGING);
            if (c == null) throw new RemoteException("servizio ricarica non collegato");
            Rpc.call(c, Chg.IFACE, writeCode, p -> p.writeInt(value));
            Diag.put("ricarica.ultimoComando", what + " · inviato");
        });
    }

    /**
     * Sblocca la presa di ricarica: setChargingLockSwitch(2), come il pulsante dell'app MG (che lo abilita solo dopo
     * aver letto un valore valido; il resto lo decide l'auto).
     */
    public void unlockChargingSocket() {
        if (demo != null) {
            demo.vehicle("unlock", 0);
            return;
        }
        if (worker == null) return;
        expect(Chg.LOCK, 2);
        command(false, "ricarica.sbloccaPresa", null, () -> {
            IBinder c = service(CHARGING);
            if (c == null) throw new RemoteException("servizio ricarica non collegato");
            Rpc.call(c, Chg.IFACE, Chg.SET_LOCK, p -> p.writeInt(2));
            Diag.put("ricarica.sbloccaPresa", "inviato alle " + new SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(new Date()));
        });
    }
}

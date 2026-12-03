package com.mg4.launcher.svc;

import android.bluetooth.BluetoothAdapter;
import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;

/**
 * Icone delle connessioni in alto nella home (riscritto da capo il 17/11/2026): Bluetooth, Wi-Fi e rete mobile della
 * T-Box. Bluetooth e Wi-Fi si chiedono ad Android; la rete mobile al servizio «modalità ingegneria» SAIC
 * (com.saicmotor.service.engmode → gestore «system_hardware» → dati della rete mobile), la stessa fonte della barra
 * di stato di serie. Lettura ogni 3 s solo con il launcher davanti.
 * <p>I dati della SIM (operatore, segnale, roaming) restano anche in campi statici per la pagina delle Impostazioni.
 */
public final class ConnClient {
    private static final String ENG_PKG = "com.saicmotor.service.engmode";
    private static final String ENG_ACTION = "com.saicmotor.service.engmode.EngineeringModeService";
    private static final String ENG_IFACE = "com.saicmotor.sdk.engmode.IEngineeringMode";
    private static final String HW_IFACE = "com.saicmotor.sdk.engmode.ISystemHardwareManager";
    private static final int GET_MANAGER = 1, GET_MOBILE_INFO = 3;
    private static final long EVERY_MS = 3000;
    /** valore del segnale da cui comincia ogni tacca (0–4), come la barra di stato di serie; 99 = nessun segnale */
    private static final int[] BAR_FROM = {0, 3, 5, 8, 12};
    private static final int NO_SIGNAL = 99;

    /** Stato della rete per la barra in alto. */
    public static final class State {
        /** Wi-Fi collegato e tacche 0–3 */
        public boolean wifiConnected;
        public int wifiLevel;
        /** rete mobile della T-Box: tipo (-1 non letto, 0 nessuna rete, 2/3/4 = 2G/3G/4G) e tacche 0–4 */
        public int mobileType = -1, mobileLevel;
        /** Bluetooth acceso e telefono collegato */
        public boolean btOn, btConnected;
    }

    /** riceve lo stato nuovo sul thread principale */
    public interface Listener {
        void onConn(State s);
    }

    // per Impostazioni › Rete (dati grezzi della SIM della T-Box)
    public static volatile String simOperator = "";
    public static volatile int simRoaming = -1, simSignal = -1, simType = -1;

    private final Context ctx;
    private final ServiceLink engmode;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Handler worker;
    private Listener listener;
    private volatile State last = new State();
    private volatile IBinder hardware;
    private volatile boolean active;
    /** launcher davanti secondo l'ultimo resume/pause, anche se arrivato prima di start() */
    private volatile boolean wanted = true;

    public ConnClient(Context c) {
        ctx = c.getApplicationContext();
        engmode = new ServiceLink(ctx, "engmode", ServiceLink.byAction(ENG_PKG, ENG_ACTION));
        engmode.setOnConnected(() -> hardware = null);   // servizio ricollegato: il gestore va chiesto di nuovo
    }

    public void setListener(Listener l) { listener = l; }

    public State last() { return last; }

    public void start() {
        if (worker == null) {
            HandlerThread t = new HandlerThread("mg4-conn");
            t.start();
            worker = new Handler(t.getLooper());
        }
        engmode.start();
        if (wanted) resume();
    }

    public void resume() {
        wanted = true;
        if (worker == null || active) return;
        active = true;
        worker.post(tick);
    }

    public void pause() {
        wanted = false;
        active = false;
        if (worker != null) worker.removeCallbacks(tick);
    }

    public void stop() {
        pause();
        engmode.stop();
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!active) return;
            State s = read();
            last = s;
            main.post(() -> { if (listener != null) listener.onConn(s); });
            worker.removeCallbacks(this);   // una sola lettura in coda, anche dopo pause/resume veloci
            if (active) worker.postDelayed(this, EVERY_MS);
        }
    };

    private State read() {
        State s = new State();
        readBluetooth(s);
        readWifi(s);
        readMobile(s);
        Diag.putQuiet("conn.bt/wifi/rete", (s.btConnected ? "BT collegato" : s.btOn ? "BT acceso" : "BT spento")
                + " · " + (s.wifiConnected ? "Wi-Fi " + s.wifiLevel + "/3" : "Wi-Fi no")
                + " · " + (s.mobileType < 0 ? "rete ?" : s.mobileType == 0 ? "nessuna rete" : s.mobileType + "G " + s.mobileLevel + "/4"));
        return s;
    }

    private static void readBluetooth(State s) {
        try {
            BluetoothAdapter bt = BluetoothAdapter.getDefaultAdapter();
            if (bt == null) return;
            s.btOn = bt.isEnabled();
            // getConnectionState() è nascosto nell'SDK: si chiama per nome
            if (s.btOn) s.btConnected = Integer.valueOf(BluetoothAdapter.STATE_CONNECTED)
                    .equals(BluetoothAdapter.class.getMethod("getConnectionState").invoke(bt));
        } catch (Throwable e) {
            Diag.error("conn.bluetooth", e.toString());
        }
    }

    @SuppressWarnings("deprecation")
    private void readWifi(State s) {
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkInfo wifi = cm == null ? null : cm.getNetworkInfo(ConnectivityManager.TYPE_WIFI);
            s.wifiConnected = wifi != null && wifi.isConnected();
            if (!s.wifiConnected) return;
            WifiManager wm = (WifiManager) ctx.getSystemService(Context.WIFI_SERVICE);
            WifiInfo info = wm == null ? null : wm.getConnectionInfo();
            s.wifiLevel = info == null ? 3 : WifiManager.calculateSignalLevel(info.getRssi(), 4);
        } catch (Throwable e) {
            Diag.error("conn.wifi", e.toString());
        }
    }

    private void readMobile(State s) {
        try {
            IBinder eng = engmode.binder();
            if (eng == null) return;
            IBinder hw = hardware;
            if (hw == null || !hw.isBinderAlive()) {
                hw = Rpc.callBinder(eng, ENG_IFACE, GET_MANAGER, p -> p.writeString("system_hardware"));
                hardware = hw;
            }
            if (hw == null) return;
            int[] typeAndLevel = Rpc.call(hw, HW_IFACE, GET_MOBILE_INFO, Rpc.NONE, p -> Rpc.readNullable(p, ConnClient::parseMobile));
            if (typeAndLevel != null) {
                s.mobileType = typeAndLevel[0];
                s.mobileLevel = typeAndLevel[1];
            }
        } catch (Throwable e) {
            hardware = null;
            Diag.error("conn.4g", e.toString());
        }
    }

    /**
     * Dati della rete mobile come li scrive il servizio SAIC (MobileNetworkInfoBean): operatore, standard, segnale
     * (testo), codice area, IMSI, roaming, stato della T-Box. Restituisce {tipo, tacche}.
     */
    private static int[] parseMobile(Parcel p) {
        String operator = p.readString();
        int standard = p.readInt();
        String signalText = p.readString();
        p.readInt();       // codice area: non serve
        p.readString();    // IMSI: non si legge apposta
        int roaming = p.readInt();
        int tbox = p.readInt();

        int signal = number(signalText);
        simOperator = operator == null ? "" : operator.trim();
        simRoaming = roaming;
        simSignal = signal;
        if (tbox <= 0 || signal < 0) return new int[]{0, 0};   // T-Box spenta o segnale illeggibile
        if (signal == NO_SIGNAL) {
            simType = 0;
            return new int[]{0, 0};
        }
        int bars = 0;
        while (bars + 1 < BAR_FROM.length && signal >= BAR_FROM[bars + 1]) bars++;
        // standard della T-Box: 1 GSM, 3 EDGE → 2G; 2 WCDMA, 4 TD-SCDMA, 5 HSPA → 3G; 6 LTE → 4G
        int type = standard == 6 ? 4 : standard == 2 || standard == 4 || standard == 5 ? 3 : standard == 1 || standard == 3 ? 2 : 0;
        simType = type;
        return new int[]{type, bars};
    }

    private static int number(String s) {
        try {
            return s == null ? -1 : Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}

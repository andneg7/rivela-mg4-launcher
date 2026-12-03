package com.mg4.launcher.svc;

import android.content.Context;
import android.content.SharedPreferences;
import android.location.Location;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Handler;
import android.os.HandlerThread;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * 1.0.1.112: dati in diretta ad A Better Route Planner (Iternio), scritto da zero dalla documentazione pubblica
 * (api.iternio.com/1/tlm/send, parametri api_key, token, tlm). Spento di serie: gira solo mentre è acceso.
 *
 * Dati (si mandano solo quelli disponibili e dei gruppi scelti): soc, power (V × I del pacco, positiva in consumo e
 * negativa in carica come vuole ABRP), voltage, current, speed, is_charging, is_dcfc, is_parked, ext_temp,
 * est_battery_range, odometer, lat/lon, elevation/heading; dalla 1.0.1.121 soh e batt_temp dal dongle OBD (se c'è).
 *
 * Cadenza per stato (in marcia, in carica, fermo) e invio subito quando cambiano P, carica o DC. Timeout 8 s, nessuna
 * coda: un invio fallito si salta. HTTP 429 o errori ripetuti: attesa. Senza rete non si prova. La connessione HTTP
 * resta aperta tra un invio e l'altro (keep-alive di HttpURLConnection). Token e chiave: SecretStore, mai nei log.
 * «Solo per questo viaggio»: a auto spenta (e carica finita) l'invio si spegne da solo.
 */
public final class Abrp {
    public static final int G_BATT = 1, G_POWER = 2, G_SPEED = 4, G_CHARGE = 8, G_PARK = 16, G_TEMP = 32, G_RANGE = 64,
            G_ODO = 128, G_GPS = 256, G_ALT = 512, G_ALL = 1023;
    private static final String URL_SEND = "https://api.iternio.com/1/tlm/send";

    private static Context app;
    private static HandlerThread thread;
    private static Handler h;
    private static boolean running;

    // stato visibile nelle impostazioni
    public static volatile long lastAt;
    public static volatile boolean lastOk;
    public static volatile String lastMsg = "";
    public static volatile int okCount;
    public static volatile String phase = "";

    private static long lastSend, waitUntil;
    private static int lastKey = -1, fails;
    private static boolean sawIgnition;
    private static long offSince;

    private Abrp() { }

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE);
    }

    // ---- impostazioni

    public static boolean on(Context c) { return sp(c).getBoolean("abrpOn", false); }
    public static boolean tripOnly(Context c) { return sp(c).getBoolean("abrpViaggio", true); }
    public static boolean consent(Context c) { return sp(c).getBoolean("abrpConsenso", false); }
    public static String name(Context c) { return sp(c).getString("abrpNome", ""); }
    public static int groups(Context c) { return sp(c).getInt("abrpDati", G_ALL); }
    public static int driveSec(Context c) { return sp(c).getInt("abrpMarcia", 30); }
    public static int chargeSec(Context c) { return sp(c).getInt("abrpCarica", 60); }
    /** 0 = mai */
    public static int idleSec(Context c) { return sp(c).getInt("abrpFermo", 900); }
    public static String token(Context c) { return SecretStore.get(c, "abrpToken"); }
    public static String apiKey(Context c) { return SecretStore.get(c, "abrpChiave"); }
    public static boolean hasCredentials(Context c) { return !token(c).isEmpty() && !apiKey(c).isEmpty(); }

    public static void set(Context c, String k, Object v) {
        SharedPreferences.Editor e = sp(c).edit();
        if (v instanceof Boolean) e.putBoolean(k, (Boolean) v);
        else if (v instanceof Integer) e.putInt(k, (Integer) v);
        else e.putString(k, String.valueOf(v));
        e.apply();
    }

    /** Stima del traffico: circa 0,9 KB per invio (TLS già aperto, intestazioni e risposta comprese). */
    public static int kbPerDrivingHour(Context c) {
        return Math.round(3600f / Math.max(5, driveSec(c)) * 0.9f);
    }

    // ---- avvio e arresto

    /** Da chiamare all'avvio del launcher e quando cambia l'interruttore: parte o si ferma secondo l'impostazione. */
    public static synchronized void sync(Context c) {
        app = c.getApplicationContext();
        // «Solo per questo viaggio»: se l'unità si è riavviata (auto spenta e riaccesa) l'invio non riparte da solo
        int boot = bootCount(app);
        if (on(app) && tripOnly(app) && boot >= 0 && sp(app).getInt("abrpAvvio", boot) != boot) {
            set(app, "abrpOn", false);
            Diag.put("abrp.stato", "spento: viaggio precedente finito");
        }
        boolean want = on(app) && consent(app) && hasCredentials(app);
        if (want && !running) {
            running = true;
            thread = new HandlerThread("mg4-abrp");
            thread.start();
            h = new Handler(thread.getLooper());
            lastSend = 0;
            lastKey = -1;
            fails = 0;
            okCount = 0;
            sawIgnition = false;
            offSince = 0;
            if ((groups(app) & G_GPS) != 0) CarLocation.start(app);
            h.post(Abrp::tick);
            phase = "attivo";
            Diag.put("abrp.stato", "acceso");
        } else if (!want && running) {
            running = false;
            if (h != null) h.removeCallbacksAndMessages(null);
            if (thread != null) thread.quitSafely();
            thread = null;
            h = null;
            CarLocation.stop(app);
            phase = "";
            Diag.put("abrp.stato", "spento");
        }
    }

    public static boolean running() { return running; }

    private static int bootCount(Context c) {
        try {
            return android.provider.Settings.Global.getInt(c.getContentResolver(), android.provider.Settings.Global.BOOT_COUNT);
        } catch (Throwable e) {
            return -1;
        }
    }

    public static void setOn(Context c, boolean v) {
        set(c, "abrpOn", v);
        if (v) set(c, "abrpAvvio", bootCount(c));
        sync(c);
    }

    // ---- giro (ogni secondo sul thread dell'invio)

    private static void tick() {
        if (!running) return;
        try {
            VehicleClient vc = VehicleClient.instance;
            VehicleClient.State s = vc == null ? null : vc.last();
            boolean connected = s != null && s.connected;
            boolean charging = connected && VehicleClient.isCharging(s);
            Boolean dc = FastCharge.plugDc();
            boolean dcfc = charging && dc != null && dc;
            boolean parked = VehicleClient.parked();
            boolean ignition = connected && s.ignition == 2;
            int key = (parked ? 1 : 0) | (charging ? 2 : 0) | (dcfc ? 4 : 0);
            long now = System.currentTimeMillis();

            // «Solo per questo viaggio»: auto spenta da 2 minuti e non in carica → si spegne
            if (ignition) { sawIgnition = true; offSince = 0; }
            else if (sawIgnition && !charging && tripOnly(app)) {
                if (offSince == 0) offSince = now;
                else if (now - offSince > 120_000) {
                    Diag.put("abrp.stato", "spento a fine viaggio");
                    set(app, "abrpOn", false);
                    new Handler(android.os.Looper.getMainLooper()).post(() -> sync(app));
                    return;
                }
            }

            int every = charging ? chargeSec(app) : !parked ? driveSec(app) : idleSec(app);
            phase = charging ? (dcfc ? "in carica rapida" : "in carica") : !parked ? "in marcia" : "fermo";
            boolean changed = lastKey != -1 && key != lastKey;
            boolean due = lastKey == -1 || changed || (every > 0 && now - lastSend >= every * 1000L);
            lastKey = key;
            if (due && now >= waitUntil && connected) {
                if (!online()) {
                    lastMsg = "nessuna rete";
                    lastOk = false;
                } else {
                    lastSend = now;
                    send(build(s, charging, dcfc, parked), false);
                }
            }
        } catch (Throwable e) {
            Diag.error("abrp", e.toString());
        }
        if (running && h != null) h.postDelayed(Abrp::tick, 1000);
    }

    private static boolean online() {
        try {
            ConnectivityManager cm = (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
            Network n = cm.getActiveNetwork();
            NetworkCapabilities nc = n == null ? null : cm.getNetworkCapabilities(n);
            return nc != null && nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        } catch (Throwable e) {
            return true;
        }
    }

    // ---- dati

    private static JSONObject build(VehicleClient.State s, boolean charging, boolean dcfc, boolean parked) throws Exception {
        int g = groups(app);
        JSONObject o = new JSONObject();
        o.put("utc", System.currentTimeMillis() / 1000);
        if ((g & G_BATT) != 0 && s.soc >= 0 && s.soc <= 100) o.put("soc", round(s.soc, 1));
        // 1.0.1.121: dal dongle OBD (ultima lettura): SoH se ha meno di 30 giorni, temperatura della batteria se ha
        // meno di 20 minuti (cambia in fretta).
        Obd.Battery ob = (g & G_BATT) != 0 ? Obd.lastBattery(app) : null;
        if (ob != null) {
            long age = System.currentTimeMillis() - ob.time;
            if (!Double.isNaN(ob.soh) && ob.soh > 50 && ob.soh <= 110 && age < 30L * 86_400_000L)
                o.put("soh", Math.round(ob.soh * 10) / 10.0);
            if (!Double.isNaN(ob.temp) && ob.temp > -40 && ob.temp < 80 && age < 20 * 60_000L)
                o.put("batt_temp", Math.round(ob.temp * 10) / 10.0);
        }
        if ((g & G_POWER) != 0 && !Float.isNaN(s.batteryV) && !Float.isNaN(s.batteryA) && s.batteryV > 50) {
            o.put("power", round(s.batteryV * s.batteryA / 1000f, 2));
            o.put("voltage", round(s.batteryV, 1));
            o.put("current", round(s.batteryA, 1));
        }
        if ((g & G_SPEED) != 0) {
            float v = VehicleClient.speedKmh();
            if (!Float.isNaN(v)) o.put("speed", round(v, 1));
        }
        if ((g & G_CHARGE) != 0) {
            o.put("is_charging", charging ? 1 : 0);
            o.put("is_dcfc", dcfc ? 1 : 0);
        }
        if ((g & G_PARK) != 0) o.put("is_parked", parked ? 1 : 0);
        if ((g & G_TEMP) != 0 && s.outsideTemp > -60 && s.outsideTemp < 70) o.put("ext_temp", round(s.outsideTemp, 1));
        if ((g & G_RANGE) != 0 && s.rangeKm > 0 && s.rangeKm < 1000) o.put("est_battery_range", s.rangeKm);
        if ((g & G_ODO) != 0) {
            int odo = EnergyMonitor.odometerKm();
            if (odo > 0) o.put("odometer", odo);
        }
        Location l = (g & G_GPS) != 0 ? CarLocation.last() : null;
        if (l != null && System.currentTimeMillis() - l.getTime() < 120_000) {
            o.put("lat", round6(l.getLatitude()));
            o.put("lon", round6(l.getLongitude()));
            if ((g & G_ALT) != 0) {
                if (l.hasAltitude()) o.put("elevation", Math.round(l.getAltitude()));
                if (l.hasBearing()) o.put("heading", Math.round(l.getBearing()));
            }
        }
        return o;
    }

    private static double round(float v, int d) {
        double k = Math.pow(10, d);
        return Math.round(v * k) / k;
    }

    private static double round6(double v) {
        return Math.round(v * 1e6) / 1e6;
    }

    // ---- invio

    public interface Result {
        void done(boolean ok, String msg);
    }

    /** Pulsante «Prova»: un invio con i dati di adesso (anche se l'invio è spento). */
    public static void test(Context c, Result r) {
        final Context a = c.getApplicationContext();
        if (app == null) app = a;
        new Thread(() -> {
            String msg;
            boolean ok;
            try {
                if (!hasCredentials(a)) throw new Exception(com.mg4.launcher.L.it() ? "manca il token o la chiave" : "token or key missing");
                if (!onlineFrom(a)) throw new Exception(com.mg4.launcher.L.it() ? "nessuna rete" : "no network");
                VehicleClient vc = VehicleClient.instance;
                VehicleClient.State s = vc == null ? new VehicleClient.State() : vc.last();
                boolean charging = s.connected && VehicleClient.isCharging(s);
                Boolean dc = FastCharge.plugDc();
                JSONObject t = build(s, charging, charging && dc != null && dc, VehicleClient.parked());
                String[] res = post(a, t);
                ok = "ok".equals(res[0]);
                msg = res[1];
            } catch (Exception e) {
                ok = false;
                msg = e.getMessage() == null ? e.toString() : e.getMessage();
            }
            Diag.put("abrp.prova", (ok ? "ok" : "errore") + " · " + msg);
            final boolean fok = ok;
            final String fmsg = msg;
            new Handler(android.os.Looper.getMainLooper()).post(() -> r.done(fok, fmsg));
        }, "mg4-abrp-prova").start();
    }

    private static boolean onlineFrom(Context a) {
        Context keep = app;
        app = a;
        boolean o = online();
        app = keep == null ? a : keep;
        return o;
    }

    private static void send(JSONObject tlm, boolean test) {
        try {
            String[] r = post(app, tlm);
            boolean ok = "ok".equals(r[0]);
            lastAt = System.currentTimeMillis();
            lastOk = ok;
            lastMsg = ok ? "OK" : r[1];
            if (ok) {
                okCount++;
                fails = 0;
            } else if ("429".equals(r[0])) {
                waitUntil = System.currentTimeMillis() + 120_000;   // troppe richieste: 2 minuti di pausa
                Diag.put("abrp.invio", "troppe richieste (429): attesa 2 min");
            } else {
                fails++;
                if (fails >= 3) waitUntil = System.currentTimeMillis() + Math.min(600_000, 60_000L * fails);
                Diag.put("abrp.invio", "errore · " + r[1]);
            }
            if (ok && okCount % 20 == 1) Diag.put("abrp.invio", "ok · " + okCount + " invii · campi " + tlm.length());
        } catch (Exception e) {
            lastAt = System.currentTimeMillis();
            lastOk = false;
            lastMsg = e instanceof java.net.SocketTimeoutException ? "server non raggiungibile (timeout)"
                    : e instanceof java.net.UnknownHostException ? "nessuna rete" : String.valueOf(e.getMessage());
            fails++;
            if (fails >= 3) waitUntil = System.currentTimeMillis() + Math.min(600_000, 60_000L * fails);
            Diag.put("abrp.invio", "non inviato · " + lastMsg);
        }
    }

    /** [stato, messaggio]: stato "ok", "429", codice HTTP o "errore". Token e chiave non finiscono mai nei messaggi. */
    private static String[] post(Context c, JSONObject tlm) throws Exception {
        String key = apiKey(c), tok = token(c);
        String body = "api_key=" + URLEncoder.encode(key, "UTF-8") + "&token=" + URLEncoder.encode(tok, "UTF-8")
                + "&tlm=" + URLEncoder.encode(tlm.toString(), "UTF-8");
        HttpURLConnection h = (HttpURLConnection) new URL(URL_SEND).openConnection();
        h.setConnectTimeout(8000);
        h.setReadTimeout(8000);
        h.setDoOutput(true);
        h.setRequestMethod("POST");
        h.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        h.setRequestProperty("User-Agent", "RivelaMG4Launcher/1.0 (abrp)");
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        h.setFixedLengthStreamingMode(b.length);
        try (OutputStream os = h.getOutputStream()) {
            os.write(b);
        }
        int code = h.getResponseCode();
        String resp = read(code >= 400 ? h.getErrorStream() : h.getInputStream());
        if (code == 429) return new String[]{"429", "troppe richieste (429)"};
        String status = "", errors = "";
        try {
            JSONObject o = new JSONObject(resp);
            status = o.optString("status", "");
            Object err = o.opt("errors");
            if (err != null) errors = String.valueOf(err);
        } catch (Exception ignored) {
        }
        if (code == 200 && "ok".equalsIgnoreCase(status)) return new String[]{"ok", "OK"};
        String why = "HTTP " + code + (status.isEmpty() ? "" : " · " + status) + (errors.isEmpty() ? "" : " · " + errors);
        // per sicurezza: il token o la chiave non devono comparire nemmeno se il server li ripete
        if (!tok.isEmpty()) why = why.replace(tok, "***");
        if (!key.isEmpty()) why = why.replace(key, "***");
        if (why.length() > 160) why = why.substring(0, 160);
        return new String[]{code == 200 ? "errore" : String.valueOf(code), why};
    }

    private static String read(InputStream in) throws Exception {
        if (in == null) return "";
        try (InputStream i = in) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[2048];
            int n;
            while ((n = i.read(buf)) > 0) bo.write(buf, 0, n);
            return bo.toString("UTF-8");
        }
    }

    /** Riga di stato per le impostazioni. */
    public static String statusLine(Context c) {
        boolean it = com.mg4.launcher.L.it();
        if (!running) return it ? "Spento" : "Off";
        String t = lastAt == 0 ? (it ? "nessun invio ancora" : "no data sent yet")
                : (it ? "ultimo invio " : "last sent ") + new java.text.SimpleDateFormat("HH:mm:ss", Locale.ITALY).format(new java.util.Date(lastAt))
                + " · " + (lastOk ? "OK" : lastMsg);
        return t + " · " + okCount + (it ? " invii riusciti · " : " sent · ") + phase;
    }
}

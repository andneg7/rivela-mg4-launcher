package com.mg4.launcher.svc;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Sincronizzazione delle ricariche con la wallbox V2C dell'utente (24/11/2026, utente 09:21: «collegare il mio account
 * V2C con l'auto e matchare le sessioni»).
 * <p>API ufficiale per terzi di V2C ({@code https://v2c.cloud/kong/v2c_service}, documentata su api.v2charge.com):
 * <ul>
 * <li>{@code GET /pairings/me}: le wallbox dell'account (si usa la prima);</li>
 * <li>{@code GET /stadistic/device?deviceId=…&chargeDateStart=AAAA-MM-GG&chargeDateEnd=AAAA-MM-GG}: le sessioni (al
 * più 5 per risposta). {@code chargeDateEnd} è escluso (log del 27/11/2026: la richiesta 23→24 non dava la sessione del
 * 24/11 alle 0:24): si chiede un giorno alla volta, dal giorno al giorno dopo. Prima si chiedevano due giorni per volta
 * e un giorno su due non veniva mai letto (sessione del 27/11 alle 0:40 persa).</li>
 * </ul>
 * Chiave API dell'utente (v2c.cloud › API) nell'intestazione {@code apikey}: scritta da lui in auto, salvata solo nelle
 * preferenze private del launcher, mai nel log né nel repository. Limite di V2C: 1000 richieste al giorno; la prima
 * volta si leggono il mese scorso e questo (circa 60 richieste), poi solo gli ultimi tre giorni (4 richieste).
 * <p>Le sessioni lette vanno a {@link ChargeHistory#applyWallbox}. Si salta la sessione non finita e quella sotto
 * {@value #MIN_KWH} kWh (prove di pochi secondi).
 */
public final class V2cSync {
    private static final String BASE = "https://v2c.cloud/kong/v2c_service";
    private static final String PREFS = "v2c", K_KEY = "chiave", K_DEVICE = "wallbox", K_DEVICE_NAME = "nome",
            K_LAST = "ultima", K_FROM = "daGiorno", K_RESULT = "esito";
    private static final float MIN_KWH = 0.2f;
    /** sincronizzazione da sola: non più spesso di così */
    private static final long AUTO_EVERY_MS = 30 * 60_000L;
    private static final int TIMEOUT_MS = 15_000;

    private static volatile boolean busy;

    private V2cSync() { }

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** chiave scritta (la wallbox è collegata) */
    public static boolean linked(Context c) { return !sp(c).getString(K_KEY, "").isEmpty(); }

    public static boolean busy() { return busy; }

    /** ultima sincronizzazione (ms), 0 se mai */
    public static long last(Context c) { return sp(c).getLong(K_LAST, 0L); }

    /** esito dell'ultima sincronizzazione, da mostrare («17 sessioni · 15 abbinate · 2 aggiunte», o l'errore) */
    public static String result(Context c) { return sp(c).getString(K_RESULT, ""); }

    /** nome della wallbox (dall'account V2C), "" se non ancora letto */
    public static String deviceName(Context c) { return sp(c).getString(K_DEVICE_NAME, ""); }

    /** salva la chiave (spazi tolti) e ricomincia da capo; vuota scollega la wallbox */
    public static void setKey(Context c, String key) {
        String k = key == null ? "" : key.replaceAll("\\s+", "");
        sp(c).edit().putString(K_KEY, k).remove(K_DEVICE).remove(K_DEVICE_NAME).remove(K_FROM).remove(K_LAST)
                .putString(K_RESULT, "").apply();
        Diag.put("v2c.chiave", k.isEmpty() ? "scollegata" : "scritta (" + k.length() + " caratteri)");   // mai la chiave
    }

    /**
     * Sincronizza in sottofondo. {@code force} falso: solo se la wallbox è collegata e l'ultima volta è di più di
     * mezz'ora fa. {@code done} (può essere null) viene chiamato alla fine, sul thread della sincronizzazione.
     */
    public static void sync(Context c, boolean force, Runnable done) {
        final Context app = c.getApplicationContext();
        if (Demo.current() != null) return;   // demo dell'emulatore (24/11/2026): mai chiamate alla wallbox vera
        if (!linked(app) || busy) return;
        if (!force && System.currentTimeMillis() - last(app) < AUTO_EVERY_MS) return;
        busy = true;
        Thread t = new Thread(() -> {
            try {
                run(app);
            } catch (Throwable e) {
                save(app, "Errore: " + e.getClass().getSimpleName());
                Diag.put("v2c.errore", String.valueOf(e));
            } finally {
                busy = false;
                if (done != null) done.run();
            }
        }, "mg4-v2c");
        t.setDaemon(true);
        t.start();
    }

    private static void run(Context app) throws Exception {
        SharedPreferences sp = sp(app);
        String key = sp.getString(K_KEY, "");
        String device = sp.getString(K_DEVICE, "");
        if (device.isEmpty()) {
            Http r = get(BASE + "/pairings/me", key);
            if (r.code != 200) { fail(app, r, "wallbox"); return; }
            JSONArray a = array(r.body);
            if (a == null || a.length() == 0) { save(app, "Nessuna wallbox nell'account V2C"); Diag.put("v2c.wallbox", "nessuna"); return; }
            JSONObject o = a.getJSONObject(0);
            device = o.optString("deviceId", o.optString("id", ""));
            String name = o.optString("name", "");
            sp.edit().putString(K_DEVICE, device).putString(K_DEVICE_NAME, name).apply();
            Diag.put("v2c.wallbox", a.length() + " nell'account, uso " + device + (name.isEmpty() ? "" : " (" + name + ")"));
        }
        // dal primo giorno del mese scorso (la prima volta), poi dagli ultimi tre giorni
        Calendar day = Calendar.getInstance();
        String from = sp.getString(K_FROM, "");
        if (from.isEmpty()) {
            day.add(Calendar.MONTH, -1);
            day.set(Calendar.DAY_OF_MONTH, 1);
        } else {
            day.setTime(new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).parse(from));
        }
        Calendar today = Calendar.getInstance();
        List<ChargeHistory.WbSession> all = new ArrayList<>();
        int calls = 0, skipped = 0;
        boolean sample = false;
        while (!day.after(today)) {
            Calendar to = (Calendar) day.clone();
            to.add(Calendar.DAY_OF_MONTH, 1);
            Http r = get(BASE + "/stadistic/device?deviceId=" + URLEncoder.encode(device, "UTF-8")
                    + "&chargeDateStart=" + ymd(day) + "&chargeDateEnd=" + ymd(to), key);
            calls++;
            if (r.code != 200) { fail(app, r, "sessioni"); return; }
            JSONArray a = array(r.body);
            // V2C ne dà al più 5 per risposta: con 5 in un giorno qualcuna può mancare (non si può chiedere meno di un giorno)
            if (a != null && a.length() >= 5) Diag.put("v2c.avviso", "molte sessioni il " + ymd(day) + ": qualcuna può mancare");
            for (int i = 0; a != null && i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null) continue;
                if (!sample) {   // la prima sessione nel log, per controllare formato e unità (niente RFID)
                    sample = true;
                    Diag.put("v2c.esempio", "inizio " + o.opt("startChargeDate") + " · fine " + o.opt("endChargeDate")
                            + " · energia " + o.opt("energy") + " · costo " + o.opt("cost") + " · finita " + o.opt("finished"));
                }
                ChargeHistory.WbSession w = session(o);
                if (w == null) { skipped++; continue; }
                boolean dup = false;
                for (ChargeHistory.WbSession x : all) dup |= x.id.equals(w.id);
                if (!dup) all.add(w);
            }
            day.add(Calendar.DAY_OF_MONTH, 1);   // un giorno alla volta: chargeDateEnd è escluso
        }
        int[] res = ChargeHistory.applyWallbox(all);
        Calendar next = Calendar.getInstance();
        next.add(Calendar.DAY_OF_MONTH, -3);
        sp.edit().putString(K_FROM, ymd(next)).apply();
        String msg = all.size() + (all.size() == 1 ? " sessione letta" : " sessioni lette")
                + (res[0] + res[1] == 0 ? " · niente di nuovo" : (res[0] > 0 ? " · " + res[0] + " abbinate" : "") + (res[1] > 0 ? " · " + res[1] + " aggiunte" : ""));
        save(app, msg);
        Diag.put("v2c.sync", msg + " · " + calls + " richieste" + (skipped > 0 ? " · " + skipped + " saltate (non finite o sotto 0,2 kWh)" : ""));
    }

    /** una sessione dalla risposta di V2C, null se non finita, troppo piccola o con i tempi non leggibili */
    private static ChargeHistory.WbSession session(JSONObject o) {
        if (o.has("finished") && !o.optBoolean("finished", true)) return null;
        long a = time(o.opt("startChargeDate")), b = time(o.opt("endChargeDate"));
        if (a <= 0 || b < a) return null;
        float kwh = (float) o.optDouble("energy", Double.NaN);
        if (Float.isNaN(kwh)) return null;
        if (kwh > 300f) kwh /= 1000f;   // in Wh (la documentazione non dice l'unità; le statistiche sono in kWh)
        if (kwh < MIN_KWH) return null;
        double c = o.optDouble("cost", Double.NaN);
        float cost = Double.isNaN(c) || c <= 0 ? Float.NaN : (float) c;   // 0 o niente: tariffa non impostata
        String id = o.optString("idCharge", "");
        if (id.isEmpty()) id = o.optString("id", "");
        if (id.isEmpty()) id = "t" + a;
        return new ChargeHistory.WbSession(id.replace('|', '_').replace('+', '_'), a, b, kwh, cost);
    }

    /** un tempo di V2C: numero (secondi o ms) o testo ISO 8601 (con o senza fuso; senza vale l'ora locale) */
    static long time(Object v) {
        if (v == null || v == JSONObject.NULL) return 0;
        if (v instanceof Number) {
            long n = ((Number) v).longValue();
            return n < 100_000_000_000L ? n * 1000L : n;
        }
        String s = v.toString().trim();
        if (s.isEmpty()) return 0;
        if (s.matches("\\d{9,13}")) return time(Long.parseLong(s));
        String[] zoned = {"yyyy-MM-dd'T'HH:mm:ss.SSSX", "yyyy-MM-dd'T'HH:mm:ssX", "yyyy-MM-dd'T'HH:mmX"};
        String[] local = {"yyyy-MM-dd'T'HH:mm:ss.SSS", "yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd'T'HH:mm"};
        for (String f : zoned) {
            try { return new SimpleDateFormat(f, Locale.ROOT).parse(s).getTime(); } catch (Exception ignored) { /* formato successivo */ }
        }
        for (String f : local) {
            try {
                SimpleDateFormat d = new SimpleDateFormat(f, Locale.ROOT);
                d.setTimeZone(TimeZone.getDefault());
                return d.parse(s).getTime();
            } catch (Exception ignored) { /* formato successivo */ }
        }
        Diag.put("v2c.data", "formato non letto: " + s);
        return 0;
    }

    private static String ymd(Calendar c) {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(c.getTime());
    }

    /** l'elenco nella risposta: un array, o il primo array dentro un oggetto («data», «items»…) */
    private static JSONArray array(String body) {
        try {
            String b = body == null ? "" : body.trim();
            if (b.startsWith("[")) return new JSONArray(b);
            if (!b.startsWith("{")) return null;
            JSONObject o = new JSONObject(b);
            for (String k : new String[]{"data", "items", "results", "stadistics", "statistics", "charges"}) {
                JSONArray a = o.optJSONArray(k);
                if (a != null) return a;
            }
            java.util.Iterator<String> it = o.keys();
            while (it.hasNext()) {
                JSONArray a = o.optJSONArray(it.next());
                if (a != null) return a;
            }
            JSONArray one = new JSONArray();   // un oggetto solo
            if (o.has("startChargeDate")) one.put(o);
            return one;
        } catch (Exception e) {
            Diag.put("v2c.risposta", "non letta: " + e.getMessage());
            return null;
        }
    }

    private static void fail(Context app, Http r, String what) {
        String msg = r.code == 401 || r.code == 403 ? "Chiave V2C non valida"
                : r.code == 429 ? "Troppe richieste a V2C oggi, riprovo domani"
                : r.code < 0 ? "V2C non raggiungibile (rete?)" : "Errore V2C " + r.code;
        save(app, msg);
        Diag.put("v2c.errore", what + ": " + r.code + " " + (r.body == null ? "" : r.body.substring(0, Math.min(160, r.body.length()))));
    }

    private static void save(Context app, String result) {
        sp(app).edit().putLong(K_LAST, System.currentTimeMillis()).putString(K_RESULT, result).apply();
    }

    private static final class Http {
        final int code;
        final String body;

        Http(int code, String body) { this.code = code; this.body = body; }
    }

    private static Http get(String url, String key) {
        HttpURLConnection h = null;
        try {
            h = (HttpURLConnection) new URL(url).openConnection();
            h.setConnectTimeout(TIMEOUT_MS);
            h.setReadTimeout(TIMEOUT_MS);
            h.setRequestProperty("apikey", key);
            h.setRequestProperty("Accept", "application/json");
            int code = h.getResponseCode();
            InputStream in = code >= 400 ? h.getErrorStream() : h.getInputStream();
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            if (in != null) {
                byte[] buf = new byte[8192];
                for (int n; (n = in.read(buf)) > 0; ) b.write(buf, 0, n);
                in.close();
            }
            return new Http(code, b.toString("UTF-8"));
        } catch (Exception e) {
            Diag.put("v2c.rete", String.valueOf(e));
            return new Http(-1, null);
        } finally {
            if (h != null) h.disconnect();
        }
    }
}

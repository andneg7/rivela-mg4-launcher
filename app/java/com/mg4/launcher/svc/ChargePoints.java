package com.mg4.launcher.svc;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 27/11/2026 (Chat E, miniapp «EV routes», passo 1): colonnine vicine da Open Charge Map (API v3, dati CC BY 4.0).
 * La chiave è quella unica dell'APK (OcmConfig, dal 29/11) oppure quella personale in {@link SecretStore} («ocmChiave»),
 * che ha la precedenza; mai nel repository né nei log; va nell'header
 * X-API-Key e non nell'indirizzo. L'ultima ricerca si salva già ridotta (solo i campi usati) in
 * Documenti/RivelaMG4/ev-routes-ultima-ricerca.json, così senza rete si vede ancora.
 */
public final class ChargePoints {
    public static final String SECRET = "ocmChiave";
    private static final String API = "https://api.openchargemap.io/v3/poi/";
    private static final File CACHE = new File(DocsFile.DIR, "ev-routes-ultima-ricerca.json");
    private static final int MAX_RESULTS = 60;

    private ChargePoints() { }

    /** Una colonnina (un «POI» di Open Charge Map). */
    public static final class Point {
        public String id = "", name = "", address = "", town = "", operator = "", cost = "";
        public double lat, lon;
        /** distanza in linea d'aria dalla posizione attuale, ricalcolata a ogni apertura */
        public double km;
        public float maxKw;
        public boolean dc;
        /** almeno una presa CCS o Tipo 2 (quelle dell'MG4) */
        public boolean fits;
        /** false solo se Open Charge Map la dà fuori servizio */
        public boolean working = true;
        public int points;
        /** prese raggruppate, es. «CCS 2× 150 kW · Tipo 2 2× 22 kW» */
        public String plugs = "";
    }

    /** Una ricerca: dove e quando, e le colonnine trovate. */
    public static final class Search {
        public long at;
        public double lat, lon;
        public int radiusKm;
        public List<Point> points = new ArrayList<>();
    }

    /** Chiave da usare: quella personale (tasto «Chiave») se c'è, altrimenti quella unica messa nell'APK. */
    public static String key(Context c) {
        String own = personalKey(c);
        return own.isEmpty() ? builtInKey() : own;
    }

    /** Chiave inserita a mano con il tasto «Chiave» (vuota se non c'è). */
    public static String personalKey(Context c) { return SecretStore.get(c, SECRET); }

    /** Da dove viene la chiave, per i log (mai la chiave): «personale», «integrata» o «nessuna». */
    public static String keySource(Context c) {
        if (!personalKey(c).isEmpty()) return "personale";
        return builtInKey().isEmpty() ? "nessuna" : "integrata";
    }

    private static String builtIn;

    /**
     * 29/11/2026 (Chat E, chiave unica): chiave Open Charge Map dell'utente messa da build.sh nella classe generata
     * OcmConfig (secret OCM_KEY, offuscata come i token, mai in git). Letta per reflection: se build.sh non la
     * genera (APK compilato senza OCM_KEY) il launcher si compila lo stesso e resta solo la chiave personale.
     */
    public static synchronized String builtInKey() {
        if (builtIn != null) return builtIn;
        String k = "";
        try {
            java.lang.reflect.Method m = Class.forName("com.mg4.launcher.svc.OcmConfig").getDeclaredMethod("key");
            m.setAccessible(true);
            Object v = m.invoke(null);
            if (v instanceof String) k = ((String) v).trim();
        } catch (ClassNotFoundException e) {
            // previsto: APK compilato senza la chiave unica
        } catch (Exception e) {
            Diag.put("evroutes.chiave.integrata", "non letta: " + e.getClass().getSimpleName());
        }
        builtIn = k;
        return k;
    }

    /** Distanza in linea d'aria in km (formula dell'emisenoverso). */
    public static double distanceKm(double lat1, double lon1, double lat2, double lon2) {
        double r = 6371.0, dLat = Math.toRadians(lat2 - lat1), dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 2 * r * Math.asin(Math.min(1, Math.sqrt(a)));
    }

    /** Distanze da (lat, lon) e ordine dalla più vicina. */
    public static void sortFrom(Search s, double lat, double lon) {
        for (Point p : s.points) p.km = distanceKm(lat, lon, p.lat, p.lon);
        Collections.sort(s.points, (a, b) -> Double.compare(a.km, b.km));
    }

    /** Ricerca in rete (da chiamare fuori dal thread principale). Se va a buon fine, la salva come ultima. */
    public static Search fetch(Context c, double lat, double lon, int radiusKm) throws Exception {
        String k = key(c);
        if (k.isEmpty()) throw new Exception(com.mg4.launcher.L.it() ? "manca la chiave" : "key missing");
        String url = String.format(Locale.ROOT, "%s?output=json&latitude=%.5f&longitude=%.5f&distance=%d&distanceunit=KM"
                + "&maxresults=%d&compact=false&verbose=false", API, lat, lon, radiusKm, MAX_RESULTS);
        long t0 = System.currentTimeMillis();
        String body = get(url, k);
        JSONArray arr = new JSONArray(body);
        Search s = new Search();
        s.at = System.currentTimeMillis();
        s.lat = lat;
        s.lon = lon;
        s.radiusKm = radiusKm;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            Point p = parse(o);
            if (p != null) s.points.add(p);
        }
        sortFrom(s, lat, lon);
        Diag.put("evroutes.ricerca", s.points.size() + " colonnine entro " + radiusKm + " km, " + body.length() / 1024 + " KB, "
                + (System.currentTimeMillis() - t0) + " ms");
        DocsFile.write(c.getApplicationContext(), CACHE, toJson(s).toString(), "evroutes.salvataggio", "evroutes.permesso");
        return s;
    }

    /** Ultima ricerca salvata, o null (da chiamare fuori dal thread principale: legge un file). */
    public static Search cached(Context c) {
        String j = DocsFile.read(c.getApplicationContext(), CACHE, "evroutes.lettura", "evroutes.permesso");
        if (j == null) return null;
        try {
            JSONObject o = new JSONObject(j);
            Search s = new Search();
            s.at = o.optLong("at");
            s.lat = o.optDouble("lat");
            s.lon = o.optDouble("lon");
            s.radiusKm = o.optInt("radius", 30);
            JSONArray a = o.optJSONArray("points");
            if (a != null) for (int i = 0; i < a.length(); i++) {
                JSONObject q = a.optJSONObject(i);
                if (q == null) continue;
                Point p = new Point();
                p.id = q.optString("id");
                p.name = q.optString("name");
                p.address = q.optString("address");
                p.town = q.optString("town");
                p.operator = q.optString("operator");
                p.cost = q.optString("cost");
                p.lat = q.optDouble("lat");
                p.lon = q.optDouble("lon");
                p.maxKw = (float) q.optDouble("kw", 0);
                p.dc = q.optBoolean("dc");
                p.fits = q.optBoolean("fits", true);
                p.working = q.optBoolean("working", true);
                p.points = q.optInt("n");
                p.plugs = q.optString("plugs");
                s.points.add(p);
            }
            return s;
        } catch (Exception e) {
            Diag.put("evroutes.lettura", "file non valido: " + e.getClass().getSimpleName());
            return null;
        }
    }

    private static JSONObject toJson(Search s) throws Exception {
        JSONObject o = new JSONObject();
        o.put("at", s.at).put("lat", s.lat).put("lon", s.lon).put("radius", s.radiusKm);
        JSONArray a = new JSONArray();
        for (Point p : s.points) {
            a.put(new JSONObject().put("id", p.id).put("name", p.name).put("address", p.address).put("town", p.town)
                    .put("operator", p.operator).put("cost", p.cost).put("lat", p.lat).put("lon", p.lon).put("kw", p.maxKw)
                    .put("dc", p.dc).put("fits", p.fits).put("working", p.working).put("n", p.points).put("plugs", p.plugs));
        }
        o.put("points", a);
        return o;
    }

    private static Point parse(JSONObject o) {
        JSONObject ai = o.optJSONObject("AddressInfo");
        if (ai == null || !ai.has("Latitude") || !ai.has("Longitude")) return null;
        Point p = new Point();
        p.id = String.valueOf(o.optInt("ID"));
        p.lat = ai.optDouble("Latitude");
        p.lon = ai.optDouble("Longitude");
        p.name = clean(ai.optString("Title"));
        p.address = clean(ai.optString("AddressLine1"));
        p.town = clean(ai.optString("Town"));
        JSONObject op = o.optJSONObject("OperatorInfo");
        if (op != null) p.operator = clean(op.optString("Title"));
        // Open Charge Map usa «(Unknown Operator)» e simili quando non lo sa
        if (p.operator.startsWith("(") || p.operator.toLowerCase(Locale.ROOT).contains("unknown")) p.operator = "";
        p.cost = clean(o.optString("UsageCost"));
        JSONObject st = o.optJSONObject("StatusType");
        if (st != null && st.has("IsOperational") && !st.isNull("IsOperational")) p.working = st.optBoolean("IsOperational", true);
        p.points = o.optInt("NumberOfPoints", 0);
        JSONArray cs = o.optJSONArray("Connections");
        Map<String, Integer> groups = new LinkedHashMap<>();
        boolean fits = false;
        int plugCount = 0;
        if (cs != null) for (int i = 0; i < cs.length(); i++) {
            JSONObject cn = cs.optJSONObject(i);
            if (cn == null) continue;
            JSONObject ct = cn.optJSONObject("ConnectionType");
            String plug = shortPlug(ct == null ? "" : ct.optString("Title"));
            if ("CCS".equals(plug) || plug.startsWith("Tipo 2") || plug.startsWith("Type 2")) fits = true;
            float kw = (float) cn.optDouble("PowerKW", 0);
            if (Float.isNaN(kw)) kw = 0;
            int ctId = cn.optInt("CurrentTypeID", 0);
            JSONObject cur = cn.optJSONObject("CurrentType");
            if (ctId == 0 && cur != null) ctId = cur.optInt("ID", 0);
            // corrente continua: tipo 30 di Open Charge Map, oppure una presa che è solo DC
            boolean isDc = ctId == 30 || "CCS".equals(plug) || "CHAdeMO".equals(plug);
            if (kw > p.maxKw) {
                p.maxKw = kw;
                p.dc = isDc;
            } else if (p.maxKw == 0 && isDc) {
                p.dc = true;
            }
            int q = Math.max(1, cn.optInt("Quantity", 1));
            plugCount += q;
            String g = plug + "|" + Math.round(kw);
            Integer old = groups.get(g);
            groups.put(g, (old == null ? 0 : old) + q);
        }
        // senza prese elencate non si sa: la si lascia normale
        p.fits = fits || groups.isEmpty();
        if (p.points <= 0) p.points = plugCount;
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Integer> e : groups.entrySet()) {
            String[] k = e.getKey().split("\\|", 2);
            if (sb.length() > 0) sb.append("  ·  ");
            sb.append(k[0]);
            if (e.getValue() > 1) sb.append(' ').append(e.getValue()).append('×');
            if (!"0".equals(k[1])) sb.append(' ').append(k[1]).append(" kW");
        }
        p.plugs = sb.toString();
        if (p.name.isEmpty()) p.name = p.address.isEmpty() ? (com.mg4.launcher.L.it() ? "Colonnina" : "Charger") : p.address;
        return p;
    }

    /** nome breve della presa */
    static String shortPlug(String title) {
        String s = title == null ? "" : title.trim();
        String l = s.toLowerCase(Locale.ROOT);
        boolean it = com.mg4.launcher.L.it();
        if (l.contains("ccs")) return "CCS";
        if (l.contains("chademo")) return "CHAdeMO";
        if (l.contains("tesla")) return "Tesla";
        if (l.contains("type 2") || l.contains("mennekes")) return it ? "Tipo 2" : "Type 2";
        if (l.contains("type 1") || l.contains("j1772")) return it ? "Tipo 1" : "Type 1";
        if (l.contains("schuko") || l.contains("cee 7")) return "Schuko";
        if (l.contains("type 3")) return it ? "Tipo 3" : "Type 3";
        if (s.isEmpty() || l.contains("unknown")) return it ? "Presa" : "Plug";
        return s.length() > 14 ? s.substring(0, 14) : s;
    }

    private static String clean(String s) {
        if (s == null || "null".equals(s)) return "";
        return s.replace('\n', ' ').replace('\r', ' ').trim();
    }

    private static String get(String url, String key) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(20000);
        c.setRequestProperty("User-Agent", "RivelaMG4Launcher/1.0 (ev-routes)");
        c.setRequestProperty("X-API-Key", key);
        try {
            int code = c.getResponseCode();
            if (code == 401 || code == 403) throw new Exception(com.mg4.launcher.L.it() ? "chiave non accettata (" + code + ")"
                    : "key not accepted (" + code + ")");
            if (code != 200) throw new Exception("server " + code);
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] b = new byte[8192];
                int n;
                while ((n = in.read(b)) > 0) bo.write(b, 0, n);
                return bo.toString("UTF-8");
            }
        } finally {
            c.disconnect();
        }
    }
}

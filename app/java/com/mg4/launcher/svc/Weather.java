package com.mg4.launcher.svc;

import android.content.Context;
import android.content.SharedPreferences;
import android.location.Location;
import android.location.LocationManager;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;

/**
 * 1.0.1.110: dati del meteo per la schermata Meteo del launcher (al posto dell'app MG).
 * Posizione: GPS dell'auto (LocationManager; il permesso se lo concede il launcher con la firma platform), altrimenti
 * l'ultima posizione salvata. Previsioni: Open-Meteo (gratuito, senza chiave). Nome del luogo: Nominatim
 * (OpenStreetMap). L'ultima risposta resta salvata e si mostra anche senza rete.
 */
public final class Weather {
    public static final class Hour {
        public long time;
        public double temp;
        public int code, rain;
        public boolean day;
    }

    public static final class Day {
        public long date;
        public double min, max;
        public int code, rain;
        public String sunrise = "", sunset = "";
        public double uv;
    }

    public static final class Data {
        public String place = "";
        public double temp, feels, wind;
        public int code, humidity, windDir;
        public boolean day = true;
        public long fetchedAt;
        public Hour[] hours = new Hour[0];
        public Day[] days = new Day[0];
    }

    private Weather() { }

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE);
    }

    /** Ultimi dati salvati (null se mai letti). */
    public static Data cached(Context c) {
        String j = sp(c).getString("meteo.json", null);
        String place = sp(c).getString("meteo.luogo", "");
        if (j == null) return null;
        try {
            Data d = parse(new JSONObject(j));
            d.place = place;
            d.fetchedAt = sp(c).getLong("meteo.ora", 0);
            return d;
        } catch (Exception e) {
            return null;
        }
    }

    /** Posizione dell'auto: GPS, rete, passiva; altrimenti l'ultima salvata. null se non c'è niente. */
    public static double[] location(Context c) {
        try {
            if (c.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                android.content.pm.PackageManager pm = c.getPackageManager();
                pm.getClass().getMethod("grantRuntimePermission", String.class, String.class, android.os.UserHandle.class)
                        .invoke(pm, c.getPackageName(), android.Manifest.permission.ACCESS_FINE_LOCATION, android.os.Process.myUserHandle());
            }
        } catch (Throwable e) {
            Diag.error("meteo.permesso", e.toString());
        }
        Location best = null;
        try {
            LocationManager lm = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
            for (String p : lm.getProviders(false)) {
                try {
                    @SuppressWarnings("MissingPermission") Location l = lm.getLastKnownLocation(p);
                    if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
                } catch (SecurityException ignored) {
                }
            }
        } catch (Throwable e) {
            Diag.error("meteo.posizione", e.toString());
        }
        // 14/12: il GPS dell'auto in ascolto (CarLocation) può essere più recente dell'ultima nota del sistema
        Location live = CarLocation.last();
        if (live != null && (best == null || live.getTime() > best.getTime())) best = live;
        SharedPreferences s = sp(c);
        if (best != null) {
            s.edit().putFloat("meteo.lat", (float) best.getLatitude()).putFloat("meteo.lon", (float) best.getLongitude()).apply();
            Diag.put("meteo.posizione", String.format(Locale.ROOT, "%.3f, %.3f (%s, %d min fa)", best.getLatitude(), best.getLongitude(),
                    best.getProvider(), (System.currentTimeMillis() - best.getTime()) / 60000));
            return new double[]{best.getLatitude(), best.getLongitude()};
        }
        if (s.contains("meteo.lat")) {
            Diag.put("meteo.posizione", "ultima salvata");
            return new double[]{s.getFloat("meteo.lat", 0), s.getFloat("meteo.lon", 0)};
        }
        Diag.put("meteo.posizione", "nessuna posizione salvata");
        return null;
    }

    /** distanza in km tra due punti (approssimata, basta per decidere se rifare il meteo) */
    private static double km(double la1, double lo1, double la2, double lo2) {
        float[] r = new float[1];
        Location.distanceBetween(la1, lo1, la2, lo2, r);
        return r[0] / 1000.0;
    }

    /**
     * 14/12: true se l'auto è a più di 10 km dal punto dell'ultimo meteo scaricato: il riquadro e la schermata
     * rifanno il meteo anche se i dati sono ancora «freschi» (prima si aspettavano 30 minuti, e in autostrada
     * si cambia provincia molto prima). Solo lettura, non salva niente.
     */
    public static boolean moved(Context c) {
        SharedPreferences s = sp(c);
        if (!s.contains("meteo.fLat")) return false;
        Location best = CarLocation.last();
        try {
            LocationManager lm = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
            for (String p : lm.getProviders(true)) {
                try {
                    @SuppressWarnings("MissingPermission") Location l = lm.getLastKnownLocation(p);
                    if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
                } catch (SecurityException ignored) {
                    // permesso non ancora concesso: la prima fetch lo chiede
                }
            }
        } catch (Throwable e) {
            Diag.error("meteo.spostato", e.toString());
        }
        if (best == null) return false;
        return km(best.getLatitude(), best.getLongitude(), s.getFloat("meteo.fLat", 0), s.getFloat("meteo.fLon", 0)) > 10;
    }

    /** 1.0.1.130: per il meteo (thread di sfondo): se non c'è nessuna posizione la si chiede adesso */
    private static double[] locationOrAsk(Context c) {
        double[] ll = location(c);
        if (ll != null) return ll;
        SharedPreferences s = sp(c);
        // nessuna posizione in memoria (succede se nessuna app ha ancora chiesto il GPS, es. auto di un tester):
        // la si chiede al GPS e alla rete, aspettando al massimo 25 s; se non arriva, posizione approssimativa dalla rete
        {
            Location l = askNow(c, 25_000);
            if (l != null) {
                s.edit().putFloat("meteo.lat", (float) l.getLatitude()).putFloat("meteo.lon", (float) l.getLongitude()).apply();
                Diag.put("meteo.posizione", String.format(Locale.ROOT, "chiesta ora: %.3f, %.3f (%s)", l.getLatitude(), l.getLongitude(), l.getProvider()));
                return new double[]{l.getLatitude(), l.getLongitude()};
            }
            double[] ip = byNetwork();
            if (ip != null) return ip;   // non si salva: appena c'è il GPS si usa quello
        }
        return null;
    }

    /** chiede una posizione nuova a GPS e rete e aspetta la prima (thread di sfondo) */
    @SuppressWarnings("MissingPermission")
    private static Location askNow(Context c, long waitMs) {
        LocationManager lm = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
        final Location[] got = new Location[1];
        final java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        android.location.LocationListener l = new android.location.LocationListener() {
            @Override public void onLocationChanged(Location loc) {
                if (got[0] == null) { got[0] = loc; done.countDown(); }
            }
            @Override public void onStatusChanged(String p, int st, android.os.Bundle b) { }
            @Override public void onProviderEnabled(String p) { }
            @Override public void onProviderDisabled(String p) { }
        };
        java.util.List<String> asked = new java.util.ArrayList<>();
        for (String p : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER}) {
            try {
                if (!lm.isProviderEnabled(p)) continue;
                lm.requestLocationUpdates(p, 1000, 0, l, Looper.getMainLooper());
                asked.add(p);
            } catch (Throwable ignored) {
            }
        }
        if (asked.isEmpty()) { Diag.put("meteo.posizione", "nessun fornitore di posizione attivo"); return null; }
        try {
            done.await(waitMs, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (InterruptedException ignored) {
        } finally {
            try { lm.removeUpdates(l); } catch (Throwable ignored) { }
        }
        if (got[0] == null) Diag.put("meteo.posizione", "chiesta a " + asked + ": niente in " + waitMs / 1000 + " s");
        return got[0];
    }

    /** posizione approssimativa (città) dall'indirizzo Internet: ipapi.co, poi ipwho.is */
    private static double[] byNetwork() {
        String[][] svc = {{"https://ipapi.co/json/", "latitude", "longitude", "city"}, {"https://ipwho.is/", "latitude", "longitude", "city"}};
        for (String[] v : svc) {
            try {
                JSONObject o = new JSONObject(get(v[0]));
                if (o.has(v[1]) && o.has(v[2])) {
                    double la = o.getDouble(v[1]), lo = o.getDouble(v[2]);
                    if (la == 0 && lo == 0) continue;
                    Diag.put("meteo.posizione", "approssimativa dalla rete: " + o.optString(v[3]) + " (" + v[0] + ")");
                    return new double[]{la, lo};
                }
            } catch (Throwable e) {
                Diag.put("meteo.posizioneRete", v[0] + " · " + e.getClass().getSimpleName());
            }
        }
        return null;
    }

    /** Scarica le previsioni (thread in background). Lancia un'eccezione con un messaggio leggibile se non riesce. */
    public static Data fetch(Context c) throws Exception {
        double[] ll = locationOrAsk(c);
        if (ll == null) throw new Exception(com.mg4.launcher.L.it() ? "posizione dell'auto non ancora disponibile" : "car position not available yet");
        String url = String.format(Locale.ROOT, "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f"
                + "&current=temperature_2m,apparent_temperature,relative_humidity_2m,weather_code,wind_speed_10m,wind_direction_10m,is_day"
                + "&hourly=temperature_2m,weather_code,precipitation_probability,is_day"
                + "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max,sunrise,sunset,uv_index_max"
                + "&timezone=auto&forecast_days=7&timeformat=unixtime", ll[0], ll[1]);
        String body = get(url);
        Data d = parse(new JSONObject(body));
        String place = placeName(ll[0], ll[1]);
        SharedPreferences s = sp(c);
        double away = s.contains("meteo.fLat") ? km(ll[0], ll[1], s.getFloat("meteo.fLat", 0), s.getFloat("meteo.fLon", 0)) : 0;
        // 14/12: il vecchio nome si tiene solo se si è fermi; se ci si è spostati un nome sbagliato è peggio di nessun nome
        if (place.isEmpty() && away < 10) place = s.getString("meteo.luogo", "");
        d.place = place;
        d.fetchedAt = System.currentTimeMillis();
        s.edit().putString("meteo.json", body).putString("meteo.luogo", place).putLong("meteo.ora", d.fetchedAt)
                .putFloat("meteo.fLat", (float) ll[0]).putFloat("meteo.fLon", (float) ll[1]).apply();
        Diag.put("meteo.ultimo", place + " · " + Math.round(d.temp) + "° · codice " + d.code
                + String.format(Locale.ROOT, " · %.3f, %.3f · spostato %.0f km", ll[0], ll[1], away));
        return d;
    }

    private static String placeName(double lat, double lon) {
        try {
            String j = get(String.format(Locale.ROOT,
                    "https://nominatim.openstreetmap.org/reverse?format=jsonv2&zoom=10&lat=%.4f&lon=%.4f&accept-language=%s",
                    lat, lon, com.mg4.launcher.L.it() ? "it" : "en"));
            JSONObject a = new JSONObject(j).optJSONObject("address");
            if (a != null) {
                for (String k : new String[]{"city", "town", "village", "municipality", "county"}) {
                    String v = a.optString(k, "");
                    if (!v.isEmpty()) return v;
                }
            }
        } catch (Exception e) {
            Diag.error("meteo.luogo", e.toString());
        }
        return "";
    }

    private static Data parse(JSONObject o) throws Exception {
        Data d = new Data();
        JSONObject cur = o.getJSONObject("current");
        d.temp = cur.optDouble("temperature_2m");
        d.feels = cur.optDouble("apparent_temperature");
        d.humidity = cur.optInt("relative_humidity_2m");
        d.code = cur.optInt("weather_code");
        d.wind = cur.optDouble("wind_speed_10m");
        d.windDir = cur.optInt("wind_direction_10m");
        d.day = cur.optInt("is_day", 1) == 1;
        long now = System.currentTimeMillis() / 1000;
        JSONObject h = o.getJSONObject("hourly");
        JSONArray ht = h.getJSONArray("time"), hT = h.getJSONArray("temperature_2m"), hC = h.getJSONArray("weather_code"),
                hP = h.getJSONArray("precipitation_probability"), hD = h.getJSONArray("is_day");
        java.util.ArrayList<Hour> hours = new java.util.ArrayList<>();
        for (int i = 0; i < ht.length() && hours.size() < 24; i++) {
            long t = ht.getLong(i);
            if (t < now - 3600) continue;
            Hour x = new Hour();
            x.time = t * 1000;
            x.temp = hT.optDouble(i);
            x.code = hC.optInt(i);
            x.rain = hP.optInt(i, 0);
            x.day = hD.optInt(i, 1) == 1;
            hours.add(x);
        }
        d.hours = hours.toArray(new Hour[0]);
        JSONObject dl = o.getJSONObject("daily");
        JSONArray dt = dl.getJSONArray("time");
        d.days = new Day[dt.length()];
        for (int i = 0; i < dt.length(); i++) {
            Day x = new Day();
            x.date = dt.getLong(i) * 1000;
            x.code = dl.getJSONArray("weather_code").optInt(i);
            x.max = dl.getJSONArray("temperature_2m_max").optDouble(i);
            x.min = dl.getJSONArray("temperature_2m_min").optDouble(i);
            x.rain = dl.getJSONArray("precipitation_probability_max").optInt(i, 0);
            x.uv = dl.getJSONArray("uv_index_max").optDouble(i, 0);
            x.sunrise = clock(dl.getJSONArray("sunrise").optLong(i, 0) * 1000);
            x.sunset = clock(dl.getJSONArray("sunset").optLong(i, 0) * 1000);
            d.days[i] = x;
        }
        return d;
    }

    private static String clock(long ms) {
        if (ms <= 0) return "";
        return new java.text.SimpleDateFormat("HH:mm", Locale.ITALY).format(new java.util.Date(ms));
    }

    private static String get(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(15000);
        c.setRequestProperty("User-Agent", "RivelaMG4Launcher/1.0 (meteo)");
        try {
            int code = c.getResponseCode();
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

    /** Descrizione del codice WMO. */
    public static String describe(int code) {
        boolean it = com.mg4.launcher.L.it();
        switch (code) {
            case 0: return it ? "Sereno" : "Clear";
            case 1: return it ? "Prevalentemente sereno" : "Mainly clear";
            case 2: return it ? "Parzialmente nuvoloso" : "Partly cloudy";
            case 3: return it ? "Coperto" : "Overcast";
            case 45: case 48: return it ? "Nebbia" : "Fog";
            case 51: case 53: case 55: return it ? "Pioviggine" : "Drizzle";
            case 56: case 57: return it ? "Pioviggine gelata" : "Freezing drizzle";
            case 61: return it ? "Pioggia debole" : "Light rain";
            case 63: return it ? "Pioggia" : "Rain";
            case 65: return it ? "Pioggia forte" : "Heavy rain";
            case 66: case 67: return it ? "Pioggia gelata" : "Freezing rain";
            case 71: case 73: case 75: case 77: return it ? "Neve" : "Snow";
            case 80: case 81: return it ? "Rovesci" : "Showers";
            case 82: return it ? "Rovesci forti" : "Heavy showers";
            case 85: case 86: return it ? "Rovesci di neve" : "Snow showers";
            case 95: return it ? "Temporale" : "Thunderstorm";
            case 96: case 99: return it ? "Temporale con grandine" : "Thunderstorm with hail";
            default: return "";
        }
    }
}

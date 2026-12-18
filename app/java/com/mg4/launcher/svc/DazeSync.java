package com.mg4.launcher.svc;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;

/**
 * Sincronizzazione delle ricariche con la wallbox Daze (Dazebox) dell'utente (18/12/2026, l'utente «1»: solo storico
 * sessioni, come per V2C).
 * <p><b>Accesso NON ufficiale.</b> Daze non pubblica nessuna API per terzi: si usa lo stesso cloud del suo portale web
 * (come fanno le integrazioni Home Assistant di terzi, lette solo come riferimento). Può cambiare senza preavviso.
 * <ul>
 * <li>Accesso: AWS Cognito, {@code USER_PASSWORD_AUTH}. La password serve una volta sola: si tiene solo il
 * <i>refresh token</i> (con l'email) nelle preferenze private; il token di accesso si rinnova da solo.</li>
 * <li>{@code GET /v3/users/<email>/networks}: i siti dell'account (si usa il primo);</li>
 * <li>{@code GET /v3/networks/<uid>/rechargeSessions?TotalLimit=1000}: le sessioni (id, inizio, fine, energia in Wh,
 * costo). La risposta è {@code {"data":[…]}}.</li>
 * </ul>
 * Non supportati: accesso con Google (non c'è password). Le sessioni lette vanno a {@link ChargeHistory#applyWallbox},
 * lo stesso punto di V2C. Mai nel log né nel repository: password, token, email.
 */
public final class DazeSync {
    private static final String API = "https://webapi.dazeservice.com/v3";
    private static final String COGNITO = "https://cognito-idp.eu-central-1.amazonaws.com/";
    private static final String CLIENT_ID = "4m0rp7oqarbrc3hn67ivvonba8";
    private static final String PREFS = "daze", K_EMAIL = "email", K_REFRESH = "refresh", K_NET = "sito",
            K_NET_NAME = "nome", K_LAST = "ultima", K_RESULT = "esito";
    private static final float MIN_KWH = 0.2f;
    /** sincronizzazione da sola: non più spesso di così */
    private static final long AUTO_EVERY_MS = 30 * 60_000L;
    private static final int TIMEOUT_MS = 15_000;

    private static volatile boolean busy;

    private DazeSync() { }

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** accesso fatto (c'è il refresh token) */
    public static boolean linked(Context c) { return !sp(c).getString(K_REFRESH, "").isEmpty(); }

    public static boolean busy() { return busy; }

    /** ora dell'ultima lettura (ms), 0 se mai */
    public static long last(Context c) { return sp(c).getLong(K_LAST, 0L); }

    /** esito dell'ultima lettura, in italiano («3 sessioni lette · 1 abbinate»); vuoto se mai */
    public static String result(Context c) { return sp(c).getString(K_RESULT, ""); }

    /** nome del sito Daze (vuoto se non c'è) */
    public static String siteName(Context c) { return sp(c).getString(K_NET_NAME, ""); }

    /** true se l'ultimo esito è un errore (accesso, rete…) */
    public static boolean failed(Context c) {
        String r = result(c);
        return r.startsWith("Errore") || r.startsWith("Accesso") || r.startsWith("Daze") || r.startsWith("Nessun");
    }

    /** scollega: si cancellano token ed email dall'auto */
    public static void unlink(Context c) {
        sp(c).edit().clear().apply();
        Diag.put("daze.accesso", "scollegato");
    }

    /**
     * Accede con email e password (una volta sola) e legge subito le sessioni. La password non si salva.
     * {@code done} (può essere null) viene chiamato alla fine, sul thread dell'accesso, con l'esito scritto.
     */
    public static void login(Context c, String email, String password, Runnable done) {
        final Context app = c.getApplicationContext();
        if (Demo.current() != null || busy) return;   // demo dell'emulatore: mai chiamate alla wallbox vera
        final String mail = email == null ? "" : email.trim();
        final String pass = password == null ? "" : password;
        busy = true;
        Thread t = new Thread(() -> {
            try {
                Http r = cognito("USER_PASSWORD_AUTH", new JSONObject()
                        .put("USERNAME", mail).put("PASSWORD", pass));
                JSONObject res = authResult(r);
                if (res == null) { failLogin(app, r); return; }
                String refresh = res.optString("RefreshToken", "");
                if (refresh.isEmpty()) {
                    save(app, "Accesso Daze: risposta senza token");
                    Diag.put("daze.errore", "login: manca il refresh token");
                    return;
                }
                sp(app).edit().clear().putString(K_EMAIL, mail).putString(K_REFRESH, refresh).apply();
                Diag.put("daze.accesso", "fatto (token salvato, password no)");   // mai email, password o token
                run(app, res.optString("AccessToken", ""));
            } catch (Throwable e) {
                save(app, "Errore: " + e.getClass().getSimpleName());
                Diag.put("daze.errore", String.valueOf(e));
            } finally {
                busy = false;
                if (done != null) done.run();
            }
        }, "mg4-daze");
        t.setDaemon(true);
        t.start();
    }

    /**
     * Sincronizza in sottofondo. {@code force} falso: solo se collegata e l'ultima volta è di più di mezz'ora fa.
     */
    public static void sync(Context c, boolean force, Runnable done) {
        final Context app = c.getApplicationContext();
        if (Demo.current() != null) return;
        if (!linked(app) || busy) return;
        if (!force && System.currentTimeMillis() - last(app) < AUTO_EVERY_MS) return;
        busy = true;
        Thread t = new Thread(() -> {
            try {
                String refresh = sp(app).getString(K_REFRESH, "");
                Http r = cognito("REFRESH_TOKEN_AUTH", new JSONObject().put("REFRESH_TOKEN", refresh));
                JSONObject res = authResult(r);
                if (res == null) { failLogin(app, r); return; }
                run(app, res.optString("AccessToken", ""));
            } catch (Throwable e) {
                save(app, "Errore: " + e.getClass().getSimpleName());
                Diag.put("daze.errore", String.valueOf(e));
            } finally {
                busy = false;
                if (done != null) done.run();
            }
        }, "mg4-daze");
        t.setDaemon(true);
        t.start();
    }

    private static void run(Context app, String token) throws Exception {
        SharedPreferences sp = sp(app);
        if (token.isEmpty()) { save(app, "Accesso Daze: risposta senza token"); Diag.put("daze.errore", "manca l'access token"); return; }
        String net = sp.getString(K_NET, "");
        if (net.isEmpty()) {
            String email = sp.getString(K_EMAIL, "");
            Http r = get(API + "/users/" + URLEncoder.encode(email, "UTF-8") + "/networks?includeStats=true", token);
            if (r.code != 200) { fail(app, r, "siti"); return; }
            JSONArray a = array(r.body);
            if (a == null || a.length() == 0) { save(app, "Nessun sito nell'account Daze"); Diag.put("daze.sito", "nessuno"); return; }
            JSONObject o = a.getJSONObject(0);
            net = o.optString("uid", "");
            if (net.isEmpty()) { save(app, "Errore: sito Daze senza codice"); Diag.put("daze.errore", "sito senza uid"); return; }
            sp.edit().putString(K_NET, net).putString(K_NET_NAME, o.optString("name", "")).apply();
            Diag.put("daze.sito", a.length() + " nell'account, uso il primo");
        }
        Http r = get(API + "/networks/" + URLEncoder.encode(net, "UTF-8") + "/rechargeSessions?TotalLimit=1000", token);
        if (r.code == 404) {   // l'account non ha lo storico (alcuni account Daze danno 404)
            save(app, "Daze: storico sessioni non disponibile");
            Diag.put("daze.errore", "sessioni: 404 (storico non disponibile per questo account)");
            return;
        }
        if (r.code != 200) { fail(app, r, "sessioni"); return; }
        JSONArray a = array(r.body);
        List<ChargeHistory.WbSession> all = new ArrayList<>();
        int skipped = 0;
        boolean sample = false;
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            if (!sample) {   // la prima sessione nel log per controllare formato e unità (niente email, niente seriali)
                sample = true;
                Diag.put("daze.esempio", "inizio " + o.opt("startDate") + " · fine " + o.opt("endDate") + " · Wh " + o.opt("energyInWh")
                        + " · costo " + o.opt("totalCost") + " " + o.opt("currency") + " · stato " + o.opt("status"));
            }
            ChargeHistory.WbSession w = session(o);
            if (w == null) { skipped++; continue; }
            boolean dup = false;
            for (ChargeHistory.WbSession x : all) dup |= x.id.equals(w.id);
            if (!dup) all.add(w);
        }
        int[] res = ChargeHistory.applyWallbox(all);
        String msg = all.size() + (all.size() == 1 ? " sessione letta" : " sessioni lette")
                + (res[0] + res[1] == 0 ? " · niente di nuovo" : (res[0] > 0 ? " · " + res[0] + " abbinate" : "") + (res[1] > 0 ? " · " + res[1] + " aggiunte" : ""));
        save(app, msg);
        Diag.put("daze.sync", msg + (skipped > 0 ? " · " + skipped + " saltate (non finite o sotto 0,2 kWh)" : ""));
    }

    /** una sessione dalla risposta di Daze, null se non finita, troppo piccola o con i tempi non leggibili */
    private static ChargeHistory.WbSession session(JSONObject o) {
        long a = V2cSync.time(o.opt("startDate")), b = V2cSync.time(o.opt("endDate"));
        if (a <= 0 || b < a) return null;   // senza fine = ancora in corso
        double wh = o.optDouble("energyInWh", Double.NaN);
        if (Double.isNaN(wh)) return null;
        float kwh = (float) (wh / 1000.0);
        if (kwh < MIN_KWH) return null;
        double c = o.optDouble("totalCost", Double.NaN);
        String cur = o.optString("currency", "");
        boolean euro = cur.isEmpty() || cur.equalsIgnoreCase("EUR") || cur.equals("€");
        float cost = Double.isNaN(c) || c <= 0 || !euro ? Float.NaN : (float) c;   // 0, altra valuta o niente: costo non noto
        String id = o.optString("sessionUid", "");
        if (id.isEmpty()) id = "t" + a;
        return new ChargeHistory.WbSession(("d" + id).replace('|', '_').replace('+', '_'), a, b, kwh, cost);
    }

    /** l'elenco nella risposta: dentro «data» oppure un array diretto */
    private static JSONArray array(String body) {
        try {
            String b = body == null ? "" : body.trim();
            if (b.startsWith("[")) return new JSONArray(b);
            if (!b.startsWith("{")) return null;
            return new JSONObject(b).optJSONArray("data");
        } catch (Exception e) {
            Diag.put("daze.risposta", "non letta: " + e.getMessage());
            return null;
        }
    }

    private static JSONObject authResult(Http r) {
        if (r.code != 200 || r.body == null) return null;
        try {
            return new JSONObject(r.body).optJSONObject("AuthenticationResult");   // assente se c'è una richiesta in più (MFA…)
        } catch (Exception e) {
            Diag.put("daze.risposta", "accesso non letto: " + e.getMessage());
            return null;
        }
    }

    private static void failLogin(Context app, Http r) {
        boolean bad = r.code == 400 || r.code == 401;
        // un 200 senza risultato è una richiesta in più di Cognito (MFA, cambio password): non gestita
        String msg = r.code == 200 ? "Accesso Daze: richiesta in più non gestita (verifica a due passaggi?)"
                : bad ? "Accesso Daze non riuscito (email o password?)"
                : r.code < 0 ? "Daze non raggiungibile (rete?)" : "Errore Daze " + r.code;
        save(app, msg);
        String type = "";
        try { type = new JSONObject(r.body == null ? "{}" : r.body).optString("__type", ""); } catch (Exception ignored) { /* corpo non JSON: resta vuoto */ }
        Diag.put("daze.errore", "accesso: " + r.code + " " + type);   // solo il tipo di errore, mai il corpo (può avere l'email)
        if (bad && linked(app) && type.contains("NotAuthorized")) {   // refresh token scaduto o revocato
            sp(app).edit().remove(K_REFRESH).apply();
            save(app, "Accesso Daze scaduto: collega di nuovo");
        }
    }

    private static void fail(Context app, Http r, String what) {
        String msg = r.code == 401 || r.code == 403 ? "Accesso Daze rifiutato"
                : r.code < 0 ? "Daze non raggiungibile (rete?)" : "Errore Daze " + r.code;
        save(app, msg);
        Diag.put("daze.errore", what + ": " + r.code + " " + (r.body == null ? "" : r.body.substring(0, Math.min(120, r.body.length()))));
    }

    private static void save(Context app, String result) {
        sp(app).edit().putLong(K_LAST, System.currentTimeMillis()).putString(K_RESULT, result).apply();
    }

    private static final class Http {
        final int code;
        final String body;

        Http(int code, String body) { this.code = code; this.body = body; }
    }

    private static Http cognito(String flow, JSONObject params) throws Exception {
        JSONObject body = new JSONObject().put("ClientId", CLIENT_ID).put("AuthFlow", flow).put("AuthParameters", params);
        HttpURLConnection h = null;
        try {
            h = (HttpURLConnection) new URL(COGNITO).openConnection();
            h.setConnectTimeout(TIMEOUT_MS);
            h.setReadTimeout(TIMEOUT_MS);
            h.setRequestMethod("POST");
            h.setDoOutput(true);
            h.setRequestProperty("Content-Type", "application/x-amz-json-1.1");
            h.setRequestProperty("X-Amz-Target", "AWSCognitoIdentityProviderService.InitiateAuth");
            OutputStream o = h.getOutputStream();
            o.write(body.toString().getBytes("UTF-8"));
            o.close();
            return read(h);
        } catch (java.io.IOException e) {
            Diag.put("daze.rete", e.getClass().getSimpleName());   // non l'eccezione intera: può contenere l'indirizzo
            return new Http(-1, null);
        } finally {
            if (h != null) h.disconnect();
        }
    }

    private static Http get(String url, String token) {
        HttpURLConnection h = null;
        try {
            h = (HttpURLConnection) new URL(url).openConnection();
            h.setConnectTimeout(TIMEOUT_MS);
            h.setReadTimeout(TIMEOUT_MS);
            h.setRequestProperty("Authorization", "Bearer " + token);
            h.setRequestProperty("Accept", "application/json");
            return read(h);
        } catch (Exception e) {
            Diag.put("daze.rete", e.getClass().getSimpleName());
            return new Http(-1, null);
        } finally {
            if (h != null) h.disconnect();
        }
    }

    private static Http read(HttpURLConnection h) throws java.io.IOException {
        int code = h.getResponseCode();
        InputStream in = code >= 400 ? h.getErrorStream() : h.getInputStream();
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        if (in != null) {
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) b.write(buf, 0, n);
            in.close();
        }
        return new Http(code, b.toString("UTF-8"));
    }
}

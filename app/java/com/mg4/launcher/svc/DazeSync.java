package com.mg4.launcher.svc;

import android.content.Context;
import android.content.SharedPreferences;

import com.mg4.launcher.L;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Sincronizzazione delle ricariche con la wallbox Daze (Dazebox) dell'utente (18/12/2026, l'utente «1»: solo storico
 * sessioni, come per V2C).
 * <p><b>Accesso NON ufficiale.</b> Daze non pubblica nessuna API per terzi: si usa lo stesso cloud del suo portale web
 * (come fanno le integrazioni Home Assistant di terzi, lette solo come riferimento). Può cambiare senza preavviso.
 * <ul>
 * <li>Accesso: AWS Cognito, {@code USER_PASSWORD_AUTH}. La password serve una volta sola: si tiene solo il
 * <i>refresh token</i> (con l'email) nelle preferenze private; il token di accesso si rinnova da solo.</li>
 * <li>{@code GET /v3/users/<email>/networks}: i siti dell'account (il primo che ha delle sessioni);</li>
 * <li>{@code GET /v4/networks/<uid>/rechargeSessions?chargesEndDate=…&page=0&pageSize=1000}: le sessioni ({@code id},
 * {@code startDate}, {@code endDate}, {@code totEnergy} in Wh, {@code computedEnergyCost}, {@code currency.code}).
 * La risposta è {@code {"data":{"items":[…]}}}. Il vecchio indirizzo {@code /v3} dà 404 (23/12/2026).</li>
 * </ul>
 * Non supportati: accesso con Google (non c'è password). Le sessioni lette vanno a {@link ChargeHistory#applyWallbox},
 * lo stesso punto di V2C. Mai nel log né nel repository: password, token, email.
 */
public final class DazeSync {
    private static final String API = "https://webapi.dazeservice.com/v3";
    /** solo lo storico delle sessioni: Daze l'ha spostato qui, il resto è rimasto su /v3 */
    private static final String API_SESSIONS = "https://webapi.dazeservice.com/v4";
    private static final String COGNITO = "https://cognito-idp.eu-central-1.amazonaws.com/";
    private static final String CLIENT_ID = "4m0rp7oqarbrc3hn67ivvonba8";
    private static final String PREFS = "daze", K_EMAIL = "email", K_REFRESH = "refresh", K_NET = "sito",
            K_NET_NAME = "nome", K_LAST = "ultima", K_RESULT = "esito", K_FAILED = "errore";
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

    /** esito dell'ultima lettura, nella lingua del momento («3 sessioni lette · 1 abbinate»); vuoto se mai */
    public static String result(Context c) { return sp(c).getString(K_RESULT, ""); }

    /** nome del sito Daze (vuoto se non c'è) */
    public static String siteName(Context c) { return sp(c).getString(K_NET_NAME, ""); }

    /** true se l'ultimo esito è un errore (accesso, rete…) */
    public static boolean failed(Context c) {
        if (sp(c).contains(K_FAILED)) return sp(c).getBoolean(K_FAILED, false);
        String r = result(c);   // esiti salvati da una versione precedente (solo italiano)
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
                    error(app, "Accesso Daze: risposta senza token", "Daze login: no token in the reply");
                    Diag.put("daze.errore", "login: manca il refresh token");
                    return;
                }
                sp(app).edit().clear().putString(K_EMAIL, mail).putString(K_REFRESH, refresh).apply();
                Diag.put("daze.accesso", "fatto (token salvato, password no)");   // mai email, password o token
                run(app, res.optString("AccessToken", ""));
            } catch (Throwable e) {
                error(app, "Errore: " + e.getClass().getSimpleName(), "Error: " + e.getClass().getSimpleName());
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
                error(app, "Errore: " + e.getClass().getSimpleName(), "Error: " + e.getClass().getSimpleName());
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
        if (token.isEmpty()) { error(app, "Accesso Daze: risposta senza token", "Daze login: no token in the reply"); Diag.put("daze.errore", "manca l'access token"); return; }
        JSONArray a = null;
        Http bad = null;   // primo errore diverso da 404
        String net = sp.getString(K_NET, "");
        if (!net.isEmpty()) {
            Http r = sessions(net, token);
            if (r.code == 200) a = array(r.body);
            else {
                logSessions(app, r, net, "sito salvato");
                if (r.code < 0) { fail(app, r, "sessioni"); return; }
                if (r.code != 404) bad = r;
            }
        }
        if (a == null || a.length() == 0) {   // nessun sito salvato, o non ha più lo storico: si provano tutti
            String email = sp.getString(K_EMAIL, "");
            Http r = get(API + "/users/" + URLEncoder.encode(email, "UTF-8") + "/networks?includeStats=true", token);
            if (r.code != 200) { fail(app, r, "siti"); return; }
            JSONArray sites = array(r.body);
            if (sites == null || sites.length() == 0) { error(app, "Nessun sito nell'account Daze", "No site in the Daze account"); Diag.put("daze.sito", "nessuno"); return; }
            int n = sites.length();
            Diag.put("daze.sito", n + " nell'account");
            for (int i = 0; i < n; i++) {
                JSONObject o = sites.optJSONObject(i);
                String uid = o == null ? "" : o.optString("uid", "");
                String which = "sito " + (i + 1) + " di " + n;   // nel log mai nome o codice del sito
                if (uid.isEmpty()) { Diag.put("daze.errore", which + ": senza uid"); continue; }
                if (uid.equals(net)) continue;   // già provato sopra
                Http s = sessions(uid, token);
                if (s.code != 200) {
                    logSessions(app, s, uid, which);
                    if (s.code < 0) { fail(app, s, "sessioni"); return; }
                    if (s.code != 404 && bad == null) bad = s;
                    continue;
                }
                JSONArray got = array(s.body);
                Diag.put("daze.sito", which + ": " + (got == null ? 0 : got.length()) + " sessioni");
                if (got == null) continue;
                if (got.length() > 0) {
                    a = got;
                    sp.edit().putString(K_NET, uid).putString(K_NET_NAME, o.optString("name", "")).apply();
                    break;
                }
                if (a == null) a = got;   // sito vuoto: non si salva, la prossima volta si riprova
            }
        }
        if (a == null) {
            if (bad != null) fail(app, bad, "sessioni");
            else error(app, "Daze: storico sessioni non disponibile", "Daze: session history unavailable");   // 404 ovunque
            return;
        }
        List<ChargeHistory.WbSession> all = new ArrayList<>();
        int skipped = 0;
        boolean sample = false;
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            if (!sample) {   // la prima sessione nel log per controllare formato e unità (niente email, niente seriali)
                sample = true;
                Diag.put("daze.esempio", "inizio " + o.opt("startDate") + " · fine " + o.opt("endDate") + " · Wh " + o.opt("totEnergy")
                        + " · costo " + o.opt("computedEnergyCost") + " " + currency(o));
            }
            ChargeHistory.WbSession w = session(o);
            if (w == null) { skipped++; continue; }
            boolean dup = false;
            for (ChargeHistory.WbSession x : all) dup |= x.id.equals(w.id);
            if (!dup) all.add(w);
        }
        int[] res = ChargeHistory.applyWallbox(all);
        boolean it = L.it();
        String msg = all.size() + (all.size() == 1 ? (it ? " sessione letta" : " session read") : (it ? " sessioni lette" : " sessions read"))
                + (res[0] + res[1] == 0 ? (it ? " · niente di nuovo" : " · nothing new")
                : (res[0] > 0 ? " · " + res[0] + (it ? " abbinate" : " matched") : "") + (res[1] > 0 ? " · " + res[1] + (it ? " aggiunte" : " added") : ""));
        save(app, msg, false);
        Diag.put("daze.sync", msg + (skipped > 0 ? " · " + skipped + " saltate (non finite o sotto 0,2 kWh)" : ""));
    }

    /** una sessione dalla risposta di Daze, null se non finita, troppo piccola o con i tempi non leggibili */
    private static ChargeHistory.WbSession session(JSONObject o) {
        long a = time(o.opt("startDate")), b = time(o.opt("endDate"));
        if (a <= 0 || b < a) return null;   // senza fine = ancora in corso
        double wh = o.optDouble("totEnergy", Double.NaN);
        if (Double.isNaN(wh)) return null;
        float kwh = (float) (wh / 1000.0);
        if (kwh < MIN_KWH) return null;
        double c = o.optDouble("computedEnergyCost", Double.NaN);
        String cur = currency(o);
        boolean euro = cur.isEmpty() || cur.equalsIgnoreCase("EUR") || cur.equals("€");
        float cost = Double.isNaN(c) || c <= 0 || !euro ? Float.NaN : (float) c;   // 0, altra valuta o niente: costo non noto
        String id = o.optString("id", "");
        if (id.isEmpty()) id = "t" + a;
        return new ChargeHistory.WbSession(("d" + id).replace('|', '_').replace('+', '_'), a, b, kwh, cost);
    }

    /** data e ora di Daze: i decimali dei secondi oltre i millesimi si tolgono, altrimenti verrebbero letti come millisecondi */
    private static long time(Object v) {
        return V2cSync.time(v instanceof String ? ((String) v).replaceFirst("(\\.\\d{3})\\d+", "$1") : v);
    }

    /** codice della valuta della sessione («EUR»), vuoto se manca */
    private static String currency(JSONObject o) {
        JSONObject c = o.optJSONObject("currency");
        return c == null ? "" : c.optString("code", "");
    }

    /** l'elenco nella risposta: dentro «data», dentro «data.items» (sessioni) oppure un array diretto */
    private static JSONArray array(String body) {
        try {
            String b = body == null ? "" : body.trim();
            if (b.startsWith("[")) return new JSONArray(b);
            if (!b.startsWith("{")) return null;
            JSONObject root = new JSONObject(b);
            JSONObject page = root.optJSONObject("data");
            return page != null ? page.optJSONArray("items") : root.optJSONArray("data");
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
        if (r.code == 200) error(app, "Accesso Daze: richiesta in più non gestita (verifica a due passaggi?)", "Daze login: extra step not supported (two-step verification?)");
        else if (bad) error(app, "Accesso Daze non riuscito (email o password?)", "Daze login failed (email or password?)");
        else if (r.code < 0) error(app, "Daze non raggiungibile (rete?)", "Daze unreachable (network?)");
        else error(app, "Errore Daze " + r.code, "Daze error " + r.code);
        String type = "";
        try { type = new JSONObject(r.body == null ? "{}" : r.body).optString("__type", ""); } catch (Exception ignored) { /* corpo non JSON: resta vuoto */ }
        Diag.put("daze.errore", "accesso: " + r.code + " " + type);   // solo il tipo di errore, mai il corpo (può avere l'email)
        if (bad && linked(app) && type.contains("NotAuthorized")) {   // refresh token scaduto o revocato
            sp(app).edit().remove(K_REFRESH).apply();
            error(app, "Accesso Daze scaduto: collega di nuovo", "Daze login expired: link again");
        }
    }

    private static void fail(Context app, Http r, String what) {
        if (r.code == 401 || r.code == 403) error(app, "Accesso Daze rifiutato", "Daze access denied");
        else if (r.code < 0) error(app, "Daze non raggiungibile (rete?)", "Daze unreachable (network?)");
        else error(app, "Errore Daze " + r.code, "Daze error " + r.code);
        Diag.put("daze.errore", what + ": " + r.code + " " + (r.body == null ? "" : clean(app, r.body, "")));
    }

    private static void error(Context app, String it, String en) { save(app, L.it() ? it : en, true); }

    private static void save(Context app, String result, boolean failed) {
        sp(app).edit().putLong(K_LAST, System.currentTimeMillis()).putString(K_RESULT, result).putBoolean(K_FAILED, failed).apply();
    }

    private static Http sessions(String net, String token) throws java.io.UnsupportedEncodingException {
        SimpleDateFormat iso = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.ROOT);
        iso.setTimeZone(TimeZone.getTimeZone("UTC"));
        return get(API_SESSIONS + "/networks/" + URLEncoder.encode(net, "UTF-8") + "/rechargeSessions?chargesEndDate="
                + URLEncoder.encode(iso.format(new Date()), "UTF-8") + "&page=0&pageSize=1000&includeTelemetries=false", token);
    }

    private static void logSessions(Context app, Http r, String net, String which) {
        Diag.put("daze.errore", "GET /v4/networks/{sito}/rechargeSessions: " + r.code + " (" + which + ") " + clean(app, r.body, net));
    }

    /** inizio della risposta per il log, senza email, codice del sito e altri indirizzi */
    private static String clean(Context app, String body, String net) {
        if (body == null) return "";
        String t = body;
        String email = sp(app).getString(K_EMAIL, "");
        if (!email.isEmpty()) t = t.replace(email, "<email>");
        if (!net.isEmpty()) t = t.replace(net, "<sito>");
        t = t.replaceAll("[\\w.+-]+(@|%40)[\\w.-]+", "<email>").replaceAll("[0-9a-fA-F]{8}-[0-9a-fA-F-]{27}", "<id>");
        return t.substring(0, Math.min(120, t.length()));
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

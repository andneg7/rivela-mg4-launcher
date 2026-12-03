package com.mg4.launcher.svc;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.Uri;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 1.0.1.126: radio online nostra (sorgente «Radio online» della schermata Musica).
 * <ul>
 *   <li>elenco delle stazioni: radio-browser.info, database pubblico e gratuito (più ascoltate per paese, generi, ricerca
 *   per nome); a ogni ascolto scelto dall'utente si manda il «clic» come chiede il servizio;</li>
 *   <li>riproduzione: MediaPlayer di Android. Gli stream normali passano dal piccolo server locale {@link IcyProxy}, che
 *   legge il titolo del brano (metadati ICY) e accetta anche i vecchi server Shoutcast («ICY 200 OK»); gli stream HLS
 *   vanno diretti;</li>
 *   <li>audio: chiede il «fuoco» audio come un'app musicale. Se un'altra sorgente lo prende si ferma; durante chiamate e
 *   avvisi si zittisce e poi riparte da sola;</li>
 *   <li>rete persa (gallerie, garage): riprova da sola, sempre più di rado, finché l'utente non la ferma.</li>
 * </ul>
 * Preferiti, ultima stazione e paese stanno nelle preferenze «webradio».
 */
public final class WebRadio {
    public static final int IDLE = 0, CONNECTING = 1, PLAYING = 2, WAITING = 3, ERROR = 4;
    private static final String API_FALLBACK = "de1.api.radio-browser.info";
    private static final int MAX_FAVS = 48;
    private static final long PREPARE_TIMEOUT_MS = 25_000;
    private static final long[] RETRY_MS = {2_000, 4_000, 8_000, 15_000, 30_000};

    /** Una stazione (dati di radio-browser). */
    public static final class Station {
        public String id = "", name = "", url = "", alt = "", favicon = "", country = "", codec = "", tags = "";
        public int bitrate;
        public boolean hls;

        /** «Italia · MP3 128 kbps» */
        public String detail(boolean it) {
            StringBuilder b = new StringBuilder();
            if (!country.isEmpty()) b.append(countryName(country, it));
            String q = codec.isEmpty() || "UNKNOWN".equalsIgnoreCase(codec) ? (hls ? "HLS" : "") : codec;
            if (bitrate > 0) q = (q.isEmpty() ? "" : q + " ") + bitrate + " kbps";
            if (!q.isEmpty()) b.append(b.length() == 0 ? "" : " · ").append(q);
            return b.toString();
        }

        /** primi generi, per l'elenco */
        public String genres() {
            if (tags.isEmpty()) return "";
            String[] t = tags.split(",");
            StringBuilder b = new StringBuilder();
            for (String s : t) {
                s = s.trim();
                if (s.isEmpty() || s.length() > 18) continue;
                if (b.length() > 0) b.append(", ");
                b.append(s);
                if (b.length() > 28) break;
            }
            return b.toString();
        }

        JSONObject toJson() throws Exception {
            return new JSONObject().put("id", id).put("n", name).put("u", url).put("a", alt).put("f", favicon)
                    .put("c", country).put("k", codec).put("b", bitrate).put("h", hls).put("t", tags);
        }

        static Station fromJson(JSONObject o) {
            Station s = new Station();
            s.id = o.optString("id");
            s.name = o.optString("n");
            s.url = o.optString("u");
            s.alt = o.optString("a");
            s.favicon = o.optString("f");
            s.country = o.optString("c");
            s.codec = o.optString("k");
            s.bitrate = o.optInt("b");
            s.hls = o.optBoolean("h");
            s.tags = o.optString("t");
            return s;
        }

        /** dalla risposta di radio-browser; null se non si può suonare */
        static Station fromApi(JSONObject o) {
            Station s = new Station();
            s.id = o.optString("stationuuid");
            // alcuni nomi nell'elenco contengono l'indirizzo dello stream («…https://thainetradio.com:8014»): si toglie
            s.name = o.optString("name").replaceAll("https?://\\S+", "").trim();
            s.url = o.optString("url_resolved").trim();
            s.alt = o.optString("url").trim();
            if (s.url.isEmpty()) s.url = s.alt;
            if (s.alt.equals(s.url)) s.alt = "";
            s.favicon = o.optString("favicon").trim();
            s.country = o.optString("countrycode").trim().toUpperCase(Locale.ROOT);
            s.codec = o.optString("codec").trim();
            s.bitrate = o.optInt("bitrate");
            s.hls = o.optInt("hls") == 1 || s.url.contains(".m3u8");
            s.tags = o.optString("tags").trim();
            if (s.id.isEmpty() || s.name.isEmpty() || !s.url.startsWith("http")) return null;
            if (o.has("lastcheckok") && o.optInt("lastcheckok") == 0) return null;
            // HLS va diretto al lettore di Android, che per sicurezza non apre indirizzi http in chiaro
            if (s.hls && !s.url.startsWith("https")) return null;
            return s;
        }
    }

    public interface Listener {
        /** qualcosa è cambiato (stato, titolo, preferiti, loghi): sul thread principale */
        void onWebRadio();
    }

    public interface Results {
        /** elenco (vuoto se non c'è niente) o errore (testo per l'utente); sul thread principale */
        void done(List<Station> list, String error);
    }

    /** chiamato quando un'altra sorgente dell'auto prende l'audio (fuoco perso per sempre) */
    public interface TakeOver {
        void onTakenOver();
    }

    private static WebRadio instance;

    public static synchronized WebRadio get(Context c) {
        if (instance == null) instance = new WebRadio(c.getApplicationContext());
        return instance;
    }

    private final Context app;
    private final SharedPreferences sp;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Handler player, net;
    private final AudioManager am;
    private final RadioLogos logos;
    private final IcyProxy proxy;
    private CoverArt covers;
    /** copertina del brano in onda (null = si mostra il logo) */
    private volatile Bitmap cover;
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    private volatile TakeOver takeOver;

    private final List<Station> favorites = new ArrayList<>();
    private volatile Station current;
    /** elenco da cui è stata scelta la stazione (per avanti/indietro se non è tra i preferiti) */
    private volatile List<Station> context = new ArrayList<>();
    private volatile int state = IDLE;
    private volatile String songTitle = "", status = "";
    /** l'utente vuole sentire (anche mentre si ricollega o aspetta il fuoco audio) */
    private volatile boolean wanted;
    private volatile boolean transientLoss, ducked;

    // solo sul thread del lettore
    private MediaPlayer mp;
    private int session;
    private int attempts;
    private boolean everPlayed, triedAlt, usingAlt;
    private AudioFocusRequest focusReq;
    private boolean hasFocus;
    private long bytesAtStart;

    private volatile List<String> servers;
    private int netSeq;

    private WebRadio(Context c) {
        app = c;
        sp = c.getSharedPreferences("webradio", Context.MODE_PRIVATE);
        HandlerThread pt = new HandlerThread("mg4-webradio");
        pt.start();
        player = new Handler(pt.getLooper());
        HandlerThread nt = new HandlerThread("mg4-webradio-rete");
        nt.start();
        net = new Handler(nt.getLooper());
        am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        logos = new RadioLogos(c);
        logos.setOnUpdate(this::notifyListeners);
        String v = "?";
        try {
            v = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
        } catch (Exception ignored) {
            // il pacchetto del launcher c'è sempre: qui non succede
        }
        agent = "RivelaMG4Launcher/" + v;
        proxy = new IcyProxy(agent, new IcyProxy.Events() {
            @Override public void onTitle(int s, String title) { player.post(() -> gotTitle(s, title)); }
            @Override public void onHls(int s, String url) { player.post(() -> switchToHls(s, url)); }
            @Override public void onFailed(int s, String why) { Diag.put("webradio.proxy", why); }
        });
        covers = new CoverArt(c, agent);
        loadFavorites();
        try {
            String last = sp.getString("ultima", "");
            if (!last.isEmpty()) current = Station.fromJson(new JSONObject(last));
        } catch (Exception ignored) {
            // ultima stazione salvata non leggibile: si parte senza
        }
        watchNetwork();
    }

    private static volatile String agent = "RivelaMG4Launcher";

    private static String userAgent() {
        return agent;
    }

    // =====================================================================================
    // stato per l'interfaccia
    // =====================================================================================

    public void addListener(Listener l) {
        if (!listeners.contains(l)) listeners.add(l);
    }

    public void removeListener(Listener l) {
        listeners.remove(l);
    }

    public void setTakeOver(TakeOver t) {
        takeOver = t;
    }

    private void notifyListeners() {
        main.post(() -> { for (Listener l : listeners) l.onWebRadio(); });
    }

    public Station current() { return current; }

    public int state() { return state; }

    /** l'utente la vuole accesa (sta suonando, si collega o aspetta) */
    /** «Radio online solo con Wi-Fi»: acceso di default, così la radio non consuma il piano dati 4G dell'auto */
    public boolean wifiOnly() { return sp.getBoolean("soloWifi", true); }

    public void setWifiOnly(boolean on) {
        sp.edit().putBoolean("soloWifi", on).apply();
        Diag.put("webradio.soloWifi", on ? "acceso" : "spento");
        // spento: se si aspettava il Wi-Fi si riparte; acceso: se suona sul 4G ci si ferma
        player.post(() -> {
            if (!wanted) return;
            if (on && !onWifi() && mp != null) {
                release();
                abandonFocus();
                setState(WAITING, tr("In attesa del Wi-Fi (radio solo con Wi-Fi)", "Waiting for Wi-Fi (Wi-Fi only radio)"));
            } else if (!on && state == WAITING && mp == null && !transientLoss) {
                startNew(false);
            }
        });
    }

    public boolean isWanted() { return wanted; }

    public boolean isPlaying() { return wanted && state == PLAYING; }

    /** titolo del brano dai metadati della stazione ("" se non lo manda) */
    public String songTitle() { return songTitle; }

    /** stato da mostrare sotto il nome («Collegamento…», «Riconnessione fra 8 s», errore), "" se suona */
    public String status() { return status; }

    /** logo: quello indicato da radio-browser; se manca, per nome (chiavetta MG4Launcher/loghi, poi ricerca) */
    /** copertina del brano in onda, solo mentre la radio è accesa; null = mostrare il logo */
    public Bitmap cover() {
        return wanted ? cover : null;
    }

    public Bitmap logo(Station s) {
        return logo(s, true);
    }

    /**
     * deep = false (righe dell'elenco di Scopri): solo il logo indicato dalla stazione, niente ricerca per nome.
     * 1.0.1.132: scorrendo l'elenco si cercava per nome il logo di ogni riga senza logo (decine di richieste inutili).
     */
    public Bitmap logo(Station s, boolean deep) {
        if (s == null) return null;
        Bitmap b = logos.byUrl(s.id, s.favicon);
        if (b == null && deep && (s.favicon.isEmpty() || logos.byUrlMissing(s.id))) b = logos.get(null, s.name);
        return b;
    }

    public synchronized List<Station> favorites() {
        return new ArrayList<>(favorites);
    }

    public synchronized boolean isFavorite(Station s) {
        if (s == null) return false;
        for (Station f : favorites) if (f.id.equals(s.id)) return true;
        return false;
    }

    /** aggiunge o toglie dai preferiti; true se ora è tra i preferiti */
    public boolean toggleFavorite(Station s) {
        if (s == null) return false;
        boolean now;
        synchronized (this) {
            int at = -1;
            for (int i = 0; i < favorites.size(); i++) if (favorites.get(i).id.equals(s.id)) at = i;
            if (at >= 0) {
                favorites.remove(at);
                now = false;
            } else {
                if (favorites.size() >= MAX_FAVS) return false;
                favorites.add(s);
                now = true;
            }
            saveFavorites();
        }
        Diag.put("webradio.preferiti", (now ? "aggiunta " : "tolta ") + s.name + " · totale " + favorites.size());
        notifyListeners();
        return now;
    }

    private void loadFavorites() {
        try {
            JSONArray a = new JSONArray(sp.getString("preferiti", "[]"));
            synchronized (this) {
                favorites.clear();
                for (int i = 0; i < a.length(); i++) favorites.add(Station.fromJson(a.getJSONObject(i)));
            }
        } catch (Exception e) {
            Diag.error("webradio.preferiti", e.toString());
        }
    }

    private void saveFavorites() {
        try {
            JSONArray a = new JSONArray();
            for (Station s : favorites) a.put(s.toJson());
            sp.edit().putString("preferiti", a.toString()).apply();
        } catch (Exception e) {
            Diag.error("webradio.preferiti", e.toString());
        }
    }

    /** paese per «Più ascoltate» e generi ("" = tutto il mondo); di serie quello del launcher */
    public String country() {
        // 1.0.1.132: la radio è in italiano-Svizzera (it_CH) e mostrava le radio svizzere: con la lingua italiana si parte dall'Italia
        Locale l = Locale.getDefault();
        String d = "it".equals(l.getLanguage()) ? "IT" : l.getCountry();
        return sp.getString("paese", d == null || d.length() != 2 ? "IT" : d.toUpperCase(Locale.ROOT));
    }

    public void setCountry(String cc) {
        sp.edit().putString("paese", cc == null ? "" : cc).apply();
    }

    public static String countryName(String cc, boolean it) {
        if (cc == null || cc.isEmpty()) return it ? "Tutto il mondo" : "Worldwide";
        String n = new Locale("", cc).getDisplayCountry(it ? Locale.ITALIAN : Locale.ENGLISH);
        return n == null || n.isEmpty() ? cc : n;
    }

    // =====================================================================================
    // comandi (dal thread principale o da MediaClient)
    // =====================================================================================

    /** suona una stazione scelta dall'utente; list = elenco da cui viene (per avanti/indietro) */
    public void play(Station s, List<Station> list) {
        if (s == null) return;
        current = s;
        if (list != null) context = new ArrayList<>(list);
        try {
            sp.edit().putString("ultima", s.toJson().toString()).apply();
        } catch (Exception ignored) {
            // ultima stazione non salvata: alla prossima si riprova
        }
        wanted = true;
        songTitle = "";
        cover = null;
        Diag.put("webradio.scelta", s.name + " · " + s.detail(true) + " · " + s.url);
        countClick(s);
        player.post(() -> startNew(true));
        notifyListeners();
    }

    /** riprende l'ultima stazione (o il primo preferito); false se non c'è niente da suonare */
    public boolean resume() {
        Station s = current;
        if (s == null) {
            List<Station> f = favorites();
            if (f.isEmpty()) return false;
            s = f.get(0);
        }
        if (wanted && s == current) return true;
        play(s, null);
        return true;
    }

    /** ferma (resta la stazione per riprendere) */
    public void stop(String why) {
        if (!wanted && state == IDLE) return;
        wanted = false;
        Diag.put("webradio.ferma", why);
        player.post(() -> {
            release();
            abandonFocus();
            setState(IDLE, "");
        });
        notifyListeners();
    }

    public void toggle() {
        if (wanted) stop("pausa dall'utente");
        else resume();
    }

    /** avanti/indietro: tra i preferiti se la stazione è lì, altrimenti nell'elenco da cui è stata scelta */
    public void skip(boolean forward) {
        Station cur = current;
        List<Station> list = favorites();
        if (cur == null || indexOf(list, cur) < 0) {
            List<Station> ctx = context;
            if (cur != null && indexOf(ctx, cur) >= 0) list = ctx;
        }
        if (list.isEmpty()) return;
        int i = cur == null ? -1 : indexOf(list, cur);
        int n = list.size();
        int next = i < 0 ? (forward ? 0 : n - 1) : (i + (forward ? 1 : -1) + n) % n;
        if (i >= 0 && n == 1) return;
        Station s = list.get(next);
        Diag.put("webradio.salto", (forward ? "avanti" : "indietro") + " → " + s.name);
        // si tiene l'elenco attuale per i salti successivi
        List<Station> keep = list;
        current = s;
        play(s, keep);
    }

    private static int indexOf(List<Station> list, Station s) {
        if (s == null) return -1;
        for (int i = 0; i < list.size(); i++) if (list.get(i).id.equals(s.id)) return i;
        return -1;
    }

    // =====================================================================================
    // lettore (thread «mg4-webradio»)
    // =====================================================================================

    private void startNew(boolean fresh) {
        if (fresh) {
            attempts = 0;
            everPlayed = false;
            triedAlt = false;
            usingAlt = false;
        }
        player.removeCallbacks(retryRun);
        player.removeCallbacks(timeoutRun);
        release();
        if (!wanted) return;
        Station s = current;
        if (s == null) { setState(IDLE, ""); return; }
        if (transientLoss) {
            // chiamata o avviso in corso: si riparte quando l'audio torna (AUDIOFOCUS_GAIN)
            setState(WAITING, tr("In pausa per una chiamata o un avviso", "Paused for a call or a prompt"));
            return;
        }
        if (!requestFocus()) {
            setState(WAITING, tr("In attesa dell'audio (chiamata o avviso in corso)", "Waiting for audio (call or prompt)"));
            return;
        }
        if (wifiOnly() && online() && !onWifi()) {
            // solo Wi-Fi: col 4G dell'auto non ci si collega, si riparte da soli quando torna il Wi-Fi (watchNetwork)
            setState(WAITING, tr("In attesa del Wi-Fi (radio solo con Wi-Fi)", "Waiting for Wi-Fi (Wi-Fi only radio)"));
            Diag.put("webradio.soloWifi", clock() + " rete non Wi-Fi: aspetto");
            player.removeCallbacks(retryRun);
            return;
        }
        if (!online()) {
            // senza rete non si contano i tentativi: si aspetta (riparte subito quando la rete torna, vedi watchNetwork)
            setState(WAITING, tr("Nessuna connessione a Internet", "No Internet connection"));
            Diag.put("webradio.riprova", clock() + " nessuna rete: aspetto");
            player.removeCallbacks(retryRun);
            player.postDelayed(retryRun, 15_000);
            return;
        }
        session++;
        final int my = session;
        String target = usingAlt && !s.alt.isEmpty() ? s.alt : s.url;
        songTitle = "";
        cover = null;
        setState(CONNECTING, tr("Collegamento…", "Connecting…"));
        try {
            MediaPlayer m = new MediaPlayer();
            mp = m;
            m.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
            if (s.hls) {
                Map<String, String> h = new HashMap<>();
                h.put("User-Agent", userAgent());
                m.setDataSource(app, Uri.parse(target), h);
            } else {
                String local = proxy.serve(my, target, s.alt.isEmpty() || usingAlt ? "" : s.alt);
                m.setDataSource(local);
            }
            m.setOnPreparedListener(p -> {
                if (my != session || p != mp) return;
                player.removeCallbacks(timeoutRun);
                if (!wanted) { release(); return; }
                p.setVolume(ducked ? 0.25f : 1f, ducked ? 0.25f : 1f);
                p.start();
                attempts = 0;
                everPlayed = true;
                bytesAtStart = proxy.bytes();
                setState(PLAYING, "");
                Diag.put("webradio.suona", clock() + " " + s.name + (usingAlt ? " (indirizzo di riserva)" : "") + (s.hls ? " · HLS" : ""));
            });
            m.setOnErrorListener((p, what, extra) -> {
                if (my != session) return true;
                Diag.put("webradio.errore", clock() + " " + s.name + " · errore " + what + "/" + extra);
                failed("errore " + what + "/" + extra);
                return true;
            });
            m.setOnCompletionListener(p -> {
                if (my != session) return;
                Diag.put("webradio.interrotta", clock() + " " + s.name + " · lo stream si è chiuso");
                failed("stream chiuso");
            });
            m.setOnInfoListener((p, what, extra) -> {
                if (my != session) return false;
                if (what == MediaPlayer.MEDIA_INFO_BUFFERING_START) setState(PLAYING, tr("Caricamento…", "Buffering…"));
                else if (what == MediaPlayer.MEDIA_INFO_BUFFERING_END) setState(PLAYING, "");
                return false;
            });
            m.prepareAsync();
            player.postDelayed(timeoutRun, PREPARE_TIMEOUT_MS);
        } catch (Exception e) {
            Diag.error("webradio.avvio", s.name + " · " + e);
            failed(e.getClass().getSimpleName());
        }
    }

    private final Runnable timeoutRun = () -> {
        Diag.put("webradio.errore", clock() + " nessuna risposta in " + PREPARE_TIMEOUT_MS / 1000 + " s");
        failed("tempo scaduto");
    };

    private final Runnable retryRun = () -> startNew(false);

    /** errore o chiusura: si riprova (prima l'indirizzo di riserva), poi si rinuncia se non ha mai suonato */
    private void failed(String why) {
        player.removeCallbacks(timeoutRun);
        release();
        if (!wanted) { setState(IDLE, ""); return; }
        Station s = current;
        if (!everPlayed && !triedAlt && s != null && !s.alt.isEmpty()) {
            triedAlt = true;
            usingAlt = true;
            Diag.put("webradio.riserva", s.name + ": provo l'indirizzo di riserva");
            player.post(retryRun);
            return;
        }
        if (!everPlayed && attempts >= 2) {
            wanted = false;
            abandonFocus();
            setState(ERROR, tr("Stazione non raggiungibile, provane un'altra", "Station unreachable, try another one"));
            Diag.put("webradio.rinuncia", (s == null ? "?" : s.name) + " · " + why);
            return;
        }
        scheduleRetry(why);
    }

    private void scheduleRetry(String why) {
        long wait = RETRY_MS[Math.min(attempts, RETRY_MS.length - 1)];
        attempts++;
        String secs = String.valueOf(wait / 1000);
        if (state != WAITING || status.isEmpty())
            setState(WAITING, tr("Riconnessione fra " + secs + " s", "Reconnecting in " + secs + " s"));
        Diag.put("webradio.riprova", clock() + " tentativo " + attempts + " fra " + secs + " s (" + why + ")");
        player.removeCallbacks(retryRun);
        player.postDelayed(retryRun, wait);
    }

    /** lo stream era una playlist HLS: si riparte direttamente con quell'indirizzo */
    private void switchToHls(int s, String url) {
        if (s != session || current == null) return;
        if (!url.startsWith("https")) {
            failed("HLS non sicuro");
            return;
        }
        Station st = current;
        Station copy = new Station();
        copy.id = st.id; copy.name = st.name; copy.url = url; copy.alt = ""; copy.favicon = st.favicon;
        copy.country = st.country; copy.codec = st.codec; copy.bitrate = st.bitrate; copy.tags = st.tags; copy.hls = true;
        current = copy;
        Diag.put("webradio.hls", st.name + " → " + url);
        startNew(false);
    }

    private void gotTitle(int s, String title) {
        if (s != session) return;
        Station st = current;
        String t = title == null ? "" : title.trim();
        if (st != null && t.equalsIgnoreCase(st.name)) t = "";
        if (t.equals(songTitle)) return;
        songTitle = t;
        cover = null;
        if (!t.isEmpty()) {
            Diag.put("webradio.brano", t);
            String cc = st == null || st.country.isEmpty() ? country() : st.country;
            covers.find(t, st == null ? "" : st.name, cc, (asked, b) -> {
                if (!asked.equals(songTitle)) return;   // nel frattempo è cambiato brano
                cover = b;
                if (b != null) notifyListeners();
            });
        }
        notifyListeners();
    }

    private void release() {
        player.removeCallbacks(timeoutRun);
        session++;
        proxy.stopServing();
        MediaPlayer m = mp;
        mp = null;
        if (m != null) {
            try { m.reset(); } catch (Throwable ignored) { /* lettore già chiuso */ }
            try { m.release(); } catch (Throwable ignored) { /* lettore già chiuso */ }
        }
        if (bytesAtStart > 0) {
            long mb = (proxy.bytes() - bytesAtStart) / (1024 * 1024);
            if (mb > 0) Diag.put("webradio.dati", mb + " MB nell'ultimo ascolto");
            bytesAtStart = 0;
        }
    }

    private void setState(int st, String text) {
        if (st == state && text.equals(status)) return;
        state = st;
        status = text;
        notifyListeners();
    }

    // ---- fuoco audio -----------------------------------------------------------------------

    private final AudioManager.OnAudioFocusChangeListener focusL = change -> {
        switch (change) {
            case AudioManager.AUDIOFOCUS_GAIN:
                hasFocus = true;
                ducked = false;
                if (mp != null) try { mp.setVolume(1f, 1f); } catch (Throwable ignored) { /* lettore già chiuso */ }
                if (transientLoss) {
                    transientLoss = false;
                    Diag.put("webradio.audio", clock() + " audio tornato: riparto");
                    if (wanted) startNew(false);
                } else if (wanted && mp == null) {
                    startNew(false);   // fuoco arrivato dopo l'attesa
                }
                break;
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK:
                ducked = true;
                if (mp != null) try { mp.setVolume(0.25f, 0.25f); } catch (Throwable ignored) { /* lettore già chiuso */ }
                break;
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT:
                transientLoss = true;
                Diag.put("webradio.audio", clock() + " audio sospeso (chiamata o avviso)");
                release();
                if (wanted) setState(WAITING, tr("In pausa per una chiamata o un avviso", "Paused for a call or a prompt"));
                break;
            case AudioManager.AUDIOFOCUS_LOSS:
            default:
                hasFocus = false;
                transientLoss = false;
                Diag.put("webradio.audio", clock() + " audio preso da un'altra sorgente: fermo");
                boolean was = wanted;
                wanted = false;
                release();
                setState(IDLE, "");
                TakeOver t = takeOver;
                if (was && t != null) main.post(t::onTakenOver);
                break;
        }
    };

    private boolean requestFocus() {
        if (hasFocus) return true;
        if (focusReq == null) {
            focusReq = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                    .setAcceptsDelayedFocusGain(true)
                    .setWillPauseWhenDucked(false)
                    .setOnAudioFocusChangeListener(focusL, player)
                    .build();
        }
        int r = am.requestAudioFocus(focusReq);
        Diag.put("webradio.fuoco", r == AudioManager.AUDIOFOCUS_REQUEST_GRANTED ? "concesso"
                : r == AudioManager.AUDIOFOCUS_REQUEST_DELAYED ? "in attesa" : "negato");
        hasFocus = r == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        // 1.0.1.132: negato (non «in attesa»): nessuno ci avviserà, si riprova da soli fra 5 s
        if (r == AudioManager.AUDIOFOCUS_REQUEST_FAILED && wanted) {
            player.removeCallbacks(retryRun);
            player.postDelayed(retryRun, 5_000);
        }
        return hasFocus;
    }

    private void abandonFocus() {
        if (focusReq != null) try { am.abandonAudioFocusRequest(focusReq); } catch (Throwable ignored) { /* focus già lasciato */ }
        hasFocus = false;
        transientLoss = false;
        ducked = false;
    }

    // ---- rete ------------------------------------------------------------------------------

    private boolean online() {
        try {
            ConnectivityManager cm = (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
            android.net.NetworkInfo ni = cm.getActiveNetworkInfo();
            return ni != null && ni.isConnected();
        } catch (Throwable e) {
            return true;
        }
    }

    /** la rete predefinita è il Wi-Fi (non la rete cablata tbox0 del 4G dell'auto) */
    private boolean onWifi() {
        try {
            ConnectivityManager cm = (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
            Network n = cm.getActiveNetwork();
            android.net.NetworkCapabilities nc = n == null ? null : cm.getNetworkCapabilities(n);
            return nc != null && nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI);
        } catch (Throwable e) {
            Diag.error("webradio.soloWifi", e.toString());
            return true; // nel dubbio non si blocca la radio
        }
    }

    /** rete tornata: se si stava aspettando, si riprova subito invece di attendere il prossimo tentativo */
    private void watchNetwork() {
        try {
            ConnectivityManager cm = (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
            cm.registerDefaultNetworkCallback(new ConnectivityManager.NetworkCallback() {
                @Override
                public void onCapabilitiesChanged(Network n, android.net.NetworkCapabilities nc) {
                    // la rete predefinita passa dal Wi-Fi al 4G mentre suona: con «solo Wi-Fi» ci si ferma
                    final boolean wifi = nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI);
                    player.post(() -> {
                        if (wanted && !wifi && wifiOnly() && mp != null) {
                            Diag.put("webradio.soloWifi", clock() + " Wi-Fi perso: mi fermo");
                            release();
                            abandonFocus();
                            setState(WAITING, tr("In attesa del Wi-Fi (radio solo con Wi-Fi)", "Waiting for Wi-Fi (Wi-Fi only radio)"));
                        } else if (wanted && wifi && state == WAITING && !transientLoss && mp == null) {
                            player.removeCallbacks(retryRun);
                            startNew(false);
                        }
                    });
                }

                public void onAvailable(Network n) {
                    player.post(() -> {
                        if (wanted && state == WAITING && !transientLoss && mp == null) {
                            Diag.put("webradio.rete", clock() + " rete tornata: riprovo subito");
                            player.removeCallbacks(retryRun);
                            startNew(false);
                        }
                    });
                }
            });
        } catch (Throwable e) {
            Diag.error("webradio.rete", e.toString());
        }
    }

    // =====================================================================================
    // elenco delle stazioni (radio-browser.info, thread «mg4-webradio-rete»)
    // =====================================================================================

    /** più ascoltate (genre vuoto) o di un genere, nel paese scelto */
    public void browse(String genre, Results cb) {
        StringBuilder q = new StringBuilder("hidebroken=true&order=votes&reverse=true&limit=100");
        String cc = country();
        if (!cc.isEmpty()) q.append("&countrycode=").append(cc);
        if (genre != null && !genre.isEmpty()) q.append("&tag=").append(enc(genre));
        request(q.toString(), cb, "genere " + (genre == null || genre.isEmpty() ? "più ascoltate" : genre) + " · " + (cc.isEmpty() ? "mondo" : cc));
    }

    /** ricerca per nome, prima nel paese scelto e, se non trova niente, in tutto il mondo */
    public void search(String name, Results cb) {
        String n = name == null ? "" : name.trim();
        if (n.length() < 2) { main.post(() -> cb.done(new ArrayList<>(), null)); return; }
        String cc = country();
        String base = "hidebroken=true&order=votes&reverse=true&limit=100&name=" + enc(n);
        if (cc.isEmpty()) { request(base, cb, "nome «" + n + "»"); return; }
        request(base + "&countrycode=" + cc, (list, err) -> {
            if (err == null && list.isEmpty()) request(base, cb, "nome «" + n + "» · mondo");
            else cb.done(list, err);
        }, "nome «" + n + "» · " + cc);
    }

    private void request(String query, Results cb, String what) {
        final int my = ++netSeq;
        net.post(() -> {
            List<Station> out = new ArrayList<>();
            String err = null;
            try {
                JSONArray a = new JSONArray(new String(api("/json/stations/search?" + query), "UTF-8"));
                Set<String> seen = new HashSet<>();
                for (int i = 0; i < a.length(); i++) {
                    Station s = Station.fromApi(a.getJSONObject(i));
                    if (s == null) continue;
                    // la stessa stazione compare spesso più volte (stesso nome e indirizzo): una sola
                    String k = s.name.toLowerCase(Locale.ROOT) + "|" + s.url;
                    if (seen.add(k) && seen.add("n|" + s.name.toLowerCase(Locale.ROOT) + "|" + s.country)) out.add(s);
                }
                Diag.put("webradio.elenco", what + " · " + out.size() + " stazioni");
            } catch (Exception e) {
                err = online() ? tr("Elenco delle radio non raggiungibile, riprova tra poco", "Station list unreachable, try again shortly")
                        : tr("Nessuna connessione a Internet", "No Internet connection");
                Diag.put("webradio.elenco", what + " · errore " + e);
            }
            final String fe = err;
            main.post(() -> { if (my == netSeq) cb.done(out, fe); });
        });
    }

    /** il «clic» chiesto da radio-browser per ogni stazione scelta (serve alle loro classifiche) */
    private void countClick(Station s) {
        net.post(() -> {
            try {
                api("/json/url/" + enc(s.id));
            } catch (Exception ignored) {
                // conteggio dei clic di radio-browser, facoltativo: senza rete si salta
            }
        });
    }

    /** risposta del servizio; prova i server dell'elenco ufficiale in ordine casuale */
    private byte[] api(String path) throws Exception {
        List<String> list = servers();
        Exception last = null;
        for (String host : list) {
            try {
                return fetch("https://" + host + path, 2_000_000);
            } catch (Exception e) {
                last = e;
            }
        }
        throw last != null ? last : new Exception("nessun server");
    }

    private List<String> servers() {
        List<String> s = servers;
        if (s != null) return s;
        List<String> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(new String(fetch("https://all.api.radio-browser.info/json/servers", 100_000), "UTF-8"));
            for (int i = 0; i < a.length(); i++) {
                String n = a.getJSONObject(i).optString("name");
                if (n.endsWith(".api.radio-browser.info") && !out.contains(n)) out.add(n);
            }
            Collections.shuffle(out);
        } catch (Exception e) {
            Diag.put("webradio.server", "elenco server non letto (" + e.getClass().getSimpleName() + "), uso " + API_FALLBACK);
        }
        if (!out.contains(API_FALLBACK)) out.add(API_FALLBACK);
        if (out.size() > 1 || servers == null) servers = out;
        return out;
    }

    private static byte[] fetch(String url, int max) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(8000);
        h.setReadTimeout(12000);
        h.setRequestProperty("User-Agent", userAgent());
        try (InputStream in = h.getInputStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int r;
            while ((r = in.read(buf)) > 0) {
                out.write(buf, 0, r);
                if (out.size() > max) throw new IllegalStateException("risposta troppo grande");
            }
            return out.toByteArray();
        } finally {
            h.disconnect();
        }
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }

    private static String tr(String it, String en) {
        return com.mg4.launcher.L.it() ? it : en;
    }

    private static String clock() {
        return new java.text.SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(new java.util.Date());
    }
}

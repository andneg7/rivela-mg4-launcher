package com.mg4.launcher.svc;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.IBinder;
import android.os.RemoteException;
import android.os.SystemClock;
import android.provider.Settings;

/**
 * Indicazioni di navigazione di MG4Link sul quadro strumenti (Chat T, 28/11/2026). Studio in
 * {@code docs/studio-frecce-quadro.md}; la prova da fermi della 1.0.3.24 ha funzionato (l'utente 28/11 13:28).
 *
 * <p>Il servizio mappe SAIC {@code com.saicmotor.adapterservice/.services.MapService} è esportato e senza permesso:
 * riceve dal navigatore «guida partita», «freccia + metri» e «via» e li passa all'app MG del quadro
 * ({@code clusterprojection}), che disegna una delle sue 40 icone {@code ic_tbt_0..39} nella pagina Navigazione.
 * Interfaccia {@code com.saicmotor.adapterservice.IMapService}, codici letti dal firmware R67 (androguard):
 * 16 getClusterIsReady, 22 isMapNavigating(boolean), 29 guideStatusChange(int: 1 partita, 0 finita),
 * 30 guideInfosChange(int icona, int metri, String direzione), 31 roadInfoChange(String).
 *
 * <p>Le indicazioni arrivano da {@link AaNav} (thread bg) a ogni messaggio di MG4Link: alla prima valida si manda
 * «guida partita», poi la freccia quando cambia (i metri al massimo una volta al secondo) e la via quando cambia.
 * «Guida finita» si manda: quando MG4Link dice che la navigazione è ferma, quando le indicazioni smettono di arrivare
 * per {@link #SILENT_MS}, alla chiusura del launcher e, se il launcher si era chiuso di colpo, al collegamento
 * successivo. Così sul quadro non resta una freccia vecchia. Log: {@code quadro.*}.
 *
 * <p>Correzioni del 28/11 sera (frecce del quadro diverse da quelle di Google Maps, log 17:16–18:49, app del quadro
 * letta dal firmware R67):
 * <ul>
 *   <li>L'app del quadro accetta una freccia solo se la guida risulta già aperta, ma «guida partita» la segna in
 *   differita ({@code postValue}): la freccia mandata subito dopo andava persa e sul quadro restava la freccia
 *   vecchia (anche del viaggio prima) finché non cambiavano i metri. Ora la freccia si rimanda poco dopo l'apertura
 *   ({@link #RESEND_AFTER_OPEN_MS}) e comunque ogni {@link #REFRESH_MS}.</li>
 *   <li>A ogni ricalcolo MG4Link manda per 1–3 s un messaggio senza percorso: prima si chiudeva e riapriva la guida
 *   (la freccia spariva). Ora la guida si chiude solo se il percorso manca da {@link #END_GRACE_MS}; un messaggio con
 *   il percorso ma senza la distanza («Parti») lascia la freccia com'è.</li>
 *   <li>Controllo: ogni freccia nostra porta il segno {@link #MARK} nel campo «direzione» (l'app del quadro non lo
 *   mostra). Rileggendo l'ultima freccia dal servizio generale SAIC si vede se un'altra app (per esempio MG4Link)
 *   scrive sul quadro: log {@code quadro.altro}. L'insieme di icone usato dal quadro: {@code quadro.tipo}.</li>
 * </ul>
 *
 * <p>Idea 3 (l'utente 28/11 19:40): sopra la pagina MG il launcher mette un riquadro suo ({@link ClusterWindow},
 * {@code ui/ClusterNavView}) con freccia, numero dell'uscita nella rotonda, metri, via, arrivo, km e batteria all'arrivo,
 * solo con la pagina Navigazione del quadro. La pagina MG resta sotto e torna se la finestra non si può mettere.
 */
final class ClusterNav {
    private static final String PKG = "com.saicmotor.adapterservice";
    private static final String CLS = "com.saicmotor.adapterservice.services.MapService";
    private static final String IFACE = "com.saicmotor.adapterservice.IMapService";
    private static final int TX_CLUSTER_READY = 16, TX_MAP_NAVIGATING = 22, TX_GUIDE_STATUS = 29, TX_GUIDE_INFO = 30,
            TX_ROAD_INFO = 31;
    /** servizio generale SAIC (esportato, senza permesso): 32 getGuideInfos() = [icona, metri, direzione] */
    private static final String GEN_CLS = "com.saicmotor.adapterservice.services.GeneralService";
    private static final String GEN_IFACE = "com.saicmotor.adapterservice.IGeneralService";
    private static final int TX_GEN_GUIDE_INFOS = 32;
    /** segno nel campo «direzione» delle nostre frecce (l'app del quadro non lo disegna) */
    private static final String MARK = "rivela";
    /** icone dell'app del quadro (ic_tbt_N, guida a destra; la versione «_right» la sceglie l'app stessa) */
    static final int ICON_STRAIGHT = 0, ICON_LEFT = 1, ICON_RIGHT = 2, ICON_SLIGHT_LEFT = 3, ICON_SLIGHT_RIGHT = 4,
            ICON_UTURN_LEFT = 5, ICON_UTURN_RIGHT = 6, ICON_SHARP_RIGHT = 7, ICON_SHARP_LEFT = 8,
            ICON_RB_STRAIGHT = 9, ICON_RB_LEFT = 10, ICON_RB_RIGHT = 11, ICON_RB_UTURN = 12, ICON_RB_SLIGHT_RIGHT = 13,
            ICON_RB_SHARP_RIGHT = 14, ICON_RB_SHARP_LEFT = 15, ICON_RB_SLIGHT_LEFT = 16, ICON_KEEP_LEFT = 17,
            ICON_KEEP_RIGHT = 18, ICON_FERRY = 19, ICON_DEST = 20, ICON_DEST_LEFT = 21, ICON_DEST_RIGHT = 22,
            ICON_EXIT_LEFT = 36, ICON_EXIT_RIGHT = 37;
    /** senza indicazioni per questo tempo la guida si considera finita (MG4Link manda circa un messaggio al secondo) */
    private static final long SILENT_MS = 20_000, WATCH_MS = 5_000, MIN_DIST_EVERY_MS = 1_000;
    /** ricalcolo di MG4Link: senza percorso per meno di così la guida resta aperta con l'ultima freccia */
    private static final long END_GRACE_MS = 8_000;
    /** la freccia si rimanda anche se non cambia (l'app del quadro può averla persa o un'altra app averla cambiata) */
    private static final long REFRESH_MS = 3_000, RESEND_AFTER_OPEN_MS = 400, CHECK_AFTER_SEND_MS = 800;
    /** guida aperta sul quadro (nome della chiave rimasto dalla prova della 1.0.3.24) */
    private static final String PREFS = "quadro_frecce", KEY_OPEN = "prova_aperta";

    private final Context app;
    private final Handler bg;
    private final ServiceLink link, general;
    private final SharedPreferences prefs;
    /** idea 3 (l'utente 28/11 19:40): riquadro nostro sopra la pagina MG; solo dal thread principale */
    private final ClusterWindow window;
    private final Handler main = new Handler(Looper.getMainLooper());

    private volatile boolean running;
    /** binder a cui è stata mandata «guida partita» (null = guida non aperta); letto anche dal thread principale */
    private volatile IBinder openOn;
    // solo dal thread bg
    private boolean readyLogged, watching;
    private int lastIcon = -1, lastDist = -1, pairsLogged, foreign, checks;
    private String lastRoad;
    private long lastGuideAt, lastDistSent, noRouteSince, foreignLoggedAt;
    private final StringBuilder pairs = new StringBuilder();

    ClusterNav(Context c, Handler bg) {
        app = c.getApplicationContext();
        this.bg = bg;
        link = new ServiceLink(app, "quadro.servizio", ServiceLink.byComponent(PKG, CLS, null));
        general = new ServiceLink(app, "quadro.generale", ServiceLink.byComponent(PKG, GEN_CLS, null));
        prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        window = new ClusterWindow(app, bg);
    }

    /** dal thread principale, con {@link AaNav} */
    void start() {
        running = true;
        link.setOnConnected(() -> bg.post(this::onConnected));
        link.start();
        general.start();
        window.start();
    }

    /** dal thread principale, con {@link AaNav}: se la guida è aperta la chiude subito */
    void stop() {
        running = false;
        bg.removeCallbacks(watch);
        bg.removeCallbacks(resend);
        bg.removeCallbacks(check);
        watching = false;
        if (openOn != null || prefs.getBoolean(KEY_OPEN, false)) sendEnd("chiusura del launcher");
        link.stop();
        general.stop();
        main.removeCallbacksAndMessages(null);
        window.stop();
    }

    /** thread bg */
    private void onConnected() {
        if (!running) return;
        Diag.put("quadro.servizio", "collegato al servizio mappe SAIC");
        if (!readyLogged) {
            readyLogged = true;
            String type = null;
            try {
                type = Settings.Global.getString(app.getContentResolver(), "navigation_type");
            } catch (RuntimeException e) {
                Diag.error("quadro.tipo", e.toString());
            }
            // l'app del quadro usa le icone «ic_tbt_N_right» (rotonde in senso orario) se Settings.System "type" = 1
            int set = -1;
            try {
                set = Settings.System.getInt(app.getContentResolver(), "type", 0);
            } catch (RuntimeException e) {
                Diag.error("quadro.tipo", "type: " + e);
            }
            Diag.put("quadro.tipo", (type == null ? "navigation_type non impostato" : type) + " · icone "
                    + (set == 1 ? "«_right» (rotonde in senso orario)" : "normali (rotonde in senso antiorario)")
                    + " · type=" + set);
            try {
                Diag.put("quadro.pronto", Rpc.callBool(link.binder(), IFACE, TX_CLUSTER_READY));
            } catch (RemoteException | RuntimeException e) {
                Diag.error("quadro.pronto", e.toString());
            }
        }
        // guida rimasta aperta (launcher chiuso di colpo): si chiude adesso; se MG4Link sta guidando riparte da sola
        if (openOn == null && prefs.getBoolean(KEY_OPEN, false)) sendEnd("guida rimasta aperta");
    }

    /** thread bg, da {@link AaNav} a ogni messaggio di MG4Link */
    void onGuide(NavGuide.State s) {
        // indicazione vecchia (messaggio senza dati): non tiene aperta la guida
        if (!running || s == null || SystemClock.elapsedRealtime() - s.at > 2_000) return;
        // Impostazioni › Home › Quadro strumenti: navigazione spenta = niente frecce sul quadro (si chiude quella aperta)
        if (ClusterWindow.navChoice(app) == ClusterWindow.NAV_OFF) {
            if (openOn != null) sendEnd("navigazione sul quadro spenta nelle impostazioni");
            return;
        }
        try {
            long now = SystemClock.elapsedRealtime();
            if (!s.active()) {
                if (openOn == null) return;
                if (s.totalM >= 0) {   // percorso c'è ma senza distanza (es. «Parti»): resta l'ultima freccia
                    noRouteSince = 0;
                    lastGuideAt = now;
                    return;
                }
                // ricalcolo (1–3 s) o navigazione finita: si chiude solo se dura
                if (noRouteSince == 0) noRouteSince = now;
                else if (now - noRouteSince >= END_GRACE_MS)
                    sendEnd("navigazione ferma in MG4Link da " + END_GRACE_MS / 1000 + " s");
                return;
            }
            noRouteSince = 0;
            lastGuideAt = now;
            IBinder b = link.binder();
            if (b == null) return;   // servizio non ancora collegato: si riparte al prossimo messaggio
            boolean opened = false;
            if (openOn != b) {   // prima indicazione, oppure il servizio SAIC è ripartito
                open(b);
                opened = true;
            }
            int icon = icon(s);
            int dist = Math.max(0, s.distM);
            boolean newIcon = icon != lastIcon;
            if (newIcon || (dist != lastDist && now - lastDistSent >= MIN_DIST_EVERY_MS)
                    || now - lastDistSent >= REFRESH_MS) {
                sendInfo(b, icon, dist);
                if (newIcon) logPair(s, icon);
            }
            if (opened) {   // la prima freccia dopo «guida partita» l'app del quadro la scarta: si rimanda
                bg.removeCallbacks(resend);
                bg.postDelayed(resend, RESEND_AFTER_OPEN_MS);
            }
            if (newIcon || opened) {
                bg.removeCallbacks(check);
                bg.postDelayed(check, CHECK_AFTER_SEND_MS + (opened ? RESEND_AFTER_OPEN_MS : 0));
            }
            // idea 3: il riquadro nostro, solo con la pagina Navigazione sul quadro
            CarProps cp = VehicleClient.carProps();
            int page = cp != null && cp.ready() ? cp.getIntQuiet(ClusterWindow.PAGE_PROP) : Integer.MIN_VALUE;
            main.post(() -> {
                if (running && openOn != null) window.update(s, page);
            });
            String road = s.road == null ? "" : s.road;
            if (!road.equals(lastRoad)) {
                Rpc.call(b, IFACE, TX_ROAD_INFO, p -> p.writeString(road));
                lastRoad = road;
            }
        } catch (RemoteException | RuntimeException e) {
            Diag.error("quadro.invio", e.toString());
        }
    }

    /** thread bg: freccia e metri al quadro, col nostro segno nel campo «direzione» */
    private void sendInfo(IBinder b, int icon, int dist) throws RemoteException {
        Rpc.call(b, IFACE, TX_GUIDE_INFO, p -> {
            p.writeInt(icon);
            p.writeInt(dist);
            p.writeString(MARK);
        });
        lastIcon = icon;
        lastDist = dist;
        lastDistSent = SystemClock.elapsedRealtime();
    }

    /** thread bg: rimanda l'ultima freccia (dopo «guida partita» la prima va persa) */
    private final Runnable resend = new Runnable() {
        @Override public void run() {
            IBinder b = link.binder();
            if (!running || b == null || openOn != b || lastIcon < 0) return;
            try {
                sendInfo(b, lastIcon, lastDist);
            } catch (RemoteException | RuntimeException e) {
                Diag.error("quadro.invio", "rinvio: " + e);
            }
        }
    };

    /**
     * thread bg: rilegge l'ultima freccia dal servizio generale SAIC. Se non porta il nostro segno l'ha mandata
     * un'altra app (per esempio MG4Link): si scrive nel log e si rimette la nostra.
     */
    private final Runnable check = new Runnable() {
        @Override public void run() {
            IBinder g = general.binder(), b = link.binder();
            if (!running || g == null || b == null || openOn != b || lastIcon < 0) return;
            try {
                java.util.List<?> l = Rpc.call(g, GEN_IFACE, TX_GEN_GUIDE_INFOS, Rpc.NONE,
                        p -> p.readArrayList(ClusterNav.class.getClassLoader()));
                checks++;
                if (l == null || l.size() < 3) {
                    Diag.putQuiet("quadro.controllo", "risposta senza dati (" + l + ")");
                    return;
                }
                Object icon = l.get(0), dist = l.get(1), dir = l.get(2);
                if (MARK.equals(dir)) {
                    Diag.putQuiet("quadro.controllo", "freccia nostra sul quadro (" + checks + " controlli, altre app "
                            + foreign + ")");
                    return;
                }
                foreign++;
                long now = SystemClock.elapsedRealtime();
                if (foreign == 1 || now - foreignLoggedAt >= 30_000) {
                    foreignLoggedAt = now;
                    Diag.put("quadro.altro", "un'altra app scrive sul quadro: icona " + icon + ", " + dist + " m, direzione «"
                            + dir + "» (nostra: icona " + lastIcon + ", " + lastDist + " m) · volte " + foreign);
                }
                sendInfo(b, lastIcon, lastDist);
            } catch (RemoteException | RuntimeException e) {
                Diag.error("quadro.controllo", e.toString());
            }
        }
    };

    /** thread bg: «guida partita» */
    private void open(IBinder b) throws RemoteException {
        Rpc.call(b, IFACE, TX_MAP_NAVIGATING, p -> p.writeInt(1));
        Rpc.call(b, IFACE, TX_GUIDE_STATUS, p -> p.writeInt(1));
        openOn = b;
        lastIcon = -1;
        lastDist = -1;
        lastRoad = null;
        noRouteSince = 0;
        prefs.edit().putBoolean(KEY_OPEN, true).apply();
        Diag.put("quadro.guida", "partita");
        if (!watching) {
            watching = true;
            bg.postDelayed(watch, WATCH_MS);
        }
    }

    /** thread bg: se le indicazioni smettono di arrivare (Android Auto chiuso, telefono staccato) si chiude la guida */
    private final Runnable watch = new Runnable() {
        @Override public void run() {
            if (!running || openOn == null) {
                watching = false;
                return;
            }
            long now = SystemClock.elapsedRealtime();
            if (now - lastGuideAt >= SILENT_MS) {
                watching = false;
                sendEnd("nessuna indicazione da " + SILENT_MS / 1000 + " s");
                return;
            }
            if (noRouteSince != 0 && now - noRouteSince >= END_GRACE_MS) {
                watching = false;
                sendEnd("navigazione ferma in MG4Link da " + END_GRACE_MS / 1000 + " s");
                return;
            }
            check.run();   // ogni 5 s: la freccia sul quadro è ancora la nostra?
            bg.postDelayed(this, WATCH_MS);
        }
    };

    /** «guida finita»: dal thread bg o, alla chiusura, dal principale (due chiamate brevi al servizio) */
    private void sendEnd(String why) {
        openOn = null;
        main.post(() -> window.end(why));
        noRouteSince = 0;
        bg.removeCallbacks(resend);
        bg.removeCallbacks(check);
        IBinder b = link.binder();
        if (b == null) {
            Diag.put("quadro.guida", "fine non inviata (" + why + "): servizio non collegato, si riprova al collegamento");
            return;
        }
        try {
            Rpc.call(b, IFACE, TX_GUIDE_STATUS, p -> p.writeInt(0));
            Rpc.call(b, IFACE, TX_MAP_NAVIGATING, p -> p.writeInt(0));
            prefs.edit().putBoolean(KEY_OPEN, false).apply();
            Diag.put("quadro.guida", "finita (" + why + ")");
        } catch (RemoteException | RuntimeException e) {
            Diag.error("quadro.guida", "fine non inviata (" + why + "): " + e);
        }
    }

    /** thread bg: abbinamenti manovra → icona, per controllarli nel log (al massimo 30 per avvio) */
    private void logPair(NavGuide.State s, int icon) {
        if (pairsLogged >= 30) return;
        String pair = s.type + "/" + s.side + (s.angle > 0 ? "/" + s.angle + "°" : "") + "→" + icon;
        if (pairs.indexOf(" " + pair + ",") >= 0) return;
        pairs.append(' ').append(pair).append(',');
        pairsLogged++;
        Diag.put("quadro.icone", pairs.toString().trim());
    }

    /**
     * Manovra di Android Auto (campi di MG4Link, vedi {@link NavGuide}) → icona dell'app del quadro.
     * {@code turn_side}: 1 sinistra, 2 destra, 3 non detto.
     */
    static int icon(NavGuide.State s) {
        boolean left = s.side == 1, right = s.side == 2;
        switch (s.type) {
            case 3: case 7: return left ? ICON_SLIGHT_LEFT : right ? ICON_SLIGHT_RIGHT : ICON_STRAIGHT;   // leggera, rampa
            case 4: return left ? ICON_LEFT : right ? ICON_RIGHT : ICON_STRAIGHT;                         // svolta
            case 5: return left ? ICON_SHARP_LEFT : right ? ICON_SHARP_RIGHT : ICON_STRAIGHT;             // stretta
            case 6: return right ? ICON_UTURN_RIGHT : ICON_UTURN_LEFT;                                    // inversione
            case 8: return left ? ICON_EXIT_LEFT : right ? ICON_EXIT_RIGHT : ICON_STRAIGHT;               // uscita
            case 9: return left ? ICON_KEEP_LEFT : right ? ICON_KEEP_RIGHT : ICON_STRAIGHT;               // bivio
            case 11: case 12: case 13: return roundabout(s);
            case 16: case 17: return ICON_FERRY;
            case 19: return left ? ICON_DEST_LEFT : right ? ICON_DEST_RIGHT : ICON_DEST;                  // destinazione
            default: return ICON_STRAIGHT;   // 1 partenza, 2 cambio nome, 10 immissione, 14 dritto e codici nuovi
        }
    }

    /**
     * Rotonda: {@code turn_angle} è l'angolo dell'uscita misurato dall'entrata nel senso di marcia (Italia: antiorario,
     * quindi 90° = uscita a destra, 180° = dritto, 270° = a sinistra). {@code roundabout_direction} 1 = orario (guida a
     * sinistra): tutto a specchio. Senza angolo: il lato, altrimenti dritto.
     */
    static int roundabout(NavGuide.State s) {
        boolean cw = s.roundDir == 1;
        int a = s.angle;
        if (a <= 0 || a > 360) {
            if (s.side == 1) return ICON_RB_LEFT;
            if (s.side == 2) return ICON_RB_RIGHT;
            return ICON_RB_STRAIGHT;
        }
        int icon;
        if (a < 68) icon = ICON_RB_SHARP_RIGHT;
        else if (a < 113) icon = ICON_RB_RIGHT;
        else if (a < 158) icon = ICON_RB_SLIGHT_RIGHT;
        else if (a < 203) icon = ICON_RB_STRAIGHT;
        else if (a < 248) icon = ICON_RB_SLIGHT_LEFT;
        else if (a < 293) icon = ICON_RB_LEFT;
        else if (a < 338) icon = ICON_RB_SHARP_LEFT;
        else icon = ICON_RB_UTURN;
        if (!cw) return icon;
        switch (icon) {   // a specchio per le rotonde in senso orario
            case ICON_RB_SHARP_RIGHT: return ICON_RB_SHARP_LEFT;
            case ICON_RB_RIGHT: return ICON_RB_LEFT;
            case ICON_RB_SLIGHT_RIGHT: return ICON_RB_SLIGHT_LEFT;
            case ICON_RB_SLIGHT_LEFT: return ICON_RB_SLIGHT_RIGHT;
            case ICON_RB_LEFT: return ICON_RB_RIGHT;
            case ICON_RB_SHARP_LEFT: return ICON_RB_SHARP_RIGHT;
            default: return icon;
        }
    }
}

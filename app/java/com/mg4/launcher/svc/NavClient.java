package com.mg4.launcher.svc;

import android.content.Context;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;

/**
 * Navigatore MG (riscritto da capo il 17/11/2026). Il launcher dal navigatore usa solo tre cose: quale app di mappe
 * è impostata (per aprirla col tasto della barra), l'unità delle distanze (km o miglia, vedi {@link
 * com.mg4.launcher.ui.Units}) e il comando «apri il navigatore». Le chiede al servizio di adattamento SAIC
 * (com.saicmotor.adapterservice, GeneralService) ogni 5 s mentre il launcher è davanti; stato della guida, via e
 * distanza rimanente si leggono solo per il log.
 * <p>Tolto rispetto alla versione di l'autore del launcher di partenza: il listener delle notifiche push, i broadcast di TomTom, le
 * informazioni sulle manovre e Casa/Lavoro. Nessuno li mostrava più (la scheda navigazione non c'è).
 */
public final class NavClient {
    private static final String PKG = "com.saicmotor.adapterservice";
    private static final String CLS = "com.saicmotor.adapterservice.services.GeneralService";
    private static final String IFACE = "com.saicmotor.adapterservice.IGeneralService";
    // numeri dei comandi di IGeneralService
    private static final int MAP_PACKAGE = 9, IS_NAVIGATING = 18, OPEN_NAV = 20, DISTANCE_UNIT = 28, ROAD = 29,
            GUIDE_STATUS = 31, GUIDE_INFOS = 32, REMAIN_SECONDS = 33, REMAIN_METERS = 34;
    private static final long EVERY_MS = 5000;

    /** quello che si sa del navigatore; un oggetto nuovo a ogni lettura */
    public static final class State {
        public boolean connected, navigating;
        public String mapPackage = "", road = "";
        public int remainMeters = -1, remainSeconds = -1;
    }

    public interface Listener {
        void onNavState(State s);
    }

    private final ServiceLink link;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Handler worker;
    private Listener listener;
    private volatile State last = new State();
    private volatile boolean active;
    /** launcher davanti secondo l'ultimo resume/pause, anche se arrivato prima di start() */
    private volatile boolean wanted = true;
    private String logged = "";
    /** sonda del navigatore MG di serie (01/12/2026, solo log): ultima freccia scritta, per non ripeterla */
    private String probeLogged = "";

    public NavClient(Context ctx) {
        link = new ServiceLink(ctx, "navigatore", ServiceLink.byComponent(PKG, CLS, null));
        link.setOnConnected(this::readNow);
    }

    public void setListener(Listener l) { listener = l; }

    public State last() { return last; }

    public boolean isConnected() { return link.isConnected(); }

    public void start() {
        if (worker == null) {
            HandlerThread t = new HandlerThread("mg4-nav");
            t.start();
            worker = new Handler(t.getLooper());
        }
        link.start();
        if (wanted) resume();   // start() arriva dopo il primo disegno: se nel frattempo il launcher è stato nascosto, si aspetta resume()
    }

    public void stop() {
        pause();
        link.stop();
    }

    /** launcher nascosto: niente letture, il collegamento resta */
    public void pause() {
        wanted = false;
        active = false;
        if (worker != null) worker.removeCallbacks(tick);
    }

    public void resume() {
        wanted = true;
        if (worker == null || active) return;
        active = true;
        readNow();
    }

    private void readNow() {
        if (worker == null || !active) return;
        worker.removeCallbacks(tick);
        worker.post(tick);
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!active) return;
            State s = read();
            last = s;
            main.post(() -> { if (listener != null) listener.onNavState(s); });
            worker.removeCallbacks(this);   // una sola lettura in coda, anche dopo pause/resume veloci
            if (active) worker.postDelayed(this, EVERY_MS);
        }
    };

    private State read() {
        State s = new State();
        IBinder b = link.binder();
        s.connected = b != null;
        if (b == null) return s;
        try {
            String pkg = Rpc.callString(b, IFACE, MAP_PACKAGE);
            s.mapPackage = pkg == null ? "" : pkg;
            com.mg4.launcher.ui.Units.navUnit = Rpc.callInt(b, IFACE, DISTANCE_UNIT);
            int status = Rpc.callInt(b, IFACE, GUIDE_STATUS);
            s.navigating = status > 0 || Rpc.callBool(b, IFACE, IS_NAVIGATING);
            if (s.navigating) {
                String road = Rpc.callString(b, IFACE, ROAD);
                s.road = road == null ? "" : road.trim();
                s.remainMeters = Rpc.callInt(b, IFACE, REMAIN_METERS);
                s.remainSeconds = Rpc.callInt(b, IFACE, REMAIN_SECONDS);
                probeGuideInfos(b, s);
            } else {
                NavGuide.updateSeries(null);
            }
            String line = "app " + (s.mapPackage.isEmpty() ? "?" : s.mapPackage) + " · unità " + com.mg4.launcher.ui.Units.navUnit
                    + " · guida " + (s.navigating ? "sì (" + s.remainMeters + " m, " + s.remainSeconds + " s, " + s.road + ")" : "no");
            if (!line.equals(logged)) {
                logged = line;
                Diag.put("nav.stato", line);
            }
        } catch (Exception e) {
            Diag.error("navigatore", e.toString());
        }
        return s;
    }

    /**
     * Sonda solo log (Chat T, 01/12/2026): l'ultima freccia arrivata al servizio SAIC, la stessa che disegna il quadro
     * (icona 0..39 come {@code ic_tbt_N}, metri alla svolta, testo). Serve a vedere se il navigatore MG di serie
     * (TeleNav) la manda; il testo distingue le fonti: «rivela» = nostro ponte, frasi tipo «Svolta a sinistra» =
     * MG4Link. Nessuna grafica: si scrive solo quando cambia.
     */
    private void probeGuideInfos(IBinder b, State s) {
        try {
            java.util.List<?> l = Rpc.call(b, IFACE, GUIDE_INFOS, Rpc.NONE,
                    p -> p.readArrayList(NavClient.class.getClassLoader()));
            String line = l == null || l.size() < 3 ? "risposta senza dati (" + l + ")"
                    : "icona " + l.get(0) + " · " + l.get(1) + " m · testo «" + l.get(2) + "» · app " + s.mapPackage;
            if (!line.equals(probeLogged)) {
                probeLogged = line;
                Diag.put("navserie.freccia", line);
            }
            // Chat T 01/12/2026: la stessa freccia va nel riquadro Navigazione della home (se MG4Link non guida)
            if (l == null || l.size() < 3 || !(l.get(0) instanceof Number) || !(l.get(1) instanceof Number)) {
                NavGuide.updateSeries(null);
                return;
            }
            String text = l.get(2) == null ? "" : String.valueOf(l.get(2)).trim();
            if (text.contains("rivela")) return;   // freccia scritta dal nostro ponte: viene da MG4Link
            NavGuide.updateSeries(seriesBundle(((Number) l.get(0)).intValue(), ((Number) l.get(1)).intValue(), text, s));
        } catch (Exception e) {
            Diag.error("navserie.freccia", e.toString());
        }
    }

    /**
     * Icona del quadro ({@code ic_tbt_N}) → campi di MG4Link per {@link NavGuide}: è la tabella di {@link
     * ClusterNav#icon} letta al contrario (icone dell'app del quadro, firmware R67). Confermate dai log del 01/12:
     * 1 «Turn Left», 2 «Turn Right», 4 «Direction Right», 7 «To right 4 o'clock» (stretta a destra). Icone fuori tabella:
     * tipo 0 (freccia dritta) con il testo di TeleNav.
     */
    private static android.os.Bundle seriesBundle(int icon, int meters, String text, State s) {
        int type = 0, side = 3, angle = -1;
        switch (icon) {
            case ClusterNav.ICON_STRAIGHT: type = 14; break;
            case ClusterNav.ICON_LEFT: type = 4; side = 1; break;
            case ClusterNav.ICON_RIGHT: type = 4; side = 2; break;
            case ClusterNav.ICON_SLIGHT_LEFT: type = 3; side = 1; break;
            case ClusterNav.ICON_SLIGHT_RIGHT: type = 3; side = 2; break;
            case ClusterNav.ICON_UTURN_LEFT: type = 6; side = 1; break;
            case ClusterNav.ICON_UTURN_RIGHT: type = 6; side = 2; break;
            case ClusterNav.ICON_SHARP_RIGHT: type = 5; side = 2; break;
            case ClusterNav.ICON_SHARP_LEFT: type = 5; side = 1; break;
            // rotonde: angolo dell'uscita dall'entrata, senso antiorario (Italia), come ClusterNav.roundabout
            case ClusterNav.ICON_RB_STRAIGHT: type = 13; angle = 180; break;
            case ClusterNav.ICON_RB_LEFT: type = 13; angle = 270; side = 1; break;
            case ClusterNav.ICON_RB_RIGHT: type = 13; angle = 90; side = 2; break;
            case ClusterNav.ICON_RB_UTURN: type = 13; angle = 350; break;
            case ClusterNav.ICON_RB_SLIGHT_RIGHT: type = 13; angle = 135; side = 2; break;
            case ClusterNav.ICON_RB_SHARP_RIGHT: type = 13; angle = 45; side = 2; break;
            case ClusterNav.ICON_RB_SHARP_LEFT: type = 13; angle = 315; side = 1; break;
            case ClusterNav.ICON_RB_SLIGHT_LEFT: type = 13; angle = 225; side = 1; break;
            case ClusterNav.ICON_KEEP_LEFT: type = 9; side = 1; break;
            case ClusterNav.ICON_KEEP_RIGHT: type = 9; side = 2; break;
            case ClusterNav.ICON_FERRY: type = 16; break;
            case ClusterNav.ICON_DEST: type = 19; break;
            case ClusterNav.ICON_DEST_LEFT: type = 19; side = 1; break;
            case ClusterNav.ICON_DEST_RIGHT: type = 19; side = 2; break;
            case ClusterNav.ICON_EXIT_LEFT: type = 8; side = 1; break;
            case ClusterNav.ICON_EXIT_RIGHT: type = 8; side = 2; break;
            default: break;   // icona non ancora vista: freccia dritta e testo di TeleNav
        }
        android.os.Bundle b = new android.os.Bundle();
        b.putInt("next_event_type", type);
        b.putInt("turn_side", side);
        b.putInt("turn_angle", angle);
        b.putInt("distance_meters", Math.max(0, meters));
        b.putInt("total_distance_meters", Math.max(0, s.remainMeters));
        // il comando 33 dà minuti, non secondi: 67 km → 50–58 nel log del 01/12
        if (s.remainSeconds >= 0) b.putLong("total_time_seconds", s.remainSeconds * 60L);
        b.putString("road", s.road);
        b.putString("action_text", text);
        return b;
    }

    /** apre il navigatore impostato nell'auto */
    public void openNavigator() {
        if (worker == null) return;
        worker.post(() -> {
            try {
                Rpc.call(link.binder(), IFACE, OPEN_NAV, Rpc.NONE);
            } catch (Exception e) {
                Diag.error("navigatore.apri", e.toString());
            }
        });
    }
}

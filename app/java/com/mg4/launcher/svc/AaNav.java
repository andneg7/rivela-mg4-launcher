package com.mg4.launcher.svc;

import android.app.ActivityManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Process;
import android.os.SystemClock;
import android.util.Base64;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Chat D, 23/11/2026: indicazioni di navigazione di Android Auto, <b>passo 1: solo diagnosi nel log</b>.
 * Studio: {@code docs/studio-navigazione-quadro.md}. Sul quadro e sullo schermo non compare niente.
 *
 * <p>Con Android Auto, il servizio AllGo {@code com.allgo.rui} riceve da Google le indicazioni (testo, tipo e immagine
 * della freccia) e le manda a tutti i client registrati con {@code IRemoteSessionCallback.onExtrasChanged(action,
 * Bundle)}, azione {@code com.allgo.action.AANAV}. L'app MG del quadro è uno di questi client ma non le mostra.
 * Qui ci si registra come client in più (la callback si aggiunge a una lista, non sostituisce quelle degli altri) e si
 * scrive nel log cosa arriva; la prima immagine di ogni freccia diversa si salva in PNG in {@code files/aanav/} e si
 * manda nel repository dei log, accanto ai log ({@code SWI68/<codice>/aanav/<giorno>/…}).
 *
 * <p>Interfacce AllGo scritte a mano (nessuna classe AllGo nel launcher):
 * {@code IRemoteUIService.register(IRemoteDeviceCallback, IRemoteSessionCallback, IErrorCallback)} = transazione 1;
 * {@code IRemoteSessionCallback.onExtrasChanged(String, Bundle)} = transazione 9. Le transazioni 1–8 della callback
 * portano un Parcelable AllGo che non abbiamo: si contano e basta, senza leggerle.
 *
 * <p>Nel log: {@code aanav.bind/.stato} (collegamento, da {@link ServiceLink}), {@code aanav.register},
 * {@code aanav.primo}, {@code aanav.chiavi}, {@code aanav.tipo.<n>} (testo, tipo, misure dell'icona),
 * {@code aanav.icona.<nn>}, {@code aanav.invio}, {@code aanav.conteggi} e {@code aanav.callback} (solo valore).
 *
 * <p>Passo 1b (23/11, nessun evento AANAV con un percorso attivo in Maps): a ogni sessione Android Auto si leggono le
 * righe di logcat dei processi AllGo, dal minuto prima: tutte per i primi 2 minuti (la stretta di mano col telefono, dove
 * l'auto dice cosa sa mostrare), poi per 10 minuti solo quelle che parlano di navigazione. Vanno in
 * {@code files/aanav/logcat_<ora>.txt}, inviato come le icone; nel log {@code aanav.logcat} e {@code aanav.logcat.nav.<nn>}
 * (le prime 20 righe di navigazione diverse). READ_LOGS c'è già (firma platform, come per il buffer dei crash).
 */
public final class AaNav {
    private static final String PKG = "com.allgo.rui", CLS = "com.allgo.rui.RemoteUIService";
    private static final String SERVICE = "com.allgo.rui.IRemoteUIService";
    private static final String CALLBACK = "com.allgo.rui.IRemoteSessionCallback";
    private static final int TX_REGISTER = 1, CB_EXTRAS_CHANGED = 9;

    static final String ACTION_NAV = "com.allgo.action.AANAV";
    static final String EXTRA_MESSAGE = "com.allgo.extra.AANAV_message";
    static final String EXTRA_TYPE = "com.allgo.extra.AANAV_message_type";
    static final String EXTRA_ICON = "com.allgo.extra.AANAV_icon";
    /**
     * Broadcast di navigazione (chat D 25/11, prossima svolta per il riquadro in home, richiesta di un tester): nel
     * firmware R67 il servizio vocale SAIC (VrSpeechService.CarplayAANavReceiver) li riceve con un ricevitore
     * registrato dal codice, senza permesso nel filtro: «com.allgo.action.AANAV» (Android Auto, extra
     * «Navigation Status» = Active) e «ACTION_CARPLAY_NAVI_METADATA» (CarPlay, extra IS_TBT_ACTIVE = svolta per
     * svolta attiva). Qui solo nel log: chiavi, conteggi e un esempio dei valori.
     */
    static final String ACTION_CP_NAV = "ACTION_CARPLAY_NAVI_METADATA";
    /**
     * Chat T 28/11/2026: indicazioni di MG4Link (Android Auto nostro al posto di AllGo, stesso pacchetto
     * {@code com.allgo.app.androidauto}). Le manda circa ogni secondo con questa azione ed extra semplici
     * (distance_meters, road, next_event_type, action_text, turn_side, turn_number, turn_angle,
     * total_distance_meters, total_time_seconds, estimated_arrival, roundabout_direction). Nel codice pubblico di MG4Link
     * il broadcast parte con il permesso {@link #MG4LINK_PERMISSION}, che MG4Link non dichiara: lo riceve di sicuro solo
     * un'app con uid di sistema. Il launcher non lo è: qui si prova e si scrive nel log se arriva e se il permesso esiste.
     */
    static final String ACTION_MG4LINK_NAV = "com.andrerinas.headunitrevived.NAVIGATION_UPDATE";
    static final String MG4LINK_PERMISSION = "com.andrerinas.headunitrevived.permission.NAVIGATION_UPDATE";
    /** chiavi di cui non si scrive il valore (dati personali): resta solo il nome della chiave */
    private static final Pattern PRIVATE_KEY = Pattern.compile("(?i)dest|address|addr|phone|contact|lat|lon|coord|position|home|work|name_of_place|poi");

    /** controllo periodico: registrazione mancata o servizio ripartito → si riprova */
    private static final long CHECK_MS = 10_000;
    /** invio delle icone non riuscito → si riprova dopo un minuto */
    private static final long UPLOAD_RETRY_MS = 60_000;
    /** per ogni tipo, al massimo una riga di log ogni 5 s (le distanze cambiano di continuo); il valore resta aggiornato */
    private static final long TYPE_LINE_MS = 5_000;
    /** righe aanav.tipo.* per avvio del launcher: il log tiene 400 eventi in tutto, non devono sparire gli altri */
    private static final int MAX_LINES = 150;
    private static final int MAX_ICONS = 20;

    // ---- passo 1b: logcat di AllGo
    /** il logcat si legge dal minuto prima dell'inizio della sessione */
    private static final long TAP_BACK_MS = 60_000;
    /** tutte le righe AllGo per i primi 2 minuti, poi solo quelle di navigazione */
    private static final long TAP_ALL_MS = 120_000;
    private static final long TAP_TOTAL_MS = 10 * 60_000;
    private static final int TAP_MAX_LINES = 2500, TAP_MAX_SESSIONS = 3, TAP_NAV_LINES = 20;
    /** formato «-v time»: 11-23 18:34:37.123 I/Tag( 1234): testo */
    private static final Pattern LOG_LINE = Pattern.compile("^\\S+ \\S+ [VDIWEF]/(.*?)\\(\\s*(\\d+)\\): (.*)$");
    /** processi senza nome di pacchetto (parti native di Android Auto): si riconoscono dal tag */
    private static final Pattern ALLGO_TAG = Pattern.compile("(?i)allgo|aap|androidauto|android_auto|\\brui|gal|projection");
    private static final Pattern NAV_WORDS = Pattern.compile(
            "(?i)nav|turn|maneuv|manoeuv|instrument|cluster|guidance|distance|roundabout|lane|sensor|discover|service.?type|channel");

    private static AaNav current;
    /**
     * Ultima «sessione avviata» ricevuta da AllGo (elapsedRealtime); 0 = chiusa o fallita. MG4Link la ripete ogni 30 s
     * finché il telefono è collegato (logcat 01/12: «DiAuto session started» ogni 30 s). La legge «Ciao MG».
     */
    private static volatile long sessionAt;
    /** senza una nuova «sessione avviata» per questo tempo, il telefono si considera scollegato */
    private static final long SESSION_MS = 75_000;

    /** true se un telefono è collegato in proiezione (MG4Link o Android Auto), anche con la sua schermata dietro. */
    public static boolean sessionActive() {
        long t = sessionAt;
        return t != 0 && SystemClock.elapsedRealtime() - t < SESSION_MS;
    }
    /**
     * Una sola callback per processo: {@code unregister()} di AllGo non fa niente e la callback resta nella sua lista
     * finché il nostro processo vive. Se l'attività si ricrea non se ne aggiunge un'altra (niente eventi doppi).
     */
    private static final SessionCallback CB = new SessionCallback();
    /** servizio AllGo su cui la callback è già registrata */
    private static IBinder registeredOn;
    private static int registrations;

    private final Context app;
    private final ServiceLink link;
    private final HandlerThread thread, upThread;
    private final Handler bg, up;
    private volatile boolean running;

    // stato del log, solo dal thread bg
    private final Map<String, Integer> counts = new TreeMap<>();
    private final Map<String, Long> lastLineAt = new HashMap<>();
    private final Map<String, String> lastLine = new HashMap<>();
    private final Map<String, Integer> lastIcon = new HashMap<>();
    private final Set<Integer> iconsSeen = new HashSet<>();
    private final int[] callbackCounts = new int[CB_EXTRAS_CHANGED + 1];
    private int lines, saved;
    // broadcast di navigazione (thread bg)
    private final android.content.BroadcastReceiver navReceiver = new android.content.BroadcastReceiver() {
        @Override public void onReceive(Context c, android.content.Intent i) {
            onNavBroadcast(i);
        }
    };
    private boolean navReceiverOn;
    /** app ponte di sistema che riceve le indicazioni di MG4Link al posto nostro (Chat T 28/11) */
    private volatile Ponte ponte;
    /** indicazioni di MG4Link sul quadro tramite il servizio mappe SAIC (Chat T 28/11) */
    private volatile ClusterNav clusterNav;
    private int bcAa, bcCp, bcMl;
    private final Set<String> bcKeysSeen = new HashSet<>();
    private boolean firstSeen, linesFull;

    // icone da inviare (thread bg e up)
    private final List<File> pending = new ArrayList<>();
    private long lastUploadTry;
    private boolean uploading;

    // logcat di AllGo (thread bg per l'avvio, thread «mg4-aanav-logcat» per la lettura)
    private volatile java.lang.Process tapProc;
    private Thread tapThread;
    private int taps;

    private AaNav(Context c) {
        app = c.getApplicationContext();
        link = new ServiceLink(app, "aanav", ServiceLink.byComponent(PKG, CLS, null));
        thread = new HandlerThread("mg4-aanav", Process.THREAD_PRIORITY_BACKGROUND);
        thread.start();
        bg = new Handler(thread.getLooper());
        upThread = new HandlerThread("mg4-aanav-invio", Process.THREAD_PRIORITY_LOWEST);
        upThread.start();
        up = new Handler(upThread.getLooper());
    }

    /** dall'attività principale, dopo lo sblocco dell'utente (come gli altri servizi) */
    public static synchronized void start(Context c) {
        if (current != null) return;
        current = new AaNav(c);
        current.begin();
    }

    /** dall'{@code onDestroy} dell'attività principale */
    public static synchronized void stop() {
        if (current == null) return;
        current.end();
        current = null;
    }

    private static synchronized AaNav current() { return current; }

    /**
     * Chat T 30/11/2026: indicazioni del box Android di un tester arrivate dal cavo USB ({@link CableProbe}), con gli
     * stessi campi di MG4Link: passano dalla stessa strada (scheda Navigazione e frecce sul quadro).
     */
    static void fromCable(Bundle b) {
        AaNav a = current();
        if (a == null || !a.running || b == null) return;
        android.content.Intent i = new android.content.Intent(Ponte.NAV_ACTION);
        i.putExtras(b);
        a.bg.post(() -> a.onNavBroadcast(i));
    }

    private void begin() {
        running = true;
        try {
            android.content.IntentFilter f = new android.content.IntentFilter(ACTION_NAV);
            f.addAction(ACTION_CP_NAV);
            f.addAction(ACTION_MG4LINK_NAV);
            app.registerReceiver(navReceiver, f, null, bg);   // eventi sul thread bg, come le callback di AllGo
            navReceiverOn = true;
            Diag.put("aanav.broadcast", "in ascolto: " + ACTION_NAV + ", " + ACTION_CP_NAV + ", " + ACTION_MG4LINK_NAV);
            logMg4LinkPermission();
            bg.post(() -> {
                if (!running) return;
                ponte = new Ponte(app, bg, this::onNavBroadcast);
                ponte.start();
            });
        } catch (RuntimeException e) {
            Diag.error("aanav.broadcast", "ascolto non partito: " + e);
        }
        link.setOnConnected(() -> bg.post(this::register));
        link.start();
        bg.postDelayed(check, CHECK_MS);
        clusterNav = new ClusterNav(app, bg);
        clusterNav.start();
    }

    private void end() {
        running = false;
        Ponte p = ponte;
        ponte = null;
        if (p != null) p.stop();
        if (clusterNav != null) clusterNav.stop();
        clusterNav = null;
        if (navReceiverOn) {
            try {
                app.unregisterReceiver(navReceiver);
            } catch (IllegalArgumentException e) {
                Diag.put("aanav.broadcast", "già tolto: " + e.getMessage());
            }
            navReceiverOn = false;
        }
        stopTap();
        link.stop();
        bg.removeCallbacksAndMessages(null);
        up.removeCallbacksAndMessages(null);
        thread.quitSafely();
        upThread.quitSafely();
    }

    private final Runnable check = new Runnable() {
        @Override public void run() {
            if (!running) return;
            IBinder b = link.binder();
            if (b != null && b != registeredOn) register();
            boolean retry;
            synchronized (pending) {
                retry = !pending.isEmpty() && !uploading && SystemClock.elapsedRealtime() - lastUploadTry >= UPLOAD_RETRY_MS;
            }
            if (retry) up.post(AaNav.this::uploadPending);
            bg.postDelayed(this, CHECK_MS);
        }
    };

    /** thread bg */
    private void register() {
        IBinder b = link.binder();
        if (!running || b == null || b == registeredOn) return;
        try {
            link.lastCall = "register";
            Integer answer = Rpc.call(b, SERVICE, TX_REGISTER, p -> {
                p.writeStrongBinder(null);   // IRemoteDeviceCallback: non serve
                p.writeStrongBinder(CB);     // IRemoteSessionCallback: la nostra
                p.writeStrongBinder(null);   // IErrorCallback: non serve
            }, p -> p.dataAvail() >= 4 ? p.readInt() : null);
            registeredOn = b;
            registrations++;
            Diag.put("aanav.register", "ok" + (answer != null ? " (risposta " + answer + ")" : "")
                    + (registrations > 1 ? ", volta " + registrations + " (servizio AllGo ripartito)" : ""));
        } catch (Exception e) {
            Diag.put("aanav.register", "non riuscito: " + e + " (riprovo tra 10 s)");
        }
    }

    // ------------------------------------------------------------------ callback (thread del binder)

    /**
     * {@code IRemoteSessionCallback} di AllGo. Deve rispondere subito: il servizio AllGo chiama i client uno dopo
     * l'altro, quindi qui si copia il Bundle e il resto si fa sul thread bg. Nessuna eccezione deve uscire di qui.
     */
    private static final class SessionCallback extends Binder {
        SessionCallback() {
            attachInterface(null, CALLBACK);
        }

        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws android.os.RemoteException {
            if (code < FIRST_CALL_TRANSACTION || code > CB_EXTRAS_CHANGED)
                return super.onTransact(code, data, reply, flags);   // INTERFACE_TRANSACTION e simili
            AaNav n = current();
            try {
                if (code == CB_EXTRAS_CHANGED) {
                    data.enforceInterface(CALLBACK);
                    String action = data.readString();
                    Bundle extras = null;
                    if (data.readInt() != 0) {
                        extras = Bundle.CREATOR.createFromParcel(data);
                        extras.setClassLoader(Bitmap.class.getClassLoader());
                        extras.size();   // letto adesso, con il class loader giusto: gli errori finiscono nel catch qui sotto
                    }
                    if (n != null && n.running) {
                        final Bundle b = extras;
                        n.bg.post(() -> n.onExtras(action, b));
                    }
                } else if (n != null && n.running) {
                    // 1–8: contengono un Parcelable AllGo (RemoteDevice) che non abbiamo: non si leggono
                    n.bg.post(() -> n.onOtherCallback(code));
                }
            } catch (Throwable t) {
                Diag.error("aanav.callback", "transazione " + code + ": " + t);
            }
            if (reply != null) reply.writeNoException();
            return true;
        }
    }

    /** thread bg */
    private void onOtherCallback(int code) {
        callbackCounts[code]++;
        StringBuilder s = new StringBuilder();
        String[] names = {"", "nativeUI", "telefono", "riproduzione", "schermoAvviato", "schermoFermo",
                "sessioneAvviata", "sessioneChiusa", "sessioneFallita", "extras"};
        for (int i = 1; i < callbackCounts.length; i++)
            if (callbackCounts[i] > 0) s.append(s.length() > 0 ? ", " : "").append(names[i]).append(' ').append(callbackCounts[i]);
        Diag.putQuiet("aanav.callback", s.toString());
        if (callbackCounts[code] == 1) Diag.put("aanav.callback." + code, "prima chiamata (" + names[code] + ")");
        if (code == 6) sessionAt = SystemClock.elapsedRealtime();   // sessione avviata (MG4Link: ogni 30 s)
        else if (code == 7 || code == 8) sessionAt = 0;              // sessione chiusa o fallita
        if (code == 6 || code == 4) startTap();   // sessione avviata / schermo avviato (se il launcher parte a sessione già aperta)
    }

    /** thread bg */
    private void onExtras(String action, Bundle b) {
        callbackCounts[CB_EXTRAS_CHANGED]++;
        try {
            Object typeObj = b != null ? b.get(EXTRA_TYPE) : null;
            Object msgObj = b != null ? b.get(EXTRA_MESSAGE) : null;
            Object iconObj = b != null ? b.get(EXTRA_ICON) : null;
            String type = typeObj != null ? String.valueOf(typeObj) : "-";
            String msg = msgObj != null ? String.valueOf(msgObj) : null;
            Bitmap icon = iconObj instanceof Bitmap ? (Bitmap) iconObj : null;
            boolean nav = ACTION_NAV.equals(action);

            String countKey = (nav ? "AANAV" : String.valueOf(action)) + " tipo " + type;
            Integer c = counts.get(countKey);
            counts.put(countKey, c == null ? 1 : c + 1);
            Diag.putQuiet("aanav.conteggi", counts.toString());

            if (!firstSeen) {
                firstSeen = true;
                Diag.put("aanav.primo", "primo evento: " + action);
            }
            Diag.put("aanav.chiavi", action + " → " + keys(b));

            int iconHash = icon != null ? hash(icon) : 0;
            String iconInfo = icon == null ? (iconObj != null ? "non Bitmap: " + iconObj.getClass().getName() : "nessuna")
                    : icon.getWidth() + "×" + icon.getHeight() + " " + icon.getConfig() + (icon.hasAlpha() ? " trasparente" : "")
                    + " #" + Integer.toHexString(iconHash);
            String line = (nav ? "" : action + " · ") + "tipo " + type + (typeObj != null ? " (" + typeObj.getClass().getSimpleName() + ")" : "")
                    + " · «" + (msg != null ? msg : "nessun testo") + "» · icona " + iconInfo;
            logType(type, line, iconHash);

            if (icon != null) saveIcon(icon, iconHash, type, msg);
        } catch (Throwable t) {
            Diag.error("aanav.evento", t.toString());
        }
    }

    /**
     * thread bg: un broadcast di navigazione (Android Auto o CarPlay). Conteggi sempre; le chiavi quando cambiano
     * (al massimo 20 elenchi diversi); i valori con lo stesso limite delle altre righe (logType), senza i dati
     * personali e con le scritte tagliate a 60 caratteri; le immagini salvate come le frecce di AllGo.
     */
    private void onNavBroadcast(android.content.Intent i) {
        if (!running || i == null) return;
        try {
            boolean cp = ACTION_CP_NAV.equals(i.getAction());
            boolean viaPonte = Ponte.NAV_ACTION.equals(i.getAction());
            boolean ml = viaPonte || ACTION_MG4LINK_NAV.equals(i.getAction());
            String src = cp ? "cp" : ml ? "mg4link" : "aa";
            if (cp) bcCp++; else if (ml) bcMl++; else bcAa++;
            Diag.putQuiet("aanav.broadcast.conteggi", "Android Auto " + bcAa + " · CarPlay " + bcCp + " · MG4Link " + bcMl);
            int mine = cp ? bcCp : ml ? bcMl : bcAa;
            if (bcAa + bcCp + bcMl == 1 || mine == 1)
                Diag.put("aanav.broadcast.primo", (cp ? "CarPlay" : viaPonte ? "MG4Link dal ponte" : ml ? "MG4Link" : "Android Auto")
                        + ": " + i.getAction());
            Bundle b = i.getExtras();
            if (ml) NavGuide.update(b);   // Chat T 28/11: scheda di navigazione in grande della home
            ClusterNav cn = clusterNav;
            if (ml && cn != null) cn.onGuide(NavGuide.last());   // Chat T 28/11: frecce sul quadro
            String k = keys(b);
            if (bcKeysSeen.size() < 20 && bcKeysSeen.add(src + k)) Diag.put("aanav." + src + ".chiavi", k);
            StringBuilder v = new StringBuilder();
            Bitmap img = null;
            int imgHash = 0;
            if (b != null) {
                for (String key : new TreeSet<>(b.keySet())) {
                    Object o = b.get(key);
                    String val;
                    if (o == null) val = "null";
                    else if (PRIVATE_KEY.matcher(key).find()) val = "(non scritto)";
                    else if (o instanceof Bitmap) {
                        Bitmap bm = (Bitmap) o;
                        imgHash = hash(bm);
                        img = bm;
                        val = "immagine " + bm.getWidth() + "×" + bm.getHeight() + " #" + Integer.toHexString(imgHash);
                    } else if (o instanceof byte[]) val = "byte[" + ((byte[]) o).length + "]";
                    else {
                        val = String.valueOf(o).replace('\n', ' ');
                        if (val.length() > 60) val = val.substring(0, 60) + "…";
                    }
                    v.append(v.length() > 0 ? " · " : "").append(key).append('=').append(val);
                }
            }
            logType(src, v.length() > 0 ? v.toString() : "nessun extra", imgHash);
            if (img != null) saveIcon(img, imgHash, src, null);
        } catch (Throwable t) {
            Diag.error("aanav.broadcast", t.toString());
        }
    }

    /**
     * Se il permesso con cui MG4Link manda le indicazioni esiste sull'auto e se il launcher lo ha. Se non esiste, il
     * sistema consegna il broadcast solo alle app con uid di sistema: ci servirà un'altra strada.
     */
    private void logMg4LinkPermission() {
        String state;
        try {
            android.content.pm.PermissionInfo pi = app.getPackageManager().getPermissionInfo(MG4LINK_PERMISSION, 0);
            boolean have = app.checkSelfPermission(MG4LINK_PERMISSION) == android.content.pm.PackageManager.PERMISSION_GRANTED;
            state = "dichiarato da " + pi.packageName + ", livello " + pi.protectionLevel + ", launcher " + (have ? "lo ha" : "non lo ha");
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            state = "non dichiarato da nessuna app (arriva solo alle app di sistema)";
        } catch (RuntimeException e) {
            state = "non letto: " + e;
        }
        Diag.put("aanav.mg4link.permesso", state);
    }

    /** una riga per tipo solo quando cambia, al massimo ogni 5 s (subito se cambia la freccia) e 150 righe per avvio */
    private void logType(String type, String line, int iconHash) {
        String key = "aanav.tipo." + type;
        if (line.equals(lastLine.get(key))) return;
        lastLine.put(key, line);
        long now = SystemClock.elapsedRealtime();
        Long at = lastLineAt.get(key);
        Integer prevIcon = lastIcon.put(key, iconHash);
        boolean newArrow = prevIcon == null || prevIcon != iconHash;
        if (lines < MAX_LINES && (at == null || newArrow || now - at >= TYPE_LINE_MS)) {
            lines++;
            lastLineAt.put(key, now);
            Diag.put(key, line);
        } else {
            Diag.putQuiet(key, line);
            if (lines >= MAX_LINES && !linesFull) {
                linesFull = true;
                Diag.put("aanav.log", MAX_LINES + " righe raggiunte: da qui solo l'ultimo valore di ogni aanav.tipo.* e i conteggi");
            }
        }
    }

    private static String keys(Bundle b) {
        if (b == null) return "nessun Bundle";
        StringBuilder s = new StringBuilder();
        for (String k : new TreeSet<>(b.keySet())) {
            Object v = b.get(k);
            s.append(s.length() > 0 ? ", " : "").append(k).append(" (").append(v != null ? v.getClass().getSimpleName() : "null").append(')');
        }
        return s.length() > 0 ? s.toString() : "Bundle vuoto";
    }

    /** impronta dei pixel: stessa freccia = stesso numero */
    private static int hash(Bitmap bmp) {
        int w = bmp.getWidth(), h = bmp.getHeight();
        if (w <= 0 || h <= 0) return 0;
        int[] px = new int[w * h];
        bmp.getPixels(px, 0, w, 0, 0, w, h);
        int r = 31 * w + h;
        for (int p : px) r = 31 * r + p;
        return r;
    }

    // ------------------------------------------------------------------ icone in PNG

    /** thread bg: la prima volta che compare una freccia diversa, al massimo 20 per avvio */
    private void saveIcon(Bitmap icon, int iconHash, String type, String msg) {
        if (saved >= MAX_ICONS || !iconsSeen.add(iconHash)) return;
        saved++;
        File dir = new File(app.getFilesDir(), "aanav");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        String text = msg == null ? "" : msg.replaceAll("[^a-zA-Z0-9]+", "-");
        if (text.length() > 30) text = text.substring(0, 30);
        String name = String.format(Locale.ROOT, "%02d_t%s_%s_%dx%d.png", saved, type.replaceAll("[^a-zA-Z0-9-]", ""),
                text, icon.getWidth(), icon.getHeight());
        File f = new File(dir, name);
        try (FileOutputStream o = new FileOutputStream(f)) {
            if (!icon.compress(Bitmap.CompressFormat.PNG, 100, o)) throw new java.io.IOException("compress = false");
        } catch (Exception e) {
            Diag.error("aanav.icona", name + ": " + e);
            return;
        }
        Diag.put(String.format(Locale.ROOT, "aanav.icona.%02d", saved), name + " (" + f.length() / 1024 + " KB)");
        synchronized (pending) {
            pending.add(f);
        }
        up.post(this::uploadPending);
    }

    // ------------------------------------------------------------------ passo 1b: logcat di AllGo

    /** thread bg: una lettura per sessione Android Auto, al massimo 3 per avvio del launcher */
    private void startTap() {
        if (tapThread != null && tapThread.isAlive()) return;
        if (taps >= TAP_MAX_SESSIONS) return;
        taps++;
        final String since = new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.ROOT)
                .format(new Date(System.currentTimeMillis() - TAP_BACK_MS));
        final File f = new File(new File(app.getFilesDir(), "aanav"),
                "logcat_" + new SimpleDateFormat("HH-mm-ss", Locale.ROOT).format(new Date()) + ".txt");
        tapThread = new Thread(() -> runTap(since, f), "mg4-aanav-logcat");
        tapThread.setPriority(Thread.MIN_PRIORITY);
        tapThread.start();
    }

    private void stopTap() {
        java.lang.Process p = tapProc;
        if (p != null) p.destroy();   // il thread di lettura esce da solo (fine del flusso)
    }

    /** processi AllGo in esecuzione (con la firma platform si vedono anche quelli delle altre app) */
    private Set<Integer> allgoPids(StringBuilder names) {
        Set<Integer> pids = new HashSet<>();
        ActivityManager am = (ActivityManager) app.getSystemService(Context.ACTIVITY_SERVICE);
        List<ActivityManager.RunningAppProcessInfo> list = am != null ? am.getRunningAppProcesses() : null;
        if (list != null) for (ActivityManager.RunningAppProcessInfo i : list) {
            if (i.processName == null || !i.processName.startsWith("com.allgo")) continue;
            pids.add(i.pid);
            if (names != null) names.append(names.length() > 0 ? ", " : "").append(i.processName).append(' ').append(i.pid);
        }
        return pids;
    }

    /** thread «mg4-aanav-logcat» */
    private void runTap(String since, File f) {
        StringBuilder names = new StringBuilder();
        Set<Integer> pids = allgoPids(names);
        int myPid = Process.myPid();
        long start = SystemClock.elapsedRealtime(), lastPids = start;
        int kept = 0, read = 0, navLines = 0;
        Set<String> navSeen = new HashSet<>();
        String end = "fine del flusso";
        Diag.put("aanav.logcat", "inizio (sessione " + taps + "), processi AllGo: " + (names.length() > 0 ? names : "nessuno trovato"));
        //noinspection ResultOfMethodCallIgnored
        f.getParentFile().mkdirs();
        try (Writer out = new OutputStreamWriter(new FileOutputStream(f), StandardCharsets.UTF_8)) {
            out.write("Rivela AaNav passo 1b · logcat dal " + since + " · processi AllGo: " + names + "\n");
            out.write("Prime " + TAP_ALL_MS / 60_000 + " min: tutte le righe AllGo; poi solo navigazione (" + NAV_WORDS.pattern() + ")\n\n");
            java.lang.Process p = new ProcessBuilder("logcat", "-v", "time", "-T", since).redirectErrorStream(true).start();
            tapProc = p;
            try (BufferedReader in = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while (running && (line = in.readLine()) != null) {
                    read++;
                    long now = SystemClock.elapsedRealtime();
                    if (now - start > TAP_TOTAL_MS) { end = "10 minuti passati"; break; }
                    if (now - lastPids > 30_000) {   // Android Auto può ripartire con un altro numero di processo
                        pids.addAll(allgoPids(null));
                        lastPids = now;
                    }
                    Matcher m = LOG_LINE.matcher(line);
                    if (!m.matches()) continue;
                    int pid;
                    try {
                        pid = Integer.parseInt(m.group(2));
                    } catch (NumberFormatException e) {
                        continue;   // il pattern prende solo cifre: non succede
                    }
                    if (pid == myPid) continue;
                    String tag = m.group(1).trim();
                    if (!pids.contains(pid) && !ALLGO_TAG.matcher(tag).find()) continue;
                    boolean nav = NAV_WORDS.matcher(tag + " " + m.group(3)).find();
                    if (!nav && now - start > TAP_ALL_MS) continue;
                    out.write(line);
                    out.write('\n');
                    if (++kept >= TAP_MAX_LINES) { end = TAP_MAX_LINES + " righe"; break; }
                    if (nav && navLines < TAP_NAV_LINES) {
                        // nel log principale le prime righe di navigazione diverse (numeri tolti per riconoscere i doppioni)
                        String text = tag + ": " + m.group(3);
                        if (navSeen.add(text.replaceAll("\\d+", "#"))) {
                            navLines++;
                            Diag.put(String.format(Locale.ROOT, "aanav.logcat.nav.%02d", navLines),
                                    text.length() > 300 ? text.substring(0, 300) + "…" : text);
                        }
                    }
                    if ((kept & 63) == 0) out.flush();
                }
            } finally {
                p.destroy();
                tapProc = null;
            }
            if (!running) end = "launcher chiuso";
        } catch (Exception e) {
            end = "errore: " + e;
            Diag.error("aanav.logcat", e.toString());
        }
        Diag.put("aanav.logcat", "sessione " + taps + ": " + kept + " righe AllGo su " + read + " lette, "
                + navLines + " di navigazione diverse; fine: " + end + " → " + f.getName() + " (" + f.length() / 1024 + " KB)");
        if (kept > 0) {
            synchronized (pending) { pending.add(f); }
            if (running) up.post(this::uploadPending);
        }
    }

    /** thread up: manda le icone nel repository dei log, come fa VoceRegistra con l'audio; se non riesce, riprova dopo 1 minuto */
    private void uploadPending() {
        File f;
        synchronized (pending) {
            if (pending.isEmpty() || uploading) return;
            uploading = true;
            lastUploadTry = SystemClock.elapsedRealtime();
        }
        try {
            String why = Firmware.notACar(app);
            if (why != null) {
                Diag.put("aanav.invio", "icone non inviate: " + why);
                synchronized (pending) { pending.clear(); }
                return;
            }
            String repo = LogChannel.repo(), token = LogChannel.token();
            if (repo == null || token == null || token.isEmpty()) {
                Diag.put("aanav.invio", "log non configurato: icone solo in files/aanav");
                synchronized (pending) { pending.clear(); }
                return;
            }
            if (!Offline.canTry()) {
                Diag.put("aanav.invio", "offline: riprovo tra 1 minuto");
                return;
            }
            String id = app.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE).getString("log_id", "");
            if (id.isEmpty()) id = "senza-id";
            String day = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(new Date());
            while (running) {
                synchronized (pending) {
                    if (pending.isEmpty()) break;
                    f = pending.get(0);
                }
                String path = "SWI68/" + id + "/aanav/" + day + "/" + f.getName();
                byte[] png = Files.readAllBytes(f.toPath());
                String body = "{\"message\":\"aanav " + path.replace("\"", "") + "\",\"content\":\""
                        + Base64.encodeToString(png, Base64.NO_WRAP) + "\"}";
                int code = GitHubApi.createFile(GitHubApi.contents(repo, path), token, body.getBytes(StandardCharsets.UTF_8),
                        "application/json", false);
                if (code != 200 && code != 201 && code != 422) throw new java.io.IOException("HTTP " + code);   // 422 = c'è già
                synchronized (pending) { pending.remove(f); }
                Diag.put("aanav.invio", "inviata " + path);
            }
        } catch (Throwable e) {
            Diag.put("aanav.invio", "non riuscito (" + Diag.netError(e) + "): riprovo tra 1 minuto");
        } finally {
            synchronized (pending) { uploading = false; }
        }
    }
}

package com.mg4.launcher.svc;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.media.MediaMetadata;
import android.media.browse.MediaBrowser;
import android.media.session.MediaController;
import android.media.session.PlaybackState;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.RemoteException;

import java.util.ArrayList;
import java.util.List;

/**
 * Sorgenti audio dell'auto, come nel launcher MG:
 *  - servizio media SAIC (USB, Bluetooth, musica online) — com.saicmotor.service.media
 *  - servizio radio SAIC (FM/AM/DAB) — com.saicmotor.service.radio
 *  - CarPlay / Android Auto (allgo) — com.allgo.rui + MediaBrowser per i metadati
 */
public final class MediaClient {
    // --- sorgenti del launcher -------------------------------------------------------------
    public static final int SRC_RADIO = 1, SRC_USB = 2, SRC_ONLINE = 3, SRC_BT = 4, SRC_CARPLAY = 5, SRC_AAUTO = 6;
    /** 1.0.1.126: radio online nostra (svc/WebRadio), non è una sorgente dell'auto */
    public static final int SRC_WEB = 7;

    /** nomi per il log, nello stesso ordine dei codici SRC_* (posto 0 = nessuna sorgente) */
    private static final String[] SOURCE_NAMES = {"MEDIA", "RADIO", "MUSICA USB", "MUSICA ONLINE", "BLUETOOTH",
            "CARPLAY", "ANDROID AUTO", "RADIO ONLINE"};

    public static String sourceName(int s) {
        return s > 0 && s < SOURCE_NAMES.length ? SOURCE_NAMES[s] : SOURCE_NAMES[0];
    }

    // --- servizio media SAIC ------------------------------------------------------------------
    private static final String MEDIA_PKG = "com.saicmotor.service.media";
    private static final String MEDIA_CLS = "com.saicmotor.service.media.MediaService";
    // interfacce Binder del servizio media e numeri delle chiamate (transaction code), letti dal firmware SWI68
    private static final String SDK_MEDIA = "com.saicmotor.sdk.media.";
    private static final String ST = SDK_MEDIA + "IPlayStatusBinderInterface";
    private static final String USB = SDK_MEDIA + "IMusicPlayerBinderInterface";
    private static final String BT = SDK_MEDIA + "IBtMusicBinderInterface";
    private static final String ONL = SDK_MEDIA + "IOnlineMusicBinderInterface";
    private static final String USB_EVT = SDK_MEDIA + "callback.IMusicPlayerEventListener";
    private static final String BT_CB = SDK_MEDIA + "callback.IBtMusicCallback";
    private static final int ST_GET_PLAYER = 1, ST_GET_SOURCE = 9;
    // lettore USB; dal firmware R67 anche elenco brani, avvio da lista, modalità e posizione
    private static final int USB_ALL_AUDIO = 2, USB_START_LIST = 8, USB_PLAY_OR_PAUSE = 12, USB_PLAY = 14,
            USB_SET_MODE = 22, USB_GET_MODE = 23, USB_SEEK = 24, USB_PREV = 25, USB_NEXT = 26, USB_IS_PLAYING = 30,
            USB_DURATION = 31, USB_CURRENT = 33, USB_ADD_LISTENER = 40, USB_FOCUS = 50;
    private static final int BT_PAUSE = 1, BT_PLAY = 2, BT_PREV = 4, BT_NEXT = 5, BT_META = 6, BT_STATE = 9, BT_CONN = 11,
            BT_REGISTER = 13, BT_FOCUS = 15;
    private static final int ONL_PAUSE = 1, ONL_PLAY = 2, ONL_PREV = 3, ONL_NEXT = 4, ONL_MUSIC = 5, ONL_STATUS = 6,
            ONL_FOCUS = 9;

    // --- radio: nomi, codici e lettura dei dati del servizio radio in RadioWire -----------------
    private static final String RAD = RadioWire.DESCRIPTOR;
    /**
     * Codici dal 21 in su per la versione del servizio radio installata (vedi {@link RadioWire.Codes}). Tra questi il
     * "Resta sul DAB": setServiceFollowingConfig / getServiceFollowingConfig, gli stessi dell'app Radio originale
     * ("Service following" nelle impostazioni DAB); nel servizio diventano RdsConfig.setServiceFollowing sul
     * sintonizzatore e il valore resta salvato nelle preferenze del servizio (predefinito acceso).
     */
    private final RadioWire.Codes codes;
    public static final int BAND_AM = 1, BAND_FM = 2, BAND_DAB = 4;

    // --- CarPlay / Android Auto ---------------------------------------------------------------
    // servizio allgo della proiezione: tipo di telefono collegato e chiamate usate dal launcher
    public static final int DEV_CARPLAY = 1, DEV_AAUTO = 2;
    private static final String RUI = "com.allgo.rui.IRemoteUIService";
    private static final int RUI_LAUNCH_APP = 8, RUI_ACTIVE_DEVICE = 15, RUI_GET_STATUS = 17, RUI_MEDIA_KEY = 18;

    /** Stazione radio (preferiti FM / DAB). */
    public static final class Station {
        /** banda (BAND_AM/FM/DAB) e frequenza in kHz */
        public int band, khz;
        /** DAB: servizio, ensemble, servizio secondario e indice della frequenza */
        public long sid;
        public int eid, secId, index;
        /** nome da mostrare e chiave per i loghi */
        public String name = "", key = "";
        public Bitmap logo;

        /** Nome breve da mostrare: nome RDS/DAB o frequenza. */
        public String label() {
            if (name.length() > 0) return name;
            return band == BAND_AM ? khz + " kHz" : String.format(com.mg4.launcher.L.locale(), "%.1f", khz / 1000f);
        }
    }

    /** Stato media mostrato dal launcher. */
    public static final class State {
        // sorgente mostrata e sorgenti disponibili
        public int source;
        public final List<Integer> sources = new ArrayList<>();
        // brano: titolo, sottotitolo, tempi in ms (-1 = non noti), copertina (Bluetooth, Online, CarPlay/AA; null = nessuna)
        public String title = "", subtitle = "";
        public boolean playing;
        public long positionMs = -1, durationMs = -1;
        public Bitmap art;
        // lettore USB: cartella, copertina, modo (0 ripeti tutto, 1 ripeti brano, 2 in ordine, 3 casuale)
        public String usbPath = "", usbCover = "";
        public int usbMode = -1;
        // radio FM/AM/DAB: frequenza come "101,5", stazione in onda (chiave e logo), preferiti e stazioni della banda
        public int radioBand = BAND_FM;
        public String radioFreq = "", radioUnit = "MHz", stationKey = "";
        public Bitmap logo;
        public List<Station> favorites = new ArrayList<>(), stations = new ArrayList<>();
        // telefono proiettato (0 nessuno, 1 CarPlay, 2 Android Auto) e prossima svolta che manda
        public int deviceType;
        public String deviceName = "";
        public boolean tbtActive;
        public String tbtDistance = "", tbtRoad = "";
    }

    /** Versione privata: un brano della chiavetta, come lo descrive il servizio musica (AudioInfoBean). */
    public static final class Track {
        public long id, duration, addTime, lastPlayTime;
        public String name = "", cover = "", path = "", artist = "", userId = "", avatar = "", album = "", playTime = "";
        public int playState, playerType;

        public String folder() {
            int i = path.lastIndexOf('/');
            return i > 0 ? path.substring(0, i) : "";
        }

        public String title() {
            if (!name.isEmpty()) return name;
            String f = path.substring(path.lastIndexOf('/') + 1);
            int dot = f.lastIndexOf('.');
            return dot > 0 ? f.substring(0, dot) : f;
        }
    }

    /** Scrive il brano nello stesso ordine in cui il servizio lo manda (vedi Audio.from). */
    private static void writeTrack(Parcel p, Track t) {
        p.writeLong(t.id); p.writeLong(t.duration);
        p.writeString(t.name); p.writeString(t.cover); p.writeString(t.path);
        p.writeString(t.artist); p.writeString(t.userId); p.writeString(t.avatar);
        p.writeString(t.album); p.writeLong(t.addTime); p.writeLong(t.lastPlayTime);
        p.writeString(t.playTime); p.writeInt(t.playState); p.writeInt(t.playerType);
    }

    /** Modalita' demo (emulatore): se presente, sostituisce i servizi dell'auto. */
    private volatile Demo demo;

    public void setDemo(Demo d) {
        demo = d;
    }

    public interface TracksCallback {
        void onTracks(List<Track> tracks);
    }

    /**
     * Tutti i brani della chiavetta. Si legge il MediaStore di Android come fa il servizio musica dell'auto
     * (MediaScannerFile.handleQueryAudio, firmware SWI68 R67): getAllAudio del servizio risponde subito con una lista
     * vuota e consegna i brani piu' tardi, quindi non serve. Stessi campi e stesso ordinamento (title_key).
     */
    public void loadUsbLibrary(TracksCallback cb) {
        if (demo != null) { main.post(() -> cb.onTracks(demo.usbLibrary())); return; }
        Runnable job = () -> {
            List<Track> out = queryUsbLibrary();
            main.post(() -> cb.onTracks(out));
        };
        if (bg != null) bg.post(job); else new Thread(job, "mg4-usb-elenco").start();
    }

    /** Lettura del MediaStore (sul thread chiamante). */
    private List<Track> queryUsbLibrary() {
        {
            List<Track> out = new ArrayList<>();
            android.database.Cursor cur = null;
            try {
                String[] cols = {"_id", "title", "artist", "album", "_data", "duration", "album_id", "is_music"};
                cur = ctx.getContentResolver().query(android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, cols,
                        null, null, "title_key");
                int internal = 0;
                if (cur != null) {
                    while (cur.moveToNext()) {
                        String path = nz(cur.getString(4));
                        if (path.isEmpty()) continue;
                        // la memoria interna dell'infotainment non e' la chiavetta
                        if (path.startsWith("/storage/emulated/") || path.startsWith("/sdcard/") || path.startsWith("/data/")) { internal++; continue; }
                        if (!cur.isNull(7) && cur.getInt(7) == 0) continue;   // suonerie, notifiche...
                        Track t = new Track();
                        t.id = cur.getLong(0);
                        t.name = nz(cur.getString(1));
                        t.artist = nz(cur.getString(2));
                        if ("<unknown>".equals(t.artist)) t.artist = "";
                        t.album = nz(cur.getString(3));
                        t.path = path;
                        t.duration = cur.getLong(5);
                        t.addTime = t.duration;                 // come il servizio (setAddTime con la durata)
                        t.avatar = String.valueOf(cur.getLong(6));   // come il servizio: album_id
                        t.playerType = 2;
                        out.add(t);
                    }
                }
                Diag.put("media.usb.brani", out.size() + (internal > 0 ? " (+" + internal + " in memoria interna, esclusi)" : ""));
            } catch (Exception e) {
                Diag.error("media.usb.elenco", e.toString());
            } finally {
                if (cur != null) cur.close();
            }
            return out;
        }
    }

    /** Copertina dell'album dal MediaStore (album_id del brano), null se non c'e'. */
    public android.graphics.Bitmap usbAlbumArt(String albumId) {
        if (albumId == null || albumId.isEmpty() || "0".equals(albumId)) return null;
        try (java.io.InputStream in = ctx.getContentResolver().openInputStream(
                android.net.Uri.parse("content://media/external/audio/albumart/" + albumId))) {
            if (in == null) return null;
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[16 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            byte[] bytes = bo.toByteArray();
            // ridotta alla misura del riquadro (le copertine possono essere di migliaia di pixel)
            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.length, o);
            int side = Math.min(o.outWidth, o.outHeight), sample = 1;
            while (side / (sample * 2) >= 256) sample *= 2;
            o = new android.graphics.BitmapFactory.Options();
            o.inSampleSize = sample;
            return android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.length, o);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Quanti brani al massimo si mandano al servizio in una volta: ogni brano pesa ~350 byte nel Parcel e il Binder ha
     * 1 MB per tutto il processo, quindi con liste di migliaia di brani ("Tutti i brani") la chiamata fallirebbe
     * (TransactionTooLargeException) e il tocco non farebbe nulla. Si manda una finestra attorno al brano scelto.
     */
    private static final int USB_LIST_MAX = 600;

    /** Suona la lista (es. i brani di una cartella) partendo dal brano index (startPlayMusic, codice 8). */
    public void playUsb(List<Track> list, int index) {
        if (demo != null) { demo.playUsb(list, index); return; }
        int from = 0, to = list.size();
        if (to > USB_LIST_MAX) {
            from = Math.max(0, Math.min(index - USB_LIST_MAX / 2, to - USB_LIST_MAX));
            to = from + USB_LIST_MAX;
        }
        final List<Track> copy = new ArrayList<>(list.subList(from, to));
        final int idx = Math.max(0, Math.min(index - from, copy.size() - 1));
        final boolean cut = to - from < list.size();
        usbQueue = new ArrayList<>(list);
        post(() -> {
            try {
                sendUsbList(copy, idx);
                Diag.put("media.usb.avvio", copy.size() + " brani, dal n. " + idx + (cut ? " (finestra su " + list.size() + ")" : ""));
            } catch (Exception e) {
                Diag.error("media.usb.avvio", e.toString());
            }
            refreshSoon();
        });
    }

    /** Ultima lista suonata dal launcher (cartella, album...): serve per avanti/indietro fatti dal launcher. */
    private volatile List<Track> usbQueue;

    private void sendUsbList(List<Track> copy, int idx) throws RemoteException {
        IBinder b = usb.binder();
        Rpc.call(b, USB, USB_FOCUS, Rpc.NONE);
        Rpc.call(b, USB, USB_START_LIST, p -> {
            p.writeInt(copy.size());
            for (Track t : copy) { p.writeInt(1); writeTrack(p, t); }
            p.writeInt(idx);
        });
    }

    /**
     * 1.0.1.13: brano successivo/precedente fatto dal launcher (sul thread bg). playNextMusic del servizio lavora sulla
     * SUA lista, che dopo un riavvio o una ripresa contiene spesso un solo brano: il comando arrivava ma il brano non
     * cambiava. Qui si usa la lista del launcher (o, se manca, i brani della stessa cartella dal MediaStore) e si fa
     * partire il brano vicino. Ritorna false se non c'è una lista utile (allora si usa il comando del servizio).
     */
    private boolean usbStep(IBinder b, boolean forward) throws RemoteException {
        Audio a = audio(b, USB, USB_CURRENT);
        String cur = a == null ? "" : nz(a.path);
        if (cur.isEmpty()) cur = nz(last.usbPath);
        String name = a == null ? "" : nz(a.name);
        List<Track> q = usbQueue;
        int i = indexOf(q, cur);
        String how = "lista del launcher";
        // lista con un solo brano (es. album con una canzone): si passa all'elenco di tutta la chiavetta
        if (q == null || q.size() < 2) i = -1;
        if (i < 0) {
            List<Track> all = queryUsbLibrary();
            // stessa cartella del brano attuale
            String dir = cur.lastIndexOf('/') > 0 ? cur.substring(0, cur.lastIndexOf('/')) : "";
            List<Track> folder = new ArrayList<>();
            if (!dir.isEmpty()) for (Track t : all) if (t.folder().equals(dir)) folder.add(t);
            java.util.Collections.sort(folder, (x, y) -> x.path.compareToIgnoreCase(y.path));
            i = indexOf(folder, cur);
            q = folder;
            how = "cartella";
            if (i < 0 || folder.size() < 2) {
                i = -1;
                // percorso diverso fra servizio e MediaStore: si cerca per nome del file o per titolo in tutta la chiavetta
                String file = cur.substring(cur.lastIndexOf('/') + 1);
                List<Track> sorted = new ArrayList<>(all);
                java.util.Collections.sort(sorted, (x, y) -> x.path.compareToIgnoreCase(y.path));
                for (int k = 0; k < sorted.size() && i < 0; k++) {
                    Track t = sorted.get(k);
                    if (t.path.equals(cur)) i = k;
                }
                for (int k = 0; k < sorted.size() && i < 0; k++) {
                    Track t = sorted.get(k);
                    if ((!file.isEmpty() && t.path.endsWith("/" + file)) || (!name.isEmpty() && name.equals(t.name))) i = k;
                }
                q = sorted;
                how = "tutta la chiavetta";
            }
            if (i >= 0) usbQueue = q;
        }
        if (q == null || q.size() < 2 || i < 0) {
            Diag.put("media.usb.salto", clock() + " nessuna lista: brano \"" + cur + "\" · lista " + (q == null ? 0 : q.size())
                    + " · in elenco " + (i >= 0));
            return false;
        }
        int n = q.size(), j;
        if (last.usbMode == 3) {                       // casuale
            j = i;
            while (j == i) j = new java.util.Random().nextInt(n);
        } else {
            j = forward ? (i + 1) % n : (i - 1 + n) % n;
        }
        int from = 0, to = n;
        if (n > USB_LIST_MAX) {
            from = Math.max(0, Math.min(j - USB_LIST_MAX / 2, n - USB_LIST_MAX));
            to = from + USB_LIST_MAX;
        }
        sendUsbList(new ArrayList<>(q.subList(from, to)), j - from);
        Diag.put("media.usb.salto", clock() + " " + (forward ? "avanti" : "indietro") + " con " + how + ": " + (i + 1) + " → " + (j + 1) + " di " + n);
        return true;
    }

    private static int indexOf(List<Track> q, String path) {
        if (q == null) return -1;
        for (int k = 0; k < q.size(); k++) if (q.get(k).path.equals(path)) return k;
        return -1;
    }

    /** Sposta la riproduzione (seekTo, codice 24). */
    public void seekUsb(long ms) {
        if (demo != null) { demo.seekUsb(ms); return; }
        post(() -> {
            try {
                Rpc.call(usb.binder(), USB, USB_SEEK, p -> p.writeLong(ms));
            } catch (Exception e) {
                Diag.error("media.usb.seek", e.toString());
            }
        });
    }

    /** Modalita': 0 ripeti tutto, 1 ripeti brano, 2 in ordine, 3 casuale (setPlayerMode, codice 22). */
    public void setUsbMode(int mode) {
        if (demo != null) { demo.setUsbMode(mode); return; }
        post(() -> {
            try {
                Rpc.call(usb.binder(), USB, USB_SET_MODE, p -> p.writeInt(mode), Parcel::readInt);
            } catch (Exception e) {
                Diag.error("media.usb.modo", e.toString());
            }
            refreshSoon();
        });
    }

    // le chiamate ai servizi girano sul thread "mg4-media" (bg); il listener riceve lo stato su main
    private final HandlerThread thread = new HandlerThread("mg4-media");
    private final Handler main = new Handler(Looper.getMainLooper());
    private Handler bg;
    private volatile boolean running, repairOn;
    private final Context ctx;
    // collegamenti ai servizi dell'auto: stato media, USB, Bluetooth, musica online, radio, proiezione
    private final ServiceLink status, usb, bt, online, radio, rui;
    private volatile State last = new State();
    /** sorgente scelta a mano (frecce o tocco), 0 = quella che suona */
    private volatile int chosen;
    // posizione e durata del brano USB e posizione del brano Bluetooth (-1 = non note)
    private volatile long usbPos = -1, usbDur = -1, btPos = -1;
    // CarPlay/AA: sessione media del telefono e ultima indicazione di navigazione
    private MediaController controller;
    private MediaBrowser browser;
    private volatile Bundle tbt;
    private boolean remoteWasPlaying;
    // radio online nostra: quando cambia qualcosa si ridisegna
    private final WebRadio web;
    private final WebRadio.Listener webListener = this::refreshSoon;

    /** chi mostra lo stato media (la home e la scheda Musica), chiamato sul thread principale */
    public interface Listener {
        void onMediaState(State s);
    }

    private Listener listener;
    private final RadioLogos logos;
    // radio: stazione in onda (per riprendere dopo la pausa) e stato letto dal servizio (1 in onda, 2 in pausa);
    // dopo un comando nostro, fino a radioHoldUntil vale radioPlaying
    private volatile Station current;
    private volatile int radioState = -1;
    private volatile boolean radioPlaying;
    private volatile long radioHoldUntil;
    // preferiti FM+DAB e stazioni della banda mostrata, con l'ora dell'ultima lettura
    private volatile List<Station> favorites = new ArrayList<>(), stations = new ArrayList<>();
    private long favoritesAt, stationsAt;
    private int stationsBand = -1;
    /**
     * Profilo radio del firmware. Vecchio (R46/R59, RadioService_eh32_P): il servizio apre i sintonizzatori una sola
     * volta all'avvio e, se fallisce, resta senza fino al riavvio; si comanda solo quando è partito da un po'.
     * Nuovo (R69, radioservice_eh32_eu_P): riapre i sintonizzatori da solo, comportamento normale.
     */
    private final boolean oldRadio;
    /** firmware vecchio: attesa dopo il collegamento al servizio radio e intervallo del controllo riparazione */
    private static final long OLD_RADIO_SETTLE_MS = 30_000, REPAIR_EVERY_MS = 120_000;
    private volatile long radioUpAt;
    /** Firmware vecchio: il servizio radio crasha sul promemoria DAB rotto e la riparazione non è ancora fatta. */
    private volatile boolean radioBroken;

    /** pacchetto del servizio radio dell'auto, o null se manca */
    private static android.content.pm.PackageInfo radioPackage(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(RadioWire.SERVICE_PKG, 0);
        } catch (Exception e) {
            Diag.put("radio.pacchetto", "servizio radio di MG non trovato: " + e.getClass().getSimpleName());
            return null;
        }
    }

    /** un collegamento al servizio media SAIC: stesso componente, l'azione sceglie quale interfaccia restituisce */
    private static ServiceLink mediaLink(Context c, String logName, String action) {
        return new ServiceLink(c, logName, ServiceLink.byComponent(MEDIA_PKG, MEDIA_CLS, MEDIA_PKG + "." + action));
    }

    public MediaClient(Context c) {
        ctx = c.getApplicationContext();
        status = mediaLink(ctx, "media", "PLAY_STATUS_ACTION");
        usb = mediaLink(ctx, "media.usb", "MUSIC_PLAYER_ACTION");
        bt = mediaLink(ctx, "media.bt", "BT_MUSIC_ACTION");
        online = mediaLink(ctx, "media.online", "ONLINE_MUSIC_ACTION");
        rui = new ServiceLink(ctx, "carplay", ServiceLink.byComponent("com.allgo.rui", "com.allgo.rui.RemoteUIService", null));
        // appena collegati, USB e Bluetooth ricevono il nostro ascoltatore degli eventi
        usb.setOnConnected(() -> post(this::registerUsbListener));
        bt.setOnConnected(() -> post(this::registerBtListener));
        web = WebRadio.get(ctx);
        web.setTakeOver(() -> {
            // la radio online ha perso l'audio per un'altra sorgente: la scheda torna a quella che suona
            if (chosen == SRC_WEB) chosen = 0;
            refreshSoon();
        });
        radio = new ServiceLink(ctx, "radio", ServiceLink.byAction(RadioWire.SERVICE_PKG, RadioWire.BIND_ACTION));
        // quale servizio radio ha l'auto: file dell'APK, nome e numero di versione (vuoti se la radio MG manca)
        android.content.pm.PackageInfo radioInfo = radioPackage(ctx);
        String apkFile = radioInfo == null || radioInfo.applicationInfo == null ? "" : nz(radioInfo.applicationInfo.sourceDir);
        String verName = radioInfo == null ? "" : nz(radioInfo.versionName);
        // firmware SWI68 più vecchi (R46/R59, RadioService_eh32_P): il servizio radio cade se è il launcher a farlo
        // ripartire; lì ci si collega solo quando l'auto l'ha già avviato
        oldRadio = verName.startsWith("RadioService.") || apkFile.contains("RadioService_eh32_P");
        codes = RadioWire.Codes.forVersion(verName);
        radio.setAutoCreate(!oldRadio);
        String apkName = apkFile.substring(apkFile.lastIndexOf('/') + 1);
        Diag.put("radio.servizio", (apkName.isEmpty() ? "?" : apkName) + (oldRadio ? " · firmware vecchio: collegamento senza avvio" : ""));
        Diag.put("radio.versione", radioInfo == null ? "?" : verName + " (" + radioInfo.versionCode + ")");
        Diag.put("radio.codici", codes.label);
        String profile = "normale";
        if (oldRadio) {
            profile = "vecchio (R46/R59): comandi solo " + OLD_RADIO_SETTLE_MS / 1000 + " s dopo l'avvio del servizio, altrimenti app Radio";
        }
        Diag.put("radio.profilo", profile);
        radio.setOnConnected(() -> {
            Diag.put("radio.collegatoAlle", clock());
            radioUpAt = android.os.SystemClock.uptimeMillis();
            // chat D, preferiti FM/DAB passo 1: elenco dei comandi del servizio radio nel log (solo lettura, una volta)
            RadioMetodi.logOnce(ctx);
            // l'auto può rimettere il "service following" a ogni accensione: si riapplica la scelta "Resta sul DAB"
            // (sul firmware vecchio solo quando il servizio è partito da un po')
            if (bg != null) bg.postDelayed(() -> applyStayOnDab("collegamento"), oldRadio ? OLD_RADIO_SETTLE_MS + 2000 : 1500);
            if (radioRestartPending) post(this::afterRadioRestart);   // 28/11: servizio radio appena riavviato
        });
        logos = new RadioLogos(ctx);
        logos.setOnUpdate(this::refreshLogosSoon);
    }

    /** ultimo stato calcolato (anche prima che il listener sia impostato) */
    public State last() {
        return last;
    }

    public void setListener(Listener l) {
        this.listener = l;
    }

    // --- frecce del volante (1.0.1.8) ---
    // La SystemUI della SWI68 trasforma i tasti del volante nel broadcast ACTION_HARD_KEY_EVENT (KEY_CODE, DOWN,
    // LONG_PRESS): lo ascolta HardKeyMonitor del servizio media, che salta brano solo se la "sorgente auto" è USB.
    // Qui si ascolta lo stesso broadcast (e, di riserva, il tasto visto dal servizio di accessibilità): se dopo un
    // attimo il brano USB non è cambiato, il salto lo fa il launcher. Così non si salta mai due volte.
    public static final String HARD_KEY_ACTION = "com.android.systemui.ACTION_HARD_KEY_EVENT";
    private static volatile MediaClient instance;
    private android.content.BroadcastReceiver hardKeys;
    private final java.util.ArrayDeque<String> broadcasts = new java.util.ArrayDeque<>();
    private volatile boolean keyLong;
    private volatile int keyLastCode;
    private volatile long keyLastAt;
    private volatile String keyLastVia = "";
    /** Il broadcast della SystemUI funziona su quest'auto: la via dell'accessibilità non serve più (evita doppi). */
    private static volatile boolean hardKeyWorks;
    /** Ultimo onPrepared del lettore USB (il servizio ha cambiato brano), per sapere se l'auto ha già saltato. */
    private volatile long usbPreparedAt;
    private volatile int wheelSkips;

    private void registerHardKeys() {
        if (hardKeys != null) return;
        hardKeys = new android.content.BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                try {
                    int code = i.getIntExtra("KEY_CODE", -1);
                    boolean down = i.getBooleanExtra("DOWN", false), lp = i.getBooleanExtra("LONG_PRESS", false);
                    String line = clock() + " codice " + code + (down ? " giù" : " su") + (lp ? " (lungo)" : "");
                    Diag.put("volante.broadcast", line);
                    broadcasts.addFirst(line);
                    while (broadcasts.size() > 8) broadcasts.removeLast();
                    Diag.put("volante.broadcastElenco", android.text.TextUtils.join("\n", broadcasts));
                    if (code != android.view.KeyEvent.KEYCODE_MEDIA_NEXT && code != android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS) return;
                    hardKeyWorks = true;
                    if (down && !lp) { keyLong = false; return; }
                    if (lp) { keyLong = true; return; }       // pressione lunga: avanti/indietro veloce del servizio
                    if (keyLong) { keyLong = false; return; }
                    onWheelKey(code == android.view.KeyEvent.KEYCODE_MEDIA_NEXT, "broadcast");
                } catch (Throwable e) {
                    Diag.error("volante", e.toString());
                }
            }
        };
        try {
            ctx.registerReceiver(hardKeys, new android.content.IntentFilter(HARD_KEY_ACTION), null, main);
            Diag.put("volante.ascolto", "attivo (" + HARD_KEY_ACTION + ")");
        } catch (Throwable e) {
            hardKeys = null;
            Diag.error("volante.ascolto", e.toString());
        }
    }

    private void unregisterHardKeys() {
        if (hardKeys == null) return;
        try { ctx.unregisterReceiver(hardKeys); } catch (Throwable ignored) { /* già tolto */ }
        hardKeys = null;
    }

    /** Dal servizio di accessibilità: tasto avanti/indietro rilasciato con pressione breve (riserva al broadcast). */
    public static void wheelKeyFromAccessibility(boolean forward, boolean swc) {
        // tasti media standard: se arriva il broadcast decide lui. I tasti del joystick (SWC) arrivano solo da qui.
        if (!swc && hardKeyWorks) return;
        MediaClient m = instance;
        if (m != null) m.onWheelKey(forward, swc ? "joystick" : "accessibilità");
    }

    /** frequenza FM (kHz) prima della pressione del joystick e istante dell'ultimo passo di sintonia da volante */
    private volatile int fmWheelBase;
    private volatile long fmWheelAt;

    /**
     * Chat D: sintonia FM dal joystick. Pressione breve: passa all'auto (stazione prec./succ.) e qui si ricorda la
     * frequenza di partenza. Tenuto premuto (il sistema ripete il tasto): ogni 150 ms ±0,1 MHz a partire dalla frequenza
     * di partenza (annulla così il salto di stazione della prima pressione) e il tasto non prosegue all'auto.
     * Vale solo con la radio FM in ascolto e il quadro non in modo menu. true = tasto consumato.
     */
    public static boolean fmWheelFromAccessibility(boolean forward, int repeat) {
        MediaClient m = instance;
        return m != null && m.onFmWheel(forward, repeat);
    }

    private boolean onFmWheel(boolean forward, int repeat) {
        State s = last;
        if (demo != null || s == null || s.source != SRC_RADIO || s.radioBand != BAND_FM) return false;
        if (VehicleClient.swcNow() == 1) return false;
        if (repeat == 0) {
            int khz = 0;
            try {
                khz = Math.round(Float.parseFloat(s.radioFreq.replace(',', '.')) * 1000f);
            } catch (NumberFormatException e) {
                Diag.put("volante.sintonia", clock() + " frequenza non leggibile: " + s.radioFreq);
            }
            fmWheelBase = khz >= 87_500 && khz <= 108_000 ? khz : 0;
            return false;
        }
        if (fmWheelBase == 0) return false;
        long now = android.os.SystemClock.uptimeMillis();
        if (now - fmWheelAt < 150) return true;
        fmWheelAt = now;
        fmWheelBase = Math.max(87_500, Math.min(108_000, fmWheelBase + (forward ? 100 : -100)));
        Diag.put("volante.sintonia", clock() + " joystick tenuto: " + (forward ? "+" : "-") + "0,1 MHz → " + fmWheelBase + " kHz");
        tuneFreq(fmWheelBase);
        return true;
    }

    private volatile long centerLastAt;

    /**
     * Chat D: centro del joystick destro ({@code KEYCODE_SWC_CENTER}, 301) dal servizio di accessibilità. Il play/pausa
     * delle sorgenti dell'auto lo fa l'auto da sola; la radio online è del launcher e l'auto non la conosce, quindi il
     * tasto lo gestiamo noi, solo quando nel launcher è scelta la radio online (in riproduzione o in pausa).
     */
    public static void centerKeyFromAccessibility() {
        MediaClient m = instance;
        if (m != null) m.onCenterKey();
    }

    private void onCenterKey() {
        State s = last;
        if (s == null || s.source != SRC_WEB) {
            Diag.put("volante.ultimo", clock() + " centro (joystick): sorgente " + (s == null ? "?" : sourceName(s.source))
                    + ", lo gestisce l'auto");
            return;
        }
        long now = android.os.SystemClock.uptimeMillis();
        synchronized (this) {
            // l'auto manda a volte due DOWN per una sola pressione: contarli entrambi rimetterebbe tutto com'era
            if (now - centerLastAt < 350) return;
            centerLastAt = now;
        }
        // quadro in modo menu (tasto delle due finestre): il centro serve al quadro
        if (VehicleClient.swcNow() == 1) {
            Diag.put("volante.ultimo", clock() + " centro (joystick): quadro in modo menu, radio online non toccata");
            return;
        }
        boolean was = web.isWanted();
        playPause();
        Diag.put("volante.ultimo", clock() + " centro (joystick): radio online " + (was ? "in pausa" : "ripresa"));
    }

    private void onWheelKey(boolean forward, String via) {
        int code = forward ? 1 : 2;
        long now = android.os.SystemClock.uptimeMillis();
        synchronized (this) {
            // lo stesso tasto può arrivare da due vie (broadcast e accessibilità) a pochi ms di distanza: si tiene il
            // primo. Due pressioni vere dalla stessa via (salta due brani) passano sempre.
            if (code == keyLastCode && !via.equals(keyLastVia) && now - keyLastAt < 700) return;
            // joystick: l'auto manda a volte due DOWN per una sola pressione (visto in tasti.elenco)
            if ("joystick".equals(via) && code == keyLastCode && via.equals(keyLastVia) && now - keyLastAt < 350) return;
            keyLastCode = code;
            keyLastAt = now;
            keyLastVia = via;
        }
        if (demo != null) { demo.media(forward ? "next" : "prev", 0); return; }
        // radio online accesa: i tasti del volante cambiano stazione (preferiti o elenco da cui è stata scelta)
        if (web.isWanted()) {
            // joystick con il quadro in modo menu: il tasto serve al quadro (come per la USB)
            if ("joystick".equals(via) && VehicleClient.swcNow() == 1) {
                Diag.put("volante.ultimo", clock() + " joystick: quadro in modo menu, radio online non toccata");
                return;
            }
            web.skip(forward);
            Diag.put("volante.ultimo", clock() + " " + (forward ? "avanti" : "indietro") + " (" + via + "): radio online");
            return;
        }
        Handler h = bg;
        if (h == null) return;
        // stato PRIMA del tasto: il servizio dell'auto reagisce allo stesso broadcast nello stesso istante, quindi una
        // lettura fatta adesso potrebbe già vedere il brano nuovo e far saltare due volte. Si usa l'ultimo giro di lettura
        // (≤ 1 s fa) e, come conferma, l'onPrepared del lettore arrivato dopo il tasto.
        final long keyAt = now;
        final String beforePoll = last.source == SRC_USB ? nz(last.usbPath) : "";
        h.post(() -> {
            IBinder b = usb.binder();
            String what = forward ? "avanti" : "indietro";
            if (b == null) { Diag.put("volante.ultimo", clock() + " " + what + " (" + via + "): servizio USB non collegato"); return; }
            try {
                int source = -1;
                IBinder st = status.binder();
                if (st != null) try { source = Rpc.callInt(st, ST, ST_GET_SOURCE); } catch (Exception ignored) { /* servizio USB senza risposta: sorgente sconosciuta (-1) */ }
                boolean usbPlaying = Rpc.callBool(b, USB, USB_IS_PLAYING);
                // solo se suona la USB (sorgente auto 6) o se è la USB scelta nel launcher e in riproduzione
                if (source != 6 && !(usbPlaying && last.source == SRC_USB)) {
                    Diag.put("volante.ultimo", clock() + " " + what + " (" + via + "): sorgente " + source + ", non USB: lo gestisce l'auto");
                    return;
                }
                if ("joystick".equals(via)) {
                    // 1.0.1.19: col tasto delle due finestre l'auto porta il joystick sul menu del quadro IPK: allora il
                    // tasto serve all'IPK e il launcher non deve cambiare brano (come fa l'app di serie)
                    if (VehicleClient.swcNow() == 1) {
                        Diag.put("volante.ultimo", clock() + " " + what + " (joystick): IPK in modo menu, brano non toccato");
                        return;
                    }
                    // il servizio media dell'auto non conosce i tasti SWC (gestisce solo i tasti media standard): il salto
                    // lo fa sempre il launcher, subito, senza aspettare di vedere se l'ha già fatto l'auto
                    Audio a0 = audio(b, USB, USB_CURRENT);
                    String was = a0 == null ? "" : nz(a0.path);
                    boolean mine = usbStep(b, forward);
                    if (!mine) Rpc.call(b, USB, forward ? USB_NEXT : USB_PREV, Rpc.NONE);
                    wheelSkips++;
                    h.postDelayed(() -> {
                        try {
                            Audio a1 = audio(b, USB, USB_CURRENT);
                            String now2 = a1 == null ? "" : nz(a1.path);
                            Diag.put("volante.ultimo", clock() + " " + what + " (joystick, " + (mine ? "lista del launcher" : "comando del servizio") + "): brano "
                                    + (now2.equals(was) ? "NON cambiato" : "cambiato") + " · salti " + wheelSkips
                                    + " · modo volante " + (VehicleClient.swcFunction == Integer.MIN_VALUE ? "?" : String.valueOf(VehicleClient.swcFunction)));
                        } catch (Exception ignored) {
                            // solo la riga di diagnosi del volante: se non si scrive, niente di grave
                        }
                        refreshSoon();
                    }, 700);
                    return;
                }
                String before = beforePoll;
                if (before.isEmpty()) {
                    Audio a0 = audio(b, USB, USB_CURRENT);
                    before = a0 == null ? "" : nz(a0.path);
                }
                final String before0 = before;
                h.postDelayed(() -> {
                    try {
                        Audio a1 = audio(b, USB, USB_CURRENT);
                        String after = a1 == null ? "" : nz(a1.path);
                        boolean carSkipped = usbPreparedAt >= keyAt || (!before0.isEmpty() && !after.equals(before0));
                        if (carSkipped) {
                            Diag.put("volante.ultimo", clock() + " " + what + " (" + via + "): saltato dal servizio dell'auto");
                        } else {
                            if (!usbStep(b, forward)) Rpc.call(b, USB, forward ? USB_NEXT : USB_PREV, Rpc.NONE);
                            Diag.put("volante.ultimo", clock() + " " + what + " (" + via + "): saltato dal launcher");
                        }
                        refreshSoon();
                    } catch (Exception e) {
                        Diag.error("volante.ultimo", e.toString());
                    }
                }, 900);
            } catch (Exception e) {
                Diag.error("volante.ultimo", e.toString());
            }
        });
    }

    /** i collegamenti ai servizi, nell'ordine in cui si aprono */
    private ServiceLink[] links() {
        return new ServiceLink[]{status, usb, bt, online, radio, rui};
    }

    public void start() {
        if (running) return;
        running = true;
        web.addListener(webListener);
        // il thread delle chiamate ai servizi si crea una volta sola (start dopo stop lo riusa)
        if (bg == null) {
            thread.start();
            bg = new Handler(thread.getLooper());
        }
        for (ServiceLink link : links()) link.start();
        connectBrowser();
        // chat D: un'app video aperta da fuori dal launcher mette in pausa l'audio
        VideoMeter.start(ctx);
        instance = this;
        registerHardKeys();
        bg.post(loop);
        if (oldRadio) {
            repairOn = true;
            scheduleRepair(15_000);
        }
    }

    /** Firmware vecchio: controlla il crash dei promemoria DAB e ripara il servizio radio (vedi RadioRepair). */
    private final Runnable repairLoop = this::repairTick;

    /** mette in coda un solo controllo della riparazione, fra {@code delayMs} */
    private void scheduleRepair(long delayMs) {
        Handler h = bg;
        if (h == null) return;
        h.removeCallbacks(repairLoop);
        h.postDelayed(repairLoop, delayMs);
    }

    private void repairTick() {
        if (!repairOn) return;
        boolean broken = radioBroken;
        try {
            broken = RadioRepair.check(ctx);
        } catch (Throwable e) {
            Diag.error("radio.riparazione", e.toString());
        }
        radioBroken = broken;
        if (repairOn) scheduleRepair(REPAIR_EVERY_MS);
    }

    /** Sospende le letture (launcher non visibile) senza scollegarsi dai servizi. */
    public void pause() {
        running = false;
        Handler h = bg;
        if (h != null) h.removeCallbacks(loop);
    }

    /** Riprende le letture dopo pause(); prima di start() non fa niente. */
    public void resume() {
        Handler h = bg;
        if (running || h == null) return;
        running = true;
        h.post(loop);
    }

    /** Scollega tutto: ascolto dei tasti, giri sul thread, listener della radio online, servizi e sessione del telefono. */
    public void stop() {
        repairOn = false;
        running = false;
        if (instance == this) instance = null;
        unregisterHardKeys();
        Handler h = bg;
        if (h != null) {
            for (Runnable r : new Runnable[]{loop, repairLoop, radioLogLater}) h.removeCallbacks(r);
        }
        web.removeListener(webListener);
        for (ServiceLink link : links()) link.stop();
        dropBrowser();
    }

    /** esegue sul thread dei servizi (se è già partito) */
    private void post(Runnable r) {
        Handler h = bg;
        if (h == null) return;
        h.post(r);
    }

    private long dabMuteSince, dabRescueAt;
    private Boolean stayOnDabCache;

    // radio muta all'accensione (13/12/2026): sorgente Radio ma il servizio non dà né stato né stazione in onda
    private static final long SILENT_TUNE_MS = 20_000, SILENT_RESTART_MS = 15_000;
    private Boolean silentRecoveryCache;
    private long silentSince, silentTuneAt;
    private int silentStage;   // 0 niente, 1 sintonizzata una stazione, 2 servizio riavviato (non si ripete)

    /**
     * Recupero della radio muta all'accensione (13/12/2026, log dell'utente: avvii delle 12:02-14:15 con «FM 0 stazioni»,
     * nessuno stato né stazione in onda, sorgente auto «Radio» ma silenzio; la radio tornava solo scegliendo una
     * stazione a mano). Le altre protezioni scattano solo con l'errore NOT_INITIALIZED o con uno stato «fermo»: qui il
     * servizio risponde ma getCurrentRadioInfo è vuoto. Dopo {@value #SILENT_TUNE_MS} ms così, con la radio sorgente
     * attiva, si sintonizza l'ultima stazione (DAB, poi FM, poi un preferito); se dopo {@value #SILENT_RESTART_MS} ms
     * è ancora vuota si riavvia il servizio radio una volta ({@link #restartRadioService}). Mai con il clima da remoto
     * o con la radio online accesa. Interruttore: Impostazioni › Sistema › Radio. Thread del media.
     */
    private void silentRadio(boolean hasStation, boolean isActive) {
        long nowMs = android.os.SystemClock.uptimeMillis();
        if (hasStation) {
            if (silentStage > 0) Diag.put("radio.muta.esito", clock() + " radio tornata in onda " + (nowMs - silentSince) / 1000
                    + " s dopo l'inizio (fase " + silentStage + ")");
            silentSince = 0;
            silentStage = 0;
            return;
        }
        if (!isActive || oldRadio || RemoteQuiet.active() || web.isWanted() || radio.fragile() || radioBroken) {
            silentSince = 0;
            return;
        }
        if (silentRecoveryCache == null) silentRecoveryCache = new com.mg4.launcher.ui.Prefs(ctx).silentRadioRecovery();
        if (!silentRecoveryCache) return;
        if (silentSince == 0) {
            silentSince = nowMs;
            Diag.put("radio.muta.inizio", clock() + " sorgente Radio senza stazione né stato (servizio collegato da "
                    + (nowMs - radioUpAt) / 1000 + " s)");
            return;
        }
        if (nowMs - radioUpAt < SILENT_TUNE_MS) return;
        if (silentStage == 0 && nowMs - silentSince >= SILENT_TUNE_MS) {
            silentStage = 1;
            silentTuneAt = nowMs;
            try {
                int[] bands = {BAND_DAB, BAND_FM};
                IBinder b = radio.binder();
                if (b == null) throw new RemoteException("servizio radio non collegato");
                Station pick = null;
                for (int band : bands) {
                    pick = lastStationOn(b, band, "radio.muta.ultima");
                    if (!RadioWire.tunable(pick, band)) pick = null;
                    if (pick == null) {
                        for (Station f : favorites) if (f.band == band && RadioWire.tunable(f, band)) { pick = f; break; }
                    }
                    if (pick != null) break;
                }
                if (pick == null) {
                    Diag.put("radio.muta", clock() + " nessuna stazione da sintonizzare: si aspetta il riavvio del servizio");
                } else {
                    Diag.put("radio.muta", clock() + " nessuna stazione in onda da " + (nowMs - silentSince) / 1000 + " s: sintonizzo " + pick.label());
                    tuneNow(b, pick);
                }
            } catch (Exception e) {
                Diag.error("radio.muta", e.toString());
            }
        } else if (silentStage == 1 && nowMs - silentTuneAt >= SILENT_RESTART_MS) {
            silentStage = 2;
            Diag.put("radio.muta", clock() + " ancora nessuna stazione " + SILENT_RESTART_MS / 1000 + " s dopo la sintonia: riavvio il servizio radio");
            restartRadioService(nowMs);
        }
    }

    /**
     * Recupero del DAB con «Resta sul DAB» acceso (il service following è spento, quindi la radio MG non passa da sola
     * all'FM): se all'accensione nel box la radio resta in uno stato rotto (banda FM con una frequenza impossibile,
     * es. 194060 kHz = frequenza DAB) o su un canale DAB muto (nessun nome) per 20 s, si risintonizza l'ultima stazione
     * DAB; al massimo un tentativo ogni 20 s, finché il segnale torna (uscita dal box). Thread di sfondo.
     */
    private void rescueDab(IBinder b, String title, boolean radioActive) {
        if (RemoteQuiet.active()) { dabMuteSince = 0; return; }
        // 12/12 (log di un tester): all'accensione l'auto era su CarPlay e il recupero ha rimesso la radio in onda;
        // si ritenta solo quando la radio è davvero la sorgente attiva (poi, appena la si sceglie, scatta)
        if (!radioActive) { dabMuteSince = 0; return; }   // clima da remoto: la radio non si tocca
        if (web.isWanted()) { dabMuteSince = 0; return; }        // radio online accesa: la radio dell'auto resta ferma
        if (stayOnDabCache == null) stayOnDabCache = new com.mg4.launcher.ui.Prefs(ctx).stayOnDab();
        Station cur = current;
        if (!stayOnDabCache || cur == null || b == null) { dabMuteSince = 0; return; }
        boolean brokenFm = cur.band == BAND_FM && (cur.khz > 108_000 || cur.khz < 87_500);
        boolean muteDab = cur.band == BAND_DAB && (title == null || title.trim().isEmpty());
        long now = android.os.SystemClock.uptimeMillis();
        if (cur.band == BAND_DAB && !muteDab && cur.sid != 0) saveGoodDab(cur);   // ultima DAB che suonava
        if (!brokenFm && !muteDab) { dabMuteSince = 0; return; }
        if (dabMuteSince == 0) dabMuteSince = now;
        if (muteDab && now - dabMuteSince < 20_000) return;
        if (now - dabRescueAt < 20_000) return;
        dabRescueAt = now;
        // radio senza risposta: nessuna stazione da ricordare (errore non annotato, si riprova fra 20 s)
        Station st = lastStationOn(b, BAND_DAB, null);
        if (!RadioWire.tunable(st, BAND_DAB) && cur.band == BAND_DAB && cur.sid != 0) st = cur;
        if (!RadioWire.tunable(st, BAND_DAB)) {
            st = null;
            for (Station f : favorites) if (f.band == BAND_DAB && f.sid != 0) { st = f; break; }
        }
        if (st == null) st = loadGoodDab();   // all'accensione l'elenco e l'ultima DAB del servizio possono mancare
        if (st == null) {
            Diag.put("radio.recuperoDab", (brokenFm ? "banda FM a " + cur.khz + " kHz" : "DAB muto") + " · nessuna stazione DAB da risintonizzare");
            return;
        }
        try {
            tuneNow(b, st);
            Diag.put("radio.recuperoDab", (brokenFm ? "radio ferma su FM " + cur.khz + " kHz" : "DAB muto da "
                    + (now - dabMuteSince) / 1000 + " s") + " → risintonizzo " + st.label());
        } catch (Exception e) {
            Diag.error("radio.recuperoDab", e.toString());
        }
    }

    private long goodDabSid;

    /** Memorizza (una volta per stazione) l'ultima DAB che suonava, per il recupero dopo l'accensione nel box. */
    private void saveGoodDab(Station st) {
        if (st.sid == goodDabSid) return;
        goodDabSid = st.sid;
        try {
            ctx.getSharedPreferences("mg4radio", Context.MODE_PRIVATE).edit()
                    .putInt("dab.khz", st.khz).putInt("dab.eid", st.eid).putInt("dab.sec", st.secId)
                    .putInt("dab.idx", st.index).putLong("dab.sid", st.sid).putString("dab.nome", st.name).apply();
        } catch (Throwable ignored) {
            // preferenze non salvate: alla prossima stazione si riprova
        }
    }

    private Station loadGoodDab() {
        try {
            android.content.SharedPreferences p = ctx.getSharedPreferences("mg4radio", Context.MODE_PRIVATE);
            if (p.getLong("dab.sid", 0) == 0) return null;
            Station st = new Station();
            st.band = BAND_DAB;
            st.khz = p.getInt("dab.khz", 0);
            st.eid = p.getInt("dab.eid", 0);
            st.secId = p.getInt("dab.sec", 0);
            st.index = p.getInt("dab.idx", 0);
            st.sid = p.getLong("dab.sid", 0);
            st.name = p.getString("dab.nome", "");
            return st;
        } catch (Throwable e) {
            return null;
        }
    }

    /** Impostazioni › "Resta sul DAB" cambiata: la applica subito al servizio radio (se c'è un launcher attivo). */
    private Boolean boxMediaCache;

    /** interruttore «Copertina e avanzamento dal box» (Impostazioni › Media), letto una volta e poi tenuto */
    private boolean boxMediaOn() {
        if (boxMediaCache == null) boxMediaCache = new com.mg4.launcher.ui.Prefs(ctx).boxMedia();
        return boxMediaCache;
    }

    public static void boxMediaChanged() {
        MediaClient m = instance;
        if (m != null) m.boxMediaCache = null;
    }

    public static void silentRecoveryChanged() {
        MediaClient m = instance;
        if (m != null) m.silentRecoveryCache = null;
    }

    public static void stayOnDabChanged() {
        MediaClient m = instance;
        if (m != null) {
            m.stayOnDabCache = null;
            m.post(() -> m.applyStayOnDab("impostazione"));
        }
    }

    /**
     * Applica "Resta sul DAB": acceso = service following spento (il DAB non passa da solo all'FM quando si perde).
     * Legge il valore attuale e lo cambia solo se è diverso. Da chiamare sul thread di sfondo.
     */
    private void applyStayOnDab(String why) {
        boolean stay = new com.mg4.launcher.ui.Prefs(ctx).stayOnDab();
        boolean want = !stay;
        if (codes.followSet < 0 || codes.followGet < 0) {
            Diag.put("radio.restaSulDab", (stay ? "acceso" : "spento") + " · non applicato: codici non verificati per questa versione del servizio radio");
            return;
        }
        if (radio.fragile() || radioBroken) {
            Diag.put("radio.restaSulDab", (stay ? "acceso" : "spento") + " · non applicato: servizio radio protetto o in riparazione");
            return;
        }
        String block = oldRadioBlock();
        if (block != null) {
            Diag.put("radio.restaSulDab", (stay ? "acceso" : "spento") + " · rimandato: " + block);
            return;   // si riprova al prossimo collegamento
        }
        IBinder b = radio.binder();
        if (b == null) {
            Diag.put("radio.restaSulDab", (stay ? "acceso" : "spento") + " · rimandato: servizio radio non collegato");
            return;
        }
        try {
            markRadio("service following (" + codes.followGet + ")");
            boolean now = Rpc.callBool(b, RAD, codes.followGet);
            if (now == want) {
                Diag.put("radio.restaSulDab", (stay ? "acceso" : "spento") + " · service following già " + (now ? "acceso" : "spento")
                        + " (" + why + ", " + clock() + ")");
                return;
            }
            markRadio("service following " + want + " (" + codes.followSet + ")");
            Rpc.call(b, RAD, codes.followSet, p -> p.writeInt(want ? 1 : 0));
            boolean after = Rpc.callBool(b, RAD, codes.followGet);
            Diag.put("radio.restaSulDab", (stay ? "acceso" : "spento") + " · service following " + (now ? "acceso" : "spento")
                    + " → " + (after ? "acceso" : "spento") + (after == want ? "" : " (non accettato)") + " (" + why + ", " + clock() + ")");
        } catch (Exception e) {
            Diag.error("radio.restaSulDab", e.toString());
        }
    }

    /** Rilegge lo stato poco dopo un comando, senza aspettare il giro di un secondo. */
    /** nuova lettura fra 400 ms (raggruppa più eventi ravvicinati), solo se le letture sono attive */
    private void refreshSoon() {
        Handler h = bg;
        if (h == null) return;
        h.postDelayed(() -> {
            if (running) poll();
        }, 400);
    }

    /**
     * Musica online della SWI68 (0.9): sulle auto europee recenti è Amazon Music (servizio di sistema
     * com.saicmotor.onlinemedia.amazon.v2, con login sulla pagina Amazon al primo uso), su altre è Spotify
     * (com.saicmotor.mediacenter). I comandi passano comunque dall'interfaccia "musica online" del servizio media.
     */
    public static final String ONLINE_AMAZON = "com.saicmotor.onlinemedia.amazon.v2";
    public static final String ONLINE_SPOTIFY = "com.saicmotor.mediacenter";
    /** controllo delle app già fatto almeno una volta (prima, la sorgente Online si mostra comunque) */
    private volatile boolean onlineChecked;
    private volatile String onlineName = "Spotify";
    /** App della musica online presente sull'auto (Amazon Music prima di Spotify), null se nessuna. */
    private volatile String onlinePkg;

    public String onlinePackage() {
        return onlinePkg;
    }

    private static boolean installed(android.content.pm.PackageManager pm, String pkg) {
        try {
            pm.getPackageInfo(pkg, 0);
            return true;
        } catch (Exception notThere) {
            // app non installata: risposta prevista
            return false;
        }
    }

    /** Sceglie l'app della musica online: Amazon Music se c'è, altrimenti Spotify, altrimenti nessuna. */
    private void detectOnline() {
        android.content.pm.PackageManager pm = ctx.getPackageManager();
        boolean amazon = installed(pm, ONLINE_AMAZON);
        boolean spotify = !amazon && installed(pm, ONLINE_SPOTIFY);
        onlinePkg = amazon ? ONLINE_AMAZON : spotify ? ONLINE_SPOTIFY : null;
        onlineName = amazon ? "Amazon Music" : "Spotify";
        onlineChecked = true;
        Diag.put("media.online.servizio", onlinePkg == null ? "nessuno (né Amazon Music né Spotify)"
                : onlineName + " · " + onlinePkg);
    }

    /** Apre l'app della musica online (login, libreria): si usa quando non suona nulla. */
    public void openOnlineApp(String why) {
        String pkg = onlinePkg;
        Diag.put("media.online.appAperta", (pkg == null ? "nessuna app" : pkg) + " · " + why + " · " + clock());
        if (pkg != null) main.post(() -> startApp(pkg));
    }

    /** apre l'attività principale di un'app (dal thread principale) */
    private void startApp(String pkg) {
        try {
            Intent launch = ctx.getPackageManager().getLaunchIntentForPackage(pkg);
            if (launch == null) return;
            ctx.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable e) {
            Diag.error("media.online.app", e.toString());
        }
    }

    /** la musica online ha un brano caricato (anche in pausa) */
    private boolean hasOnlineTrack() {
        Audio a;
        try {
            a = audio(online.binder(), ONL, ONL_MUSIC);
        } catch (Throwable e) {
            // servizio non collegato o chiamata rifiutata: come nessun brano
            return false;
        }
        return a != null && a.name != null && a.name.trim().length() > 0;
    }

    /** App della musica online dell'auto: si ricontrolla ogni 10 minuti (prima qui c'era anche la diagnostica delle app di musica e di Spotify, tolta il 26/11/2026). */
    private long onlineCheckAt = -1;

    private void recheckOnline() {
        long now = android.os.SystemClock.uptimeMillis();
        boolean due = onlineCheckAt < 0 || now - onlineCheckAt >= 600_000;
        if (!due) return;
        onlineCheckAt = now;
        detectOnline();
    }

    /** ora attuale per il log, hh:mm:ss */
    private static String clock() {
        java.util.Calendar c = java.util.Calendar.getInstance();
        return String.format(java.util.Locale.ROOT, "%02d:%02d:%02d",
                c.get(java.util.Calendar.HOUR_OF_DAY), c.get(java.util.Calendar.MINUTE), c.get(java.util.Calendar.SECOND));
    }

    /** Annota l'ultima chiamata al servizio radio, con l'ora (diagnostica: quale chiamata lo fa cadere). */
    private void markRadio(String what) {
        String line = what + " alle " + clock();
        radio.lastCall = line;
        // senza evento: ogni secondo riempirebbe il registro eventi e coprirebbe l'avvio
        Diag.putQuiet("radio.ultimaChiamata", line);
    }

    /**
     * Firmware vecchio: motivo per cui ora la radio non va comandata (servizio non avviato o avviato da meno di 30 s),
     * oppure null se si può. Sui firmware nuovi sempre null.
     */
    private String oldRadioBlock() {
        if (oldRadio) {
            if (radioBroken) return "servizio radio da riparare (promemoria DAB rotto), riparazione in corso";
            if (radio.binder() == null) return "servizio radio non avviato";
            long waitMs = OLD_RADIO_SETTLE_MS - (android.os.SystemClock.uptimeMillis() - radioUpAt);
            if (waitMs > 0) return "servizio radio avviato da poco (ancora " + (1 + waitMs / 1000) + " s)";
        }
        return null;
    }

    private long radioWakeAt, radioAppAt;
    private final Runnable radioLogLater = this::radioSystemLog;
    /** riavvio del servizio radio (28/11): ultimo riavvio e quanti in questa sessione del launcher */
    private long radioRestartAt;
    private int radioRestarts;
    /** dopo un riavvio, al nuovo collegamento si rimette la radio se era lei la sorgente scelta */
    private volatile boolean radioRestartPending;
    private static final long RADIO_RESTART_EVERY_MS = 180_000, RADIO_UP_SETTLE_MS = 20_000;
    private static final int RADIO_RESTARTS_MAX = 3;

    /**
     * Il servizio radio risponde «Result::NOT_INITIALIZED». Thread del media.
     * <p>28/11/2026 (chat D), causa vera, letta nel firmware (radioservice_eh32_eu_P 1.0.0_EH32_SOP_2502201114, la stessa
     * versione dell'auto): il servizio apre i sintonizzatori AM/FM e DAB una sola volta, in {@code onCreate}
     * ({@code initRadioTuner} → {@code RadioManager.openTuner}/{@code openDab}), e li riapre solo se sono null (dopo un
     * {@code onHardwareError}). «Result::NOT_INITIALIZED» è la risposta dell'HAL broadcastradio 1.x quando la sessione del
     * sintonizzatore è stata chiusa sotto al servizio (l'HAL ne tiene una sola per modulo: chi ne apre un'altra chiude
     * quella vecchia). Il servizio non se ne accorge e tiene la sessione morta finché il suo processo non riparte: è
     * successo il 27/11 alle 19:19 e il 28/11 alle 18:31, tutte e due le volte dopo Android Auto con MG4Link, e l'app
     * Radio MG non si apriva più. Nel firmware {@code srcPlayRadio} (27) risintonizza soltanto e {@code recovery} (25)
     * non fa niente: le prove della 1.0.3.17 (srcPlayRadio, app Radio) non potevano bastare.
     * <p>Rimedio: si fa ripartire il servizio radio ({@link #restartRadioService}); al nuovo collegamento il servizio
     * riapre il sintonizzatore e si rimette la radio. Nei log dell'auto dal 7/11 «NOT_INITIALIZED» c'è solo in questi due casi,
     * quindi basta una risposta così con il servizio collegato da almeno {@value #RADIO_UP_SETTLE_MS} ms.
     * Sui firmware vecchi (R46/R59) il servizio non si ferma mai (lì fermarlo può far ripartire tutto l'infotainment):
     * resta il comportamento della 1.0.3.17.
     */
    private void radioNotReady(Exception e) {
        if (!String.valueOf(e.getMessage() + " " + e).contains("NOT_INITIALIZED")) return;
        long now = android.os.SystemClock.uptimeMillis();
        if (!oldRadio) {
            restartRadioService(now);
            return;
        }
        if (radioWakeAt == 0 || now - radioWakeAt > 30_000) {
            radioWakeAt = now;
            try {
                IBinder b = radio.binder();
                if (b == null) throw new RemoteException("servizio radio non collegato");
                markRadio("accendi sorgente (27)");
                boolean ok = Rpc.callBool(b, RAD, RadioWire.SOURCE_PLAY);
                Diag.put("radio.risveglio", clock() + " sintonizzatore non inizializzato: srcPlayRadio → " + ok);
            } catch (Exception x) {
                Diag.error("radio.risveglio", x.toString());
            }
            radioSystemLog();
            return;
        }
        if (now - radioWakeAt > 5_000 && (radioAppAt == 0 || now - radioAppAt > 120_000)) {
            // secondo controllo (coordinatore, 27/11): l'app Radio si apre solo se davanti c'è il launcher, mai sopra
            // Android Auto, CarPlay, telecamera o telefono (il ripristino all'avvio arriva qui anche con AA davanti)
            String top = StartGuard.topPackage(ctx);
            if (!ctx.getPackageName().equals(top)) {
                Diag.put("radio.appAperta", "no: davanti " + top + " · " + clock());
                return;
            }
            radioAppAt = now;
            openRadioApp("sintonizzatore non inizializzato anche dopo srcPlayRadio");
            if (bg != null) bg.postDelayed(radioLogLater, 8_000);   // cosa fa l'app Radio appena aperta
        }
    }

    /**
     * Fa ripartire il servizio radio dell'auto con il sintonizzatore morto (vedi {@link #radioNotReady}): righe di sistema
     * nel log (per vedere chi ha chiuso il sintonizzatore), poi {@code forceStopPackage} (firma platform, permesso
     * FORCE_STOP_PACKAGES già nel manifest, come {@code Tasks.close}). Il {@link ServiceLink} della radio si ricollega da
     * solo dopo 3 s con BIND_AUTO_CREATE: il servizio riparte, {@code onCreate} riapre i sintonizzatori e gli altri
     * clienti (app Radio, quadro, voce) si ricollegano da soli (l'SDK della radio ha {@code binderDied}). Al massimo uno
     * ogni {@value #RADIO_RESTART_EVERY_MS} ms e {@value #RADIO_RESTARTS_MAX} per avvio del launcher; mai con il clima da
     * remoto, mai con il servizio collegato da meno di {@value #RADIO_UP_SETTLE_MS} ms (avvio dell'auto). Thread del media.
     */
    private void restartRadioService(long now) {
        String no = null;
        if (RemoteQuiet.active()) no = "clima da remoto";
        else if (radio.fragile() || radioBroken) no = "servizio radio protetto o in riparazione";
        else if (radio.binder() == null) no = "servizio radio non collegato";
        else if (now - radioUpAt < RADIO_UP_SETTLE_MS) no = "servizio collegato da poco";
        else if (radioRestartAt != 0 && now - radioRestartAt < RADIO_RESTART_EVERY_MS) no = "riavviato da poco (" + (now - radioRestartAt) / 1000 + " s)";
        else if (radioRestarts >= RADIO_RESTARTS_MAX) no = "già " + radioRestarts + " riavvii in questa sessione";
        if (no != null) {
            Diag.put("radio.riavvio", clock() + " sintonizzatore non inizializzato, servizio non riavviato: " + no);
            return;
        }
        radioRestartAt = now;
        radioRestarts++;
        cmdSeq++;   // i tentativi dei comandi di prima si fermano: dopo il riavvio si rimette la radio da capo
        radioSystemLog();
        radioRestartPending = chosen == SRC_RADIO || last.source == SRC_RADIO;
        try {
            android.app.ActivityManager am = (android.app.ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            android.app.ActivityManager.class.getMethod("forceStopPackage", String.class).invoke(am, RadioWire.SERVICE_PKG);
            Diag.put("radio.riavvio", clock() + " sintonizzatore non inizializzato: servizio radio fermato (" + radioRestarts
                    + "° riavvio), si ricollega da solo" + (radioRestartPending ? ", poi si rimette la radio" : ""));
        } catch (Throwable x) {
            radioRestartPending = false;
            Throwable why = x instanceof java.lang.reflect.InvocationTargetException && x.getCause() != null ? x.getCause() : x;
            Diag.error("radio.riavvio", "forceStopPackage: " + why);
        }
    }

    /** Dal collegamento della radio: dopo un riavvio del servizio si rimette la radio (se era lei la sorgente scelta). */
    private void afterRadioRestart() {
        if (!radioRestartPending) return;
        radioRestartPending = false;
        Diag.put("radio.riavvio.esito", clock() + " servizio radio ricollegato " + (android.os.SystemClock.uptimeMillis() - radioRestartAt)
                + " ms dopo il riavvio: si rimette la radio");
        selectSource(SRC_RADIO);
    }

    /**
     * Righe del logcat di sistema sulla radio (servizio, app, HAL del sintonizzatore, ActivityManager per l'app Radio),
     * nel log come {@code radio.sistema}: per capire perché il sintonizzatore non si accende e l'app Radio MG non si
     * apre (27/11). Thread del media; solo quando la radio non risponde.
     */
    private void radioSystemLog() {
        StringBuilder sb = new StringBuilder();
        try {
            Process lc = Runtime.getRuntime().exec(new String[]{"logcat", "-d", "-v", "time", "-t", "3000"});
            try (java.io.BufferedReader in = new java.io.BufferedReader(new java.io.InputStreamReader(lc.getInputStream(), "UTF-8"))) {
                java.util.ArrayDeque<String> keep = new java.util.ArrayDeque<>();
                for (String l; (l = in.readLine()) != null; ) {
                    String low = l.toLowerCase(java.util.Locale.ROOT);
                    if (!(low.contains("radio") || low.contains("tuner") || low.contains("broadcastradio"))) continue;
                    if (l.contains("MG4L")) continue;   // le nostre righe sono già nel log
                    keep.addLast(l.length() > 220 ? l.substring(0, 220) : l);
                    if (keep.size() > 60) keep.removeFirst();
                }
                for (String l : keep) sb.append('\n').append(l);
            } finally {
                lc.destroy();
            }
        } catch (Exception e) {
            Diag.error("radio.sistema", e.toString());
            return;
        }
        Diag.put("radio.sistema", sb.length() == 0 ? "nessuna riga" : sb.toString());
    }

    /** Apre l'app Radio originale: è lei ad avviare il servizio radio, come fa la home MG. */
    private void openRadioApp(String why) {
        // con la riparazione in corso no: l'app avvierebbe il servizio radio, che crasha subito e può far
        // riavviare l'infotainment
        boolean go = !radioBroken;
        Diag.put("radio.appAperta", (go ? "" : "no (riparazione in corso): ") + why + " · " + clock());
        if (go) main.post(this::launchRadioApp);
    }

    /** schermata principale dell'app Radio di MG, sul thread principale */
    private void launchRadioApp() {
        ComponentName home = new ComponentName("com.saicmotor.hmi.radio", "com.saicmotor.hmi.radio.app.RadioHomeActivity");
        try {
            ctx.startActivity(new Intent(Intent.ACTION_MAIN).setComponent(home).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception e) {
            Diag.error("radio.app", e.toString());
        }
    }

    /**
     * 1.0.1.102: l'app Radio MG aperta solo per strappare l'audio alla USB non deve restare davanti (sembrava un
     * crash della nostra radio). Appena la sorgente audio non è più la USB si torna al launcher; si rinuncia dopo 8 s.
     */
    private void backFromRadioApp(long since) {
        if (bg == null) return;
        bg.postDelayed(() -> {
            if (chosen != SRC_RADIO) return;
            int now = audioSourceNow();
            if (now != 6) {
                Diag.put("radio.appChiusa", "audio preso dalla radio (sorgente " + now + ") dopo "
                        + (System.currentTimeMillis() - since) / 100 / 10f + " s: si torna al launcher");
                main.post(() -> {
                    try {
                        Intent h = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setPackage(ctx.getPackageName());
                        h.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
                        ctx.startActivity(h);
                    } catch (Exception e) {
                        Diag.error("radio.appChiusa", e.toString());
                    }
                });
            } else if (System.currentTimeMillis() - since < 8000) {
                backFromRadioApp(since);
            } else {
                Diag.put("radio.appChiusa", "no: dopo 8 s l'audio è ancora della USB, l'app Radio resta aperta");
            }
        }, 600);
    }

    /** True se il comando radio va fermato (firmware vecchio, servizio non pronto): al suo posto si apre l'app Radio. */
    private boolean radioBlocked(String what) {
        String why = oldRadioBlock();
        if (why != null) {
            String reason = what + " · " + why;
            Diag.put("media.comando", reason + ": comando non inviato" + (radioBroken ? "" : ", aperta l'app Radio"));
            openRadioApp(reason);
        }
        return why != null;
    }

    /** giro di lettura, una volta al secondo finché le letture sono attive */
    private final Runnable loop = this::pollTick;

    private void pollTick() {
        if (running) poll();
        Handler h = bg;
        if (!running || h == null) return;
        // una pausa e ripresa veloce durante poll() può aver messo in coda un'altra copia: se ne tiene una sola
        h.removeCallbacks(loop);
        h.postDelayed(loop, 1000);
    }

    // ------------------------------------------------------------------------------------------
    // Lettura stato
    // ------------------------------------------------------------------------------------------

    /**
     * Brano descritto dal servizio media (AudioInfoBean). Nel Parcel i campi arrivano in quest'ordine:
     * id (long), durata (long), nome, copertina, percorso, artista, utente, avatar, album (stringhe),
     * aggiunto e ultimo ascolto (long), tempo di riproduzione (stringa), stato e tipo di lettore (int).
     * Per la musica online l'avatar è l'indirizzo della copertina.
     */
    private static final class Audio {
        String name, artist, album, cover, avatar, path, playTime;
        long duration;
        int playState, playerType;

        static Audio from(Parcel in) {
            Audio a = new Audio();
            in.readLong();
            a.duration = in.readLong();
            String[] text = new String[7];
            for (int i = 0; i < text.length; i++) text[i] = in.readString();
            a.name = text[0];
            a.cover = text[1];
            a.path = text[2];
            a.artist = text[3];
            a.avatar = text[5];
            a.album = text[6];
            in.readLong();
            in.readLong();
            a.playTime = in.readString();
            a.playState = in.readInt();
            a.playerType = in.readInt();
            return a;
        }
    }

    private static Audio audio(IBinder b, String desc, int code) throws RemoteException {
        return Rpc.call(b, desc, code, Rpc.NONE, in -> Rpc.readNullable(in, Audio::from));
    }

    /** testo pulito: null e "<unknown>" (artista/album mancante nel MediaStore) diventano "" */
    static String nz(String s) {
        String t = s == null ? "" : s.trim();
        return t.equalsIgnoreCase("<unknown>") ? "" : t;
    }

    /** "a · b", saltando le parti vuote */
    private static String join(String a, String b) {
        String x = nz(a), y = nz(b);
        if (x.isEmpty() || y.isEmpty()) return x + y;
        return x + " · " + y;
    }

    /** Telefono proiettato (CarPlay/AA): tipo e nome nello stato; nel log anche la sessione. */
    private void readDevice(State s) {
        IBinder r = rui.binder();
        if (r == null) return;
        try {
            int[] typeAndSession = Rpc.call(r, RUI, RUI_ACTIVE_DEVICE, Rpc.NONE, in -> Rpc.readNullable(in, q -> {
                int session = q.readInt();
                s.deviceName = nz(q.readString());
                q.readString();   // due campi non usati
                q.readString();
                return new int[]{q.readInt(), session};
            }));
            if (typeAndSession == null) {
                s.deviceType = 0;
                Diag.put("carplay.dispositivo", "nessuno");
            } else {
                s.deviceType = typeAndSession[0];
                Diag.put("carplay.dispositivo", "tipo " + typeAndSession[0] + ", sessione " + typeAndSession[1] + ", " + s.deviceName);
            }
        } catch (Exception e) {
            Diag.error("carplay", e.toString());
        }
    }

    /** Sorgenti fra cui scegliere, nell'ordine dei tasti. */
    private void listSources(State s) {
        recheckOnline();
        // 0.9.1: «Musica online» solo se l'auto ha Amazon Music o Spotify (i firmware vecchi non hanno nessuno dei due)
        boolean online = !onlineChecked || onlinePkg != null;
        int phone = s.deviceType == DEV_CARPLAY ? SRC_CARPLAY : s.deviceType == DEV_AAUTO ? SRC_AAUTO : 0;
        for (int src : new int[]{SRC_RADIO, SRC_USB, SRC_BT, online ? SRC_ONLINE : 0, SRC_WEB, phone}) {
            if (src != 0) s.sources.add(src);
        }
    }

    /** La sessione media del telefono proiettato sta suonando? (null = stato non leggibile, come «no») */
    private boolean phonePlaying(State s) {
        MediaController mc = controller;
        if (mc == null || s.deviceType == 0) return false;
        try {
            PlaybackState ps = mc.getPlaybackState();
            Diag.put("carplay.riproduzione", ps == null ? "nessuno stato" : "stato " + ps.getState());
            return ps != null && ps.getState() == PlaybackState.STATE_PLAYING;
        } catch (Exception e) {
            // sessione del telefono appena chiusa: si considera ferma
            return false;
        }
    }

    /** Indicazione di navigazione del telefono, solo con un telefono proiettato. */
    private void readTurn(State s) {
        Bundle t = tbt;
        if (t == null || s.deviceType == 0) return;
        s.tbtActive = t.getBoolean("IS_TBT_ACTIVE", false);
        String dist = nz(String.valueOf(t.get("DIST_TO_NEXT_JUNCTION"))) + " " + nz(String.valueOf(t.get("DIST_TO_NEXT_JUNCTION_UNIT")));
        s.tbtDistance = dist.replace("null", "").trim();
        s.tbtRoad = nz(t.getString("ROAD_AFTER_JUNCTION"));
    }

    /** Un passo del giro di lettura: se fallisce si scrive nel log con la sua chiave e si va avanti. */
    private interface Step {
        void run() throws Exception;
    }

    private static void step(String logKey, Step step) {
        try {
            step.run();
        } catch (Throwable e) {
            Diag.error(logKey, e.toString());
        }
    }

    /** {sorgente audio dell'auto (-1 se non letta), sorgente del launcher (0 se nessuna)} */
    private int[] carSourceNow() {
        int[] out = {-1, 0};
        IBinder b = status.binder();
        if (b == null) return out;
        try {
            int player = Rpc.callInt(b, ST, ST_GET_PLAYER);
            int source = Rpc.callInt(b, ST, ST_GET_SOURCE);
            Diag.put("media.player", player);
            Diag.put("media.sorgenteAudio", source);
            out[0] = source;
            out[1] = mapSource(source, player);
        } catch (Exception e) {
            Diag.error("media.stato", e.toString());
        }
        return out;
    }

    private void poll() {
        State s = new State();
        readDevice(s);
        listSources(s);

        // sorgente che suona secondo il servizio media: {codice dell'auto, SRC_*}
        int[] car = carSourceNow();
        int carSource = car[0], active = car[1];
        if (active == 0 && radioPlaying) active = SRC_RADIO;
        // con CarPlay/AA il servizio media dice ancora «radio» (sorgente 3, lettore 4): se la sessione del telefono
        // suona, la sorgente attiva è il telefono
        boolean phone = phonePlaying(s);
        if (phone) {
            int phoneSrc = s.deviceType == DEV_AAUTO ? SRC_AAUTO : SRC_CARPLAY;
            // appena il telefono comincia a suonare la scheda passa a lui, anche se era scelta un'altra sorgente
            if (!remoteWasPlaying && chosen != phoneSrc) chosen = 0;
            active = phoneSrc;
        }
        remoteWasPlaying = phone;
        // la radio online accesa (anche mentre si collega) vince su tutto
        if (web.isWanted()) active = SRC_WEB;
        Diag.put("media.attiva", sourceName(active) + (phone ? " (sessione CarPlay/AA in riproduzione)" : ""));
        logSessions();

        // si mostra la sorgente scelta, altrimenti quella che suona, altrimenti la radio
        int shown = chosen;
        if (shown == 0) shown = active;
        if (shown == 0) shown = SRC_RADIO;
        if (!s.sources.contains(shown)) shown = (active != 0 && s.sources.contains(active)) ? active : SRC_RADIO;
        s.source = shown;

        artCover = "";
        final int src = shown;
        final boolean srcActive = active == shown;
        final int carSrc = carSource, act = active;
        step("media." + sourceName(src), () -> fill(s, src, srcActive));
        step("media.copertina", () -> fillArt(s));
        // solo log: audio muto del 27/11 (chat D)
        step("audio.uscita", () -> AudioWatch.check(ctx, carSrc, web.isWanted()));
        step("media.ripristino", () -> startupSource(s, act, carSrc));
        readTurn(s);

        last = s;
        main.post(() -> {
            Listener l = listener;
            if (l != null) l.onMediaState(s);
        });
    }

    // ---- copertina del brano per Bluetooth, Online e CarPlay/AA (thread del media) ----

    /** campo "cover" del brano Bluetooth/Online dal servizio media dell'auto (scritto da fill) */
    private String artCover = "";
    private String artFor = "";
    private Bitmap artBmp;
    private long artNextTry;
    private int artTries;
    /** la lettura delle sessioni non e' permessa: non si riprova */
    private boolean sessionsDenied;
    private long sessionsLoggedAt;

    /**
     * 27/11/2026 (chat D, studio «sta suonando» per le app esterne): nel log {@code media.sessioni} tutte le sessioni
     * media attive (pacchetto, stato, titolo, artista), al massimo ogni 5 s e solo quando cambiano (Diag.put).
     * Serve a vedere cosa pubblicano Metrolist, Spotify e le altre app prima di farne una fonte del launcher.
     */
    private void logSessions() {
        long now = android.os.SystemClock.uptimeMillis();
        boolean tooSoon = sessionsLoggedAt != 0 && now - sessionsLoggedAt < 5_000;
        if (sessionsDenied || tooSoon) return;
        sessionsLoggedAt = now;
        try {
            StringBuilder sb = new StringBuilder();
            android.media.session.MediaSessionManager msm =
                    (android.media.session.MediaSessionManager) ctx.getSystemService(Context.MEDIA_SESSION_SERVICE);
            for (MediaController mc : msm.getActiveSessions(null)) {
                PlaybackState ps = mc.getPlaybackState();
                MediaMetadata md = mc.getMetadata();
                if (sb.length() > 0) sb.append(" | ");
                sb.append(mc.getPackageName()).append(" stato ").append(ps == null ? "-" : String.valueOf(ps.getState()));
                if (md != null) {
                    CharSequence t = md.getText(MediaMetadata.METADATA_KEY_TITLE);
                    CharSequence a = md.getText(MediaMetadata.METADATA_KEY_ARTIST);
                    if (t != null) sb.append(" \"").append(t).append('"');
                    if (a != null) sb.append(" di ").append(a);
                    if (metaArt(md) != null) sb.append(" (copertina)");
                }
                if (ps != null) sb.append(" azioni ").append(Long.toHexString(ps.getActions()));
            }
            Diag.put("media.sessioni", sb.length() == 0 ? "nessuna" : sb.toString());
        } catch (SecurityException e) {
            sessionsDenied = true;
            Diag.error("media.sessioni", "permesso negato: " + e.getMessage());
        } catch (Exception e) {
            Diag.error("media.sessioni", e.toString());
        }
    }

    /**
     * Copertina del brano (Bluetooth, Online, CarPlay/AA), se il telefono o l'app la mandano. Fonti, in ordine:
     * 1) il campo "cover" del servizio media dell'auto (come per l'USB), se e' un file leggibile;
     * 2) la bitmap nei metadati della sessione (ALBUM_ART, ART o DISPLAY_ICON): CarPlay/AA dal MediaBrowser di allgo;
     *    Bluetooth e Online dalla sessione attiva con lo stesso titolo (AVRCP di com.android.bluetooth se il telefono
     *    manda le copertine, oppure l'app di musica online).
     * Si cerca solo quando cambia il brano e poi al piu' 6 volte ogni 5 s (via AVRCP la copertina arriva dopo il titolo):
     * niente lavoro a ogni giro. Le copertine da internet (musica online, campo «avatar») si scaricano una volta per brano.
     */
    private volatile long artSince;

    /** file della copertina mostrata per il brano prima (per riconoscere un file non ancora cambiato) */
    private String artPrevCover = "", artShownCover = "";
    /** ultima copertina scaricata da internet */
    private volatile String netUrl = "";
    private volatile Bitmap netBmp;
    private volatile boolean netBusy;

    /** scarica la copertina della musica online (al massimo 3 MB, ridotta a circa 512 px) */
    private void download(String u) {
        netBusy = true;
        netUrl = u;
        netBmp = null;
        new Thread(() -> {
            java.net.HttpURLConnection h = null;
            try {
                h = (java.net.HttpURLConnection) new java.net.URL(u).openConnection();
                h.setConnectTimeout(6000);
                h.setReadTimeout(8000);
                h.setInstanceFollowRedirects(true);
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                try (java.io.InputStream in = h.getInputStream()) {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                        if (out.size() > 3 * 1024 * 1024) throw new java.io.IOException("troppo grande");
                    }
                }
                byte[] bytes = out.toByteArray();
                android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.length, o);
                int side = Math.max(o.outWidth, o.outHeight), k = 1;
                while (side / (k * 2) >= 512) k *= 2;
                o = new android.graphics.BitmapFactory.Options();
                o.inSampleSize = k;
                Bitmap b = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.length, o);
                if (u.equals(netUrl)) netBmp = b;
                if (b == null) Diag.put("media.copertina", "internet: immagine non leggibile");
            } catch (Throwable e) {
                Diag.put("media.copertina", "internet: " + e.getClass().getSimpleName() + " " + e.getMessage());
            } finally {
                if (h != null) h.disconnect();
                netBusy = false;
            }
        }, "mg4-copertina").start();
    }

    private void fillArt(State s) {
        int src = s.source;
        if (src != SRC_BT && src != SRC_ONLINE && src != SRC_CARPLAY && src != SRC_AAUTO) {
            artBmp = null;      // fuori da BT/Online/CarPlay non si tiene in memoria l'ultima copertina
            artFor = "";
            return;
        }
        String key = src + "|" + s.title + "|" + s.subtitle;
        if (!key.equals(artFor)) {
            artFor = key;
            artPrevCover = artShownCover;
            artBmp = null;
            artTries = 0;
            artNextTry = 0;
            artSince = System.currentTimeMillis() - 3000;
        }
        if (artBmp == null && (src == SRC_CARPLAY || src == SRC_AAUTO)) {
            Bitmap box = BoxMedia.coverFor(s.title);   // copertina mandata dal ponte del box (stesso brano)
            if (box != null) {
                artBmp = box;
                Diag.put("media.copertina", sourceName(src) + ": dal box " + box.getWidth() + "x" + box.getHeight());
            }
        }
        long now = android.os.SystemClock.uptimeMillis();
        String cover = artCover;
        boolean url = cover.startsWith("http://") || cover.startsWith("https://");
        if (artBmp == null && url) {   // copertina da internet (musica online): scaricata a parte, poi presa qui
            if (cover.equals(netUrl) && netBmp != null) {
                artBmp = netBmp;
                Diag.put("media.copertina", sourceName(src) + ": internet " + netBmp.getWidth() + "x" + netBmp.getHeight());
            } else if (!cover.equals(netUrl) && !netBusy) download(cover);
        } else if (artBmp == null && artTries < 6 && now >= artNextTry) {
            artTries++;
            artNextTry = now + 5000;
            String how = "";
            Bitmap b = null;
            java.io.File cf = cover.isEmpty() || !cover.startsWith("/") ? null : new java.io.File(cover);
            // file della copertina AVRCP del telefono: lo stesso file vale per tutto l'album, quindi non si guarda la
            // data. Solo se è ancora il file del brano prima (e non è stato riscritto) si aspetta un giro: il servizio
            // potrebbe non averlo ancora cambiato
            boolean fileOk = cf != null && cf.canRead()
                    && (!cover.equals(artPrevCover) || cf.lastModified() >= artSince || artTries >= 2);
            if (fileOk) {
                b = decodeArt(cover);
                if (b != null) how = "file " + cover;
            }
            if (b == null) {
                MediaController c = controller;
                if ((src == SRC_CARPLAY || src == SRC_AAUTO) && c != null) {
                    android.media.MediaMetadata md = c.getMetadata();
                    CharSequence mt = md == null ? null : md.getText(android.media.MediaMetadata.METADATA_KEY_TITLE);
                    // solo se i metadati sono gia' del brano nuovo (altrimenti resterebbe la copertina del precedente)
                    if (mt != null && s.title.equals(mt.toString().trim())) {
                        b = metaArt(md);
                        if (b == null) b = uriArt(md);
                    }
                }
                else if (!s.title.isEmpty()) b = sessionArt(s.title, src == SRC_BT);
                if (b != null) how = "sessione";
            }
            artBmp = b;
            if (b != null) artShownCover = cover;
            if (artTries == 1 || b != null)
                Diag.put("media.copertina", sourceName(src) + ": " + (b != null ? how + " " + b.getWidth() + "x" + b.getHeight()
                        : "nessuna" + (cover.isEmpty() ? "" : " (cover \"" + cover + "\"" + (cf == null ? "" : cf.exists()
                        ? (cf.canRead() ? "" : ", non leggibile") : ", file assente") + ")")
                        + (sessionsDenied ? ", sessioni non leggibili" : "")));
        }
        s.art = artBmp;
    }

    private static Bitmap metaArt(MediaMetadata m) {
        if (m == null) return null;
        Bitmap b = m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        if (b == null) b = m.getBitmap(MediaMetadata.METADATA_KEY_ART);
        if (b == null) b = m.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
        return b;
    }

    /** copertina data come indirizzo content:// o file:// nei metadati (07/12: se la sessione non manda la bitmap) */
    private Bitmap uriArt(MediaMetadata m) {
        String[] keys = {MediaMetadata.METADATA_KEY_ART_URI, MediaMetadata.METADATA_KEY_ALBUM_ART_URI,
                MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI};
        for (String k : keys) {
            String u = m.getString(k);
            if (u == null || !(u.startsWith("content:") || u.startsWith("file:"))) continue;
            try (java.io.InputStream in = ctx.getContentResolver().openInputStream(android.net.Uri.parse(u))) {
                if (in == null) continue;
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    if (out.size() > 3 * 1024 * 1024) throw new java.io.IOException("troppo grande");
                }
                byte[] bytes = out.toByteArray();
                android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.length, o);
                int side = Math.max(o.outWidth, o.outHeight), q = 1;
                while (side / (q * 2) >= 512) q *= 2;
                o = new android.graphics.BitmapFactory.Options();
                o.inSampleSize = q;
                Bitmap b = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.length, o);
                if (b != null) return b;
            } catch (Exception e) {
                Diag.put("media.copertina", "indirizzo " + uriKind(u) + ": " + e.getClass().getSimpleName());
            }
        }
        return null;
    }

    /** bitmap della sessione attiva che suona questo titolo (per il Bluetooth prima quella di com.android.bluetooth) */
    private Bitmap sessionArt(String title, boolean bt) {
        if (sessionsDenied) return null;
        try {
            android.media.session.MediaSessionManager msm =
                    (android.media.session.MediaSessionManager) ctx.getSystemService(Context.MEDIA_SESSION_SERVICE);
            Bitmap other = null;
            for (MediaController mc : msm.getActiveSessions(null)) {
                MediaMetadata md = mc.getMetadata();
                if (md == null) continue;
                CharSequence t = md.getText(MediaMetadata.METADATA_KEY_TITLE);
                if (t == null || !title.equalsIgnoreCase(t.toString().trim())) continue;
                Bitmap b = metaArt(md);
                if (b == null) continue;
                if (!bt || "com.android.bluetooth".equals(mc.getPackageName())) return b;
                if (other == null) other = b;
            }
            return other;
        } catch (SecurityException e) {
            sessionsDenied = true;
            return null;
        }
    }

    /** copertina da file, ridotta a circa 512 px */
    private static Bitmap decodeArt(String file) {
        android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        android.graphics.BitmapFactory.decodeFile(file, o);
        int side = Math.max(o.outWidth, o.outHeight), k = 1;
        while (side / (k * 2) >= 512) k *= 2;
        o = new android.graphics.BitmapFactory.Options();
        o.inSampleSize = k;
        return android.graphics.BitmapFactory.decodeFile(file, o);
    }

    /** Codici sorgente del servizio media → sorgente del launcher (dall'analisi dell'originale). */
    /** coppie {codice sorgente dell'auto, SRC_*}: 3 è MEDIA_SOURCE_RAIDO (sic) */
    private static final int[][] CAR_SOURCES = {{3, SRC_RADIO}, {5, SRC_BT}, {6, SRC_USB}, {14, SRC_ONLINE},
            {50, SRC_CARPLAY}, {70, SRC_AAUTO}};
    /** senza sorgente: tipo di lettore 2 USB, 3 online, 4 Bluetooth */
    private static final int[] PLAYER_SOURCES = {0, 0, SRC_USB, SRC_ONLINE, SRC_BT};

    private static int mapSource(int audioSource, int player) {
        for (int[] pair : CAR_SOURCES) {
            if (pair[0] == audioSource) return pair[1];
        }
        // sorgente dell'auto che il launcher non gestisce (es. video USB): niente ipotesi dal lettore
        if (audioSource > 0) return 0;
        return player >= 0 && player < PLAYER_SOURCES.length ? PLAYER_SOURCES[player] : 0;
    }

    private static String str(int id) {
        return com.mg4.launcher.L.s(id);
    }

    /** Radio online nostra: stazione, frase di stato o brano, logo e copertina. */
    private void fillWeb(State s) {
        boolean it = com.mg4.launcher.L.it();
        boolean on = web.isWanted();
        WebRadio.Station st = web.current();
        String status = web.status(), song = web.songTitle();
        s.playing = on;
        s.logo = web.logo(st);
        s.art = web.cover();   // copertina del brano (1.0.1.127), se trovata
        if (st == null) {
            s.title = it ? "Radio online" : "Web radio";
            s.stationKey = "";
        } else {
            s.title = st.name;
            s.stationKey = "web:" + st.id;
        }
        if (on && status.length() > 0) s.subtitle = status;
        else if (song.length() > 0) s.subtitle = song;
        else if (st != null) s.subtitle = st.detail(it);
        else s.subtitle = it ? "Scegli una stazione" : "Pick a station";
    }

    /** Lettore USB dell'auto. */
    private void fillUsb(State s) throws RemoteException {
        IBinder b = usb.binder();
        if (b == null) {
            // servizio non ancora collegato: testi di cortesia invece della scheda vuota
            s.title = str(com.mg4.launcher.R.string.no_track);
            s.subtitle = str(com.mg4.launcher.R.string.plug_usb);
            return;
        }
        Audio track = audio(b, USB, USB_CURRENT);
        s.playing = Rpc.callBool(b, USB, USB_IS_PLAYING);
        s.title = track == null ? "" : nz(track.name);
        s.subtitle = track == null ? "" : join(track.artist, track.album);
        if (track != null) {
            s.usbPath = nz(track.path);
            s.usbCover = nz(track.cover);
        }
        try {
            s.usbMode = Rpc.callInt(b, USB, USB_GET_MODE);
        } catch (Exception e) {
            // modo di riproduzione non letto (firmware senza la chiamata 23): resta -1
        }
        long serviceDuration = Rpc.call(b, USB, USB_DURATION, Rpc.NONE, Parcel::readLong);
        s.positionMs = usbPos;
        s.durationMs = usbDur > 0 ? usbDur : serviceDuration;
        // 1.0.1.149: «Collega una chiavetta USB» solo senza brano; un MP3 senza artista né album lascia vuota la seconda
        // riga (la home mostra la fonte) invece di chiedere una chiavetta già collegata
        if (!s.title.isEmpty()) return;
        s.title = str(com.mg4.launcher.R.string.no_track);
        if (s.subtitle.isEmpty()) s.subtitle = str(com.mg4.launcher.R.string.plug_usb);
    }

    /** Musica Bluetooth del telefono. */
    private void fillBt(State s) throws RemoteException {
        IBinder b = bt.binder();
        if (b != null) {
            Audio track = audio(b, BT, BT_META);
            s.playing = Rpc.callBool(b, BT, BT_STATE);
            Diag.put("media.bt.connessione", Rpc.callInt(b, BT, BT_CONN));
            s.positionMs = btPos;
            if (track != null) {
                s.title = nz(track.name);
                s.subtitle = join(track.artist, track.album);
                s.durationMs = track.duration;
                // copertina: file AVRCP scaricato dal telefono, come nella home MG
                artCover = nz(track.cover);
            }
        }
        if (s.title.isEmpty()) s.title = str(com.mg4.launcher.R.string.bt_music);
        if (s.subtitle.isEmpty()) s.subtitle = str(com.mg4.launcher.R.string.bt_start);
    }

    /** Musica online dell'auto (Amazon Music o Spotify). */
    private void fillOnline(State s, boolean isActive) throws RemoteException {
        IBinder b = online.binder();
        if (b != null) {
            Audio track = audio(b, ONL, ONL_MUSIC);
            int status = Rpc.callInt(b, ONL, ONL_STATUS);
            Diag.put("media.online.stato", status);
            s.playing = status == 1 && isActive;
            if (track != null) {
                s.title = nz(track.name);
                s.subtitle = join(track.artist, onlineName);
                s.durationMs = track.duration;
                // la copertina della musica online è l'indirizzo internet nel campo «avatar» (come la home MG)
                String avatar = nz(track.avatar);
                artCover = avatar.isEmpty() ? nz(track.cover) : avatar;
            }
        }
        if (s.title.isEmpty()) s.title = str(com.mg4.launcher.R.string.online_music);
        if (s.subtitle.isEmpty()) s.subtitle = onlineName;
    }

    private String probeTitle = "";
    private long probeAt;
    private int probeStep;

    /**
     * 07/12/2026 (chat D, richiesta di un tester: copertina e avanzamento col box CarPlay): solo log {@code carplay.brano}
     * di quello che la sessione del telefono manda davvero (chiavi dei metadati, durata, copertina come bitmap o come
     * indirizzo, posizione, ora dell'ultimo aggiornamento, velocità). Al cambio brano e poi dopo circa 4 e 15 s,
     * cosi' si vede se la posizione si muove. Non cambia nessun comportamento.
     */
    private void logPhoneTrack(MediaMetadata meta, PlaybackState play) {
        if (meta == null) return;
        String title = nz(meta.getString(MediaMetadata.METADATA_KEY_TITLE));
        long now = android.os.SystemClock.uptimeMillis();
        if (!title.equals(probeTitle)) {
            probeTitle = title;
            probeAt = now;
            probeStep = 0;
        }
        // passo 0 subito, passo 1 dopo 4 s, passo 2 dopo 15 s, poi basta
        if (probeStep >= 3 || (probeStep == 1 && now - probeAt < 4_000) || (probeStep == 2 && now - probeAt < 15_000)) return;
        probeStep++;
        StringBuilder b = new StringBuilder();
        try {
            b.append("chiavi ").append(meta.keySet());
            b.append(" · durata ").append(meta.getLong(MediaMetadata.METADATA_KEY_DURATION)).append(" ms");
            Bitmap art = metaArt(meta);
            b.append(" · bitmap ").append(art == null ? "no" : art.getWidth() + "x" + art.getHeight());
            b.append(" · artUri ").append(uriKind(meta.getString(MediaMetadata.METADATA_KEY_ART_URI)));
            b.append(" · albumArtUri ").append(uriKind(meta.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI)));
            b.append(" · iconUri ").append(uriKind(meta.getString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI)));
            if (play != null) {
                b.append(" · stato ").append(play.getState()).append(" pos ").append(play.getPosition())
                        .append(" ms velocità ").append(play.getPlaybackSpeed())
                        .append(" aggiornato ").append(android.os.SystemClock.elapsedRealtime() - play.getLastPositionUpdateTime())
                        .append(" ms fa");
            } else b.append(" · senza stato di riproduzione");
        } catch (RuntimeException e) {
            b.append(" errore ").append(e);
        }
        Diag.put("carplay.brano", b.toString());
    }

    /** solo il tipo di indirizzo (mai l'indirizzo intero nel log) */
    private static String uriKind(String u) {
        if (u == null || u.isEmpty()) return "no";
        int i = u.indexOf(':');
        return i > 0 ? u.substring(0, i) : "altro";
    }

    /** CarPlay / Android Auto: titolo, artista, tempi e stato dalla sessione media del telefono. */
    private void fillPhone(State s, int src) {
        MediaController mc = controller;
        MediaMetadata meta = mc == null ? null : mc.getMetadata();
        PlaybackState play = mc == null ? null : mc.getPlaybackState();
        if (meta != null) {
            s.title = nz(meta.getString(MediaMetadata.METADATA_KEY_TITLE));
            s.subtitle = join(meta.getString(MediaMetadata.METADATA_KEY_ARTIST), meta.getString(MediaMetadata.METADATA_KEY_ALBUM));
            s.durationMs = meta.getLong(MediaMetadata.METADATA_KEY_DURATION);
        }
        if (play != null) {
            s.positionMs = play.getPosition();
            s.playing = play.getState() == PlaybackState.STATE_PLAYING;
        }
        // 11/12 (chat D, box di un tester): il box ha durata e posizione, la sessione dell'auto no; se il ponte del box li
        // manda per questo stesso brano si usano quelli
        BoxMedia.setEnabled(boxMediaOn());
        long boxDur = BoxMedia.durationFor(s.title), boxPos = BoxMedia.positionFor(s.title);
        if (boxDur > 0 && boxPos >= 0) {
            s.durationMs = boxDur;
            s.positionMs = boxPos;
        }
        int boxPlay = BoxMedia.playingFor(s.title);   // stato vero dal box (la sessione dell'auto può restare indietro)
        if (boxPlay >= 0) s.playing = boxPlay == 1;
        logPhoneTrack(meta, play);
        if (s.title.isEmpty()) s.title = src == SRC_AAUTO ? "Android Auto" : "CarPlay";
        if (s.subtitle.isEmpty()) {
            s.subtitle = s.deviceName.isEmpty() ? str(com.mg4.launcher.R.string.from_phone) : s.deviceName;
        }
    }

    /** le sorgenti diverse dalla radio, ognuna col suo metodo */
    private void fillOther(State s, int src, boolean isActive) throws RemoteException {
        if (src == SRC_WEB) fillWeb(s);
        else if (src == SRC_USB) fillUsb(s);
        else if (src == SRC_BT) fillBt(s);
        else if (src == SRC_ONLINE) fillOnline(s, isActive);
        else if (src == SRC_CARPLAY || src == SRC_AAUTO) fillPhone(s, src);
    }

    /** Riempie lo stato della sorgente mostrata (isActive = è anche quella che suona). La radio resta qui. */
    /** Radio FM/AM/DAB: stazione in onda, stato, logo, preferiti e stazioni della banda. Thread del media. */
    private void fillRadio(State s, boolean isActive) throws RemoteException {
        String wait = null;
        if (radio.fragile()) {
            s.subtitle = com.mg4.launcher.L.s(com.mg4.launcher.R.string.radio_protected);
        } else if (oldRadio) {
            wait = oldRadioBlock();
            Diag.put("radio.attesa", wait != null ? wait : "nessuna: servizio pronto, comandi attivi");
            if (wait != null) {
                s.subtitle = com.mg4.launcher.L.s(radioBroken ? com.mg4.launcher.R.string.radio_repairing : com.mg4.launcher.R.string.radio_waiting);
                s.radioUnit = "";
            }
        }
        if (radio.fragile() || wait != null) {
            s.title = com.mg4.launcher.L.s(com.mg4.launcher.R.string.src_radio);
            return;
        }
        IBinder b = radio.binder();
        if (b == null) return;
        markRadio("stazione corrente (19)");
        RadioWire.Bean now = Rpc.call(b, RAD, RadioWire.GET_CURRENT, Rpc.NONE,
                p -> Rpc.readNullable(p, q -> RadioWire.readBean(q, RadioWire.UP_TO_TEXT)));
        if (now != null) showStation(s, now);
        silentRadio(now != null, isActive);
        rescueDab(b, s.title, isActive);
        // stato vero del servizio radio (1 = in onda); per 3 s dopo un nostro comando vale quello del comando
        if (android.os.SystemClock.uptimeMillis() < radioHoldUntil) s.playing = radioPlaying;
        else if (radioState > 0) s.playing = radioState == 1;
        else s.playing = isActive || radioPlaying;
        if (s.radioBand == BAND_DAB) readDabLogo(b, s.stationKey);
        // elenchi (rilette al massimo ogni 30 s) e logo della stazione in onda
        loadFavorites(b);
        loadStations(b, s.radioBand);
        s.favorites = favorites;
        s.stations = stations;
        s.logo = logos.get(s.stationKey, s.title);
        if (s.title.isEmpty()) {
            s.title = s.radioFreq.isEmpty() ? com.mg4.launcher.L.s(com.mg4.launcher.R.string.src_radio) : s.radioFreq + " " + s.radioUnit;
        }
    }

    /** Copia nello stato la stazione in onda letta dal servizio e la ricorda per pausa, ripresa e recupero DAB. */
    private void showStation(State s, RadioWire.Bean bean) {
        Station on = bean.station();
        on.name = "";   // la stazione in onda si ricorda senza nome (come sempre: serve solo per risintonizzarla)
        current = on;
        int state = bean.state();
        radioState = state;
        Diag.put("radio.stato", state);
        String service = bean.service(), plain = nz(bean.name());
        s.radioBand = on.band;
        if (on.band == BAND_DAB) {
            s.title = service != null ? service : plain;
            String ensemble = bean.ensemble();
            s.radioUnit = ensemble != null ? ensemble : "";
            s.radioFreq = "DAB";
        } else {
            s.title = plain;
            boolean am = on.band == BAND_AM;
            s.radioUnit = am ? "kHz" : "MHz";
            s.radioFreq = am ? String.valueOf(on.khz) : String.format(com.mg4.launcher.L.locale(), "%.1f", on.khz / 1000f);
        }
        s.stationKey = RadioLogos.key(on.band, on.sid, on.khz, on.band == BAND_DAB ? s.title : plain);
        String dls = bean.dls();
        s.subtitle = dls == null || dls.isEmpty() ? nz(bean.subName()) : dls;
        Diag.put("radio.corrente", "banda " + on.band + ", " + on.khz + " kHz, " + s.title);
    }

    /** Logo DAB mandato dalla radio per la stazione in onda: se è buono va nella cache e su preferiti ed elenco. */
    private void readDabLogo(IBinder b, String key) {
        markRadio("logo DAB (52)");
        if (codes.dabLogo < 0) return;   // servizio radio non verificato: nessun logo
        try {
            Bitmap logo = Rpc.call(b, RAD, codes.dabLogo, Rpc.NONE, p -> Rpc.readNullable(p, Bitmap.CREATOR::createFromParcel));
            if (logo == null || !acceptDabLogo(key, logo)) return;
            logos.put(key, logo);
            for (List<Station> group : java.util.Arrays.asList(favorites, stations)) {
                for (Station st : group) if (key.equals(st.key)) st.logo = logo;
            }
        } catch (Exception e) {
            Diag.error("radio.logo", e.toString());
        }
    }

    private void fill(State s, int src, boolean isActive) throws RemoteException {
        switch (src) {
            case SRC_RADIO:
                fillRadio(s, isActive);
                break;
            default:
                fillOther(s, src, isActive);
                break;
        }
    }

    // ------------------------------------------------------------------------------------------
    // Comandi
    // ------------------------------------------------------------------------------------------

    /** 1.0.1.126: stazione di radio online scelta nella schermata Musica (list = elenco per avanti/indietro) */
    public void playWeb(WebRadio.Station st, List<WebRadio.Station> list) {
        if (st == null) return;
        chosen = SRC_WEB;
        // il testo del comando resta fisso: «avvio …RADIO» farebbe scattare le protezioni della radio dell'auto
        command("avvio " + sourceName(SRC_WEB), () -> {
            pauseCarSources();
            web.play(st, list);
        });
    }

    /** Tocco su una sorgente: diventa quella mostrata e si avvia. */
    public void selectSource(int src) {
        if (demo != null) {
            demo.media("source", src);
            return;
        }
        chosen = src;
        command("avvio " + sourceName(src), () -> startSource(src));
    }

    // ---- comandi con nuovo tentativo -------------------------------------------------------

    /** al massimo 6 nuovi tentativi, uno ogni 1,5 s */
    private static final long RETRY_MS = 1500;
    private static final int RETRIES = 6;

    private interface Cmd {
        void run() throws Exception;
    }

    /**
     * Numero dell'ultimo comando (thread del media). 28/11/2026: alle 18:31 con la radio che non rispondeva ogni tocco
     * lasciava in coda fino a 6 tentativi; ripartivano dopo, uno sopra l'altro, e la sorgente saltava da sola tra
     * radio, radio online e USB. Ora un comando nuovo ferma i tentativi di quelli di prima.
     */
    private int cmdSeq;

    /**
     * Esegue un comando media. Subito dopo l'accensione il servizio può non essere ancora pronto
     * ("binder non disponibile", "Result::NOT_INITIALIZED"): in quel caso si riprova finché non lo è, senza errori.
     * L'esito di play e salto finisce nella diagnostica (media.comando).
     */
    private void command(String what, Cmd cmd) {
        post(() -> {
            if (radioCommand(what) && !radioCommandAllowed(what)) return;
            cmdSeq++;
            attempt(what, cmd, 0, cmdSeq);
        });
    }

    /** "avvio RADIO", oppure play/salto con la radio mostrata (dalla radio a USB/Bluetooth non è un comando radio) */
    private boolean radioCommand(String what) {
        if (what.startsWith("avvio ")) return what.endsWith(sourceName(SRC_RADIO));
        return last.source == SRC_RADIO;
    }

    /** protezioni della radio, invariate: servizio fragile o (firmware vecchio) non ancora pronto */
    private boolean radioCommandAllowed(String what) {
        if (radio.fragile()) {
            Diag.put("media.comando", what + " · radio protetta: comando non inviato (usa l'app Radio)");
            return false;
        }
        return !radioBlocked(what);
    }

    private static String playWord(boolean playing) {
        return playing ? "in riproduzione" : "in pausa";
    }

    /** servizio appena acceso e non ancora pronto: l'errore passa da solo, si riprova */
    private static boolean notReady(Exception e) {
        String text = e.getMessage() + " " + e;
        return text.contains("binder non disponibile") || text.contains("NOT_INITIALIZED");
    }

    /** Tentativo numero n (da 0) del comando seq; un comando più nuovo ferma questo. */
    private void attempt(String what, Cmd cmd, int n, int seq) {
        int tryNo = n + 1;
        if (seq != cmdSeq) {
            Diag.put("media.attesa", what + ": lasciato al tentativo " + tryNo + ", è arrivato un comando nuovo");
            return;
        }
        State before = last;
        Exception failure = null;
        try {
            cmd.run();
        } catch (Exception e) {
            failure = e;
        }
        if (failure == null) {
            if (tryNo > 1) Diag.put("media.attesa", what + ": eseguito al tentativo " + tryNo);
            // fra 1,5 s nel log lo stato prima e dopo il comando
            String beforeText = sourceName(before.source) + " · prima " + playWord(before.playing) + " \"" + before.title + "\"";
            Handler h = bg;
            if (h != null) h.postDelayed(() -> {
                State after = last;
                Diag.put("media.comando", what + " · " + beforeText + " · dopo " + playWord(after.playing) + " \"" + after.title + "\"");
            }, 1500);
        } else {
            boolean wait = notReady(failure);
            if (wait && what.endsWith(sourceName(SRC_RADIO))) radioNotReady(failure);
            if (seq != cmdSeq) return;   // servizio radio appena riavviato: la radio si rimette al nuovo collegamento
            Handler h = bg;
            if (wait && n < RETRIES && h != null) {
                Diag.put("media.attesa", what + ": servizio non ancora pronto, nuovo tentativo " + (tryNo + 1));
                h.postDelayed(() -> attempt(what, cmd, n + 1, seq), RETRY_MS);
                return;
            }
            Diag.error("media." + what, failure.toString());
        }
        poll();
    }

    /** sorgente dell'auto: prima il fuoco audio, poi play (che risponde con un int) */
    private static void focusAndPlay(IBinder b, String desc, int focusCode, int playCode) throws RemoteException {
        Rpc.call(b, desc, focusCode, Rpc.NONE);
        Rpc.call(b, desc, playCode, Rpc.NONE, Parcel::readInt);
    }

    /** radio online: riprende l'ultima stazione; se non ce n'è nessuna l'auto continua con la sua sorgente */
    private void startWeb() {
        boolean nothing = web.current() == null && web.favorites().isEmpty();
        if (nothing) {
            Diag.put("webradio.avvio", "nessuna stazione da riprendere: si sceglie da «Scopri»");
            return;
        }
        pauseCarSources();
        web.resume();
    }

    private void openOnlineIfSilent() {
        if (chosen != SRC_ONLINE || last.playing) return;
        if (!hasOnlineTrack()) openOnlineApp("nessun brano dopo la scelta");
    }

    private void startSource(int src) throws RemoteException {
        if (src != SRC_WEB && web.isWanted()) web.stop("scelta la sorgente " + sourceName(src));
        if (src != SRC_RADIO && radioPlaying) radioPlaying = false;
        switch (src) {
            case SRC_WEB:
                startWeb();
                break;
            case SRC_USB:
                focusAndPlay(usb.binder(), USB, USB_FOCUS, USB_PLAY);
                break;
            case SRC_BT:
                focusAndPlay(bt.binder(), BT, BT_FOCUS, BT_PLAY);
                break;
            case SRC_ONLINE:
                focusAndPlay(online.binder(), ONL, ONL_FOCUS, ONL_PLAY);
                // 0.9: se dopo 3,5 s non suona niente (es. Amazon Music senza accesso fatto) si apre l'app
                Handler h = bg;
                if (h != null) h.postDelayed(this::openOnlineIfSilent, 3500);
                break;
            case SRC_RADIO:
                stopUsbForRadio();
                radioResume();
                // 1.0.1.10: controllo dopo 2,5 s. Se l'auto dice ancora USB, si riprova una volta; se ancora no, si apre
                // l'app Radio (che prende l'audio di sicuro) invece di lasciare l'utente senza suono
                if (bg != null) bg.postDelayed(() -> {
                    if (chosen != SRC_RADIO) return;
                    int now = audioSourceNow();
                    Diag.put("radio.passaggio", clock() + " sorgente audio dopo il passaggio: " + now);
                    if (now == 6) {
                        try {
                            stopUsbForRadio();
                            radioResume();
                        } catch (Exception e) {
                            Diag.error("radio.passaggio", e.toString());
                        }
                        bg.postDelayed(() -> {
                            if (chosen == SRC_RADIO && audioSourceNow() == 6) {
                                openRadioApp("la USB tiene ancora l'audio");
                                backFromRadioApp(System.currentTimeMillis());
                            }
                        }, 2500);
                    }
                }, 2500);
                break;
            default:
                // CarPlay / Android Auto: play al telefono; le altre sorgenti non hanno comandi
                if (src == SRC_CARPLAY || src == SRC_AAUTO) remotePlay(true);
                break;
        }
    }

    /**
     * 1.0.1.126: prima di accendere la radio online si mettono in pausa le sorgenti dell'auto che suonano (oltre al fuoco
     * audio, che le app dell'auto potrebbero non rispettare tutte). Thread di sfondo; ogni passo per conto suo.
     */
    private void pauseCarSources() {
        StringBuilder done = new StringBuilder();
        try {
            // 27/11 (chat D): qui niente setMuted (18). Nei log del 27/11 dopo ogni «pausa (18)» prima della radio online
            // l'audio di Android restava muto nell'auto (radio online, poi anche USB) finché non si tornava sulla radio
            // FM; Android intanto risultava attivo e non muto (audio.uscita). Si usa la pausa della sorgente
            // srcPauseRadio (28), e solo se l'auto è davvero sulla radio (sorgente 3).
            if ((radioPlaying || radioState == 1) && audioSourceNow() == 3) {
                markRadio("pausa sorgente (28)");
                Rpc.call(radio.binder(), RAD, RadioWire.SOURCE_PAUSE, Rpc.NONE);
                radioPlaying = false;
                radioHoldUntil = android.os.SystemClock.uptimeMillis() + 3000;
                done.append(" radio");
            }
        } catch (Exception e) { Diag.error("webradio.pausaRadio", e.toString()); }
        pauseIf(done, " USB", "webradio.pausaUsb", () -> {
            IBinder b = usb.binder();
            if (b == null || !Rpc.callBool(b, USB, USB_IS_PLAYING)) return false;
            Rpc.call(b, USB, USB_PLAY_OR_PAUSE, Rpc.NONE);
            return true;
        });
        pauseIf(done, " Bluetooth", "webradio.pausaBt", () -> {
            IBinder b = bt.binder();
            if (b == null || !Rpc.callBool(b, BT, BT_STATE)) return false;
            Rpc.call(b, BT, BT_PAUSE, Rpc.NONE, Parcel::readInt);
            return true;
        });
        pauseIf(done, " online", "webradio.pausaOnline", () -> {
            IBinder b = online.binder();
            if (b == null || Rpc.callInt(b, ONL, ONL_STATUS) != 1) return false;
            Rpc.call(b, ONL, ONL_PAUSE, Rpc.NONE, Parcel::readInt);
            return true;
        });
        pauseIf(done, " CarPlay/AA", "webradio.pausaRemota", () -> {
            if (!remoteIsPlaying()) return false;
            remotePlay(false);
            return true;
        });
        Diag.put("webradio.pausaAuto", done.length() > 0 ? "in pausa:" + done : "niente da fermare");
    }

    /** una pausa che dice se ha fermato qualcosa */
    private interface Pause {
        boolean run() throws Exception;
    }

    /** esegue una pausa per conto suo: se ferma qualcosa lo aggiunge a done, un errore va nel log e non blocca le altre */
    private static void pauseIf(StringBuilder done, String name, String logKey, Pause pause) {
        try {
            if (pause.run()) done.append(name);
        } catch (Exception e) {
            Diag.error(logKey, e.toString());
        }
    }

    // ---- sorgente all'accensione (chat D, 27/11/2026) ----------------------------------------
    // Per l'auto ogni app che suona come «musica» (la nostra radio online, SmartTube, YouTube, il suono di avvio di
    // MG4 Control in READY) è la sorgente 14, «musica online». Due casi nei log dal 19/11:
    // 1) l'auto si spegne su 14 e alla riaccensione riprende «musica online» (Amazon Music), che non suona niente;
    // 2) un suono breve (MG4 Control in READY, circa 7 s dopo l'avvio) porta l'auto su 14 e lì resta a suono finito.
    // Qui si ricorda l'ultima sorgente ascoltata davvero e, se l'auto resta su 14 senza che nessuna app suoni (subito
    // dopo l'avvio del launcher, o entro 20 s da un passaggio a 14), si rimette quella (che suonava o in pausa).

    private static final String PREF_LAST_SRC = "ultimaSorgente", PREF_LAST_PLAYING = "ultimaSorgenteSuonava";
    private static final long BOOT_WINDOW_MS = 120_000;   // dopo l'avvio del launcher
    private static final long SOUND_WINDOW_MS = 20_000;   // dopo un passaggio a 14: un suono breve, non un video
    private static final int QUIET_POLLS = 4;             // 14 senza audio per circa 4 s di fila
    private boolean episode = true;                       // il primo «episodio» è l'avvio del launcher
    private long episodeAt = android.os.SystemClock.uptimeMillis(), episodeWindow = BOOT_WINDOW_MS;
    private int episodeSrc = -1, episodeChosen, quietPolls, prevCarSource = -1, savedSrc = -1;
    private boolean episodePlaying, savedPlaying, episodeBoot = true;

    private android.content.SharedPreferences mediaPrefs() {
        // prima dello sblocco dell'utente le preferenze normali non si leggono (correzione definitiva della 1.0.1.144)
        android.os.UserManager um = (android.os.UserManager) ctx.getSystemService(Context.USER_SERVICE);
        if (um != null && !um.isUserUnlocked()) return null;
        return ctx.getSharedPreferences("mg4media", Context.MODE_PRIVATE);
    }

    /** Thread del media, da poll(): ricorda la sorgente ascoltata e la rimette se l'auto resta su «musica online». */
    private void startupSource(State s, int active, int carSource) {
        android.content.SharedPreferences p = mediaPrefs();
        if (p == null) return;
        if (savedSrc < 0) {
            savedSrc = p.getInt(PREF_LAST_SRC, 0);
            savedPlaying = p.getBoolean(PREF_LAST_PLAYING, false);
        }
        long now = android.os.SystemClock.uptimeMillis();
        if (episode && episodeSrc < 0) { episodeSrc = savedSrc; episodePlaying = savedPlaying; episodeChosen = chosen; }
        // passaggio da una sorgente vera a 14: si apre un episodio con la sorgente di prima
        if (carSource == 14 && realSource(prevCarSource) && !web.isWanted()) {
            episode = true;
            episodeBoot = false;
            episodeAt = now;
            episodeWindow = SOUND_WINDOW_MS;
            episodeSrc = savedSrc;
            episodePlaying = savedPlaying;
            episodeChosen = chosen;
            quietPolls = 0;
        }
        if (carSource >= 0) prevCarSource = carSource;
        boolean onlineTrack = carSource == 14 && hasOnlineTrack();
        if (episode) {
            if (now - episodeAt > episodeWindow || realSource(carSource) || web.isWanted() || onlineTrack || chosen != episodeChosen) {
                episode = false;   // l'auto è tornata da sola, oppure suona qualcosa, oppure ha scelto l'utente
            } else if (carSource == 14) {
                android.media.AudioManager am = (android.media.AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
                boolean sound = am != null && am.isMusicActive();   // un'app che suona ancora (video, suono non finito)
                quietPolls = sound ? 0 : quietPolls + 1;
                if (quietPolls >= QUIET_POLLS) {
                    episode = false;
                    restore(episodeSrc, episodePlaying, episodeBoot ? "all'avvio" : "dopo un suono");
                }
            }
            if (episode) return;   // finché si decide non si salva niente
        }
        // sorgente da ricordare
        int src = 0;
        boolean playing = false;
        if (web.isWanted()) { src = SRC_WEB; playing = true; }
        else if (chosen == SRC_WEB && s.source == SRC_WEB) { src = SRC_WEB; playing = false; }   // radio online in pausa
        else if ((active == SRC_RADIO || active == SRC_USB || active == SRC_BT) && s.source == active) { src = active; playing = s.playing; }
        else if (active == SRC_ONLINE && s.source == SRC_ONLINE && onlineTrack && s.playing) { src = SRC_ONLINE; playing = true; }
        if (src == 0 || (src == savedSrc && playing == savedPlaying)) return;   // si scrive solo quando cambia
        savedSrc = src;
        savedPlaying = playing;
        p.edit().putInt(PREF_LAST_SRC, src).putBoolean(PREF_LAST_PLAYING, playing).apply();
    }

    /** Sorgente vera dell'auto (non 14, non i valori di passaggio come 99 o 0 durante l'avvio). */
    private static boolean realSource(int carSource) {
        return carSource == 3 || carSource == 5 || carSource == 6 || carSource == 50 || carSource == 70;
    }

    private void restore(int src, boolean playing, String when) {
        String what = sourceName(src) + (playing ? " (suonava)" : " (in pausa)") + ", " + when;
        if (RemoteQuiet.active()) {
            Diag.put("media.ripristino", "auto su musica online, ultima " + what + ": non toccata (clima da remoto)");
            return;
        }
        if (src != SRC_RADIO && src != SRC_USB && src != SRC_BT && src != SRC_WEB) {
            Diag.put("media.ripristino", "auto su musica online, nessuna sorgente da rimettere (ultima: " + sourceName(src) + ")");
            return;
        }
        if (src == SRC_WEB && web.current() == null && web.favorites().isEmpty()) {
            Diag.put("media.ripristino", "auto su musica online, ultima radio online ma nessuna stazione salvata");
            return;
        }
        Diag.put("media.ripristino", clock() + " auto su musica online senza brano: rimessa " + what);
        if (playing) selectSource(src);
        else { chosen = src; refreshSoon(); }   // era in pausa: si mostra soltanto, senza far partire l'audio
    }

    /** Sorgente audio dell'auto adesso (6 = USB), -1 se non si sa. */
    private int audioSourceNow() {
        IBinder st = status.binder();
        if (st == null) return -1;
        try {
            return Rpc.callInt(st, ST, ST_GET_SOURCE);
        } catch (Exception e) {
            return -1;
        }
    }

    /**
     * 1.0.1.10: passando da USB a radio il lettore USB del servizio (avviato dal launcher con startPlayMusic) restava in
     * riproduzione con l'audio: la risintonizzazione della radio non glielo toglieva e la radio restava muta. Prima di
     * riprendere la radio si mette in pausa la USB, se sta suonando.
     */
    private void stopUsbForRadio() {
        IBinder b = usb.binder();
        if (b == null) return;
        try {
            if (Rpc.callBool(b, USB, USB_IS_PLAYING)) {
                Rpc.call(b, USB, USB_PLAY_OR_PAUSE, Rpc.NONE);
                Diag.put("radio.passaggio", clock() + " USB messa in pausa prima della radio");
            }
        } catch (Exception e) {
            Diag.error("radio.passaggio", "pausa USB: " + e);
        }
    }

    // ---- radio: pausa e ripresa come la home originale ---------------------------------------

    /** dopo un nostro comando lo stato in onda/pausa vale per 3 s, anche se il servizio non l'ha ancora aggiornato */
    private void holdRadioState(boolean playing) {
        radioPlaying = playing;
        radioHoldUntil = android.os.SystemClock.uptimeMillis() + 3000;
    }

    /** Pausa: setMuted(false, banda), lo stesso comando usato dal launcher MG. */
    private void radioPause() throws RemoteException {
        Station on = current;
        markRadio("pausa (18)");
        RadioWire.muteOff(radio.binder(), on == null ? BAND_FM : on.band);
        holdRadioState(false);
    }

    /** Ripresa: si risintonizza la stazione corrente (FM/AM per frequenza, DAB per servizio). */
    private void radioResume() throws RemoteException {
        IBinder b = radio.binder();
        Station on = current;
        boolean dab = on != null && on.band == BAND_DAB && on.sid != 0;
        boolean freq = !dab && on != null && on.khz > 0;
        if (dab) {
            markRadio("ripresa DAB (9)");
            RadioWire.tuneService(b, on);
        } else if (freq) {
            markRadio("ripresa FM/AM (8)");
            RadioWire.tuneFrequency(b, on);
        } else if (codes.play >= 0) {
            markRadio("play (" + codes.play + ")");
            Rpc.call(b, RAD, codes.play, Rpc.NONE, Parcel::readInt);
        } else {
            // servizio radio non verificato: niente codice di play, si apre l'app Radio
            openRadioApp("play · servizio radio non verificato");
            return;
        }
        holdRadioState(true);
    }

    // ---- preferiti radio -------------------------------------------------------------------

    /** chiave per i loghi e logo dalla cache */
    private void attachLogo(Station st) {
        st.key = RadioLogos.key(st.band, st.sid, st.khz, st.name);
        st.logo = logos.get(st.key, st.name);
    }

    /** Legge i preferiti FM e DAB dal servizio radio (al massimo ogni 30 s). */
    private void loadFavorites(IBinder b) {
        long t = android.os.SystemClock.uptimeMillis();
        boolean fresh = !favorites.isEmpty() && t - favoritesAt < 30_000;
        if (fresh) {
            for (Station st : favorites) refreshLogo(st);
            return;
        }
        favoritesAt = t;
        List<Station> all = new ArrayList<>();
        int[] bands = {BAND_FM, BAND_DAB};
        for (int band : bands) {
            markRadio("preferiti (7)");
            try {
                List<Station> got = RadioWire.stationsOf(b, RadioWire.GET_FAVORITES, band);
                if (got != null) all.addAll(got);
            } catch (Exception e) {
                Diag.error("radio.preferiti", e.toString());
            }
        }
        for (Station st : all) attachLogo(st);
        favorites = all;
        Diag.put("radio.preferiti", all.size() + " stazioni");
    }

    /**
     * Stazioni trovate dalla radio sulla banda attuale (getRadioList), al massimo ogni 30 s o al cambio di banda.
     * FM in ordine di frequenza, DAB in ordine alfabetico; doppioni tolti.
     */
    private void loadStations(IBinder b, int band) {
        long t = android.os.SystemClock.uptimeMillis();
        if (stationsBand == band && t - stationsAt < 30_000) {
            for (Station st : stations) refreshLogo(st);
            return;
        }
        stationsAt = t;
        stationsBand = band;
        // senza codice verificato per l'elenco non si legge niente e resta l'elenco di prima
        if (codes.list < 0) return;
        java.util.LinkedHashMap<String, Station> byKey = new java.util.LinkedHashMap<>();
        try {
            markRadio("elenco stazioni (" + codes.list + ")");
            List<Station> got = RadioWire.stationsOf(b, codes.list, band);
            for (Station st : got != null ? got : new ArrayList<Station>()) {
                if (!RadioWire.tunable(st, band)) continue;
                st.key = RadioLogos.key(st.band, st.sid, st.khz, st.name);
                if (byKey.containsKey(st.key)) continue;
                st.logo = logos.get(st.key, st.name);
                byKey.put(st.key, st);
            }
        } catch (Exception e) {
            Diag.error("radio.elenco", e.toString());
        }
        List<Station> list = new ArrayList<>(byKey.values());
        boolean dab = band == BAND_DAB;
        java.util.Comparator<Station> order = dab
                ? (x, y) -> x.label().compareToIgnoreCase(y.label())
                : (x, y) -> Integer.compare(x.khz, y.khz);
        java.util.Collections.sort(list, order);
        stations = list;
        Diag.put("radio.elenco", (dab ? "DAB " : "FM ") + list.size() + " stazioni");
    }

    /** Ultima stazione della banda secondo il servizio (getLastRadioInfo), o null se non c'è o non risponde. */
    private Station lastStationOn(IBinder b, int band, String logKey) {
        if (codes.lastInfo < 0) return null;
        try {
            return RadioWire.lastOn(b, codes.lastInfo, band);
        } catch (Exception e) {
            if (logKey != null) Diag.error(logKey, e.toString());
            return null;
        }
    }

    /** La prima stazione di un elenco che si può sintonizzare su quella banda, o null. */
    private static Station firstTunable(List<Station> list, int band) {
        if (list != null) {
            for (Station st : list) if (RadioWire.tunable(st, band)) return st;
        }
        return null;
    }

    /**
     * Cambia banda (FM / DAB) come l'app Radio: riprende l'ultima stazione ascoltata su quella banda
     * (getLastRadioInfo), altrimenti il primo preferito o la prima stazione trovata.
     */
    public void switchBand(int band) {
        chosen = SRC_RADIO;
        post(() -> {
            if (!radioBlocked("cambio banda")) {
                try {
                    changeBand(band);
                } catch (Exception e) {
                    Diag.error("radio.banda", e.toString());
                    radioNotReady(e);
                }
                poll();
            }
        });
    }

    private void changeBand(int band) throws RemoteException {
        IBinder b = radio.binder();
        if (b == null) throw new RemoteException("servizio radio non collegato");
        Station pick = lastStationOn(b, band, "radio.banda.ultima");
        if (!RadioWire.tunable(pick, band)) {
            // un preferito della banda (anche senza servizio o frequenza), poi la prima stazione dell'elenco
            pick = null;
            for (Station f : favorites) {
                if (f.band == band) { pick = f; break; }
            }
        }
        if (pick == null && codes.list >= 0) {
            try {
                pick = firstTunable(RadioWire.stationsOf(b, codes.list, band), band);
            } catch (Exception e) {
                Diag.error("radio.banda.elenco", e.toString());
            }
        }
        Diag.put("radio.banda.scelta", band + (pick != null ? " → " + pick.label() : " (nessuna stazione)"));
        if (pick == null && band == BAND_FM) {
            // banda FM vuota: si parte dall'inizio della banda
            pick = new Station();
            pick.band = BAND_FM;
            pick.khz = 87_500;
        }
        if (pick != null) tuneNow(b, pick);
    }

    /** Sintonizza la stazione (DAB per servizio, FM/AM per frequenza) e la segna in onda. */
    private void tuneNow(IBinder b, Station st) throws RemoteException {
        boolean dab = st.band == BAND_DAB;
        markRadio(dab ? "sintonia DAB (9)" : "sintonia FM/AM (8)");
        if (dab) RadioWire.tuneService(b, st);
        else RadioWire.tuneFrequency(b, st);
        holdRadioState(true);
    }

    /**
     * Chat D: salva (add) o toglie dai preferiti la stazione FM/DAB in ascolto, come fa la radio di serie. Il comando va
     * al servizio radio (vedi {@link RadioFavorites}); dopo si rilegge subito l'elenco dei preferiti. done(true/false)
     * parte sul thread principale: true se il numero dei preferiti è cambiato come previsto.
     */
    public void setFavorite(boolean add, java.util.function.Consumer<Boolean> done) {
        post(() -> {
            boolean ok = false;
            try {
                if (radioBlocked(add ? "salva preferito" : "togli preferito")) {
                    main.post(() -> done.accept(false));
                    return;
                }
                IBinder b = radio.binder();
                if (b == null) throw new RemoteException("servizio radio non collegato");
                markRadio(add ? "salva preferito (3)" : "togli preferito (4/5)");
                ok = RadioFavorites.set(b, RAD, add);
            } catch (Exception e) {
                Diag.error("radio.preferiti.comando", e.toString());
            }
            favoritesAt = 0;   // l'elenco si rilegge subito
            poll();
            final boolean r = ok;
            main.post(() -> done.accept(r));
        });
    }

    /** Sintonizza una stazione dei preferiti e passa alla radio. */
    public void tune(Station st) {
        if (demo != null) { demo.tune(st); return; }
        chosen = SRC_RADIO;
        post(() -> tuneChosen(st));
    }

    /** Sintonia manuale FM dalla barra della schermata Media (frequenza in kHz). */
    public void tuneFreq(int khz) {
        Station st = new Station();
        st.band = BAND_FM;
        st.khz = khz;
        tune(st);
    }

    /** sintonia chiesta dalla schermata (preferito o elenco), sul thread del media */
    private void tuneChosen(Station st) {
        if (radioBlocked("sintonia stazione")) return;
        IBinder b = radio.binder();
        try {
            tuneNow(b, st);
        } catch (Exception e) {
            Diag.error("radio.sintonia", e.toString());
            radioNotReady(e);
        }
        poll();
    }

    /** logo attuale della stazione (anche se ne aveva già uno: può essere stato corretto) */
    private void refreshLogo(Station st) {
        Bitmap nb = logos.get(st.key, st.name);
        if (nb != null) st.logo = nb;
    }

    // ---- logo DAB: al cambio stazione la radio manda ancora per qualche istante il logo della stazione precedente
    // (e lo ripete se la nuova non ne ha uno). Si accetta solo con la stessa stazione da almeno 3 s e se il logo
    // non è identico all'ultimo salvato per un'altra stazione.
    private String dabKeyNow;
    private long dabKeySince;
    private String dabLastKey;
    private long dabLastSig;

    private boolean acceptDabLogo(String key, Bitmap logo) {
        long now = android.os.SystemClock.uptimeMillis();
        if (key == null) return false;
        if (!key.equals(dabKeyNow)) {
            dabKeyNow = key;
            dabKeySince = now;
            return false;
        }
        if (now - dabKeySince < 3000) return false;
        long sig = RadioLogos.signature(logo);
        if (dabLastKey != null && !dabLastKey.equals(key) && sig == dabLastSig) {
            Diag.put("radio.logoScartato", "logo di «" + dabLastKey + "» ripetuto su «" + key + "»: non salvato");
            return false;
        }
        dabLastKey = key;
        dabLastSig = sig;
        return true;
    }

    private void refreshLogosSoon() {
        post(() -> {
            for (Station st : favorites) refreshLogo(st);
            for (Station st : stations) refreshLogo(st);
            poll();
        });
    }

    /** il lettore del launcher, se è avviato (per {@link VideoAudio}) */
    public static MediaClient current() {
        return instance;
    }

    /**
     * App video appena aperta ({@link VideoAudio}, chat A 20/11): pausa di tutto quello che suona (radio, USB,
     * Bluetooth, musica online, CarPlay/Android Auto e radio web), letto dai servizi e non dall'ultimo stato
     * del launcher. Il telefono non si tocca.
     */
    public void pauseForVideo(String app) {
        if (demo != null) return;
        post(() -> {
            boolean webOn = web.isPlaying() || web.isWanted();
            if (webOn) web.stop("app video aperta");
            pauseCarSources();
            Diag.put("media.pausaVideo", app + (webOn ? ": radio web ferma, " : ": ") + "fonti dell'auto in pausa");
        });
    }

    /** Clima da remoto ({@link RemoteQuiet}): pausa della sorgente che sta suonando; true se era in riproduzione. */
    public boolean pauseIfPlaying() {
        State s = last;
        if (s == null || !s.playing) return false;
        playPause();
        return true;
    }

    /** Ripresa dopo il clima da remoto, solo se la sorgente è ancora in pausa. */
    public void resumeIfPaused() {
        State s = last;
        if (s != null && !s.playing) playPause();
    }

    /** Play/pausa della sorgente mostrata (tasto della scheda o del joystick). */
    public void playPause() {
        if (demo != null) {
            demo.media("playpause", 0);
            return;
        }
        command("play", () -> {
            State s = last;
            if (s.source == SRC_RADIO) {
                if (s.playing) radioPause();
                else radioResume();
                return;
            }
            toggleOther(s);
        });
    }

    /** play/pausa delle sorgenti diverse dalla radio */
    private void toggleOther(State s) throws RemoteException {
        boolean pause = s.playing;
        int src = s.source;
        if (src == SRC_WEB) {
            if (!web.isWanted()) pauseCarSources();
            web.toggle();
        } else if (src == SRC_USB) {
            // il lettore USB ha un tasto solo che commuta
            Rpc.call(usb.binder(), USB, USB_PLAY_OR_PAUSE, Rpc.NONE);
        } else if (src == SRC_BT) {
            Rpc.call(bt.binder(), BT, pause ? BT_PAUSE : BT_PLAY, Rpc.NONE, Parcel::readInt);
        } else if (src == SRC_ONLINE) {
            Rpc.call(online.binder(), ONL, pause ? ONL_PAUSE : ONL_PLAY, Rpc.NONE, Parcel::readInt);
        } else if (src == SRC_CARPLAY || src == SRC_AAUTO) {
            remotePlay(!pause);
        }
    }

    /** Brano (o stazione) seguente o precedente della sorgente mostrata. */
    public void skip(boolean forward) {
        if (demo != null) {
            demo.media(forward ? "next" : "prev", 0);
            return;
        }
        command(forward ? "salto avanti" : "salto indietro", () -> {
            State s = last;
            if (s.source == SRC_RADIO) {
                int band = s.radioBand > 0 ? s.radioBand : BAND_FM;
                markRadio(forward ? "avanti (13)" : "indietro (14)");
                Rpc.call(radio.binder(), RAD, forward ? RadioWire.STEP_NEXT : RadioWire.STEP_PREV, p -> p.writeInt(band), Parcel::readInt);
                return;
            }
            skipOther(s.source, forward);
        });
    }

    /** salto delle sorgenti diverse dalla radio */
    private void skipOther(int src, boolean forward) throws RemoteException {
        if (src == SRC_WEB) {
            if (!web.isWanted()) pauseCarSources();
            web.skip(forward);
        } else if (src == SRC_USB) {
            // prima dall'elenco del lettore con cartelle; se non c'è, il salto del servizio
            IBinder b = usb.binder();
            if (usbStep(b, forward)) return;
            Rpc.call(usb.binder(), USB, forward ? USB_NEXT : USB_PREV, Rpc.NONE);
        } else if (src == SRC_BT) {
            Rpc.call(bt.binder(), BT, forward ? BT_NEXT : BT_PREV, Rpc.NONE, Parcel::readInt);
        } else if (src == SRC_ONLINE) {
            Rpc.call(online.binder(), ONL, forward ? ONL_NEXT : ONL_PREV, Rpc.NONE, Parcel::readInt);
        } else if (src == SRC_CARPLAY || src == SRC_AAUTO) {
            // tasti RemoteUI: avanti 7/11, indietro 8/12
            if (forward) remoteKey(7, 11, "avanti");
            else remoteKey(8, 12, "indietro");
        }
    }

    /** True se la sessione CarPlay/Android Auto dice di essere in riproduzione. */
    private boolean remoteIsPlaying() {
        MediaController mc = controller;
        PlaybackState state;
        try {
            state = mc == null ? null : mc.getPlaybackState();
        } catch (Exception e) {
            // sessione chiusa nel frattempo: ferma
            return false;
        }
        boolean carSays = state != null && state.getState() == PlaybackState.STATE_PLAYING;
        try {
            MediaMetadata md = mc == null ? null : mc.getMetadata();
            String title = md == null ? "" : nz(md.getString(MediaMetadata.METADATA_KEY_TITLE));
            int box = BoxMedia.playingFor(title);   // se il ponte del box c'è e il brano è lo stesso, vale il box
            return box >= 0 ? box == 1 : carSays;
        } catch (Exception e) {
            Diag.error("carplay.statoBox", e.toString());
            return carSays;
        }
    }

    /** Play/pausa di CarPlay/AA: il tasto è uno solo (commuta), quindi si preme solo se serve. */
    private void remotePlay(boolean play) throws RemoteException {
        String what = play ? "play" : "pausa";
        boolean already = controller != null && remoteIsPlaying() == play;
        if (!already) {
            remoteKey(20, 21, what);
            return;
        }
        Diag.put("carplay.tasto", what + ": già in quello stato, nessun tasto");
    }

    /**
     * Tasti multimediali di CarPlay/Android Auto come il launcher MG: sendMediaPlayControlKey del servizio RemoteUI,
     * premuto e poi rilasciato (play/pausa 20/21, avanti 7/11, indietro 8/12). Alcuni adattatori senza fili ignorano
     * il controller di Android: lo si usa solo se il servizio RemoteUI manca.
     */
    private void remoteKey(int down, int up, String what) throws RemoteException {
        IBinder r = rui.binder();
        MediaController mc = controller;
        if (r != null || mc == null) {
            int downResult = Rpc.call(r, RUI, RUI_MEDIA_KEY, p -> p.writeInt(down), Parcel::readInt);
            int upResult = Rpc.call(r, RUI, RUI_MEDIA_KEY, p -> p.writeInt(up), Parcel::readInt);
            Diag.put("carplay.tasto", what + " · sendMediaPlayControlKey " + down + "/" + up + " → " + downResult + "/" + upResult);
            return;
        }
        MediaController.TransportControls controls = mc.getTransportControls();
        switch (down) {
            case 7:
                controls.skipToNext();
                break;
            case 8:
                controls.skipToPrevious();
                break;
            default:
                if (remoteIsPlaying()) controls.pause();
                else controls.play();
                break;
        }
        Diag.put("carplay.tasto", what + " · controller Android (servizio RemoteUI assente)");
    }

    /**
     * Apre CarPlay o Android Auto a schermo intero.
     * Chat T 29/11 (l'utente): senza telefono collegato (tipo 0) prima si apriva CarPlay, che restava una schermata
     * vuota. Ora: CarPlay o Android Auto solo se è quello il telefono collegato; senza telefono la pagina iniziale
     * dell'app di Android Auto (con MG4Link è la sua schermata di collegamento), se ne ha una; altrimenti niente.
     */
    public boolean openProjection() {
        Intent open = projectionIntent(last.deviceType);
        boolean opened = false;
        if (open != null) {
            try {
                ctx.startActivity(open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                opened = true;
            } catch (Exception e) {
                Diag.error("carplay.apri", e.toString());
            }
        }
        return opened;
    }

    private static final String AA_PKG = "com.allgo.app.androidauto", CARPLAY_PKG = "com.allgo.carplay.service";

    /** attività da aprire per il telefono collegato; null se non c'è niente da aprire */
    private Intent projectionIntent(int deviceType) {
        if (deviceType == DEV_AAUTO || deviceType == DEV_CARPLAY) {
            ComponentName screen = deviceType == DEV_AAUTO
                    ? new ComponentName(AA_PKG, AA_PKG + ".ProjectionActivity")
                    : new ComponentName(CARPLAY_PKG, CARPLAY_PKG + ".CarPlayActivity");
            return new Intent(Intent.ACTION_MAIN).setComponent(screen);
        }
        Intent home = ctx.getPackageManager().getLaunchIntentForPackage(AA_PKG);
        Diag.putQuiet("proiezione.apri", home != null
                ? "nessun telefono collegato: pagina iniziale di " + home.getComponent().flattenToShortString()
                : "nessun telefono collegato: niente da aprire");
        return home;
    }

    /** Apre l'app di navigazione di CarPlay/AA (launchApp con 2 = navigazione e il tipo di telefono). */
    public void openRemoteNavigation() {
        final int deviceType = last.deviceType;
        post(() -> {
            try {
                Rpc.call(rui.binder(), RUI, RUI_LAUNCH_APP, out -> {
                    out.writeInt(2);
                    out.writeInt(deviceType);
                }, Parcel::readInt);
            } catch (Exception e) {
                Diag.error("carplay.navigazione", e.toString());
            }
        });
    }

    // ------------------------------------------------------------------------------------------
    // Callback dal servizio media (avanzamento brano)
    // ------------------------------------------------------------------------------------------

    /**
     * Ascoltatore che il servizio musica chiama (oneway) sul lettore USB. Chiamate usate: 2 onPrepared(durata),
     * brano nuovo caricato; 6 onTaskRuntime(durata, posizione, …), avanzamento. Le altre si accettano e basta.
     */
    private final Binder usbListener = new EventBinder(USB_EVT) {
        @Override
        void onEvent(int code, Parcel in) {
            if (code == 2) {
                usbDur = in.readLong();
                usbPos = 0;
                usbPreparedAt = android.os.SystemClock.uptimeMillis();
            } else if (code == 6) {
                long total = in.readLong();
                long position = in.readLong();
                usbDur = total;
                usbPos = position;
            }
        }
    };

    /** Ascoltatore della musica Bluetooth: 2 onPlayProgressChanged(posizione, …). */
    private final Binder btListener = new EventBinder(BT_CB) {
        @Override
        void onEvent(int code, Parcel in) {
            if (code != 2) return;
            btPos = in.readLong();
        }
    };

    /** Binder che risponde come l'interfaccia di callback indicata e passa ogni chiamata a onEvent. */
    private abstract static class EventBinder extends Binder {
        private final String descriptor;

        EventBinder(String descriptor) {
            this.descriptor = descriptor;
        }

        abstract void onEvent(int code, Parcel in);

        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
            if (code == INTERFACE_TRANSACTION) {
                reply.writeString(descriptor);
                return true;
            }
            try {
                data.enforceInterface(descriptor);
                onEvent(code, data);
            } catch (Exception unexpected) {
                // pacchetto diverso da quello previsto (altra versione del servizio): si ignora, come una chiamata non usata
            }
            if (reply != null) reply.writeNoException();
            return true;
        }
    }

    /** si iscrive agli eventi del lettore USB (chiamata 40 addListener) */
    private void registerUsbListener() {
        registerListener(usb, USB, USB_ADD_LISTENER, usbListener, "media.usb.listener");
    }

    /** si iscrive agli eventi della musica Bluetooth (chiamata 13 register) */
    private void registerBtListener() {
        registerListener(bt, BT, BT_REGISTER, btListener, "media.bt.listener");
    }

    private static void registerListener(ServiceLink link, String desc, int code, Binder listener, String logKey) {
        try {
            Rpc.call(link.binder(), desc, code, out -> out.writeStrongBinder(listener));
        } catch (Exception e) {
            Diag.error(logKey, e.toString());
        }
    }

    // ------------------------------------------------------------------------------------------
    // CarPlay / Android Auto: titolo e stato dalla sessione media di RemoteUIMediaBrowserService
    // ------------------------------------------------------------------------------------------

    private static final ComponentName REMOTE_BROWSER = new ComponentName("com.allgo.remoteui.mediabrowserservice",
            "com.allgo.remoteui.mediabrowserservice.RemoteUIMediaBrowserService");

    /** nuovo collegamento al browser fra delayMs, solo se le letture sono attive */
    private void reconnectBrowserLater(long delayMs) {
        if (!running) return;
        main.postDelayed(this::connectBrowser, delayMs);
    }

    private final MediaBrowser.ConnectionCallback browserCallback = new MediaBrowser.ConnectionCallback() {
        @Override
        public void onConnected() {
            MediaBrowser b = browser;
            String result = "collegato";
            try {
                MediaController mc = new MediaController(ctx, b.getSessionToken());
                controller = mc;
                mc.registerCallback(sessionCallback, main);
            } catch (Exception e) {
                result = null;
                Diag.error("carplay.media", e.toString());
            }
            if (result != null) Diag.put("carplay.media", result);
        }

        @Override
        public void onConnectionSuspended() {
            Diag.put("carplay.media", "sospeso");
            controller = null;
        }

        @Override
        public void onConnectionFailed() {
            Diag.put("carplay.media", "non disponibile");
            dropBrowser();
            reconnectBrowserLater(15_000);
        }
    };

    /** Si collega (dal thread principale) al browser media della proiezione, se non è già collegato. */
    private void connectBrowser() {
        main.post(this::openBrowser);
    }

    private void openBrowser() {
        if (browser == null) {
            browser = new MediaBrowser(ctx, REMOTE_BROWSER, browserCallback, null);
            try {
                browser.connect();
            } catch (RuntimeException e) {
                // servizio della proiezione assente su questa radio: si riprova al prossimo avvio
                Diag.error("carplay.media", e.toString());
            }
        }
    }

    private final MediaController.Callback sessionCallback = new MediaController.Callback() {
        // indicazioni di navigazione del telefono: arrivano negli extra della sessione o come evento
        @Override
        public void onExtrasChanged(Bundle extras) {
            if (extras == null || !extras.containsKey("IS_TBT_ACTIVE")) return;
            tbt = extras;
        }

        @Override
        public void onSessionEvent(String event, Bundle extras) {
            if (extras == null || !"ACTION_CARPLAY_NAVI_METADATA".equals(event)) return;
            tbt = extras;
            Diag.put("carplay.navigazione", extras.toString());
        }

        @Override
        public void onSessionDestroyed() {
            dropBrowser();
            reconnectBrowserLater(5_000);
        }
    };

    /** Chiude davvero controller e browser (prima si azzeravano solo i campi: un collegamento in più a ogni sessione). */
    private void dropBrowser() {
        MediaController mc = controller;
        MediaBrowser b = browser;
        controller = null;
        browser = null;
        if (mc != null) {
            try {
                mc.unregisterCallback(sessionCallback);
            } catch (Exception e) {
                // sessione già chiusa dal telefono: niente da togliere
            }
        }
        if (b != null) {
            try {
                b.disconnect();
            } catch (Exception e) {
                // browser già scollegato
            }
        }
    }
}

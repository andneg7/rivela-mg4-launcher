package com.mg4.launcher.svc;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.UUID;

/**
 * Chat T 30/11/2026: notifiche dei messaggi dal telefono. Prima solo log; dal 30/11 sera i numeri vanno anche alle
 * icone accanto all'orologio della home ({@link #counts()}, {@link #setListener}).
 * Il client MAP di Android nella radio non c'è e MG4Link non passa le notifiche di Android Auto: si prova un canale
 * Bluetooth nostro (RFCOMM) verso l'app di prova del telefono «Rivela Sonda Notifiche» ({@code sonda-notifiche/}),
 * che manda quale app ha messaggi e quanti. Dalla v6 dell'app (l'utente 01/12: «Mittente e testo») seguono le righe
 * {@code RIVELA-TXT 1 app=<app> t=<ms> from=<base64> body=<base64>} con gli ultimi messaggi di ogni app, letti in home
 * toccando l'icona ({@link #messages}). Mittenti e testi restano solo in memoria: mai nei log.
 *
 * <p>Riga attesa: {@code RIVELA-MSG 1 seq=N t=<ms> whatsapp=N telegram=N sms=N [txt=N]}; si risponde {@code OK N}
 * (con {@code txt=N} dopo aver letto le N righe di testo, così il telefono non chiude prima).
 * Nel log: {@code notifiche.bt} (Bluetooth e telefoni collegati all'avvio), {@code notifiche.ascolto},
 * {@code notifiche.ricevuto} (prime {@link #MAX_LOGGED} righe), {@code notifiche.conteggio}.
 * Tutto su un thread suo, fermato in {@link #stop()} (chiude il socket in ascolto e quello del telefono).
 */
public final class MsgProbe {
    /** stesso UUID dell'app del telefono (SondaNotifiche.SERVICE_UUID) */
    static final UUID SERVICE_UUID = UUID.fromString("7a3f0c52-1d6e-4b8a-9f40-524956454c41");
    private static final String SERVICE_NAME = "RivelaNotifiche";
    private static final String MAGIC = "RIVELA-MSG";
    private static final long RETRY_MS = 30_000;
    private static final int MAX_LOGGED = 40;
    /** una riga di testo arriva al massimo a ~2000 caratteri (300 caratteri di testo in base64) */
    private static final int MAX_LINE = 4096;
    private static final String MAGIC_TXT = "RIVELA-TXT";
    /** come nell'app del telefono: al massimo 3 messaggi per app */
    private static final int TEXTS_PER_APP = 3;
    private static final String[] APPS = {"whatsapp", "telegram", "sms"};

    /** un messaggio da leggere in home: mittente («Gruppo · Persona» nei gruppi), testo, ora del telefono */
    public static final class Msg {
        public final String from, body;
        public final long time;
        /** identificativo della notifica sul telefono (app v8, 8 cifre esadecimali); null dalle app più vecchie */
        final String id;
        /** vocale di WhatsApp (app v11): identificativo dell'audio, null per i messaggi di testo; vedi {@link #voice} */
        public final String voc;

        Msg(String from, String body, long time, String id, String voc) {
            this.voc = voc;
            this.from = from;
            this.body = body;
            this.time = time;
            this.id = id;
        }
    }

    /**
     * Vocali di WhatsApp (l'utente 22/12: «proviamo»), app del telefono v11. La riga del messaggio porta {@code voc=<id>};
     * nella risposta «OK N voc=id1,id2» l'auto chiede quelli che non ha e il telefono li manda subito sullo stesso
     * collegamento: {@code RIVELA-VOC 1 id=… len=N}, poi N byte (Ogg/Opus), risposta «VOC OK». Restano solo in memoria e
     * solo finché il messaggio è in elenco; nel log solo dimensione e tempo ({@code vocali.*}).
     */
    private static final java.util.Map<String, byte[]> voices = new java.util.HashMap<>();
    private static final String MAGIC_VOC = "RIVELA-VOC";
    /** ~10 minuti di vocale; deve restare uguale a VoiceNotes.MAX_BYTES nell'app del telefono */
    private static final int MAX_VOICE = 1_500_000;

    /** l'audio di un vocale, null se non è un vocale o non è ancora arrivato */
    public static byte[] voice(Msg m) {
        if (m == null || m.voc == null) return null;
        synchronized (voices) {
            return voices.get(m.voc);
        }
    }

    /** vocali in elenco (senza quelli cancellati) di cui manca l'audio; butta via gli audio che non servono più */
    private static java.util.List<String> missingVoices() {
        java.util.Set<String> shown = new java.util.LinkedHashSet<>();
        for (Msg[] list : texts) for (Msg m : visible(list)) if (m.voc != null) shown.add(m.voc);
        synchronized (voices) {
            voices.keySet().retainAll(shown);
            shown.removeAll(voices.keySet());
        }
        return new java.util.ArrayList<>(shown);
    }

    /** legge gli N byte di un vocale; false se la riga non è valida (il collegamento va chiuso) */
    private static boolean readVoice(String line, InputStream in) throws IOException {
        String id = null;
        int len = 0;
        for (String p : line.split(" ")) {
            if (p.matches("id=[0-9a-f]{8}")) id = p.substring(3);
            else if (p.matches("len=[0-9]{1,8}")) len = Integer.parseInt(p.substring(4));
        }
        if (id == null || len <= 0 || len > MAX_VOICE) {
            Diag.error("vocali.ricevuto", "riga non valida, " + len + " byte");
            return false;
        }
        long t0 = android.os.SystemClock.elapsedRealtime();
        byte[] b = new byte[len];
        int read = 0;
        while (read < len) {
            int n = in.read(b, read, len - read);
            if (n < 0) throw new IOException("vocale interrotto a " + read + " di " + len + " byte");
            read += n;
        }
        synchronized (voices) {
            voices.put(id, b);
        }
        missingVoices();   // se intanto il messaggio è stato cancellato, l'audio non si tiene
        Diag.put("vocali.ricevuto", (len + 1023) / 1024 + " KB in " + (android.os.SystemClock.elapsedRealtime() - t0) + " ms");
        return true;
    }

    /** ultimi messaggi per WhatsApp, Telegram, SMS (i più recenti per primi); solo in memoria */
    private static volatile Msg[][] texts = {new Msg[0], new Msg[0], new Msg[0]};

    /** senza notizie dal telefono per più di così (telefono spento o lontano) le icone si tolgono: l'app ripete i numeri ogni 5 min */
    private static final long STALE_MS = 12 * 60_000;

    /** ultimi numeri ricevuti: WhatsApp, Telegram, SMS (l'utente 30/11: icone accanto all'orologio in home) */
    private static volatile int whatsapp, telegram, sms;
    private static volatile long updatedAt;
    private static volatile Runnable listener;
    /** seconda notifica: pagina «Messaggi» sul quadro (ui/ClusterPageMsg), indipendente dalla home */
    private static volatile Runnable pageListener;
    private static final android.os.Handler MAIN = new android.os.Handler(android.os.Looper.getMainLooper());

    private static Thread thread;
    private static volatile boolean running;
    private static volatile BluetoothServerSocket server;
    private static volatile BluetoothSocket client;

    private MsgProbe() { }

    /**
     * {WhatsApp, Telegram, SMS}; tutti 0 se i numeri sono vecchi di più di {@link #STALE_MS}. Un'app i cui messaggi
     * sono stati tutti cancellati con lo swipe ({@link #dismiss}) vale 0 finché non arriva un messaggio nuovo.
     */
    public static int[] counts() {
        if (updatedAt == 0 || android.os.SystemClock.elapsedRealtime() - updatedAt > STALE_MS) return new int[3];
        int[] n = {whatsapp, telegram, sms};
        Msg[][] all = texts;
        for (int i = 0; i < n.length; i++) {
            if (all[i].length > 0 && visible(all[i]).length == 0) n[i] = 0;
        }
        return n;
    }

    /**
     * Messaggi cancellati in home con uno swipe (l'utente 01/12: «se faccio swipe sopra le notifiche, cancellale»): solo
     * nell'auto e solo in memoria; sul telefono la notifica resta. Il telefono ripete gli stessi messaggi a ogni
     * conteggio, quindi si ricordano (ora, mittente, testo) e si nascondono; al massimo {@link #MAX_DISMISSED}.
     */
    private static final java.util.LinkedHashSet<String> dismissed = new java.util.LinkedHashSet<>();
    private static final int MAX_DISMISSED = 40;
    private static int dismissedCount;

    private static String key(Msg m) {
        return m.time + "|" + m.from + "|" + m.body;
    }

    /** dal thread principale: nasconde un messaggio da riquadro, quadro e icona; avvisa home e quadro */
    public static void dismiss(Msg m) {
        if (m == null) return;
        synchronized (dismissed) {
            dismissed.add(key(m));
            java.util.Iterator<String> it = dismissed.iterator();
            while (dismissed.size() > MAX_DISMISSED && it.hasNext()) {   // i più vecchi per primi
                it.next();
                it.remove();
            }
        }
        Diag.putQuiet("notifiche.cancellati", ++dismissedCount);   // nel log solo quanti, mai mittente né testo
        notifyListeners();
    }

    /**
     * Chiusura sul telefono (l'utente 06/12: tasto centrale sul quadro). Il telefono apre lui il collegamento e l'auto
     * non può chiamarlo: gli identificativi aspettano qui e vanno nella prossima risposta «OK N del=id1,id2» (app v8;
     * dall'app v8 il telefono ripete ogni minuto). Solo identificativi, mai mittente né testo.
     */
    private static final java.util.LinkedHashSet<String> phoneDel = new java.util.LinkedHashSet<>();
    private static final int MAX_PHONE_DEL = 12;
    private static int phoneDelCount;

    /** dal thread principale: oltre a {@link #dismiss}, chiede al telefono di chiudere la notifica di quel messaggio */
    public static void dismissOnPhone(Msg m) {
        if (m == null) return;
        if (m.id == null) {
            Diag.put("notifiche.telefono", "app del telefono senza identificativi (serve la v8): notifica non chiusa");
            return;
        }
        synchronized (phoneDel) {
            phoneDel.add(m.id);
            while (phoneDel.size() > MAX_PHONE_DEL) {
                java.util.Iterator<String> it = phoneDel.iterator();
                it.next();
                it.remove();
            }
        }
        Diag.put("notifiche.telefono", "chiusura chiesta, parte alla prossima risposta al telefono (" + phoneDel.size() + " in attesa)");
    }

    private static java.util.List<String> pendingPhoneDel() {
        synchronized (phoneDel) {
            return new java.util.ArrayList<>(phoneDel);
        }
    }

    private static void phoneDelSent(java.util.List<String> sent) {
        synchronized (phoneDel) {
            phoneDel.removeAll(sent);
        }
        phoneDelCount += sent.size();
        Diag.put("notifiche.telefono", "chiusure mandate al telefono: " + sent.size() + " (in tutto " + phoneDelCount + ")");
    }

    /** i messaggi non cancellati con lo swipe */
    private static Msg[] visible(Msg[] all) {
        java.util.List<Msg> out = new java.util.ArrayList<>(all.length);
        synchronized (dismissed) {
            for (Msg m : all) if (!dismissed.contains(key(m))) out.add(m);
        }
        return out.toArray(new Msg[0]);
    }

    /**
     * Ultimi messaggi di un'app (0 WhatsApp, 1 Telegram, 2 SMS), i più recenti per primi. Vuoto se i numeri sono vecchi
     * (come {@link #counts()}) o se l'app del telefono è più vecchia della v6 e non manda i testi.
     */
    public static Msg[] messages(int app) {
        if (app < 0 || app > 2 || updatedAt == 0
                || android.os.SystemClock.elapsedRealtime() - updatedAt > STALE_MS) return new Msg[0];
        return visible(texts[app]);   // senza quelli cancellati con lo swipe
    }

    /**
     * Ora (del telefono) del messaggio più recente non cancellato fra le tre app; 0 se non ce ne sono o i numeri sono
     * vecchi. Serve al quadro per accorgersi che è arrivato un messaggio nuovo ({@code ClusterWindow}).
     */
    public static long newestTime() {
        long t = 0;
        for (int i = 0; i < APPS.length; i++) for (Msg m : messages(i)) t = Math.max(t, m.time);
        return t;
    }

    /** stile delle icone in home (l'utente 30/11 20:15, Impostazioni › Home › Barra in alto) */
    public static final int STYLE_WHITE = 0, STYLE_COLORED = 1, STYLE_CIRCLE = 2;   // l'utente 20:37: tre scelte
    private static final String PREFS = "messaggi", KEY_STYLE = "stile_icone";

    /** di serie il cerchio colorato (si vede meglio guidando) */
    public static int iconStyle(android.content.Context c) {
        return c.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).getInt(KEY_STYLE, STYLE_CIRCLE);
    }

    public static void setIconStyle(android.content.Context c, int style) {
        c.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).edit().putInt(KEY_STYLE, style).apply();
    }

    /** chiamato sul thread principale quando arrivano numeri nuovi; null per toglierlo (home staccata) */
    public static void setListener(Runnable r) {
        listener = r;
        if (r == null) MAIN.removeCallbacksAndMessages(null);   // niente aggiornamenti in coda per una home già staccata
        if (r == null && pageListener != null) MAIN.post(pageListener);   // quello del quadro non va perso
    }

    /** come {@link #setListener}, per la pagina «Messaggi» del quadro; null per toglierla */
    public static void setPageListener(Runnable r) {
        Runnable old = pageListener;
        pageListener = r;
        if (old != null) MAIN.removeCallbacks(old);
    }

    /** avvisa home e quadro (sul thread principale) */
    private static void notifyListeners() {
        Runnable r = listener;
        if (r != null) MAIN.post(r);
        Runnable q = pageListener;
        if (q != null) MAIN.post(q);
    }

    /** dal thread principale (da {@link CableProbe#start}) */
    public static synchronized void start() {
        if (thread != null) return;
        running = true;
        thread = new Thread(MsgProbe::loop, "notifiche");
        thread.setDaemon(true);
        thread.start();
    }

    /** dal thread principale (da {@link CableProbe#stop}) */
    public static synchronized void stop() {
        running = false;
        closeQuietly(server);   // sblocca accept()
        closeQuietly(client);   // sblocca read()
        if (thread != null) thread.interrupt();
        thread = null;
    }

    private static void loop() {
        int received = 0;
        boolean stateLogged = false;
        String lastListenErr = null;
        while (running) {
            BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
            if (a == null || !a.isEnabled()) {
                if (!"spento".equals(lastListenErr)) {
                    Diag.put("notifiche.ascolto", a == null ? "Bluetooth assente" : "Bluetooth spento: si riprova ogni 30 s");
                    lastListenErr = "spento";
                }
                if (!pause()) return;
                continue;
            }
            if (!stateLogged) {
                Diag.put("notifiche.bt", describe(a));
                stateLogged = true;
            }
            try {
                server = a.listenUsingRfcommWithServiceRecord(SERVICE_NAME, SERVICE_UUID);
                Diag.put("notifiche.ascolto", "in ascolto (RFCOMM)");
                lastListenErr = null;
            } catch (IOException | RuntimeException e) {
                String err = e.getClass().getSimpleName() + " " + e.getMessage();
                if (!err.equals(lastListenErr)) Diag.error("notifiche.ascolto", err);
                lastListenErr = err;
                if (!pause()) return;
                continue;
            }
            try {
                while (running) {
                    BluetoothSocket s = server.accept();   // si blocca finché il telefono si collega
                    client = s;
                    received += serve(s, received);
                    closeQuietly(s);
                    client = null;
                    Diag.putQuiet("notifiche.conteggio", received);
                }
            } catch (IOException | RuntimeException e) {
                // accept() finisce con errore anche quando stop() chiude il socket: lì non è un errore
                if (running) Diag.error("notifiche.ascolto", "chiuso: " + e.getClass().getSimpleName() + " " + e.getMessage());
            } finally {
                closeQuietly(server);
                server = null;
            }
            if (running && !pause()) return;
        }
    }

    /** legge le righe di un telefono collegato; restituisce quante righe valide ha mandato */
    private static int serve(BluetoothSocket s, int alreadyLogged) {
        String from = shortName(s.getRemoteDevice());
        int ok = 0;
        Batch batch = null;   // testi del conteggio in corso (app del telefono v6)
        try {
            InputStream in = s.getInputStream();
            OutputStream out = s.getOutputStream();
            StringBuilder line = new StringBuilder();
            int ch;
            while (running && (ch = in.read()) >= 0) {
                if (ch == '\n') {
                    String l = line.toString().trim();
                    line.setLength(0);
                    String reply;
                    if (l.startsWith(MAGIC_VOC + " ")) {   // audio chiesto da noi nella risposta qui sotto
                        if (!readVoice(l, in)) break;
                        out.write("VOC OK\n".getBytes(StandardCharsets.UTF_8));
                        out.flush();
                        continue;
                    }
                    if (l.startsWith(MAGIC_TXT + " ")) {
                        if (batch == null) continue;   // testo senza conteggio prima: si ignora
                        batch.add(l);
                        if (!batch.complete()) continue;
                        reply = batch.reply;
                        publish(batch);
                        batch = null;
                    } else {
                        reply = handle(l, from, alreadyLogged + ok);
                        if (reply == null) continue;
                        if (batch != null) publish(batch);   // il conteggio prima aveva meno testi del previsto
                        batch = new Batch(reply, expectedTexts(l));
                        if (!batch.complete()) {   // si risponde dopo aver letto tutti i testi
                            ok++;
                            continue;
                        }
                        publish(batch);
                        batch = null;
                    }
                    if (!l.startsWith(MAGIC_TXT)) ok++;
                    java.util.List<String> del = pendingPhoneDel();   // chiusure di notifiche chieste col tasto centrale
                    java.util.List<String> voc = missingVoices();
                    out.write((reply + (del.isEmpty() ? "" : " del=" + android.text.TextUtils.join(",", del))
                            + (voc.isEmpty() ? "" : " voc=" + android.text.TextUtils.join(",", voc)) + "\n")
                            .getBytes(StandardCharsets.UTF_8));
                    out.flush();
                    if (!del.isEmpty()) phoneDelSent(del);
                } else if (line.length() < MAX_LINE) {
                    line.append((char) ch);
                }
            }
        } catch (IOException e) {
            // il telefono chiude il collegamento dopo ogni invio: si scrive solo se non è arrivato niente
            if (ok == 0 && running) Diag.error("notifiche.ricevuto", from + " · " + e.getMessage());
            else if (running && e.getMessage() != null && e.getMessage().startsWith("vocale")) Diag.error("vocali.ricevuto", e.getMessage());
        }
        if (batch != null) publish(batch);   // collegamento chiuso prima di tutti i testi: si tiene quello che è arrivato
        return ok;
    }

    /** testi che seguono un conteggio: si pubblicano tutti insieme, così il riquadro in home non resta mai a metà */
    private static final class Batch {
        final String reply;
        final int expected;
        final java.util.List<java.util.List<Msg>> byApp = new java.util.ArrayList<>();
        int read;

        Batch(String reply, int expected) {
            this.reply = reply;
            this.expected = expected;
            for (int i = 0; i < APPS.length; i++) byApp.add(new java.util.ArrayList<>());
        }

        boolean complete() {
            return read >= expected;
        }

        /** {@code RIVELA-TXT 1 app=… t=… from=<base64> body=<base64>}; righe rovinate si saltano */
        void add(String line) {
            read++;
            String app = null, from = null, body = null, id = null, voc = null;
            long time = 0;
            for (String p : line.split(" ")) {
                int eq = p.indexOf('=');
                if (eq <= 0) continue;
                String k = p.substring(0, eq), v = p.substring(eq + 1);
                if ("app".equals(k)) app = v;
                else if ("t".equals(k)) time = parseLong(v);
                else if ("from".equals(k)) from = unb64(v);
                else if ("body".equals(k)) body = unb64(v);
                else if ("id".equals(k) && v.matches("[0-9a-f]{8}")) id = v;
                else if ("voc".equals(k) && v.matches("[0-9a-f]{8}")) voc = v;
            }
            int i = java.util.Arrays.asList(APPS).indexOf(app);
            if (i < 0 || from == null || body == null || byApp.get(i).size() >= TEXTS_PER_APP) return;
            byApp.get(i).add(new Msg(from, body, time, id, voc));
        }
    }

    /** quante righe di testo annuncia il conteggio ({@code txt=N}, solo dall'app v6); 0 per le app più vecchie */
    private static int expectedTexts(String line) {
        for (String p : line.split(" ")) {
            if (p.startsWith("txt=")) return (int) Math.min(APPS.length * TEXTS_PER_APP, parseLong(p.substring(4)));
        }
        return 0;
    }

    /** nuovi testi per la home; nel log solo quanti sono, mai mittenti né testo */
    private static void publish(Batch b) {
        Msg[][] next = new Msg[APPS.length][];
        StringBuilder log = new StringBuilder();
        for (int i = 0; i < APPS.length; i++) {
            next[i] = b.byApp.get(i).toArray(new Msg[0]);
            log.append(i == 0 ? "" : " · ").append(APPS[i]).append(' ').append(next[i].length);
        }
        texts = next;
        Diag.putQuiet("notifiche.testi", log.toString());
        notifyListeners();
    }

    private static String unb64(String v) {
        try {
            return new String(android.util.Base64.decode(v, android.util.Base64.NO_WRAP), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return null;   // base64 rovinato: la riga si salta (in Batch.add)
        }
    }

    /** controlla la riga e la scrive nel log; null se non è della sonda */
    private static String handle(String line, String from, int index) {
        String[] parts = line.split(" ");
        if (parts.length < 2 || !MAGIC.equals(parts[0])) {
            if (index < MAX_LOGGED) Diag.put("notifiche.ricevuto", from + " · riga sconosciuta (" + line.length() + " caratteri)");
            return null;
        }
        String seq = "?";
        long sentAt = 0;
        StringBuilder counts = new StringBuilder();
        int w = 0, t = 0, m = 0;
        for (int i = 2; i < parts.length; i++) {
            String p = parts[i];
            if (!p.matches("[a-z]{1,12}=[0-9]{1,13}")) continue;   // solo nomi e numeri: niente testo dal telefono
            String key = p.substring(0, p.indexOf('='));
            String val = p.substring(p.indexOf('=') + 1);
            if ("seq".equals(key)) seq = val;
            else if ("t".equals(key)) sentAt = parseLong(val);
            else {
                counts.append(" · ").append(key).append(' ').append(val);
                int n = (int) Math.min(9999, parseLong(val));
                if ("whatsapp".equals(key)) w = n;
                else if ("telegram".equals(key)) t = n;
                else if ("sms".equals(key)) m = n;
            }
        }
        whatsapp = w;
        telegram = t;
        sms = m;
        updatedAt = android.os.SystemClock.elapsedRealtime();
        notifyListeners();
        if (index < MAX_LOGGED) {
            String delay = sentAt > 0 ? " · ritardo " + (System.currentTimeMillis() - sentAt) + " ms" : "";
            Diag.put("notifiche.ricevuto", from + " · n. " + seq + counts + delay);
        }
        return "OK " + seq;
    }

    /** stato del Bluetooth dell'auto: telefoni abbinati e quali sono collegati adesso */
    private static String describe(BluetoothAdapter a) {
        StringBuilder sb = new StringBuilder("acceso");
        try {
            Set<BluetoothDevice> bonded = a.getBondedDevices();
            sb.append(" · abbinati ").append(bonded == null ? 0 : bonded.size());
            if (bonded != null) {
                Method isConnected = null;
                try {
                    isConnected = BluetoothDevice.class.getMethod("isConnected");   // nascosto in Android 9
                } catch (NoSuchMethodException e) {
                    sb.append(" · isConnected assente");
                }
                for (BluetoothDevice d : bonded) {
                    if (isConnected == null) break;
                    Object c = isConnected.invoke(d);
                    if (Boolean.TRUE.equals(c)) sb.append(" · collegato ").append(shortName(d));
                }
            }
        } catch (Exception e) {
            sb.append(" · lettura non riuscita: ").append(e.getClass().getSimpleName());
        }
        return sb.toString();
    }

    private static String shortName(BluetoothDevice d) {
        if (d == null) return "?";
        String mac = d.getAddress();
        String tail = mac == null ? "?" : mac.substring(Math.max(0, mac.length() - 5));
        String name = null;
        try {
            name = d.getName();
        } catch (RuntimeException e) {
            // senza nome si usa solo la fine dell'indirizzo
        }
        return (name == null ? "" : name + " ") + tail;
    }

    private static long parseLong(String s) {
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            return 0;   // la regex ammette già solo cifre: qui solo per numeri troppo grandi
        }
    }

    /** false se la sonda è stata fermata durante l'attesa */
    private static boolean pause() {
        try {
            Thread.sleep(RETRY_MS);
            return running;
        } catch (InterruptedException e) {
            return false;   // interrotto da stop()
        }
    }

    private static void closeQuietly(java.io.Closeable c) {
        if (c == null) return;
        try {
            c.close();
        } catch (IOException e) {
            // chiusura alla fine: se fallisce il socket è già chiuso
        }
    }
}

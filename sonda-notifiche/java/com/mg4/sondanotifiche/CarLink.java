package com.mg4.sondanotifiche;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.HandlerThread;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.UUID;

/**
 * Invio all'auto via Bluetooth RFCOMM: ogni invio apre il collegamento, manda una riga, aspetta «OK» e chiude.
 * Riga: {@code RIVELA-MSG 1 seq=N t=<ms> whatsapp=N telegram=N sms=N}; dalla v6 seguono le righe
 * {@code RIVELA-TXT} con mittente e testo degli ultimi messaggi ({@link MsgListener#textLines}). Un launcher vecchio
 * risponde comunque «OK» alla prima riga e ignora le altre. Gli invii vanno in fila su un thread suo, così l'app non si blocca.
 */
final class CarLink {
    /** deve restare uguale a MsgProbe.SERVICE_UUID nel launcher */
    static final UUID SERVICE_UUID = UUID.fromString("7a3f0c52-1d6e-4b8a-9f40-524956454c41");
    static final String PREFS = "sonda";
    static final String KEY_CAR = "auto";
    private static final long REPLY_TIMEOUT_MS = 5000;
    /** invii partiti dal collegamento all'auto (CarConnected): il collegamento c'è, niente controllo */
    static final String CONNECTED_EVENT = "auto collegata";

    /** ultimo esito, in parole semplici, mostrato nella schermata */
    static volatile String status = "nessun invio da quando il telefono è acceso";
    /** v11: esito dell'ultimo vocale, per la schermata */
    static volatile String voiceStatus = "nessun vocale mandato finora";
    /** vocale non ancora scaricato da WhatsApp: si riprova presto, poche volte; poi basta il giro di ogni minuto */
    private static final long VOICE_RETRY_MS = 8_000;
    private static final int VOICE_RETRIES = 4;
    private static int voiceRetries;   // solo sul thread «auto»
    private static final long VOICE_TIMEOUT_MS = 60_000;
    private static int seq;
    /** esito dell'ultimo invio, usato solo se il controllo del collegamento non si può fare */
    private static volatile boolean lastOk = true;
    private static Handler worker;

    private CarLink() { }

    static void send(Context c, String why) {
        sendLater(c, why, 0);
    }

    static synchronized void sendLater(Context c, String why, long delayMs) {
        if (worker == null) {
            HandlerThread t = new HandlerThread("auto");
            t.start();
            worker = new Handler(t.getLooper());
        }
        final Context app = c.getApplicationContext();
        worker.postDelayed(() -> sendNow(app, nextSeq(), why), delayMs);
    }

    private static synchronized int nextSeq() {
        return ++seq;
    }

    private static void sendNow(Context c, int n, String why) {
        SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String mac = p.getString(KEY_CAR, null);
        if (mac == null) {
            status = "auto non scelta";
            return;
        }
        BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
        if (a == null || !a.isEnabled()) {
            status = time() + " · Bluetooth del telefono spento";
            return;
        }
        // si manda solo con il telefono collegato all'auto (l'utente 30/11 20:43): con l'auto spenta o lontana
        // nessun tentativo di collegamento. All'accensione ci pensa CarConnected (invii a 20 s e 90 s).
        if (!CONNECTED_EVENT.equals(why) && !carConnected(a, mac)) {
            status = "in attesa dell'auto (telefono non collegato)";
            return;
        }
        if ("cambio".equals(why)) voiceRetries = 0;   // messaggi nuovi: si riparte con i tentativi
        String line = "RIVELA-MSG 1 seq=" + n + " t=" + System.currentTimeMillis()
                + " whatsapp=" + MsgListener.whatsapp + " telegram=" + MsgListener.telegram + " sms=" + MsgListener.sms + "\n";
        // v6: «txt=N» dice al launcher quante righe di testo seguono (risponde «OK» dopo averle lette tutte)
        java.util.List<String> textLines = MsgListener.textLines;
        StringBuilder texts = new StringBuilder();
        for (String t : textLines) texts.append(t).append('\n');
        line = line.substring(0, line.length() - 1) + " txt=" + textLines.size() + "\n" + texts;
        BluetoothSocket s = null;
        try {
            BluetoothDevice d = a.getRemoteDevice(mac);
            a.cancelDiscovery();
            s = d.createRfcommSocketToServiceRecord(SERVICE_UUID);
            s.connect();
            s.getOutputStream().write(line.getBytes(StandardCharsets.UTF_8));
            s.getOutputStream().flush();
            String reply = readLine(s, REPLY_TIMEOUT_MS);
            // il launcher risponde «OK <seq>»; i dettagli tecnici restano nei log dell'auto (notifiche.*)
            status = time() + (reply != null && reply.startsWith("OK") ? " · arrivato all'auto" : " · inviato, l'auto non ha risposto");
            // v8: «OK N del=id1,id2» = l'auto chiede di chiudere queste notifiche (tasto centrale sul quadro)
            if (reply != null && reply.startsWith("OK")) {
                for (String part : reply.split(" ")) {
                    if (part.startsWith("del=")) {
                        MsgListener.dismissIds(part.substring(4).split(","));
                        status += " · notifiche chiuse su richiesta dell'auto";
                    } else if (part.startsWith("voc=")) {   // v11: l'auto chiede questi vocali, sullo stesso collegamento
                        sendVoices(c, s, part.substring(4).split(","));
                    }
                }
            }
            lastOk = true;
        } catch (IOException | RuntimeException e) {
            status = time() + " · non arrivato: auto spenta o lontana";
            lastOk = false;
        } finally {
            if (s != null) {
                try {
                    s.close();
                } catch (IOException e) {
                    // già chiuso
                }
            }
        }
    }

    /**
     * Manda i vocali chiesti dall'auto: per ognuno {@code RIVELA-VOC 1 id=… len=N}, poi gli N byte del file così com'è, e
     * aspetta «VOC OK». Un launcher vecchio non li chiede mai. Chi non si trova (non ancora scaricato) si riprova fra poco.
     */
    private static void sendVoices(Context c, BluetoothSocket s, String[] ids) {
        java.util.Map<String, java.io.File> files = VoiceNotes.find(MsgListener.voiceNotes);
        boolean missing = false;
        try {
            for (String id : ids) {
                java.io.File f = files.get(id);
                if (f == null) {
                    missing = true;
                    voiceStatus = time() + " · file del vocale non trovato (non scaricato, o non sicuro)";
                    continue;
                }
                if (f.length() > VoiceNotes.MAX_BYTES) {
                    voiceStatus = time() + " · vocale troppo lungo, non mandato";
                    continue;
                }
                byte[] b = java.nio.file.Files.readAllBytes(f.toPath());
                if (b.length == 0 || b.length > VoiceNotes.MAX_BYTES) continue;
                long t0 = android.os.SystemClock.elapsedRealtime();
                s.getOutputStream().write(("RIVELA-VOC 1 id=" + id + " len=" + b.length + "\n").getBytes(StandardCharsets.UTF_8));
                s.getOutputStream().write(b);
                s.getOutputStream().flush();
                String reply = readLine(s, VOICE_TIMEOUT_MS);
                long ms = android.os.SystemClock.elapsedRealtime() - t0;
                if (reply == null || !reply.startsWith("VOC OK")) {
                    voiceStatus = time() + " · vocale mandato, l'auto non ha risposto";
                    missing = true;
                    break;
                }
                voiceStatus = time() + " · vocale arrivato all'auto (" + (b.length + 1023) / 1024 + " KB in "
                        + String.format(Locale.ITALY, "%.1f", ms / 1000.0) + " s)";
            }
        } catch (IOException e) {
            voiceStatus = time() + " · vocale non mandato: " + e.getClass().getSimpleName();
            missing = true;
        }
        if (missing && voiceRetries < VOICE_RETRIES) {
            voiceRetries++;
            sendLater(c, "vocale", VOICE_RETRY_MS);
        }
    }

    /**
     * Il telefono è collegato in Bluetooth all'auto? {@code BluetoothDevice.isConnected()} è nascosto: si chiama per
     * reflection (con targetSdk 28 Android lo permette). Se non si può chiamare, vale l'esito dell'ultimo invio, così
     * l'app non smette mai di mandare per colpa del controllo.
     */
    private static boolean carConnected(BluetoothAdapter a, String mac) {
        try {
            Object r = BluetoothDevice.class.getMethod("isConnected").invoke(a.getRemoteDevice(mac));
            return Boolean.TRUE.equals(r);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return lastOk;
        }
    }

    /** legge la risposta dell'auto; si arrende dopo {@code timeoutMs} chiudendo il socket */
    private static String readLine(final BluetoothSocket s, final long timeoutMs) throws IOException {
        Thread guard = new Thread(() -> {
            try {
                Thread.sleep(timeoutMs);
                s.close();
            } catch (InterruptedException | IOException e) {
                // risposta arrivata prima (interrotto) oppure socket già chiuso
            }
        });
        guard.start();
        try {
            InputStream in = s.getInputStream();
            StringBuilder sb = new StringBuilder();
            int ch;
            while ((ch = in.read()) >= 0 && ch != '\n' && sb.length() < 200) sb.append((char) ch);
            return sb.length() == 0 ? null : sb.toString();
        } catch (IOException e) {
            return null;
        } finally {
            guard.interrupt();
        }
    }

    private static String time() {
        return new SimpleDateFormat("HH:mm:ss", Locale.ITALY).format(new Date());
    }
}

package com.mg4.launcher.svc;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Bundle;
import android.util.Base64;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Chat T 30/11/2026: prova del collegamento via cavo con il box Carlinkit di un tester (solo log, niente sullo schermo).
 * Il CarPlay col cavo viaggia su una rete USB dentro il cavo (nel firmware {@code CarPlayService.getMacAddr} cerca
 * {@code usb0}). Qui si guarda se quella rete c'è e se un'app del box (Rivela Sonda Box v2) ci può mandare
 * un messaggio: si ascolta la porta UDP {@link #PORT} e si risponde con un messaggio di prova solo sulle reti USB.
 *
 * <p>Nel log: {@code cavo.reti} (reti dell'auto, quando cambiano), {@code cavo.ricevuto} (messaggi arrivati),
 * {@code cavo.conteggio}, {@code cavo.invio} (esito dei messaggi di prova). Tutto su un thread suo, fermato in {@link #stop()}.
 */
public final class CableProbe {
    /** stessa porta della sonda del box */
    static final int PORT = 47820;
    private static final String MAGIC = "RIVELA-CAVO";
    private static final long SEND_EVERY_MS = 10_000;
    private static final int MAX_LOGGED = 20;
    private static final int MAX_NET_LOGS = 30;

    private static Thread thread;
    private static volatile boolean running;
    private static volatile DatagramSocket socket;

    private CableProbe() { }

    /** dal thread principale, accanto ad {@link AaNav#start} */
    public static synchronized void start(Context c) {
        if (thread != null) return;
        running = true;
        thread = new Thread(CableProbe::loop, "cavo");
        thread.setDaemon(true);
        thread.start();
        MsgProbe.start();   // chat T 30/11/2026: sonda notifiche messaggi (Bluetooth), solo log
        BtPairing.watch(c);   // chat T 01/12/2026: richiesta di abbinamento nella finestra del launcher
        NotifProbe.sync(c);   // chat T 06/12/2026: sonda notifiche di sistema, solo se l'interruttore è acceso
    }

    /** dal thread principale, accanto ad {@link AaNav#stop} */
    public static synchronized void stop() {
        running = false;
        DatagramSocket s = socket;
        if (s != null) s.close();   // sblocca receive()
        if (thread != null) thread.interrupt();
        thread = null;
        MsgProbe.stop();
        BtPairing.unwatch();
    }

    private static void loop() {
        String lastNets = null;
        String lastSend = null;
        int netLogs = 0, received = 0, seq = 0;
        long nextSend = 0;
        byte[] buf = new byte[32768];   // le indicazioni del box portano la freccia (PNG piccolo); la copertina del brano al massimo circa 14 KB
        long lastNavAt = 0;
        boolean navActive = false;
        int navCount = 0;
        try {
            DatagramSocket s = new DatagramSocket(null);
            s.setReuseAddress(true);
            s.setBroadcast(true);
            s.bind(new InetSocketAddress(PORT));   // indirizzo jolly: IPv6 e IPv4, tutte le reti
            s.setSoTimeout(1000);
            socket = s;
        } catch (IOException | RuntimeException e) {
            Diag.error("cavo.ascolto", Diag.netError(e));
            return;
        }
        try {
            while (running) {
                long now = System.currentTimeMillis();
                if (now >= nextSend) {
                    nextSend = now + SEND_EVERY_MS;
                    List<NetworkInterface> nets = interfaces();
                    String desc = describe(nets);
                    if (!desc.equals(lastNets) && netLogs < MAX_NET_LOGS) {
                        netLogs++;
                        lastNets = desc;
                        Diag.put("cavo.reti", desc);
                    }
                    String sent = sendProbes(nets, ++seq);
                    if (!sent.equals(lastSend)) {
                        lastSend = sent;
                        Diag.put("cavo.invio", sent);
                    }
                }
                if (navActive && now - lastNavAt > NAV_TIMEOUT_MS) {   // il box tace (spento o cavo staccato)
                    navActive = false;
                    AaNav.fromCable(endBundle());
                    Diag.put("cavo.nav.stato", "nessuna indicazione dal box da " + NAV_TIMEOUT_MS / 1000 + " s: navigazione chiusa");
                }
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                try {
                    socket.receive(p);
                } catch (SocketTimeoutException e) {
                    continue;   // nessun messaggio in questo secondo: normale
                }
                String msg = new String(p.getData(), 0, p.getLength(), StandardCharsets.UTF_8);
                if (BoxMedia.onMessage(msg)) continue;   // brano, posizione e copertina dal box (11/12, chat D)
                if (msg.startsWith(NAV_MAGIC)) {   // indicazione vera dal box (Rivela Ponte Box)
                    Bundle b = navBundle(msg);
                    navCount++;
                    lastNavAt = System.currentTimeMillis();
                    navActive = b.getInt("distance_meters", -1) >= 0;
                    Diag.putQuiet("cavo.nav.conteggio", navCount);
                    if (navCount == 1) Diag.put("cavo.nav.primo", "da " + p.getAddress().getHostAddress());
                    logNav(b, navCount);
                    AaNav.fromCable(b);
                    continue;
                }
                received++;
                Diag.putQuiet("cavo.conteggio", received);
                if (received <= MAX_LOGGED || received % 100 == 0) {
                    String text = new String(p.getData(), 0, Math.min(p.getLength(), 200), StandardCharsets.UTF_8)
                            .replace('\n', ' ');
                    Diag.put("cavo.ricevuto", "#" + received + " da " + p.getAddress().getHostAddress() + " : " + text);
                }
            }
        } catch (IOException | RuntimeException e) {
            if (running) Diag.error("cavo.ascolto", Diag.netError(e));
        } finally {
            DatagramSocket s = socket;
            socket = null;
            if (s != null) s.close();
        }
    }

    private static final String NAV_MAGIC = "RIVELA-NAV|1";
    /** il box rimanda l'indicazione ogni 2 s: dopo 12 s di silenzio la navigazione si considera finita */
    private static final long NAV_TIMEOUT_MS = 12_000;
    private static final String[] NAV_INTS = {"next_event_type", "turn_side", "turn_angle", "turn_number",
            "distance_meters", "total_distance_meters"};
    private static long lastNavLogAt;
    private static String lastNavLog = "";
    private static int navLogs;

    /** «chiave=valore» per riga → gli stessi campi del broadcast di MG4Link (vedi {@link NavGuide}) */
    private static Bundle navBundle(String msg) {
        Bundle b = new Bundle();
        for (String line : msg.split("\n")) {
            int eq = line.indexOf('=');
            if (eq <= 0) continue;
            String k = line.substring(0, eq), v = line.substring(eq + 1);
            try {
                if ("png".equals(k)) {
                    byte[] raw = Base64.decode(v, Base64.DEFAULT);
                    Bitmap bm = BitmapFactory.decodeByteArray(raw, 0, raw.length);
                    if (bm != null) b.putParcelable("icon", bm);   // AaNav la salva nel log come le frecce di AllGo
                } else if ("total_time_seconds".equals(k)) {
                    b.putLong(k, Long.parseLong(v.trim()));
                } else if (java.util.Arrays.asList(NAV_INTS).contains(k)) {
                    b.putInt(k, Integer.parseInt(v.trim()));
                } else {
                    b.putString(k, v);
                }
            } catch (RuntimeException e) {
                Diag.error("cavo.nav", k + ": " + e);
            }
        }
        if (!b.containsKey("total_distance_meters") && b.containsKey("distance_meters")) b.putInt("total_distance_meters", -1);
        return b;
    }

    private static Bundle endBundle() {
        Bundle b = new Bundle();
        b.putInt("distance_meters", -1);
        b.putInt("total_distance_meters", -1);
        return b;
    }

    /** nel log: una riga quando cambia la manovra, al massimo una ogni 5 s e 200 per avvio */
    private static void logNav(Bundle b, int count) {
        String key = b.getInt("next_event_type", 0) + "/" + b.getInt("turn_side", 3) + "/" + b.getInt("turn_angle", -1)
                + " " + b.getString("fonte", "") + " " + b.getString("freccia", "");
        long now = System.currentTimeMillis();
        if (navLogs >= 200 || (key.equals(lastNavLog) && now - lastNavLogAt < 60_000) || now - lastNavLogAt < 5_000) return;
        navLogs++;
        lastNavLog = key;
        lastNavLogAt = now;
        String action = b.getString("action_text", ""), road = b.getString("road", "");
        Diag.put("cavo.nav", "#" + count + " tipo " + key + " · " + b.getInt("distance_meters", -1) + " m · "
                + (action.isEmpty() ? "" : "«" + action + "» ") + (road.isEmpty() ? "" : "(via)")
                + " · totale " + b.getInt("total_distance_meters", -1) + " m");
    }

    private static List<NetworkInterface> interfaces() {
        List<NetworkInterface> out = new ArrayList<>();
        try {
            java.util.Enumeration<NetworkInterface> e = NetworkInterface.getNetworkInterfaces();
            if (e != null) for (NetworkInterface ni : Collections.list(e)) if (!ni.isLoopback()) out.add(ni);
        } catch (SocketException | RuntimeException ex) {
            Diag.error("cavo.reti", String.valueOf(ex));
        }
        return out;
    }

    /** es. «usb0 su fe80::1%usb0/64 · wlan0 su 192.168.1.5/24 · tbox0 giù» */
    private static String describe(List<NetworkInterface> nets) {
        StringBuilder b = new StringBuilder();
        for (NetworkInterface ni : nets) {
            if (b.length() > 0) b.append(" · ");
            b.append(ni.getName());
            try {
                b.append(ni.isUp() ? " su" : " giù");
            } catch (SocketException e) {
                b.append(" ?");
            }
            for (InterfaceAddress a : ni.getInterfaceAddresses()) {
                b.append(' ').append(a.getAddress().getHostAddress()).append('/').append(a.getNetworkPrefixLength());
            }
        }
        return b.length() == 0 ? "nessuna" : b.toString();
    }

    /** messaggio di prova solo sulle reti USB (mai Wi-Fi o T-Box dell'auto); ritorna l'esito per ogni rete */
    private static String sendProbes(List<NetworkInterface> nets, int seq) {
        StringBuilder b = new StringBuilder();
        for (NetworkInterface ni : nets) {
            String name = ni.getName();
            if (!(name.startsWith("usb") || name.startsWith("ncm") || name.startsWith("rndis"))) continue;
            if (b.length() > 0) b.append(" · ");
            b.append(name).append(": ");
            try {
                if (!ni.isUp()) { b.append("giù"); continue; }
                byte[] msg = (MAGIC + "|1|auto|" + seq + "|" + name).getBytes(StandardCharsets.UTF_8);
                InetAddress all = InetAddress.getByName("ff02::1%" + name);   // tutti i vicini sul cavo
                socket.send(new DatagramPacket(msg, msg.length, all, PORT));
                b.append("ok");
            } catch (IOException | RuntimeException e) {
                b.append(Diag.netError(e));
            }
        }
        return b.length() == 0 ? "nessuna rete USB" : b.toString();
    }
}

package com.mg4.launcher.svc;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLPeerUnverifiedException;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * 1.0.1.126: server locale (solo 127.0.0.1) tra il lettore di Android e lo stream di una radio online.
 * <ul>
 *   <li>chiede allo stream i metadati ICY e li toglie dall'audio: il titolo del brano va a {@link Events#onTitle};</li>
 *   <li>accetta la risposta «ICY 200 OK» dei vecchi server Shoutcast, che il lettore di Android rifiuta;</li>
 *   <li>segue i reindirizzamenti e le playlist .pls/.m3u; se trova una playlist HLS lo dice con {@link Events#onHls}.</li>
 * </ul>
 * Serve un solo ascolto alla volta: un nuovo {@link #serve} chiude il precedente.
 */
final class IcyProxy {
    interface Events {
        void onTitle(int session, String title);

        void onHls(int session, String url);

        void onFailed(int session, String why);
    }

    private static final int MAX_REDIRECTS = 5;

    private final String agent;
    private final Events events;
    private final AtomicLong bytes = new AtomicLong();
    private ServerSocket server;
    private volatile int session = -1;
    private volatile String url = "", alt = "";
    private volatile Socket client, upstream;

    IcyProxy(String agent, Events events) {
        this.agent = agent;
        this.events = events;
    }

    /** byte di audio scaricati finora (per il log dei dati usati) */
    long bytes() {
        return bytes.get();
    }

    /** indirizzo locale da dare al lettore per questo ascolto */
    synchronized String serve(int s, String target, String alternative) throws IOException {
        startServer();
        closeCurrent();
        session = s;
        url = target;
        alt = alternative == null ? "" : alternative;
        return "http://127.0.0.1:" + server.getLocalPort() + "/" + s;
    }

    /** ferma l'ascolto in corso (il server resta pronto) */
    synchronized void stopServing() {
        session = -1;
        closeCurrent();
    }

    private void closeCurrent() {
        closeQuietly(client);
        closeQuietly(upstream);
        client = null;
        upstream = null;
    }

    private void startServer() throws IOException {
        if (server != null && !server.isClosed()) return;
        server = new ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"));
        final ServerSocket ss = server;
        Thread t = new Thread(() -> {
            while (!ss.isClosed()) {
                try {
                    Socket c = ss.accept();
                    new Thread(() -> handle(c), "mg4-webradio-flusso").start();
                } catch (IOException e) {
                    if (ss.isClosed()) break;
                }
            }
        }, "mg4-webradio-server");
        t.setDaemon(true);
        t.start();
        Diag.put("webradio.server", "locale sulla porta " + ss.getLocalPort());
    }

    // ---------------------------------------------------------------------------------------

    private void handle(Socket c) {
        int my = -1;
        Up up = null;
        try {
            c.setSoTimeout(10_000);
            InputStream cin = new BufferedInputStream(c.getInputStream());
            String req = line(cin);
            long offset = 0;
            String h;
            while ((h = line(cin)) != null && !h.isEmpty()) {
                String low = h.toLowerCase(Locale.ROOT);
                if (low.startsWith("range:")) {
                    int eq = h.indexOf('='), dash = h.indexOf('-');
                    if (eq > 0 && dash > eq) {
                        try { offset = Long.parseLong(h.substring(eq + 1, dash).trim()); } catch (NumberFormatException ignored) { }
                    }
                }
            }
            synchronized (this) {
                int want = session;
                String path = req == null ? "" : req.split(" ").length > 1 ? req.split(" ")[1] : "";
                if (want < 0 || !path.equals("/" + want)) {
                    write(c.getOutputStream(), "HTTP/1.1 404 Not Found\r\nConnection: close\r\n\r\n");
                    closeQuietly(c);
                    return;
                }
                my = want;
                // un solo ascolto: la connessione vecchia del lettore si chiude
                closeQuietly(client);
                closeQuietly(upstream);
                client = c;
            }
            up = open(url, my);
            if (up == null && !alt.isEmpty() && my == session) up = open(alt, my);
            if (up == null || my != session) {
                write(c.getOutputStream(), "HTTP/1.1 502 Bad Gateway\r\nConnection: close\r\n\r\n");
                return;
            }
            synchronized (this) {
                if (my != session) return;
                upstream = up.sock;
            }
            c.setSoTimeout(0);
            OutputStream out = c.getOutputStream();
            String head = offset > 0
                    ? "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes " + offset + "-/*\r\n"
                    : "HTTP/1.1 200 OK\r\n";
            write(out, head + "Content-Type: " + up.type + "\r\nCache-Control: no-cache\r\nConnection: close\r\n\r\n");
            pump(up, out, my);
        } catch (IOException e) {
            // lettore chiuso o rete persa: il lettore se ne accorge e WebRadio riprova
        } catch (Throwable e) {
            if (my >= 0) events.onFailed(my, e.toString());
        } finally {
            if (up != null) closeQuietly(up.sock);
            closeQuietly(c);
        }
    }

    /** audio verso il lettore; ogni metaint byte arriva un blocco di metadati che si legge e si toglie */
    private void pump(Up up, OutputStream out, int my) throws IOException {
        InputStream in = up.in;
        byte[] buf = new byte[16 * 1024];
        int metaint = up.metaint;
        int left = metaint > 0 ? metaint : Integer.MAX_VALUE;
        while (my == session) {
            int r = in.read(buf, 0, Math.min(buf.length, left));
            if (r < 0) break;
            out.write(buf, 0, r);
            bytes.addAndGet(r);
            if (metaint <= 0) continue;
            left -= r;
            if (left > 0) continue;
            int len = in.read();
            if (len < 0) break;
            len *= 16;
            if (len > 0) {
                byte[] meta = new byte[len];
                int got = 0;
                while (got < len) {
                    int n = in.read(meta, got, len - got);
                    if (n < 0) throw new IOException("metadati interrotti");
                    got += n;
                }
                String title = streamTitle(meta);
                if (title != null) events.onTitle(my, title);
            }
            left = metaint;
        }
    }

    /** StreamTitle='Artista - Titolo'; (UTF-8, o Latin-1 se non è UTF-8 valido) */
    static String streamTitle(byte[] meta) {
        int end = meta.length;
        while (end > 0 && meta[end - 1] == 0) end--;
        String s;
        try {
            s = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(meta, 0, end)).toString();
        } catch (CharacterCodingException e) {
            s = new String(meta, 0, end, StandardCharsets.ISO_8859_1);
        }
        int a = s.indexOf("StreamTitle='");
        if (a < 0) return null;
        a += 13;
        int b = s.indexOf("';", a);
        if (b < 0) b = s.lastIndexOf('\'');
        if (b < a) return null;
        String t = s.substring(a, b).trim();
        if (t.equals("-") || t.equals(" - ")) t = "";
        return t;
    }

    // ---- collegamento allo stream ---------------------------------------------------------

    private static final class Up {
        Socket sock;
        InputStream in;
        String type = "audio/mpeg";
        int metaint;
    }

    /** apre lo stream seguendo reindirizzamenti e playlist; null se non va */
    private Up open(String start, int my) {
        String u = start;
        for (int hop = 0; hop <= MAX_REDIRECTS && my == session; hop++) {
            Socket s = null;
            try {
                URL url = new URL(u);
                boolean https = "https".equalsIgnoreCase(url.getProtocol());
                String host = url.getHost();
                int port = url.getPort() > 0 ? url.getPort() : (https ? 443 : 80);
                s = new Socket();
                s.connect(new InetSocketAddress(host, port), 8000);
                s.setSoTimeout(15_000);
                if (https) {
                    SSLSocket ssl = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault()).createSocket(s, host, port, true);
                    ssl.startHandshake();
                    if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(host, ssl.getSession())) {
                        closeQuietly(ssl);
                        throw new SSLPeerUnverifiedException("certificato non valido per " + host);
                    }
                    s = ssl;
                }
                synchronized (this) {
                    if (my != session) { closeQuietly(s); return null; }
                    upstream = s;
                }
                String path = url.getFile().isEmpty() ? "/" : url.getFile();
                String hostHdr = url.getPort() > 0 ? host + ":" + url.getPort() : host;
                OutputStream o = s.getOutputStream();
                write(o, "GET " + path + " HTTP/1.0\r\nHost: " + hostHdr + "\r\nUser-Agent: " + agent
                        + "\r\nAccept: */*\r\nIcy-MetaData: 1\r\nConnection: close\r\n\r\n");
                InputStream in = new BufferedInputStream(s.getInputStream(), 32 * 1024);
                String status = line(in);
                if (status == null) throw new IOException("nessuna risposta");
                int code = statusCode(status);
                String location = null, type = null;
                int metaint = 0;
                String h;
                while ((h = line(in)) != null && !h.isEmpty()) {
                    int colon = h.indexOf(':');
                    if (colon <= 0) continue;
                    String k = h.substring(0, colon).trim().toLowerCase(Locale.ROOT), v = h.substring(colon + 1).trim();
                    if (k.equals("location")) location = v;
                    else if (k.equals("content-type")) type = v.toLowerCase(Locale.ROOT);
                    else if (k.equals("icy-metaint")) try { metaint = Integer.parseInt(v); } catch (NumberFormatException ignored) { }
                }
                if (code >= 300 && code < 400 && location != null) {
                    closeQuietly(s);
                    u = new URL(url, location).toString();
                    continue;
                }
                if (code != 200) throw new IOException("risposta " + status);
                String t = type == null ? "" : type;
                boolean playlist = t.contains("mpegurl") || t.contains("scpls") || t.startsWith("text/")
                        || t.contains("x-pls") || u.toLowerCase(Locale.ROOT).matches(".*\\.(pls|m3u|m3u8)(\\?.*)?$");
                if (playlist) {
                    // alcuni server mandano audio con un tipo sbagliato: si guarda l'inizio prima di trattarlo da playlist
                    in.mark(80 * 1024);
                    String peek = readSome(in, 2048).trim().toLowerCase(Locale.ROOT);
                    boolean text = peek.startsWith("[playlist]") || peek.startsWith("#ext") || peek.startsWith("http")
                            || peek.startsWith("file1=");
                    in.reset();
                    if (!text) playlist = false;
                }
                if (playlist) {
                    String body = readSome(in, 64 * 1024);
                    closeQuietly(s);
                    if (body.contains("#EXT-X-")) {
                        events.onHls(my, u);
                        return null;
                    }
                    String next = firstUrl(body);
                    if (next == null) throw new IOException("playlist senza indirizzi");
                    u = next;
                    continue;
                }
                Up up = new Up();
                up.sock = s;
                up.in = in;
                up.metaint = metaint;
                up.type = type == null || type.isEmpty() ? "audio/mpeg" : type.contains("aacp") ? "audio/aac" : type;
                Diag.put("webradio.flusso", (status.startsWith("ICY") ? "Shoutcast" : "HTTP") + " · " + up.type
                        + (metaint > 0 ? " · titoli ogni " + metaint + " byte" : " · senza titoli") + (hop > 0 ? " · " + hop + " passaggi" : ""));
                return up;
            } catch (Exception e) {
                closeQuietly(s);
                Diag.put("webradio.flussoErrore", u + " · " + e);
                return null;
            }
        }
        return null;
    }

    private static int statusCode(String status) {
        // «HTTP/1.1 200 OK» oppure «ICY 200 OK»
        String[] p = status.trim().split("\\s+");
        if (p.length < 2) return -1;
        try {
            return Integer.parseInt(p[1]);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** primo indirizzo di una playlist .pls («File1=http…») o .m3u (riga «http…») */
    static String firstUrl(String body) {
        for (String raw : body.split("\\r?\\n")) {
            String l = raw.trim();
            int eq = l.indexOf('=');
            if (l.toLowerCase(Locale.ROOT).startsWith("file") && eq > 0) l = l.substring(eq + 1).trim();
            if (l.startsWith("http://") || l.startsWith("https://")) return l;
        }
        return null;
    }

    private static String readSome(InputStream in, int max) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int r;
        while (b.size() < max && (r = in.read(buf)) > 0) b.write(buf, 0, r);
        return new String(b.toByteArray(), StandardCharsets.UTF_8);
    }

    /** una riga terminata da \n (con o senza \r), al massimo 8 KB; null a fine flusso */
    private static String line(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream(128);
        int ch;
        while ((ch = in.read()) >= 0) {
            if (ch == '\n') break;
            if (b.size() > 8192) throw new IOException("riga troppo lunga");
            b.write(ch);
        }
        if (ch < 0 && b.size() == 0) return null;
        String s = new String(b.toByteArray(), StandardCharsets.ISO_8859_1);
        return s.endsWith("\r") ? s.substring(0, s.length() - 1) : s;
    }

    private static void write(OutputStream o, String s) throws IOException {
        o.write(s.getBytes(StandardCharsets.ISO_8859_1));
        o.flush();
    }

    private static void closeQuietly(Socket s) {
        if (s == null) return;
        try {
            s.close();
        } catch (IOException ignored) {
        }
    }
}

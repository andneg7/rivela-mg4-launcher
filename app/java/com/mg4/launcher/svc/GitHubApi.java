package com.mg4.launcher.svc;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Le richieste a GitHub del launcher in un posto solo (pulizia del 22/11/2026): aggiornamenti ({@link Updater}), log
 * ({@link LogUploader}), pacchetti dell'auto che gira ({@link CarTurnPack}) e audio della voce ({@link VoceRegistra}).
 * Indirizzi, intestazioni e tempi sono quelli che ogni file usava prima, uguali.
 * <p>Solo java.net, niente Android: si prova anche sul computer.
 */
public final class GitHubApi {
    static final String RAW = "application/vnd.github.raw";
    static final String JSON = "application/vnd.github+json";
    static final String BINARY = "application/octet-stream";
    private static final String USER_AGENT = "MG4Launcher";

    interface Progress {
        void percent(int pct);
    }

    /** GitHub ha risposto ma senza il file: codice HTTP; oppure file più corto del previsto ({@code got} byte) */
    static final class Refused extends IOException {
        private static final long serialVersionUID = 1L;
        final int code;
        final long got;

        Refused(int code) {
            this(code, -1);
        }

        Refused(int code, long got) {
            super(got >= 0 ? "scaricati " + got + " byte" : "HTTP " + code);
            this.code = code;
            this.got = got;
        }
    }

    private GitHubApi() {}

    /** indirizzo di un file del repository (API «contents») */
    static String contents(String repo, String path) {
        return "https://api.github.com/repos/" + repo + "/contents/" + path;
    }

    static boolean looksLikeApk(byte[] b) {
        return b != null && b.length >= 1024 && b[0] == 'P' && b[1] == 'K';
    }

    /** lettura (GET) con il token nella forma «token …», come per gli aggiornamenti */
    private static HttpURLConnection connect(String url, String token, String accept, int readMs) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15_000);
        c.setReadTimeout(readMs);
        c.setInstanceFollowRedirects(false);
        c.setRequestProperty("User-Agent", USER_AGENT);
        c.setRequestProperty("Accept", accept);
        if (token != null && !token.isEmpty()) c.setRequestProperty("Authorization", "token " + token);
        return c;
    }

    /** testo di una risposta 200 (JSON o file del repository); qui i rimandi si seguono (es. repository rinominato) */
    static String text(String url, String token, String accept) throws IOException {
        return new String(get(url, token, accept, 30_000), StandardCharsets.UTF_8);
    }

    /**
     * Contenuto di una risposta 200, seguendo i rimandi; altrimenti {@link Refused} con il codice HTTP.
     * {@code readMs}: tempo massimo di lettura (30 s per i testi, 60 s per i pacchetti dell'auto che gira).
     */
    static byte[] get(String url, String token, String accept, int readMs) throws IOException {
        HttpURLConnection c = connect(url, token, accept, readMs);
        c.setInstanceFollowRedirects(true);
        try {
            int code = c.getResponseCode();
            if (code != 200) throw new Refused(code);
            try (InputStream in = c.getInputStream()) {
                return readAll(in, -1, null);
            }
        } finally {
            c.disconnect();
        }
    }

    /**
     * Scarica un file seguendo fino a 5 rimandi (3xx): il token e il tipo richiesto restano solo verso
     * api.github.com, verso lo storage di GitHub si va senza. {@code expected} > 0: il file deve essere lungo così.
     */
    static byte[] download(String url, String token, String accept, long expected, Progress progress) throws IOException {
        HttpURLConnection c = connect(url, token, accept, 30_000);
        try {
            int code = c.getResponseCode();
            for (int hop = 0; code >= 300 && code < 400 && hop < 5; hop++) {
                String next = c.getHeaderField("Location");
                c.disconnect();
                boolean api = next != null && next.startsWith("https://api.github.com/");
                c = connect(next, api ? token : "", api ? accept : BINARY, 30_000);
                code = c.getResponseCode();
            }
            if (code != 200) throw new Refused(code);
            long size = c.getContentLengthLong() > 0 ? c.getContentLengthLong() : expected;
            byte[] data;
            try (InputStream in = c.getInputStream()) {
                data = readAll(in, size, progress);
            }
            if (expected > 0 && data.length != expected) throw new Refused(200, data.length);
            return data;
        } finally {
            c.disconnect();
        }
    }

    /**
     * Crea un file nel repository (PUT dell'API «contents», token nella forma «Bearer …»). Restituisce il codice HTTP:
     * le risposte (201 creato, 422 già presente…) le valuta chi chiama. {@code contentType} e {@code userAgent} come li
     * mandava ogni file prima (i log con «MG4Launcher» e il charset, l'audio della voce senza).
     */
    static int createFile(String url, String token, byte[] json, String contentType, boolean userAgent) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setRequestMethod("PUT");
            c.setConnectTimeout(15_000);
            c.setReadTimeout(30_000);
            c.setDoOutput(true);
            c.setRequestProperty("Authorization", "Bearer " + token);
            c.setRequestProperty("Accept", JSON);
            if (userAgent) c.setRequestProperty("User-Agent", USER_AGENT);
            c.setRequestProperty("Content-Type", contentType);
            try (OutputStream o = c.getOutputStream()) {
                o.write(json);
            }
            return c.getResponseCode();
        } finally {
            c.disconnect();
        }
    }

    /** tutto il flusso; con {@code size} > 0 avvisa {@code progress} a ogni 5% in più */
    private static byte[] readAll(InputStream in, long size, Progress progress) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(size > 0 && size < Integer.MAX_VALUE ? (int) size : 64 * 1024);
        byte[] buf = new byte[64 * 1024];
        long got = 0, told = 0;
        for (int n; (n = in.read(buf)) > 0; ) {
            out.write(buf, 0, n);
            got += n;
            if (progress != null && size > 0 && got - told > size / 20) {
                told = got;
                progress.percent((int) Math.min(100, got * 100 / size));
            }
        }
        return out.toByteArray();
    }
}

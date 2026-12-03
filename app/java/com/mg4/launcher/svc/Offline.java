package com.mg4.launcher.svc;

import android.os.SystemClock;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

/**
 * Rete assente (riscritto da capo il 17/11/2026). L'auto passa spesso ore senza Internet: invece di far riprovare ogni
 * servizio per conto suo (log, aggiornamenti, loghi), un errore di rete apre una pausa comune che raddoppia a ogni
 * nuovo errore (1, 2, 4… fino a 60 minuti) e finisce al primo collegamento riuscito. Nel log una sola riga,
 * «rete.offline», al posto di un errore per ogni tentativo.
 * <p>Le pause si contano sull'orologio di sistema che non salta (elapsedRealtime): l'ora dell'auto può cambiare di
 * colpo quando arriva quella del GPS.
 */
public final class Offline {
    private static final long FIRST_PAUSE = 60_000L, LONGEST_PAUSE = 3_600_000L;

    private static long pauseEnd;            // elapsedRealtime in cui si può riprovare
    private static long nextPause = FIRST_PAUSE;
    private static long downSince;           // ora vera del primo errore, solo per il log
    private static int errors;
    private static String lastCause = "";
    private static final Set<String> services = new TreeSet<>();

    private Offline() { }

    /**
     * Errore di rete vero (nome non risolto, connessione rifiutata o caduta, tempo scaduto, TLS interrotto)? Un
     * certificato rifiutato no: di solito è l'orologio dell'auto sbagliato, e va visto come errore a sé.
     */
    public static boolean isNetError(Throwable e) {
        boolean net = false;
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof java.security.cert.CertificateException
                    || t instanceof java.security.cert.CertPathValidatorException) return false;
            if (t instanceof java.net.UnknownHostException || t instanceof java.net.SocketException
                    || t instanceof java.net.SocketTimeoutException || t instanceof java.net.NoRouteToHostException
                    || t instanceof javax.net.ssl.SSLException) net = true;   // ConnectException è una SocketException
        }
        return net;
    }

    /** si può andare in rete adesso? (false durante la pausa) */
    public static synchronized boolean canTry() {
        return SystemClock.elapsedRealtime() >= pauseEnd;
    }

    /**
     * Un'operazione di rete è fallita. Se è un errore di rete allunga la pausa, aggiorna il log e restituisce true
     * (il chiamante non scrive altro); se è un altro errore restituisce false e non cambia niente.
     */
    public static synchronized boolean failed(String service, Throwable e) {
        if (!isNetError(e)) return false;
        long now = SystemClock.elapsedRealtime();
        if (errors++ == 0) downSince = System.currentTimeMillis();
        services.add(service);
        Throwable root = e;
        while (root.getCause() != null) root = root.getCause();
        lastCause = root == e ? e.getClass().getSimpleName() : e.getClass().getSimpleName() + " ← " + root.getClass().getSimpleName();
        if (now >= pauseEnd) {   // errori durante una pausa già aperta non la allungano
            pauseEnd = now + nextPause;
            nextPause = Math.min(LONGEST_PAUSE, nextPause * 2);
        }
        long retryAt = System.currentTimeMillis() + (pauseEnd - now);
        Diag.put("rete.offline", "sì dalle " + clock(downSince) + " · " + errors + " tentativi falliti ("
                + String.join(", ", services) + ") · ultimo errore " + lastCause + " · prossimo tentativo alle " + clock(retryAt));
        return true;
    }

    /** Un'operazione di rete è riuscita: fine della pausa e pause di nuovo brevi. */
    public static synchronized void ok() {
        if (errors == 0) return;
        Diag.put("rete.offline", "no · tornata alle " + clock(System.currentTimeMillis()) + " dopo " + errors
                + " tentativi falliti (dalle " + clock(downSince) + ")");
        errors = 0;
        pauseEnd = 0;
        nextPause = FIRST_PAUSE;
        services.clear();
    }

    private static String clock(long t) {
        return new SimpleDateFormat("HH:mm", Locale.ROOT).format(new Date(t));
    }
}

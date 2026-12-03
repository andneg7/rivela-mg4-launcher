package com.mg4.launcher.svc;

import java.lang.reflect.Method;

/**
 * Assistente vocale: ponte sottile verso Vosk (org.vosk, libvosk.so). Tutto per riflessione, con i metodi cercati una
 * volta sola: così il launcher si compila anche senza tools/lib (APK senza librerie, e allora {@link #presente} è false).
 * Un solo modello e un solo riconoscitore alla volta; si usa da un thread per volta (quello del microfono).
 */
final class VoceVosk {
    private static Method accept, result, finalResult, reset, closeRec, closeModel, findWord;
    private static java.lang.reflect.Constructor<?> newModel, newRec;
    private static Object findFn;
    private static Boolean presente;

    private Object model, rec;
    private String grammatica;
    /**
     * Riconoscitori già pronti, uno per grammatica (parola di attivazione e comandi): costruire quello dei comandi
     * costa ~1,2 s in auto (log del 14/11), e prima si ricostruiva a ogni passaggio «Ciao MG» → comando.
     */
    private final java.util.HashMap<String, Object> pronti = new java.util.HashMap<>();
    private static final java.util.regex.Pattern PAROLA =
            java.util.regex.Pattern.compile("\"conf\"\\s*:\\s*([0-9.]+)[^}]*?\"word\"\\s*:\\s*\"([^\"]*)\"");
    /** parole dell'ultimo risultato con la loro sicurezza (0..1), per il log; "" se nessuna */
    String parole = "";

    /** true se le librerie di Vosk sono nell'APK e si caricano. */
    static synchronized boolean presente() {
        if (presente == null) {
            try {
                Class<?> m = Class.forName("org.vosk.Model"), r = Class.forName("org.vosk.Recognizer");
                newModel = m.getConstructor(String.class);
                closeModel = m.getMethod("close");
                newRec = r.getConstructor(m, float.class, String.class);
                accept = r.getMethod("acceptWaveForm", short[].class, int.class);
                result = r.getMethod("getResult");
                finalResult = r.getMethod("getFinalResult");
                reset = r.getMethod("reset");
                closeRec = r.getMethod("close");
                Class.forName("org.vosk.LibVosk").getMethod("vosk_set_log_level", int.class).invoke(null, -1);
                presente = true;
            } catch (Throwable e) {
                Diag.put("voce.librerie", e instanceof ClassNotFoundException ? "non incluse in questo APK" : "errore: " + causa(e));
                presente = false;
            }
        }
        return presente;
    }

    boolean caricato() {
        return model != null;
    }

    /** Carica il modello dalla cartella (bloccante: qualche decimo di secondo, ~130 MB di memoria). */
    void carica(String dir) throws Exception {
        if (model == null) model = nuovo(newModel, dir);
    }

    /** Prepara (o riusa) il riconoscitore a 16 kHz per questa grammatica. */
    void grammatica(String g) throws Exception {
        if (rec == null || !g.equals(grammatica)) {
            Object r = pronti.get(g);
            if (r == null) {
                // al massimo due (parola + comandi): una grammatica dei comandi vecchia (rubrica cambiata) si chiude
                if (pronti.size() >= 2) {
                    for (java.util.Iterator<java.util.Map.Entry<String, Object>> it = pronti.entrySet().iterator(); it.hasNext(); ) {
                        java.util.Map.Entry<String, Object> e = it.next();
                        if (e.getValue() != rec) {
                            closeRec.invoke(e.getValue());
                            it.remove();
                            break;
                        }
                    }
                }
                r = nuovo(newRec, model, 16000f, g);
                try {   // tempi e sicurezza di ogni parola nel risultato (diagnosi)
                    r.getClass().getMethod("setWords", boolean.class).invoke(r, true);
                } catch (Throwable ignored) {
                }
                pronti.put(g, r);
            }
            rec = r;
            grammatica = g;
        }
        reset.invoke(rec);
        parole = "";
    }

    /** Dà al riconoscitore un pezzo di audio; true quando sente la fine della frase. */
    boolean ascolta(short[] buf, int n) throws Exception {
        return (Boolean) accept.invoke(rec, buf, n);
    }

    /** Testo dopo una fine frase ({@code ultimo} = false) o a fine ascolto ({@code ultimo} = true). */
    String testo(boolean ultimo) throws Exception {
        String j = (String) (ultimo ? finalResult : result).invoke(rec);
        // sicurezza di ogni parola: "conf" : 0.83 … "word" : "clima"
        StringBuilder pw = new StringBuilder();
        java.util.regex.Matcher m = PAROLA.matcher(j);
        while (m.find()) pw.append(m.group(2)).append(' ').append(m.group(1), 0, Math.min(4, m.group(1).length())).append(" · ");
        if (pw.length() > 0) parole = pw.toString();
        // {"text" : "…"}: niente parser JSON per una riga sola
        int k = j.indexOf("\"text\""), a = k < 0 ? -1 : j.indexOf('"', j.indexOf(':', k) + 1), b = a < 0 ? -1 : j.indexOf('"', a + 1);
        return b < 0 ? "" : j.substring(a + 1, b).trim();
    }

    /** true se il modello conosce la parola (per i nomi dei contatti); true anche se non si riesce a chiedere. */
    boolean conosce(String parola) {
        try {
            if (findFn == null) {
                Object lib = Class.forName("com.sun.jna.NativeLibrary").getMethod("getInstance", String.class).invoke(null, "vosk");
                findFn = lib.getClass().getMethod("getFunction", String.class).invoke(lib, "vosk_model_find_word");
                findWord = findFn.getClass().getMethod("invokeInt", Object[].class);
            }
            return (Integer) findWord.invoke(findFn, (Object) new Object[]{model, parola}) >= 0;
        } catch (Throwable e) {
            return true;
        }
    }

    /** Libera riconoscitore e modello (la memoria torna al sistema). */
    void libera() {
        for (Object r : pronti.values()) {
            try {
                closeRec.invoke(r);
            } catch (Throwable ignored) {
            }
        }
        pronti.clear();
        try {
            if (model != null) closeModel.invoke(model);
        } catch (Throwable ignored) {
        }
        rec = null;
        model = null;
        grammatica = null;
    }

    private static Object nuovo(java.lang.reflect.Constructor<?> c, Object... a) throws Exception {
        try {
            return c.newInstance(a);
        } catch (java.lang.reflect.InvocationTargetException e) {
            throw e.getCause() instanceof Exception ? (Exception) e.getCause() : e;
        }
    }

    static String causa(Throwable e) {
        Throwable c = e instanceof java.lang.reflect.InvocationTargetException && e.getCause() != null ? e.getCause() : e;
        return c.getClass().getSimpleName() + (c.getMessage() == null ? "" : ": " + c.getMessage());
    }
}

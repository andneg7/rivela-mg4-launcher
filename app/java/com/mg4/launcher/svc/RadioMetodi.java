package com.mg4.launcher.svc;

import android.content.Context;
import android.content.pm.ApplicationInfo;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Chat D, preferiti della radio FM/DAB, passo 1 (solo diagnostica).
 *
 * Il launcher legge i preferiti dal servizio radio dell'auto (IRadioAppService, codice 7) ma non sa ancora quale
 * comando li salva. Qui, una volta per avvio e in un thread a parte, si apre in sola lettura il programma del servizio
 * radio installato sull'unità (gli APK di sistema sono leggibili da tutte le app) e si scrivono nel log i codici dei
 * comandi ({@code TRANSACTION_*} dello Stub generato da AIDL) con nomi e argomenti dei metodi dell'interfaccia.
 * Nessun comando viene mandato alla radio: si caricano solo l'interfaccia e il suo Stub (classi generate da AIDL, che
 * non hanno codice proprio all'avvio) per leggerne le costanti e le firme. Log: {@code radio.metodi},
 * {@code radio.metodi.esito}.
 */
public final class RadioMetodi {
    private static final String IFACE = "com.saicmotor.sdk.radio.IRadioAppService";
    private static final String[] PACKAGES = {"com.saicmotor.service.radio", "com.saicmotor.hmi.radio"};
    private static volatile boolean started;

    private RadioMetodi() { }

    public static void logOnce(Context c) {
        if (started) return;
        started = true;
        final Context app = c.getApplicationContext();
        Thread t = new Thread(() -> {
            try {
                run(app);
            } catch (Throwable e) {
                Diag.put("radio.metodi.esito", "errore: " + e);
            }
        }, "radio-metodi");
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    private static void run(Context c) {
        StringBuilder why = new StringBuilder();
        for (String pkg : PACKAGES) {
            String apk, path;
            try {
                ApplicationInfo ai = c.getPackageManager().getApplicationInfo(pkg, 0);
                apk = ai.sourceDir;
                // librerie condivise dichiarate dall'app (i tipi degli argomenti potrebbero stare lì)
                StringBuilder p = new StringBuilder(apk);
                if (ai.sharedLibraryFiles != null) for (String f : ai.sharedLibraryFiles) p.append(java.io.File.pathSeparator).append(f);
                path = p.toString();
            } catch (Throwable e) {
                why.append(pkg).append(": non installato; ");
                continue;
            }
            try {
                // genitore = caricatore di sistema: le classi del launcher non si mescolano con quelle della radio
                ClassLoader cl = new dalvik.system.PathClassLoader(path, ClassLoader.getSystemClassLoader().getParent());
                Class<?> iface = Class.forName(IFACE, false, cl);
                Class<?> stub = Class.forName(IFACE + "$Stub", false, cl);
                String out = describe(iface, stub);
                Diag.put("radio.metodi", out);
                Diag.put("radio.metodi.esito", "letti da " + pkg + " (" + apk.substring(apk.lastIndexOf('/') + 1) + ")");
                preferitiDettaglio(iface);
                return;
            } catch (Throwable e) {
                why.append(pkg).append(": ").append(e.getClass().getSimpleName()).append(' ').append(e.getMessage()).append("; ");
            }
        }
        Diag.put("radio.metodi.esito", "non letti: " + why);
    }

    /**
     * Passo 1 dei preferiti, ancora solo lettura: i campi di RadioBean (per sapere cosa viene scritto con addCollection).
     * Log: {@code radio.preferiti.bean}. (La lettura del file dex dell'APK, {@code radio.preferiti.dex}, è stata tolta il
     * 22/11/2026 con la sonda RadioDex: il risultato era già nei log del 17/11.)
     */
    private static void preferitiDettaglio(Class<?> iface) {
        try {
            Class<?> bean = iface.getMethod("getCurrentRadioInfo").getReturnType();
            StringBuilder sb = new StringBuilder(bean.getName());
            for (Field f : bean.getDeclaredFields()) {
                if (f.isSynthetic()) continue;
                sb.append('\n').append(Modifier.isStatic(f.getModifiers()) ? "static " : "").append(f.getName()).append(": ").append(f.getType().getSimpleName());
            }
            Diag.put("radio.preferiti.bean", sb.toString());
        } catch (Throwable e) {
            Diag.put("radio.preferiti.bean", "errore: " + e);
        }
    }

    /** Una riga per comando, in ordine di codice: «7 getXxx(int) → List». */
    private static String describe(Class<?> iface, Class<?> stub) throws IllegalAccessException {
        // metodi dell'interfaccia per nome (con più firme se ci sono overload)
        Map<String, List<Method>> byName = new HashMap<>();
        for (Method m : iface.getDeclaredMethods()) {
            List<Method> l = byName.get(m.getName());
            if (l == null) byName.put(m.getName(), l = new ArrayList<>());
            l.add(m);
        }
        TreeMap<Integer, String> lines = new TreeMap<>();
        for (Field f : stub.getDeclaredFields()) {
            if (!f.getName().startsWith("TRANSACTION_") || f.getType() != int.class || !Modifier.isStatic(f.getModifiers())) continue;
            f.setAccessible(true);
            // codice della transazione, lo stesso numero che il launcher passa a Rpc.call (es. 7 = preferiti)
            int code;
            try {
                code = f.getInt(null);
            } catch (Throwable e) {
                continue;
            }
            String name = f.getName().substring("TRANSACTION_".length());
            List<Method> ms = byName.remove(name);
            lines.put(code, code + " " + (ms == null ? name + "(?)" : sig(ms)));
        }
        StringBuilder sb = new StringBuilder();
        sb.append(lines.size()).append(" comandi");
        for (String s : lines.values()) sb.append('\n').append(s);
        // metodi senza codice (es. nomi offuscati): almeno le firme
        if (!byName.isEmpty()) {
            sb.append("\nsenza codice:");
            for (List<Method> ms : byName.values()) sb.append('\n').append(sig(ms));
        }
        return sb.toString();
    }

    private static String sig(List<Method> ms) {
        StringBuilder sb = new StringBuilder();
        for (Method m : ms) {
            if (sb.length() > 0) sb.append(" | ");
            sb.append(m.getName()).append('(');
            Class<?>[] p = m.getParameterTypes();
            for (int i = 0; i < p.length; i++) {
                if (i > 0) sb.append(", ");
                sb.append(p[i].getSimpleName());
            }
            sb.append(") → ").append(m.getReturnType().getSimpleName());
        }
        return sb.toString();
    }
}

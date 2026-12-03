package com.mg4.launcher.svc;

import android.content.Context;

/**
 * 1.0.1.141: canale dei log (repository + token) che resta anche dopo gli aggiornamenti OTA.
 * L'APK di un tester esterno è compilato con il suo canale (build.sh: LOG_REPO/LOG_TOKEN); al primo avvio lo salva
 * (token cifrato con SecretStore). Gli APK dell'OTA hanno il canale di serie: se c'è un canale salvato, vale quello.
 * Così il tester riceve gli aggiornamenti e i suoi log restano nel suo repository.
 */
final class LogChannel {
    /** Canale di serie (build.sh senza LOG_REPO). */
    private static final String DEFAULT_REPO = "";
    private static final String PREF_REPO = "log_canale_repo";
    private static final String SECRET = "log_canale_token";

    private static volatile String repo = LogConfig.REPO;
    private static volatile String token = null;
    private static volatile boolean ready;

    private LogChannel() { }

    static synchronized void init(Context c) {
        if (ready) return;
        Context app = c.getApplicationContext();
        android.content.SharedPreferences sp = app.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE);
        String builtTok = LogConfig.token();
        String origin;
        if (!DEFAULT_REPO.equals(LogConfig.REPO) && !LogConfig.REPO.isEmpty() && builtTok.length() > 10) {
            // APK del tester: salva il suo canale per le versioni che arriveranno con l'OTA
            if (!LogConfig.REPO.equals(sp.getString(PREF_REPO, "")) || !builtTok.equals(SecretStore.get(app, SECRET))) {
                SecretStore.put(app, SECRET, builtTok);
                sp.edit().putString(PREF_REPO, LogConfig.REPO).apply();
            }
            repo = LogConfig.REPO;
            token = builtTok;
            origin = "apk tester, salvato";
        } else {
            String savedRepo = sp.getString(PREF_REPO, "");
            String savedTok = savedRepo.isEmpty() ? "" : SecretStore.get(app, SECRET);
            if (!savedRepo.isEmpty() && savedTok.length() > 10) {
                repo = savedRepo;
                token = savedTok;
                origin = "salvato";
            } else {
                repo = LogConfig.REPO;
                token = builtTok;
                origin = savedRepo.isEmpty() ? "di serie" : "di serie (token salvato illeggibile)";
            }
        }
        ready = true;
        Diag.put("log.canale", repo + " (" + origin + ")");   // mai il token
    }

    static String repo() {
        return repo;
    }

    static String token() {
        String t = token;
        return t != null ? t : LogConfig.token();
    }
}

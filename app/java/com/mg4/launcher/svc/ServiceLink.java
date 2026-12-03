package com.mg4.launcher.svc;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;

/**
 * Legame con un servizio dell'auto (riscritto da capo il 18/11/2026). Tiene il collegamento vivo da solo:
 * <ul>
 *   <li>se il collegamento non parte, riprova dopo 9 s;</li>
 *   <li>se il servizio muore, si ricollega dopo 3 s;</li>
 *   <li>se il servizio muore 3 volte in un minuto, ogni volta entro 6 s dal collegamento, lo considera «fragile» e lo
 *   lascia stare fino al prossimo avvio del launcher (è il caso della radio di alcuni firmware: meglio senza launcher
 *   che senza radio).</li>
 * </ul>
 * Nel log: {@code <nome>.bind}, {@code <nome>.stato} e, se fragile, l'errore {@code <nome>.protezione}.
 */
public final class ServiceLink implements ServiceConnection, IBinder.DeathRecipient {
    private static final long REBIND_AFTER_DEATH_MS = 3000, REBIND_AFTER_FAIL_MS = 9000;
    private static final long SHORT_LIFE_MS = 6000, FRAGILE_PERIOD_MS = 60_000;
    private static final int FRAGILE_AFTER = 3;

    private final Context app;
    private final Intent target;
    private final String tag;
    private final Handler main = new Handler(Looper.getMainLooper());

    private volatile IBinder service;
    private volatile boolean fragile;
    private boolean keep;
    private boolean create = true;
    private Runnable whenConnected;

    private long linkedAt;
    /** morti «brevi» nel periodo che comincia a {@link #periodStart} */
    private int shortDeaths;
    private long periodStart;

    /** Ultima chiamata del launcher a questo servizio: compare nel log se il servizio muore. */
    public volatile String lastCall = "";

    public ServiceLink(Context c, String name, Intent intent) {
        app = c.getApplicationContext();
        tag = name;
        target = intent;
    }

    public static Intent byAction(String pkg, String action) {
        Intent i = new Intent(action);
        i.setPackage(pkg);
        return i;
    }

    public static Intent byComponent(String pkg, String cls, String action) {
        Intent i = new Intent();
        i.setComponent(new ComponentName(pkg, cls));
        return action == null ? i : i.setAction(action);
    }

    /** false = collegarsi solo a un servizio già partito, senza avviarlo noi */
    public void setAutoCreate(boolean b) { create = b; }

    public void setOnConnected(Runnable r) { whenConnected = r; }

    /** il servizio, solo se è vivo */
    public IBinder binder() {
        IBinder s = service;
        return s != null && s.isBinderAlive() ? s : null;
    }

    public boolean isConnected() { return binder() != null; }

    /** true se il servizio moriva appena collegato: il launcher non lo usa più fino al prossimo avvio */
    public boolean fragile() { return fragile; }

    public void start() {
        if (fragile) return;
        keep = true;
        connect();
    }

    public void stop() {
        keep = false;
        main.removeCallbacksAndMessages(null);
        forget();
        release();
    }

    private void connect() {
        if (!keep) return;
        boolean ok = false;
        try {
            ok = app.bindService(target, this, create ? Context.BIND_AUTO_CREATE : 0);
        } catch (RuntimeException e) {
            Diag.error(tag, "bindService: " + e);
        }
        Diag.put(tag + ".bind", ok ? "ok" : "fallito");
        if (!ok) main.postDelayed(this::connect, REBIND_AFTER_FAIL_MS);
    }

    /** lascia il servizio attuale (senza avviso di morte: un servizio vecchio non deve azzerare quello nuovo) */
    private void forget() {
        IBinder s = service;
        service = null;
        if (s == null) return;
        try {
            s.unlinkToDeath(this, 0);
        } catch (RuntimeException ignored) {
            // già morto
        }
    }

    private void release() {
        try {
            app.unbindService(this);
        } catch (RuntimeException ignored) {
            // non era collegato
        }
    }

    @Override
    public void onServiceConnected(ComponentName name, IBinder b) {
        service = b;
        linkedAt = SystemClock.uptimeMillis();
        Diag.put(tag + ".stato", "collegato");
        try {
            b.linkToDeath(this, 0);
        } catch (Exception e) {
            Diag.error(tag, "linkToDeath: " + e);
        }
        Runnable r = whenConnected;
        if (r != null) r.run();
    }

    @Override
    public void onServiceDisconnected(ComponentName name) {
        service = null;
        Diag.put(tag + ".stato", "scollegato");
    }

    /** dal thread del binder */
    @Override
    public void binderDied() {
        service = null;
        String call = lastCall;
        Diag.put(tag + ".stato", call.isEmpty() ? "servizio riavviato" : "servizio riavviato (ultima chiamata: " + call + ")");
        if (diedYoung() && !fragile) {
            fragile = true;
            Diag.error(tag + ".protezione", "il servizio muore subito dopo il collegamento (" + shortDeaths
                    + " volte, ultima chiamata: " + call + "): il launcher non lo usa più fino al prossimo avvio");
        }
        if (fragile) keep = false;
        main.post(() -> {
            release();
            if (keep) main.postDelayed(this::connect, REBIND_AFTER_DEATH_MS);
        });
    }

    /** conta la morte se è arrivata poco dopo il collegamento; true quando sono troppe nello stesso minuto */
    private boolean diedYoung() {
        long now = SystemClock.uptimeMillis();
        if (now - linkedAt >= SHORT_LIFE_MS) return false;
        if (shortDeaths == 0 || now - periodStart > FRAGILE_PERIOD_MS) {
            shortDeaths = 0;
            periodStart = now;
        }
        return ++shortDeaths >= FRAGILE_AFTER;
    }
}

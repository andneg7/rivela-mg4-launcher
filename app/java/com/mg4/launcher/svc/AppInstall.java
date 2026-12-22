package com.mg4.launcher.svc;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;

/**
 * 1.0.1.96: scarica e installa un'app esterna da un indirizzo https, senza passare dalla schermata di Android
 * (INSTALL_PACKAGES con la firma platform, come gli aggiornamenti del launcher).
 * Prima di installare controlla che il file sia proprio l'app attesa: nome del pacchetto e impronta SHA-256 del
 * certificato di firma. Il file passa dalla cache del launcher e viene cancellato alla fine.
 */
public final class AppInstall {
    private static final String ACTION = "com.mg4.launcher.APP_INSTALL_RESULT";
    private static final String PERM_RESULT = "com.mg4.launcher.permission.INSTALL_RESULT";
    private static volatile boolean busy;

    public interface Listener {
        /** sul thread principale: byte scaricati su totale (totale -1 se sconosciuto) */
        void progress(long done, long total);

        /** sul thread principale: installazione in corso (scaricamento finito) */
        void installing();

        /** sul thread principale: ok = installata; why = motivo se non è riuscita */
        void done(boolean ok, String why);
    }

    private AppInstall() { }

    public static boolean busy() { return busy; }

    public static void run(Context c, String url, String pkg, String certSha256, Listener l) {
        final Context app = c.getApplicationContext();
        final Handler main = new Handler(Looper.getMainLooper());
        if (busy) {
            main.post(() -> l.done(false, "installazione già in corso"));
            return;
        }
        busy = true;
        new Thread(() -> {
            File f = new File(app.getCacheDir(), "installa-" + pkg + ".apk");
            try {
                download(url, f, main, l);
                String bad = check(app, f, pkg, certSha256);
                if (bad != null) throw new Exception(bad);
                main.post(l::installing);
                install(app, f, pkg, main, l);   // l'esito arriva dal ricevitore, che cancella il file
            } catch (Throwable e) {
                f.delete();
                busy = false;
                String why = e.getMessage() == null ? e.toString() : e.getMessage();
                Diag.error("app.installa", pkg + ": " + why);
                main.post(() -> l.done(false, why));
            }
        }, "mg4-installa").start();
    }

    public interface Result {
        /** sul thread principale: ok = installata; why = motivo se non è riuscita */
        void done(boolean ok, String why);
    }

    /**
     * 22/12/2026 (file manager): installa un APK scelto dall'utente. Si installa una copia nella cache, perché
     * alla fine il file usato viene cancellato; il file dell'utente resta dov'è.
     */
    public static void runFile(Context c, File source, String pkg, Result r) {
        final Context app = c.getApplicationContext();
        final Handler main = new Handler(Looper.getMainLooper());
        if (busy) {
            main.post(() -> r.done(false, "installazione già in corso"));
            return;
        }
        busy = true;
        final Listener l = new Listener() {
            @Override public void progress(long done, long total) { }
            @Override public void installing() { }
            @Override public void done(boolean ok, String why) { r.done(ok, why); }
        };
        new Thread(() -> {
            File f = new File(app.getCacheDir(), "installa-" + pkg + ".apk");
            try {
                try (InputStream in = new FileInputStream(source); OutputStream out = new FileOutputStream(f)) {
                    byte[] buf = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                String bad = check(app, f, pkg, null);
                if (bad != null) throw new Exception(bad);
                install(app, f, pkg, main, l);
            } catch (Throwable e) {
                f.delete();
                busy = false;
                String why = e.getMessage() == null ? e.toString() : e.getMessage();
                Diag.error("app.installa", pkg + ": " + why);
                main.post(() -> r.done(false, why));
            }
        }, "mg4-installa").start();
    }

    private static void download(String url, File f, Handler main, Listener l) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", "MG4Launcher");
        try {
            int code = c.getResponseCode();
            if (code != 200) throw new Exception("il server ha risposto " + code);
            final long total = c.getContentLength();
            long done = 0, lastTell = 0;
            byte[] buf = new byte[64 * 1024];
            try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(f)) {
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    done += n;
                    if (done - lastTell > 512 * 1024) {
                        lastTell = done;
                        final long d = done;
                        main.post(() -> l.progress(d, total));
                    }
                }
            }
            if (total > 0 && done != total) throw new Exception("scaricamento incompleto (" + done + "/" + total + " byte)");
            Diag.put("app.installa.scaricati", done + " byte");
        } finally {
            c.disconnect();
        }
    }

    /** null se il file è l'app attesa, altrimenti il motivo. */
    @SuppressWarnings("deprecation")
    private static String check(Context app, File f, String pkg, String certSha256) throws Exception {
        PackageInfo pi = app.getPackageManager().getPackageArchiveInfo(f.getAbsolutePath(), PackageManager.GET_SIGNATURES);
        if (pi == null) return "il file scaricato non è un'app valida";
        if (!pkg.equals(pi.packageName)) return "il file scaricato è un'altra app (" + pi.packageName + ")";
        if (certSha256 != null) {
            Signature[] ss = pi.signatures;
            if (ss == null || ss.length != 1) return "firma dell'app non leggibile";
            byte[] d = MessageDigest.getInstance("SHA-256").digest(ss[0].toByteArray());
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02X", b));
            if (!sb.toString().equalsIgnoreCase(certSha256.replace(":", ""))) return "la firma dell'app non è quella attesa";
        }
        Diag.put("app.installa.verifica", pkg + " " + pi.versionName + " (" + pi.versionCode + "): pacchetto e firma ok");
        return null;
    }

    private static void install(Context app, File f, String pkg, Handler main, Listener l) throws Exception {
        PackageInstaller pi = app.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams p = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        p.setAppPackageName(pkg);
        p.setSize(f.length());
        // come per gli aggiornamenti del launcher: memoria interna esplicita (il firmware MG blocca l'archivio "automatico")
        p.setInstallLocation(PackageInfo.INSTALL_LOCATION_INTERNAL_ONLY);
        try {
            java.lang.reflect.Field fl = PackageInstaller.SessionParams.class.getField("installFlags");
            fl.setInt(p, fl.getInt(p) | 0x2 | 0x10);   // INSTALL_REPLACE_EXISTING + INSTALL_INTERNAL
        } catch (Throwable t) {
            Diag.error("app.installa.flag", t.toString());
        }
        final int id = pi.createSession(p);
        final String action = ACTION + "." + pkg;
        final BroadcastReceiver rc = new BroadcastReceiver() {
            @Override public void onReceive(Context ctx, Intent i) {
                int st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
                String msg = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                Diag.put("app.installa.esito", pkg + ": stato " + st + (msg == null ? "" : " " + msg));
                if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {   // il sistema vuole la sua conferma
                    Object x = i.getParcelableExtra(Intent.EXTRA_INTENT);
                    if (x instanceof Intent) {
                        try {
                            ctx.startActivity(((Intent) x).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                            return;   // l'esito arriva dopo la conferma
                        } catch (Exception ignored) {
                        }
                    }
                }
                try {
                    ctx.unregisterReceiver(this);
                } catch (Exception ignored) {
                }
                f.delete();
                busy = false;
                boolean ok = st == PackageInstaller.STATUS_SUCCESS;
                main.post(() -> l.done(ok, ok ? null : (msg == null ? "errore " + st : msg)));
            }
        };
        try (PackageInstaller.Session s = pi.openSession(id)) {
            try (OutputStream os = s.openWrite("base.apk", 0, f.length()); InputStream in = new FileInputStream(f)) {
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
                s.fsync(os);
            }
            app.registerReceiver(rc, new IntentFilter(action), PERM_RESULT, null);
            PendingIntent cb = PendingIntent.getBroadcast(app, id, new Intent(action).setPackage(app.getPackageName()),
                    PendingIntent.FLAG_UPDATE_CURRENT);
            s.commit(cb.getIntentSender());
        } catch (Exception e) {
            // installazione non partita: si toglie il receiver e si butta la sessione, poi l'errore va al chiamante
            undo(() -> app.unregisterReceiver(rc));
            undo(() -> pi.abandonSession(id));
            throw e;
        }
    }

    /** passo di pulizia dopo un errore: se fallisce anche lui (receiver mai registrato, sessione già chiusa) va bene così */
    private static void undo(Runnable step) {
        try {
            step.run();
        } catch (Exception alreadyDone) {
            // niente da togliere
        }
    }
}

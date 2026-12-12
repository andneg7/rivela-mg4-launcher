package com.mg4.launcher;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.mg4.launcher.svc.AppInstall;
import com.mg4.launcher.svc.AuroraStore;
import com.mg4.launcher.svc.Diag;
import com.mg4.launcher.svc.Metrolist;
import com.mg4.launcher.svc.Mg4Link;
import com.mg4.launcher.ui.Ui;

/**
 * 1.0.1.100: Netflix e Prime Video dall'elenco delle app (alias NetflixActivity / PrimeVideoActivity).
 * Se l'app è installata si apre subito (schermo intero, solo Wi-Fi e blocco in marcia li gestisce VideoGuard).
 * Se manca: spiegazione e installazione tramite Aurora Store (vedi {@link AuroraStore}).
 */
public final class StreamingActivity extends Activity {
    private static final int WHITE = 0xFFFFFFFF, SUB = 0xB3FFFFFF, BG = 0xFF0E0E12;
    private String name, pkg;
    /** 27/11/2026: Metrolist si installa direttamente (APK ufficiale da GitHub, vedi {@link Metrolist}), senza Aurora */
    private boolean direct;
    private TextView status;
    private View action;
    /** 01/12/2026: MG4Link (vedi {@link Mg4Link}): la pagina resta sempre aperta, con la versione installata e l'ultima */
    private boolean mg4;
    private Mg4Link.Release release;
    private boolean releaseRead;
    private TextView version;
    private View open;
    private boolean busy;

    private int dp(float v) { return Ui.dp(this, v); }

    private static String tr(String it, String en) { return L.it() ? it : en; }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        String cls = getComponentName().getClassName();
        if (cls.endsWith("MetrolistActivity")) {
            name = "Metrolist";
            pkg = Metrolist.PKG;
            direct = true;
        } else if (cls.endsWith("Mg4LinkActivity")) {
            name = "MG4Link";
            pkg = Mg4Link.PKG;
            direct = true;
            mg4 = true;
        } else if (cls.endsWith("PrimeVideoActivity")) {
            name = "Prime Video";
            pkg = "com.amazon.avod.thirdpartyclient";
        } else {
            name = "Netflix";
            pkg = "com.netflix.mediaclient";
        }
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        if (!mg4 && openApp()) {
            finish();
            return;
        }
        build();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!busy && !mg4 && name != null && status != null && openApp()) finish();   // installata nel frattempo
        else if (status != null && !busy) refresh();
    }

    private boolean openApp() {
        try {
            PackageManager pm = getPackageManager();
            Intent i = pm.getLaunchIntentForPackage(pkg);
            if (i == null) i = pm.getLeanbackLaunchIntentForPackage(pkg);
            if (i == null) return false;
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            logNative(pm);
            startActivity(i);
            Diag.put("streaming.apri", pkg);
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    // Diagnostica: architettura dell'unità e librerie native dell'app che si apre (per i crash all'avvio)
    private void logNative(PackageManager pm) {
        try {
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            String primary = "?";
            try {
                // primaryCpuAbi non è nell'API pubblica: lettura per reflection
                Object v = ApplicationInfo.class.getField("primaryCpuAbi").get(ai);
                primary = String.valueOf(v);
            } catch (Throwable e) {
                // campo non presente su questa versione: resta «?»
            }
            StringBuilder libs = new StringBuilder();
            if (ai.nativeLibraryDir != null) {
                String[] names = new java.io.File(ai.nativeLibraryDir).list();
                if (names != null) for (String n : names) libs.append(n).append(' ');
            }
            String[] splits = ai.splitSourceDirs;
            Diag.put("streaming.nativo", pkg + ": unità " + java.util.Arrays.toString(Build.SUPPORTED_ABIS)
                    + " · app " + primary + " · split " + (splits == null ? 0 : splits.length)
                    + " · librerie " + (libs.length() == 0 ? "nessuna" : libs.toString().trim()));
        } catch (Throwable e) {
            Diag.put("streaming.nativo", pkg + ": errore " + e);
        }
    }

    private void build() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(BG);
        LinearLayout b = new LinearLayout(this);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(140), 0, dp(140), 0);
        ImageView iv = new ImageView(this);
        iv.setImageResource(mg4 ? R.drawable.ic_projection : direct ? R.drawable.ic_music : R.drawable.ic_play);
        iv.setColorFilter(SUB);
        b.addView(iv, new LinearLayout.LayoutParams(dp(64), dp(64)));
        TextView t1 = new TextView(this);
        t1.setText(mg4 ? name : tr(name + " non è installata", name + " is not installed"));
        t1.setTextColor(WHITE);
        t1.setTextSize(30);
        t1.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams l1 = new LinearLayout.LayoutParams(-2, -2);
        l1.topMargin = dp(16);
        b.addView(t1, l1);
        if (mg4) {
            TextView w = new TextView(this);
            w.setText(tr("Sostituisce Android Auto di serie", "Replaces the stock Android Auto"));
            w.setTextColor(0xFFFFB74D);
            w.setTextSize(22);
            w.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams lw = new LinearLayout.LayoutParams(-2, -2);
            lw.topMargin = dp(8);
            b.addView(w, lw);
        }
        TextView t2 = new TextView(this);
        if (mg4) t2.setText(tr("MG4Link è un'app gratuita e a codice aperto che prende il posto di Android Auto di serie: "
                        + "a tutto schermo, anche con gli adattatori senza fili. Il launcher scarica l'app ufficiale dalla pagina "
                        + "GitHub dell'autore, controlla che sia quella originale e la installa sopra Android Auto di serie. "
                        + "Prima di installare scollega il telefono. Per tornare ad Android Auto di serie: in MG4Link, "
                        + "Settings › About › «Go back to the car's Android Auto». Serve internet (Wi-Fi o hotspot del telefono).",
                "MG4Link is a free, open-source app that takes the place of the stock Android Auto: full screen, also with "
                        + "wireless adapters. The launcher downloads the official app from the author's GitHub page, checks it is "
                        + "the original and installs it over the stock Android Auto. Unplug the phone before installing. To go "
                        + "back to the stock Android Auto: in MG4Link, Settings › About › \"Go back to the car's Android Auto\". "
                        + "Internet is needed (Wi-Fi or phone hotspot)."));
        else if (direct) t2.setText(tr("Metrolist è un lettore di YouTube Music gratuito e a codice aperto. Il launcher scarica "
                        + "l'app ufficiale dalla pagina GitHub del progetto, controlla che sia quella originale e la installa. "
                        + "Serve internet (Wi-Fi o hotspot del telefono).",
                "Metrolist is a free, open-source YouTube Music player. The launcher downloads the official app from the "
                        + "project's GitHub page, checks it is the original and installs it. Internet is needed (Wi-Fi or phone hotspot)."));
        else t2.setText(tr(name + " non si scarica direttamente: si prende da Google Play con Aurora Store, un'app a codice aperto "
                        + "che funziona senza i servizi Google. Accedi in Aurora come «anonimo», cerca l'app e installala. "
                        + "La qualità dipende dalla protezione dell'unità: probabilmente al massimo SD. "
                        + "Funziona solo con il Wi-Fi e ad auto in P.",
                name + " has no direct download: it comes from Google Play through Aurora Store, an open-source app that works "
                        + "without Google services. Sign in to Aurora as \"anonymous\", find the app and install it. "
                        + "Quality depends on the unit's protection: probably SD at most. Works only on Wi-Fi and in P."));
        t2.setTextColor(SUB);
        t2.setTextSize(21);
        t2.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams l2 = new LinearLayout.LayoutParams(-2, -2);
        l2.topMargin = dp(12);
        b.addView(t2, l2);
        if (mg4) {
            version = new TextView(this);
            version.setTextColor(WHITE);
            version.setTextSize(22);
            version.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams lv = new LinearLayout.LayoutParams(-2, -2);
            lv.topMargin = dp(16);
            b.addView(version, lv);
        }
        action = pill("", v -> act());
        LinearLayout.LayoutParams l3 = new LinearLayout.LayoutParams(-2, dp(64));
        l3.topMargin = dp(28);
        if (mg4) {
            // due pillole affiancate: installa/aggiorna e apri
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER);
            row.addView(action, new LinearLayout.LayoutParams(-2, dp(64)));
            open = pill(tr("Apri MG4Link", "Open MG4Link"), v -> openApp());
            LinearLayout.LayoutParams lo = new LinearLayout.LayoutParams(-2, dp(64));
            lo.leftMargin = dp(24);
            row.addView(open, lo);
            b.addView(row, l3);
        } else {
            b.addView(action, l3);
        }
        status = new TextView(this);
        status.setTextColor(WHITE);
        status.setTextSize(22);
        status.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams l4 = new LinearLayout.LayoutParams(-2, -2);
        l4.topMargin = dp(20);
        b.addView(status, l4);
        root.addView(b, new FrameLayout.LayoutParams(-1, -1));
        TextView x = new TextView(this);
        x.setText("✕");
        x.setTextColor(WHITE);
        x.setTextSize(26);
        x.setGravity(Gravity.CENTER);
        GradientDrawable xb = new GradientDrawable();
        xb.setShape(GradientDrawable.OVAL);
        xb.setColor(0x24FFFFFF);
        x.setBackground(xb);
        x.setOnClickListener(v -> finish());
        FrameLayout.LayoutParams lx = new FrameLayout.LayoutParams(dp(64), dp(64), Gravity.TOP | Gravity.START);
        lx.setMargins(dp(16), dp(12), 0, 0);
        root.addView(x, lx);
        setContentView(root);
        refresh();
        if (mg4) {
            Diag.put("streaming.proposta", pkg + " (MG4Link, installata: " + Mg4Link.installedVersion(this) + ")");
            Mg4Link.latest(r -> {
                release = r;
                releaseRead = true;
                if (!isFinishing() && !isDestroyed() && !busy) refresh();
            });
        } else if (direct) Diag.put("streaming.proposta", pkg + " (installazione diretta)");
        else Diag.put("streaming.proposta", pkg + (AuroraStore.installed(this) ? " (Aurora presente)" : " (Aurora assente)"));
    }

    private void refresh() {
        if (mg4) {
            refreshMg4();
            return;
        }
        if (direct) {
            ((TextView) action).setText(tr("Installa " + name, "Install " + name));
            action.setVisibility(View.VISIBLE);
            status.setText("");
            return;
        }
        ((TextView) action).setText(AuroraStore.installed(this)
                ? tr("Apri " + name + " in Aurora Store", "Open " + name + " in Aurora Store")
                : tr("Installa Aurora Store", "Install Aurora Store"));
        action.setVisibility(View.VISIBLE);
        status.setText("");
    }

    /** MG4Link: versione installata, ultima versione e pillole adatte */
    private void refreshMg4() {
        String inst = Mg4Link.installedVersion(this);
        String latest = release == null
                ? (releaseRead ? tr("ultima versione non trovata (serve internet)", "latest version not found (internet needed)")
                        : tr("ricerca dell'ultima versione…", "looking for the latest version…"))
                : tr("ultima: ", "latest: ") + release.version;
        version.setText(tr("Installato ora: ", "Installed now: ")
                + (inst == null ? tr("Android Auto di serie", "stock Android Auto") : "MG4Link " + inst) + "   ·   " + latest);
        boolean current = release != null && Mg4Link.upToDate(inst, release.version);
        String v = release == null ? "" : " " + release.version;
        ((TextView) action).setText(current ? tr("MG4Link aggiornato", "MG4Link up to date")
                : inst == null ? tr("Installa MG4Link", "Install MG4Link") + v : tr("Aggiorna a", "Update to") + v);
        action.setAlpha(current ? 0.5f : 1f);
        // senza l'ultima versione: con Android Auto di serie si propone la versione verificata, con MG4Link si aspetta
        action.setVisibility(releaseRead && (release != null || inst == null) ? View.VISIBLE : View.GONE);
        open.setVisibility(inst != null ? View.VISIBLE : View.GONE);
        status.setText("");
    }

    private TextView pill(String text, View.OnClickListener l) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(WHITE);
        t.setTextSize(22);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(40), 0, dp(40), 0);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF3949AB);
        bg.setCornerRadius(dp(32));
        t.setBackground(bg);
        t.setOnClickListener(l);
        return t;
    }

    private void act() {
        if (busy) return;
        if (mg4) {
            String inst = Mg4Link.installedVersion(this);
            if (release != null && Mg4Link.upToDate(inst, release.version)) return;
            installMg4();
            return;
        }
        if (direct) {
            installDirect();
            return;
        }
        if (AuroraStore.installed(this)) {
            AuroraStore.openDetails(this, pkg);
            return;
        }
        busy = true;
        action.setVisibility(View.GONE);
        status.setText(tr("Scaricamento di Aurora Store…", "Downloading Aurora Store…"));
        AuroraStore.install(this, new AppInstall.Listener() {
            @Override public void progress(long done, long total) {
                if (total > 0) status.setText(tr("Scaricamento di Aurora Store… ", "Downloading Aurora Store… ") + (done * 100 / total) + "%");
            }

            @Override public void installing() {
                status.setText(tr("Installazione…", "Installing…"));
            }

            @Override public void done(boolean ok, String why) {
                busy = false;
                if (ok && AuroraStore.installed(StreamingActivity.this)) {
                    refresh();
                    status.setText(tr("Aurora Store installata. Alla prima apertura scegli l'accesso anonimo.",
                            "Aurora Store installed. On first launch choose anonymous sign-in."));
                    return;
                }
                refresh();
                status.setText(tr("Non è stato possibile installare Aurora Store: ", "Aurora Store could not be installed: ") + why);
            }
        });
    }

    /** Metrolist: scaricamento dell'APK ufficiale e installazione; a lavoro finito si apre l'app. */
    private void installDirect() {
        busy = true;
        action.setVisibility(View.GONE);
        status.setText(tr("Scaricamento di " + name + "…", "Downloading " + name + "…"));
        Metrolist.install(this, new AppInstall.Listener() {
            @Override public void progress(long done, long total) {
                if (total > 0) status.setText(tr("Scaricamento di " + name + "… ", "Downloading " + name + "… ") + (done * 100 / total) + "%");
            }

            @Override public void installing() {
                status.setText(tr("Installazione…", "Installing…"));
            }

            @Override public void done(boolean ok, String why) {
                busy = false;
                if (isFinishing() || isDestroyed()) return;
                if (ok && Metrolist.installed(StreamingActivity.this) && openApp()) {
                    finish();
                    return;
                }
                refresh();
                status.setText(tr("Non è stato possibile installare " + name + ": ", name + " could not be installed: ") + why);
            }
        });
    }

    /** MG4Link: scaricamento dell'APK ufficiale e installazione sopra Android Auto di serie; poi la pagina resta aperta */
    private void installMg4() {
        busy = true;
        action.setVisibility(View.GONE);
        open.setVisibility(View.GONE);
        status.setText(tr("Scaricamento di MG4Link…", "Downloading MG4Link…"));
        Mg4Link.install(this, release, new AppInstall.Listener() {
            @Override public void progress(long done, long total) {
                if (total > 0) status.setText(tr("Scaricamento di MG4Link… ", "Downloading MG4Link… ") + (done * 100 / total) + "%");
            }

            @Override public void installing() {
                status.setText(tr("Installazione…", "Installing…"));
            }

            @Override public void done(boolean ok, String why) {
                busy = false;
                if (isFinishing() || isDestroyed()) return;
                refresh();
                status.setText(ok ? tr("MG4Link installato: collega il telefono.", "MG4Link installed: connect the phone.")
                        : tr("Non è stato possibile installare MG4Link: ", "MG4Link could not be installed: ") + why);
            }
        });
    }
}

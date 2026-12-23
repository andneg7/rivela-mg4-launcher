package com.mg4.launcher.apps;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.provider.Settings;

import com.mg4.launcher.L;
import com.mg4.launcher.R;
import com.mg4.launcher.svc.Diag;
import com.mg4.launcher.svc.SmartTube;
import com.mg4.launcher.svc.VideoAudio;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Elenco delle app della pagina App (riscritto da capo il 21/11/2026), in tre gruppi:
 * <ul>
 * <li><b>Rivela</b>: le nostre schermate (Veicolo, Energia, …) e le nostre attività (Meteo, YouTube, Video USB, …);</li>
 * <li><b>App MG di fabbrica</b>: i componenti SAIC noti, nell'ordine del launcher MG, con le nostre icone; quelle con
 * lo stesso nome di una nostra schermata finiscono con «MG»;</li>
 * <li><b>Installate da te</b>: lette dal sistema, in ordine alfabetico, senza i pacchetti di sistema.</li>
 * </ul>
 * Apre anche le app per nome di pacchetto e classe (tasti della home), con il ripiego sull'attività principale.
 */
public final class AppCatalog {

    /** una tessera della pagina App */
    public static final class App {
        /** pacchetto dell'app e nome sulla tessera */
        public final String packageName, label;
        /** icona nostra; 0 = l'icona dell'app ridisegnata */
        public final int iconRes;
        /** tessera messa in evidenza */
        public final boolean highlight;
        /** attività da aprire; null = si usa {@link #launchIntent} */
        public final ComponentName component;
        public final Intent launchIntent;

        App(String name, ComponentName screen, Intent fallback, int icon, boolean strong, String pkg) {
            label = name;
            packageName = pkg;
            component = screen;
            launchIntent = fallback;
            iconRes = icon;
            highlight = strong;
        }

        Intent intent() {
            Intent clima = component == null ? null : climaOverride(component.getPackageName());
            Intent i = clima != null ? clima
                    : component != null ? new Intent(Intent.ACTION_MAIN).setComponent(component)
                    : new Intent(launchIntent);
            return i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        }
    }

    /** un'app dell'auto: etichetta («@chiave» = testo tradotto), pacchetto (o «@nav», «@android_…»), attività, icona */
    private static final class Known {
        final String label, pkg, cls, icon;

        Known(String label, String pkg, String cls, String icon) {
            this.label = label;
            this.pkg = pkg;
            this.cls = cls;
            this.icon = icon;
        }
    }

    private static final String OWN = "com.mg4.launcher";
    private static final String NAV = "@nav", ANDROID_SETTINGS = "@android_settings", ANDROID_FILES = "@android_files";

    /** app dell'auto nell'ordine del launcher MG (componenti dal suo app_pool_list); le nostre al loro posto */
    private static final Known[] CAR = {
            new Known("@app_vehicle", "com.saicmotor.hmi.vehiclesettings", "com.saicmotor.hmi.vehiclesettings.vehicleconfig.ui.VehicleSettingsActivity", "car"),
            new Known("@climate", "com.saicmotor.hmi.hvac", "com.saicmotor.hmi.hvac.HvacActivity", "fan"),
            new Known("@app_energy", "com.saicmotor.hmi.vehiclesettings", "com.saicmotor.hmi.vehiclesettings.chargemanagement.ui.ChargeManagementActivity", "bolt"),
            new Known("@app_consumption", "com.saicmotor.hmi.vehiclesettings", "com.saicmotor.hmi.vehiclesettings.energyconsumption.ui.EnergyConsumptionActivity", "chart"),
            new Known("@app_phone", "com.saicmotor.hmi.btcall", "com.saicmotor.hmi.btcall.BtCallActivity", "phone"),
            new Known("@src_radio", "com.saicmotor.hmi.radio", "com.saicmotor.hmi.radio.app.RadioHomeActivity", "radio"),
            new Known("@app_music", "com.saicmotor.hmi.music", "com.saicmotor.hmi.music.ui.activity.MusicActivity", "music"),
            new Known("YouTube", OWN, OWN + ".YouTubeActivity", "play"),          // sito mobile, video solo in P
            new Known("Prime Video", OWN, OWN + ".PrimeVideoActivity", "play"),
            new Known("Metrolist", OWN, OWN + ".MetrolistActivity", "music"),     // 27/11/2026: apre Metrolist o la installa da GitHub
            new Known("MG4Link", OWN, OWN + ".Mg4LinkActivity", "projection"), // 01/12/2026 Chat N: versione e installazione di MG4Link
            new Known("@app_tasks", OWN, OWN + ".TaskManagerActivity", "tasks"),
            new Known("@app_usb_video", OWN, OWN + ".VideoUsbActivity", "video"), // dal 20/11/2026 (prima com.saicmotor.hmi.video)
            new Known("@app_camera", "com.saicmotor.hmi.aroundview", "com.saicmotor.hmi.aroundview.AVMActivity", "cam360"),
            new Known("@app_settings", "com.saicmotor.hmi.systemsettings", "com.saicmotor.hmi.systemsettings.SettingsActivity", "gear"),
            new Known("@app_navigator", NAV, "", "nav"),
            new Known("EV Route", "com.saicmotor.evrouting", "com.saicmotor.evrouting.view.MainActivity", "route"),
            new Known("Spotify", "com.saicmotor.mediacenter", "com.saicmotor.mediacenter.spotify.MainActivity", "wave"),
            new Known("Amazon Music", "com.saicmotor.onlinemedia.amazon.v2", "", "wave"),
            new Known("@app_weather", OWN, OWN + ".WeatherActivity", "cloud"),     // dalla 1.0.1.110 (prima com.saicmotor.weathers)
            // 27/11/2026: l'app meteo di serie, accanto alla nostra (serve per cambiare le sue impostazioni); compare solo se installata
            new Known("@app_weather_mg", "com.saicmotor.weathers", "", "cloud"),
            new Known("@app_chargers", OWN, OWN + ".EvRoutesActivity", "plug"),  // 27/11/2026 Chat E: colonnine vicine (Open Charge Map)
            new Known("@app_manual", "com.saicmotor.hmi.pdfreader", "com.saicmotor.hmi.pdfreader.QRcodeActivity", "book"),
            new Known("MG Touchpoint", "com.saic.saicmaintenance", "com.saic.saicmaintenance.module.maintaince.MaintaiceEp21Activity", "info"),
            new Known("@app_account", "com.saic.avnlogin", "com.saic.avnlogin.mvp.login.LoginActivity", "user"),
            new Known("@app_sos", "com.saicmotor.rescuecall", "com.saicmotor.rescuecall.module.ICallCenterAct", "sos"),
            // scorciatoie di Android, solo se l'attività c'è davvero sull'auto
            new Known("@app_android_settings", ANDROID_SETTINGS, "", "android_settings"),
            new Known("@app_android_files", ANDROID_FILES, "", "folder"),
    };

    /** app MG con lo stesso nome di una nostra schermata: si distinguono con «MG» */
    private static final List<String> SAME_NAME_AS_OURS = Arrays.asList("@app_vehicle", "@app_energy", "@app_consumption",
            "@app_phone", "@src_radio", "@app_settings");
    /** senza la loro attività queste non si aprono con l'attività principale (porterebbe in un'altra pagina MG) */
    private static final Set<String> EXACT_ONLY_ICONS = new HashSet<>(Arrays.asList("bolt", "chart"));

    private static final String[] FILE_MANAGERS = {"com.android.documentsui", "com.mediatek.filemanager", "com.android.fileexplorer"};
    /** navigatori dell'auto (dall'originale: Telenav, iGo, SAIC) */
    private static final String[] CAR_NAVIGATORS = {"com.telenav.app.arp", "com.nng.igo.primong", "com.saicmotor.navigation"};
    private static final String[] OTHER_NAVIGATORS = {"com.waze", "com.google.android.apps.maps", "com.google.android.apps.maps.auto",
            "net.osmand", "net.osmand.plus", "com.sygic.aura", "com.here.app.maps", "com.tomtom.gplay.navapp",
            "com.mapfactor.navigator", "cz.seznam.mapy"};
    /** pacchetti di sistema che non vanno tra le app installate */
    private static final String[] SYSTEM_PREFIXES = {"com.saicmotor.", "com.saic.", "com.allgo.", "com.android.", "android",
            "com.yfve.", "com.mediatek.", "com.mtk.", "com.google.android.car", "com.telenav.", "com.nng."};

    /** azione delle tessere che aprono una nostra schermata (extra «screen»), vedi MainActivity */
    public static final String OPEN_SCREEN = "com.mg4.launcher.OPEN_SCREEN";

    /** per {@link #climaOverride}, che si usa anche da {@link App#intent()} */
    private static volatile PackageManager sharedPm;

    private final Context app;
    private final PackageManager pm;
    private final Set<String> missingLogged = new HashSet<>();
    private String settingsNote;

    public AppCatalog(Context c) {
        app = c.getApplicationContext();
        pm = app.getPackageManager();
        sharedPm = pm;
    }

    private int icon(String name) {
        return app.getResources().getIdentifier("ic_" + name, "drawable", app.getPackageName());
    }

    private String label(String raw) {
        if (!raw.startsWith("@")) return raw;
        int id = app.getResources().getIdentifier(raw.substring(1), "string", app.getPackageName());
        return id == 0 ? raw.substring(1) : L.s(id);
    }

    /** lingua cambiata: le etichette si leggono a ogni elenco, non c'è niente da rifare */
    public void refreshLabels() {
    }

    /** la schermata nostra che la tessera apre, o null */
    public static String screenOf(App a) {
        if (a == null || a.launchIntent == null || !OPEN_SCREEN.equals(a.launchIntent.getAction())) return null;
        return a.launchIntent.getStringExtra("screen");
    }

    // ---- i tre gruppi

    /** gruppo «Rivela»: le nostre schermate, le nostre attività, poi Impostazioni */
    public List<App> rivelaApps(String navPackageHint) {
        boolean it = L.it();
        List<App> out = new ArrayList<>();
        out.add(screen("veicolo", it ? "Veicolo" : "Vehicle", "car"));
        out.add(screen("energia", it ? "Energia" : "Energy", "bolt"));
        out.add(screen("batteria", it ? "Batteria" : "Battery", "battery_health"));
        out.add(screen("consumi", it ? "Consumi" : "Consumption", "chart"));
        out.add(screen("telefono", it ? "Telefono" : "Phone", "phone"));
        out.add(screen("musica", it ? "Musica" : "Music", "music"));
        for (App a : carApps(navPackageHint)) if (OWN.equals(a.packageName)) out.add(a);
        out.add(screen("impostazioni", it ? "Impostazioni" : "Settings", "gear"));
        out.add(screen("file", it ? "File" : "Files", "folder"));
        return out;
    }

    private App screen(String key, String label, String icon) {
        Intent open = new Intent(OPEN_SCREEN).setPackage(app.getPackageName()).putExtra("screen", key);
        return new App(label, null, open, icon(icon), false, app.getPackageName());
    }

    /** gruppo «App MG di fabbrica»: le app dell'auto senza le nostre */
    public List<App> factoryApps(String navPackageHint) {
        List<App> out = new ArrayList<>();
        for (App a : carApps(navPackageHint)) if (!OWN.equals(a.packageName)) out.add(a);
        return out;
    }

    /** tutte le app dell'auto che su questo firmware si possono aprire */
    private List<App> carApps(String navPackageHint) {
        List<App> out = new ArrayList<>();
        for (Known k : CAR) {
            String name = label(k.label) + (SAME_NAME_AS_OURS.contains(k.label) ? " MG" : "");
            int ic = icon(k.icon);
            if (NAV.equals(k.pkg)) {
                Intent nav = navIntent(navPackageHint);
                if (nav != null) out.add(new App(name, null, nav, ic, false,
                        nav.getComponent() != null ? nav.getComponent().getPackageName() : String.valueOf(nav.getPackage())));
            } else if (ANDROID_SETTINGS.equals(k.pkg) || ANDROID_FILES.equals(k.pkg)) {
                Intent i = ANDROID_SETTINGS.equals(k.pkg) ? androidSettings() : fileManager();
                if (i != null) out.add(new App(name, null, i, ic, false, packageOf(i)));
            } else {
                ComponentName cn = new ComponentName(k.pkg, k.cls);
                if (activityOn(cn)) {
                    out.add(new App(name, cn, null, ic, false, k.pkg));
                } else if (!EXACT_ONLY_ICONS.contains(k.icon)) {
                    Intent main = pm.getLaunchIntentForPackage(k.pkg);
                    if (main != null) out.add(new App(name, null, main, ic, false, k.pkg));
                }
            }
        }
        return out;
    }

    /** gruppo «Installate da te», in ordine alfabetico */
    public List<App> userApps() {
        List<App> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for (ResolveInfo ri : pm.queryIntentActivities(launcher, 0)) {
            String pkg = ri.activityInfo.packageName;
            if (pkg.equals(app.getPackageName()) || systemPackage(pkg)) continue;
            // quelle che hanno già la loro tessera nel gruppo Rivela (YouTube → SmartTube, Prime Video)
            if (hasOwnTile(pkg)) continue;
            if (!seen.add(pkg + "/" + ri.activityInfo.name)) continue;
            String name = String.valueOf(ri.loadLabel(pm));
            out.add(new App(name, new ComponentName(pkg, ri.activityInfo.name), null, 0, highlighted(pkg, name), pkg));
        }
        Collator byName = Collator.getInstance(Locale.ITALY);
        Collections.sort(out, (x, y) -> byName.compare(x.label, y.label));
        Diag.put("app.installate", out.size());
        return out;
    }

    /** DiPlay e Task Manager in evidenza */
    private static boolean highlighted(String pkg, String name) {
        String p = pkg.toLowerCase(Locale.ROOT), n = name.toLowerCase(Locale.ROOT);
        return p.contains("diplay") || n.contains("diplay") || n.contains("task manager") || p.contains("taskmanager");
    }

    private static boolean hasOwnTile(String pkg) {
        return "com.amazon.avod.thirdpartyclient".equals(pkg) || SmartTube.is(pkg)
                || com.mg4.launcher.svc.Metrolist.PKG.equals(pkg);
    }

    private static boolean systemPackage(String pkg) {
        for (String prefix : SYSTEM_PREFIXES) if (pkg.startsWith(prefix)) return true;
        return false;
    }

    // ---- scorciatoie di Android

    private Intent androidSettings() {
        Intent i = new Intent(Settings.ACTION_SETTINGS).setPackage("com.android.settings");
        if (pm.resolveActivity(i, 0) == null) i = new Intent(Settings.ACTION_SETTINGS);
        boolean ok = pm.resolveActivity(i, 0) != null;
        settingsNote = "impostazioni " + (ok ? "ok" : "assente");
        return ok ? i : null;
    }

    /** gestore file dell'auto: DocumentsUI, MediaTek, File Explorer, oppure chi apre i documenti */
    private Intent fileManager() {
        Intent found = null;
        for (String p : FILE_MANAGERS) {
            found = pm.getLaunchIntentForPackage(p);
            if (found == null && "com.android.documentsui".equals(p)) {
                ComponentName files = new ComponentName(p, "com.android.documentsui.files.FilesActivity");
                if (activityOn(files)) found = new Intent(Intent.ACTION_MAIN).setComponent(files);
            }
            if (found != null) break;
        }
        if (found == null) {
            for (String action : new String[]{Intent.ACTION_OPEN_DOCUMENT, Intent.ACTION_GET_CONTENT}) {
                Intent pick = new Intent(action).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
                if (pm.resolveActivity(pick, 0) != null) {
                    found = pick;
                    break;
                }
            }
        }
        Diag.put("app.sistema", (settingsNote == null ? "impostazioni ?" : settingsNote)
                + ", file " + (found != null ? packageOf(found) : "assente"));
        return found;
    }

    private String packageOf(Intent i) {
        if (i.getComponent() != null) return i.getComponent().getPackageName();
        if (i.getPackage() != null) return i.getPackage();
        ResolveInfo ri = pm.resolveActivity(i, 0);
        return ri != null && ri.activityInfo != null ? ri.activityInfo.packageName : "?";
    }

    // ---- navigatori

    /** navigatori di altre app installati sull'auto (Waze, Google Maps, OsmAnd, …) e chi apre un indirizzo */
    public List<App> otherNavApps(String mgNavPackage) {
        Set<String> pkgs = new LinkedHashSet<>(Arrays.asList(OTHER_NAVIGATORS));
        try {
            for (ResolveInfo ri : pm.queryIntentActivities(new Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=roma")), 0)) {
                pkgs.add(ri.activityInfo.packageName);
            }
        } catch (Exception ignored) {
            // solo l'elenco fisso
        }
        List<App> out = new ArrayList<>();
        for (String p : pkgs) {
            if (p.equals(mgNavPackage) || p.startsWith("com.saicmotor") || p.startsWith("com.telenav") || p.startsWith("com.nng")
                    || p.startsWith("com.tomtom.navigation")) continue;
            Intent main = pm.getLaunchIntentForPackage(p);
            if (main == null) continue;
            String name = p;
            try {
                name = String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(p, 0)));
            } catch (Exception ignored) {
                // resta il pacchetto
            }
            out.add(new App(name, null, main, 0, false, p));
        }
        return out;
    }

    /** il navigatore dell'auto (prima quello scelto, poi Telenav, iGo, SAIC); null se non c'è */
    public Intent navIntent(String hint) {
        List<String> order = new ArrayList<>();
        if (hint != null && !hint.isEmpty()) order.add(hint);
        order.addAll(Arrays.asList(CAR_NAVIGATORS));
        for (String p : order) {
            Intent i = pm.getLaunchIntentForPackage(p);
            if (i != null) return i;
        }
        return null;
    }

    /** l'attività esiste ed è attiva (l'avvio sicuro può spegnere quelle della home MG) */
    private boolean activityOn(ComponentName cn) {
        ActivityInfo info;
        try {
            info = pm.getActivityInfo(cn, 0);
        } catch (PackageManager.NameNotFoundException e) {
            info = null;   // non c'è: risposta normale, niente da scrivere nel log
        }
        return info != null && info.enabled;
    }

    public Drawable originalIcon(App a) {
        if (com.mg4.launcher.svc.Mg4Link.PKG.equals(a.packageName)) {
            // Android Auto: icona dell'APK AllGo originale, non quella di MG4Link (null = tiene quella di prima)
            Drawable allgo = com.mg4.launcher.svc.AllgoIcon.get(app);
            if (allgo != null) return allgo;
        }
        try {
            return a.component != null ? pm.getActivityIcon(a.component) : pm.getApplicationIcon(a.packageName);
        } catch (Exception e) {
            return app.getDrawable(R.drawable.ic_app);
        }
    }

    // ---- aprire

    /** apre la tessera; false (e riga nel log) se Android rifiuta */
    public boolean launch(App a) {
        Intent intent;
        try {
            intent = a.intent();
        } catch (RuntimeException e) {
            Diag.error("avvio " + a.label, e.toString());
            return false;
        }
        return start(a.packageName, intent, a.label);
    }

    /** prima di aprire: app video = audio dell'auto in pausa subito; il Telefono MG aperto da noi resta aperto (chat D) */
    private boolean start(String pkg, Intent intent, String logName) {
        boolean ok = false;
        try {
            VideoAudio.opening(pkg);
            com.mg4.launcher.svc.PhoneKey.ourLaunch(pkg);
            app.startActivity(intent);
            ok = true;
        } catch (Exception e) {
            Diag.error("avvio " + logName, e.toString());
        }
        return ok;
    }

    /**
     * Con MG4 Clima installato il clima si apre lì (prima si vedeva per un attimo l'app MG). MG4 Clima rimanda
     * all'originale se la sostituzione è spenta.
     */
    static Intent climaOverride(String pkg) {
        PackageManager p = sharedPm;
        if (!"com.saicmotor.hmi.hvac".equals(pkg) || p == null) return null;
        Intent i = new Intent("com.mg4.clima.APRI").setPackage("com.mg4.clima").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            return p.resolveActivity(i, 0) != null ? i : null;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Come aprire un'app: l'attività esatta se c'è, altrimenti l'attività principale del pacchetto (su alcuni firmware
     * SWI68 HvacActivity e ChargeManagementActivity mancano); {@code cls} null = l'attività principale (tasto 360 su
     * un'app scelta dall'utente). Null se manca anche quella; ogni assenza va nella diagnostica una volta sola.
     */
    public Intent resolveLaunch(String pkg, String cls) {
        sharedPm = pm;
        Intent clima = climaOverride(pkg);
        if (clima != null) return clima;
        if (cls != null) {
            Intent exact = new Intent(Intent.ACTION_MAIN).setComponent(new ComponentName(pkg, cls));
            try {
                if (pm.resolveActivity(exact, 0) != null) return exact;
            } catch (Exception ignored) {
                // si prova l'attività principale
            }
        }
        Intent main = null;
        try {
            main = pm.getLaunchIntentForPackage(pkg);
        } catch (Exception ignored) {
            // pacchetto assente
        }
        if ((cls != null || main == null) && missingLogged.add(pkg + "/" + cls)) {
            String what = cls == null ? "" : cls.substring(cls.lastIndexOf('.') + 1) + " assente · ";
            Diag.put("app.mancante." + pkg.substring(pkg.lastIndexOf('.') + 1),
                    what + (main != null ? "si apre l'app principale" : "app non presente: pulsante disattivato"));
        }
        return main;
    }

    /** c'è qualcosa da aprire per questo pacchetto/attività (vedi {@link #resolveLaunch}) */
    public boolean canLaunch(String pkg, String cls) {
        Intent target = resolveLaunch(pkg, cls);
        return target != null;
    }

    /** apre pacchetto/attività come {@link #resolveLaunch}; false se non c'è o Android rifiuta */
    public boolean launchComponent(String pkg, String cls) {
        Intent target = resolveLaunch(pkg, cls);
        return target != null && start(pkg, target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), pkg);
    }
}

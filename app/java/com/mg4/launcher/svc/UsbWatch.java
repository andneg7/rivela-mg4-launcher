package com.mg4.launcher.svc;

import android.accessibilityservice.AccessibilityService;
import android.app.ActivityManager;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Chiavetta USB (Chat D).
 * <p>Passo 1 (28/11/2026), solo log: quando entra una chiavetta, per 15 s si annotano le finestre che compaiono.
 * Dal log del 29/11 17:22: il pop-up di fabbrica è della SystemUI ({@code com.android.systemui.saicmotor.view.base.BaseDialog},
 * «Lexar è inserito»), compare 0,3 s dopo {@code MEDIA_MOUNTED} e sparisce da solo dopo circa 1,5 s.
 * {@code USB_DEVICE_ATTACHED} arriva anche per il telefono (MG4Link): per aprire qualcosa conta solo il montaggio del disco.
 * <p>Passo 2 (29/11/2026, scelta dell'utente «Media › USB»): a chiavetta montata
 * <ul>
 * <li>il pop-up di sistema si chiude con Indietro, ma solo se la sua finestra ha il fuoco (altrimenti Indietro andrebbe
 * a un'altra app);</li>
 * <li>con musica sulla chiavetta si apre Media › USB e parte la chiavetta; con soli video e auto in P si apre Video USB;</li>
 * <li>mai se davanti c'è un'altra app (Android Auto, navigatore, telecamera…) e mai nei primi 90 s dall'avvio del
 * servizio (la chiavetta lasciata inserita si monta all'accensione).</li>
 * </ul>
 * Nel log: {@code usb.montaggio}, {@code usb.finestre}, {@code usb.popup}, {@code usb.apertura}.
 * Il ricevitore lo registra {@link BootAccessibility} in {@code start()} e lo toglie in {@code onDestroy()}.
 */
public final class UsbWatch {
    private UsbWatch() {}

    /** valore di {@link PhoneKey#EXTRA_OPEN} per MainActivity: Media › USB */
    public static final String OPEN_MEDIA_USB = "media-usb";

    private static final long WATCH_MS = 15_000, OPEN_DELAY_MS = 2500, POPUP_CHECK_MS = 150, BOOT_QUIET_MS = 90_000;
    private static final int MAX_WINDOWS = 40, MAX_TEXT = 60, MAX_SCAN_DIRS = 400, MAX_DEPTH = 6;
    private static final String SYSTEMUI = "com.android.systemui", OWN = "com.mg4.launcher";
    /** app davanti a cui si può aprire il nostro lettore: la nostra home e le app media e la home di MG */
    private static final String[] REPLACEABLE = {"com.saicmotor.hmi.video", "com.saicmotor.hmi.music", "com.saicmotor.hmi.launcher"};
    private static final String[] AUDIO = {".mp3", ".flac", ".m4a", ".aac", ".wav", ".ogg", ".wma", ".opus"};
    private static final String[] VIDEO = {".mp4", ".mkv", ".avi", ".mov", ".m4v", ".ts", ".webm", ".3gp", ".wmv", ".mpg", ".mpeg"};

    private static final Handler h = new Handler(Looper.getMainLooper());
    private static BroadcastReceiver mediaReceiver, deviceReceiver;
    /** fine dell'osservazione (uptime); 0 = non si osserva */
    private static long until;
    private static long startedAt;
    /** prima di questo istante (uptime) non si apre niente: accensione con la chiavetta già dentro */
    private static long quietUntil;
    /** in questa osservazione il disco è montato: il pop-up di sistema si può chiudere */
    private static boolean mounted;
    private static final List<String> seen = new ArrayList<>();
    private static String lastWindows = "";
    private static Context app;

    // ---- registrazione (dal servizio di accessibilità) ---------------------------------------------------------

    static void start(Context c) {
        if (mediaReceiver != null) return;
        app = c.getApplicationContext();
        quietUntil = SystemClock.uptimeMillis() + BOOT_QUIET_MS;
        BroadcastReceiver media = new BroadcastReceiver() {
            @Override
            public void onReceive(Context ctx, Intent i) {
                String action = String.valueOf(i.getAction());
                begin("disco " + action.replace("android.intent.action.", "") + " " + i.getData());
                if (Intent.ACTION_MEDIA_MOUNTED.equals(action)) diskMounted(i.getData());
            }
        };
        BroadcastReceiver device = new BroadcastReceiver() {
            @Override
            public void onReceive(Context ctx, Intent i) {
                begin("dispositivo " + String.valueOf(i.getAction()).replace("android.hardware.usb.action.", ""));
            }
        };
        IntentFilter fm = new IntentFilter(Intent.ACTION_MEDIA_MOUNTED);
        fm.addAction(Intent.ACTION_MEDIA_CHECKING);
        fm.addDataScheme("file");   // i montaggi arrivano solo con lo schema file
        IntentFilter fd = new IntentFilter("android.hardware.usb.action.USB_DEVICE_ATTACHED");
        try {
            c.registerReceiver(media, fm);
            mediaReceiver = media;
            c.registerReceiver(device, fd);
            deviceReceiver = device;
        } catch (Throwable t) {
            Diag.error("usb.ascolto", t.toString());
        }
    }

    static void stop(Context c) {
        h.removeCallbacksAndMessages(null);
        until = 0;
        unregister(c, mediaReceiver);
        unregister(c, deviceReceiver);
        mediaReceiver = deviceReceiver = null;
    }

    private static void unregister(Context c, BroadcastReceiver r) {
        if (r == null) return;
        try {
            c.unregisterReceiver(r);
        } catch (Throwable t) {
            Diag.put("usb.chiusura", "ricevitore non tolto: " + t);
        }
    }

    /** true mentre si osserva: il servizio passa gli eventi solo allora */
    static boolean watching() {
        return until != 0 && SystemClock.uptimeMillis() < until;
    }

    // ---- osservazione (log) -----------------------------------------------------------------------------------

    /** Arrivata una chiavetta o un dispositivo USB: si apre (o si allunga) la finestra di 15 s. */
    private static void begin(String what) {
        String now = new SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(new Date());
        if (!watching()) {
            startedAt = SystemClock.uptimeMillis();
            seen.clear();
            lastWindows = "";
            mounted = false;
            add("davanti all'inizio: " + topActivity());
        }
        add(what);
        Diag.put("usb.montaggio", now + " " + what);
        until = SystemClock.uptimeMillis() + WATCH_MS;
        h.removeCallbacks(finish);
        h.postDelayed(finish, WATCH_MS);
    }

    /** Un evento del servizio di accessibilità durante l'osservazione. */
    static void onEvent(AccessibilityService s, AccessibilityEvent e) {
        int type = e.getEventType();
        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            String text = e.getText() == null || e.getText().isEmpty() ? "" : " «" + cut(TextUtils.join(" ", e.getText()), MAX_TEXT) + "»";
            add("finestra " + e.getPackageName() + " / " + e.getClassName() + text);
            CharSequence cls = e.getClassName();
            if (mounted && SYSTEMUI.equals(String.valueOf(e.getPackageName())) && cls != null && cls.toString().endsWith("BaseDialog")) {
                h.postDelayed(() -> closePopup(s), POPUP_CHECK_MS);
            }
        } else if (type == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            String now = windows(s);
            if (!now.equals(lastWindows)) {
                lastWindows = now;
                add("elenco " + now);
            }
        }
    }

    /** Le finestre sullo schermo: tipo, titolo e app della radice (anche i pop-up sopra le altre app). */
    private static String windows(AccessibilityService s) {
        List<AccessibilityWindowInfo> list;
        try {
            list = s.getWindows();
        } catch (Throwable t) {
            return "non lette: " + t;
        }
        StringBuilder sb = new StringBuilder();
        for (AccessibilityWindowInfo w : list) {
            if (sb.length() > 0) sb.append(" | ");
            sb.append(w.getType());
            if (w.isFocused()) sb.append('*');   // la finestra con il fuoco (riceve Indietro)
            CharSequence title = w.getTitle();
            if (title != null) sb.append(' ').append(cut(title.toString(), MAX_TEXT));
            AccessibilityNodeInfo root = w.getRoot();
            if (root != null) {
                sb.append(" (").append(root.getPackageName()).append(')');
                root.recycle();
            }
        }
        return sb.toString();
    }

    private static void add(String row) {
        if (seen.size() >= MAX_WINDOWS) return;
        long ms = startedAt == 0 ? 0 : SystemClock.uptimeMillis() - startedAt;
        seen.add(String.format(Locale.ROOT, "+%.1f s %s", ms / 1000f, row));
    }

    /** Fine dei 15 s: nel log le finestre viste e chi è davanti. */
    private static final Runnable finish = new Runnable() {
        @Override
        public void run() {
            until = 0;
            add("davanti alla fine: " + topActivity());
            Diag.put("usb.finestre", TextUtils.join("\n", seen));
        }
    };

    // ---- pop-up di sistema «… è inserito» ------------------------------------------------------------------------

    /** Indietro solo se il pop-up della SystemUI ha il fuoco: altrimenti lo si lascia (sparisce da solo in 1,5 s). */
    private static void closePopup(AccessibilityService s) {
        String result = "lasciato (non ha il fuoco)";
        try {
            for (AccessibilityWindowInfo w : s.getWindows()) {
                if (!w.isFocused() || w.getType() != AccessibilityWindowInfo.TYPE_SYSTEM) continue;
                AccessibilityNodeInfo root = w.getRoot();
                boolean ours = root != null && SYSTEMUI.equals(String.valueOf(root.getPackageName()));
                if (root != null) root.recycle();
                if (!ours) continue;
                result = s.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK) ? "chiuso con Indietro" : "Indietro rifiutato";
                break;
            }
        } catch (Throwable t) {
            result = "non controllato: " + t;
        }
        add("pop-up " + result);
        Diag.put("usb.popup", result);
    }

    // ---- apertura dei nostri lettori ---------------------------------------------------------------------------

    /** Disco montato: dopo 2,5 s (pop-up già passato) si guarda cosa c'è e chi è davanti. */
    private static void diskMounted(Uri data) {
        String path = data == null ? null : data.getPath();
        if (path == null || path.startsWith("/dev")) return;   // MEDIA_CHECKING arriva con /dev/null
        mounted = true;
        if (SystemClock.uptimeMillis() < quietUntil) {
            Diag.put("usb.apertura", "niente: chiavetta montata all'accensione");
            return;
        }
        h.postDelayed(() -> new Thread(() -> decide(path), "mg4-usbwatch").start(), OPEN_DELAY_MS);
    }

    /** Thread di lavoro: conta musica e video, poi apre sul thread principale. */
    private static void decide(String path) {
        try {
            int[] n = scan(new File(path));
            String what = n[0] > 0 ? "musica" : n[1] > 0 ? "video" : "niente";
            h.post(() -> open(what, path, n));
        } catch (Throwable t) {
            Diag.error("usb.apertura", t.toString());
        }
    }

    private static void open(String what, String path, int[] n) {
        String top = topActivity();
        String found = (n[0] > 0 ? "musica" : "niente musica") + ", " + (n[1] > 0 ? "video" : "niente video") + " in " + path;
        if (!replaceable(top)) {
            Diag.put("usb.apertura", "niente: davanti " + top + " (" + found + ")");
            return;
        }
        try {
            if ("musica".equals(what)) {
                Intent i = new Intent(app, com.mg4.launcher.MainActivity.class)
                        .putExtra(PhoneKey.EXTRA_OPEN, OPEN_MEDIA_USB)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                app.startActivity(i);
                Diag.put("usb.apertura", "Media › USB (" + found + ")");
            } else if ("video".equals(what) && VehicleClient.parked()) {
                Intent i = new Intent(app, com.mg4.launcher.VideoUsbActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                app.startActivity(i);
                Diag.put("usb.apertura", "Video USB (" + found + ")");
            } else {
                Diag.put("usb.apertura", "niente: " + ("video".equals(what) ? "solo video, auto non in P" : "nessun brano né video") + " (" + found + ")");
            }
        } catch (Throwable t) {
            Diag.error("usb.apertura", t.toString());
        }
    }

    /** davanti la nostra home (non i nostri lettori a schermo intero), le app media di MG o nessuna app */
    private static boolean replaceable(String top) {
        if (top == null || top.equals("nessuna")) return true;
        if (top.startsWith(OWN + "/")) return top.endsWith(".MainActivity");
        for (String p : REPLACEABLE) if (top.startsWith(p + "/")) return true;
        return false;
    }

    /** {brani, video} trovati, fermandosi appena c'è un brano (basta sapere se c'è musica). */
    private static int[] scan(File rootDir) {
        int audio = 0, video = 0, dirs = 0;
        ArrayDeque<File> todo = new ArrayDeque<>();
        ArrayDeque<Integer> depth = new ArrayDeque<>();
        todo.add(rootDir);
        depth.add(0);
        while (!todo.isEmpty() && audio == 0 && dirs < MAX_SCAN_DIRS) {
            File dir = todo.poll();
            int d = depth.poll();
            dirs++;
            File[] files = dir.listFiles();
            if (files == null) continue;   // cartella non leggibile: si va avanti con le altre
            for (File f : files) {
                String name = f.getName();
                if (name.startsWith(".")) continue;
                if (f.isDirectory()) {
                    if (d < MAX_DEPTH && !name.equals("LOST.DIR") && !name.equals("System Volume Information")) {
                        todo.add(f);
                        depth.add(d + 1);
                    }
                    continue;
                }
                String low = name.toLowerCase(Locale.ROOT);
                if (endsWith(low, AUDIO)) audio++;
                else if (endsWith(low, VIDEO)) video++;
            }
        }
        return new int[]{audio, video};
    }

    private static boolean endsWith(String name, String[] ext) {
        for (String e : ext) if (name.endsWith(e)) return true;
        return false;
    }

    @SuppressWarnings("deprecation")
    private static String topActivity() {
        try {
            List<ActivityManager.RunningTaskInfo> tasks = ((ActivityManager) app.getSystemService(Context.ACTIVITY_SERVICE)).getRunningTasks(1);
            if (tasks == null || tasks.isEmpty() || tasks.get(0).topActivity == null) return "nessuna";
            ComponentName top = tasks.get(0).topActivity;
            return top.flattenToShortString();
        } catch (Throwable t) {
            return "non letta: " + t;
        }
    }

    private static String cut(String s, int max) {
        s = s.replace('\n', ' ');
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }
}

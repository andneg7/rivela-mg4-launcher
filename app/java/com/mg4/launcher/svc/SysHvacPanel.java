package com.mg4.launcher.svc;

import android.accessibilityservice.AccessibilityService;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.DeadObjectException;
import android.os.IBinder;
import android.os.Parcel;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.List;
import java.util.Locale;

/**
 * Pannello clima del SystemUI sopra MG4 Clima (riscritto da capo il 20/11/2026).
 * <p>Sulle SWI68 / SWI133, quando il clima si accende, il SystemUI apre da solo la sua finestra «hvac page» sopra
 * tutto. Se l'app davanti è MG4 Clima, il launcher la chiude subito con il comando del SystemUI stesso (servizio
 * StartActivityService, chiamata n. 2: {@code IPageService.closeHvac()} sulla SWI68, {@code stopHVAC()} sulla SWI133).
 * Niente tasto Indietro, che potrebbe chiudere l'app sotto. La finestra si riconosce dal titolo, letto dal servizio
 * di accessibilità del launcher ({@link BootAccessibility}). Log {@code clima.pannelloSistema}.
 */
public final class SysHvacPanel {
    private static final String SYSUI = "com.android.systemui";
    private static final ComponentName SERVICE = new ComponentName(SYSUI, "com.android.systemui.StartActivityService");
    private static final String ACTION = "com.android.systemui.saicmotor.action.StartActivity";
    /** nome dell'interfaccia se il servizio non lo dice */
    private static final String FALLBACK_DESCRIPTOR = "com.saicmotor.sdk.external.IPageService";
    private static final int CALL_CLOSE = 2;
    private static final String WINDOW_TITLE = "hvac page", CLIMA_APP = "com.mg4.clima";
    /** due chiusure non più vicine di così (lo stesso pannello manda più eventi) */
    private static final long CLOSE_GAP_MS = 400;

    private static volatile IBinder service;
    private static boolean connecting;
    /** collegamento aperto con bindService: va chiuso prima di rifarlo, o Android non richiama onServiceConnected */
    private static Context linkedFrom;
    private static String frontApp = "";
    private static long closedAt;

    private SysHvacPanel() {}

    /** true sui firmware che hanno il pannello clima nel SystemUI */
    public static boolean supported(Context c) {
        try {
            c.getPackageManager().getServiceInfo(SERVICE, 0);
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    private static final ServiceConnection LINK = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder b) {
            service = b;
            connecting = false;
            Diag.put("clima.pannelloSistema", "servizio del pannello collegato");
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            service = null;
            connecting = false;
        }

        @Override
        public void onNullBinding(ComponentName name) {   // il servizio non accetta collegamenti: non si resta in attesa
            service = null;
            connecting = false;
            Diag.put("clima.pannelloSistema", "il servizio del pannello non accetta collegamenti");
        }
    };

    public static void bind(Context c) {
        if (service != null || connecting) return;
        Context app = c.getApplicationContext();
        release();   // un collegamento rimasto senza servizio
        connecting = true;
        try {
            if (app.bindService(new Intent(ACTION).setComponent(SERVICE), LINK, Context.BIND_AUTO_CREATE)) {
                linkedFrom = app;
            } else {
                connecting = false;
                Diag.put("clima.pannelloSistema", "servizio del pannello non disponibile");
            }
        } catch (Throwable e) {
            connecting = false;
            Diag.put("clima.pannelloSistema", "collegamento rifiutato: " + e);
        }
    }

    private static void release() {
        Context from = linkedFrom;
        linkedFrom = null;
        if (from == null) return;
        try {
            from.unbindService(LINK);
        } catch (Throwable ignored) {
            // già chiuso
        }
    }

    /** chiude il pannello del SystemUI; false se il servizio non è (ancora) collegato o il comando non è partito */
    static boolean close(Context c) {
        IBinder b = service;
        if (b == null) {
            bind(c);
            return false;
        }
        Parcel in = Parcel.obtain(), out = Parcel.obtain();
        try {
            String name = b.getInterfaceDescriptor();   // SWI68 e SWI133 hanno nomi diversi: si usa quello del servizio
            in.writeInterfaceToken(name == null || name.isEmpty() ? FALLBACK_DESCRIPTOR : name);
            b.transact(CALL_CLOSE, in, out, 0);
            out.readException();
            return true;
        } catch (Throwable e) {
            // si lascia il servizio solo se è morto davvero (altrimenti si restava senza comando)
            if (e instanceof DeadObjectException || !b.isBinderAlive()) {
                service = null;
                release();
            }
            Diag.put("clima.pannelloSistema", "chiusura non riuscita: " + e);
            return false;
        } finally {
            in.recycle();
            out.recycle();
        }
    }

    /** dal servizio di accessibilità: tiene a mente l'app davanti e chiude il pannello se compare sopra MG4 Clima */
    public static void onEvent(AccessibilityService s, AccessibilityEvent e) {
        if (e == null) return;
        int type = e.getEventType();
        CharSequence pkg = e.getPackageName();
        boolean fromSysUi = pkg != null && SYSUI.contentEquals(pkg);
        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && pkg != null && !fromSysUi) frontApp = pkg.toString();
        boolean windowsMoved = type == AccessibilityEvent.TYPE_WINDOWS_CHANGED
                || (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && fromSysUi);
        if (!windowsMoved || !CLIMA_APP.equals(frontApp) || !panelShown(s)) return;
        long now = SystemClock.elapsedRealtime();
        if (now - closedAt < CLOSE_GAP_MS) return;
        closedAt = now;
        boolean ok = close(s);
        Diag.put("clima.pannelloSistema", "finestra \"hvac page\" vista sopra MG4 Clima → "
                + (ok ? "chiusa con il comando del sistema" : "comando non pronto"));
    }

    private static boolean panelShown(AccessibilityService s) {
        try {
            List<AccessibilityWindowInfo> windows = s.getWindows();
            if (windows == null) return false;
            for (AccessibilityWindowInfo w : windows) {
                CharSequence title = w == null ? null : w.getTitle();
                if (title != null && title.toString().toLowerCase(Locale.ROOT).contains(WINDOW_TITLE)) return true;
            }
        } catch (Throwable ignored) {
            // finestre non leggibili: si fa come se non ci fosse
        }
        return false;
    }
}

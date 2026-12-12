package com.mg4.launcher.ui;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.graphics.Canvas;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.view.Gravity;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.widget.FrameLayout;

import com.mg4.launcher.L;
import com.mg4.launcher.svc.Diag;
import com.mg4.launcher.svc.VehicleClient;

/**
 * Chat T 29/11/2026 (l'utente): riquadro Navigazione della home con la mappa di Android Auto.
 *
 * <p>MG4Link 2.2.8-beta11 (richiesta #82) accetta in prestito la superficie di una SurfaceView e ci disegna Android
 * Auto quando la sua schermata non è davanti (provato in auto il 29/11 con Prova Mappa 0.3). Quando MG4Link dice che
 * il video è nel riquadro si vede la mappa; altrimenti (Android Auto non collegato, MG4Link vecchio o assente) resta
 * la scheda {@link NavCardView} di prima, uguale. Con la «mappa extra» di MG4Link impostata sul riquadro, il telefono
 * disegna la sola mappa, nella forma del riquadro.
 *
 * <p>Il tocco apre Android Auto a tutto schermo; la pressione lunga resta quella della home («sposta»): per questo i
 * figli non sono cliccabili e il tocco lo prende questo contenitore.
 *
 * <p>Le chiamate a MG4Link sono binder semplici (non AIDL), scritte da noi dalla descrizione del suo servizio: il
 * codice di MG4Link è solo letto. Quando la mappa non si vede la SurfaceView resta piccolissima (1 × 1): così la
 * superficie non sparisce, MG4Link la tiene, e appena il video torna basta ingrandirla.
 */
final class MapCardView extends FrameLayout {
    private static final String MG4LINK = "com.allgo.app.androidauto";
    private static final String ACTION = "com.allgo.app.androidauto.PROJECTION_TILE";
    private static final String DESCRIPTOR = "com.allgo.app.androidauto.IProjectionTile";
    private static final String CLIENT_DESCRIPTOR = "com.allgo.app.androidauto.IProjectionTileClient";
    private static final int ATTACH = IBinder.FIRST_CALL_TRANSACTION, DETACH = IBinder.FIRST_CALL_TRANSACTION + 1;
    private static final int STATE = IBinder.FIRST_CALL_TRANSACTION;

    /**
     * l'utente 30/11 19:00: tre scelte per il riquadro (Impostazioni › Home): spento (niente mappa né indicazioni),
     * mappa di Android Auto (la «mappa extra» di MG4Link: Google Maps, Waze… la app che guida), pittogrammi (le frecce
     * della scheda Navigazione, mai la mappa). Di serie la mappa, come nella 1.0.4.x.
     */
    static final String PREF = "navRiquadro";
    static final int OFF = 0, MAP = 1, ICONS = 2;
    private final android.content.SharedPreferences prefs;
    private int choice = MAP;
    private final android.content.SharedPreferences.OnSharedPreferenceChangeListener prefsListener = (sp, key) -> {
        if (PREF.equals(key) || com.mg4.launcher.svc.ClusterWindow.KEY_NAV.equals(key)) applyChoice();
    };

    static int choice(Context c) {
        normalizeExclusive(c);
        int v = c.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE).getInt(PREF, MAP);
        return v == OFF || v == ICONS ? v : MAP;
    }

    /**
     * l'utente 10/12: il video di MG4Link va a un posto solo, quindi «Mappa» non può stare nelle due righe insieme.
     * Se un'installazione le ha già entrambe su Mappa vince il quadro (com'era di fatto) e il riquadro della home
     * passa a Pittogrammi, scritto nelle preferenze così le Impostazioni dicono quello che succede davvero.
     */
    static void normalizeExclusive(Context c) {
        android.content.SharedPreferences p = c.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE);
        boolean homeMap = p.getInt(PREF, MAP) != OFF && p.getInt(PREF, MAP) != ICONS;
        if (homeMap && com.mg4.launcher.svc.ClusterWindow.navChoice(c) == com.mg4.launcher.svc.ClusterWindow.NAV_MAP) {
            p.edit().putInt(PREF, ICONS).apply();
            Diag.put("mappa.esclusiva", "entrambe su Mappa: la home passa a pittogrammi (precedenza al quadro)");
        }
    }

    /** scelta esplicita nella riga «Riquadro Navigazione»: Mappa porta il quadro a Frecce, le due preferenze insieme */
    static void setChoice(Context c, int v) {
        android.content.SharedPreferences.Editor e = c.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE).edit();
        e.putInt(PREF, v);
        if (v == MAP && com.mg4.launcher.svc.ClusterWindow.navChoice(c) == com.mg4.launcher.svc.ClusterWindow.NAV_MAP) {
            e.putInt(com.mg4.launcher.svc.ClusterWindow.KEY_NAV, com.mg4.launcher.svc.ClusterWindow.NAV_ARROWS);
            Diag.put("mappa.esclusiva", "scelta Mappa nella home: il quadro passa a frecce");
        }
        e.apply();
    }

    /**
     * scelta esplicita nella riga «Navigazione sul quadro»: Mappa porta la home a Pittogrammi, le due preferenze insieme
     * (il riquadro della home restituisce il video a MG4Link appena arriva la notizia, prima che il quadro lo riceva)
     */
    static void setClusterChoice(Context c, int v) {
        android.content.SharedPreferences p = c.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE);
        android.content.SharedPreferences.Editor e = p.edit();
        e.putInt(com.mg4.launcher.svc.ClusterWindow.KEY_NAV, v);
        if (v == com.mg4.launcher.svc.ClusterWindow.NAV_MAP && p.getInt(PREF, MAP) != OFF && p.getInt(PREF, MAP) != ICONS) {
            e.putInt(PREF, ICONS);
            Diag.put("mappa.esclusiva", "scelta Mappa sul quadro: la home passa a pittogrammi");
        }
        e.apply();
        Diag.put("quadro.impostazioni", "navigazione " + (v == com.mg4.launcher.svc.ClusterWindow.NAV_OFF ? "spenta"
                : v == com.mg4.launcher.svc.ClusterWindow.NAV_MAP ? "mappa" : "frecce"));
    }

    private final NavCardView card;
    private final SurfaceView map;
    private IBinder service;
    private Surface surface;
    private boolean bound, attachedToMg4Link, showing, inWindow;
    /** misura del video detta da MG4Link: decide le proporzioni dell'immagine nel riquadro */
    private int videoW, videoH;
    /** ultima misura in cui MG4Link ci ha mandato la sola mappa (vale anche mentre la adatta a una misura nuova) */
    private int mapW, mapH;
    /**
     * MG4Link 2.2.8-beta12: a ogni misura nuova il telefono si ricollega (4-9 s, l'audio di Android Auto si ferma un
     * attimo). La misura nuova si dice solo quando resta ferma (es. in «sposta»), come chiede la sua guida.
     */
    private static final long RESIZE_SETTLE_MS = 1500;
    /** una notizia di MG4Link è arrivata dopo l'ultimo prestito */
    private boolean stateSinceAttach;
    /**
     * Log 29/11 22:49 (1.0.3.31): MG4Link risponde 1 sia con la mappa sia con tutto Android Auto. Con tutto Android
     * Auto manda subito anche la sua notizia (con la misura del video); con la mappa già pronta non manda niente.
     * Quindi: risposta 1 e nessuna notizia entro poco = mappa.
     */
    private static final long MAP_CONFIRM_MS = 800;
    private final Runnable confirmMap = () -> {
        if (attachedToMg4Link && !stateSinceAttach) show(true);
    };
    /**
     * l'utente 29/11 23:27: la mappa ha gli angoli a 90° invece che smussati come gli altri riquadri. La SurfaceView non
     * si ritaglia (su Android 9 il suo contenuto sta dietro la finestra, il ritaglio dei genitori non vale) e la
     * TextureView sulla radio resta nera: sopra i quattro angoli si ridisegna quello che c'è dietro il riquadro (gli
     * sfondi dei contenitori, cioè lo sfondo della home). Stesso raggio del vetro della scheda (NavCardView, 30 dp).
     */
    private static final float CORNER_DP = 30;
    private final Path corners = new Path();
    private final int[] here = new int[2], there = new int[2];
    /** contenitori dal più esterno al più vicino: si rifà quando il riquadro entra nella finestra */
    private final java.util.ArrayList<View> behind = new java.util.ArrayList<>();
    private final Runnable reattach = () -> {
        detach();
        attach();
    };

    /** MG4Link ci avvisa (chiamate one-way, su un thread del binder): il video è o non è nel riquadro */
    private final Binder client = new Binder() {
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code != STATE) return super.onTransact(code, data, reply, flags);
            data.enforceInterface(CLIENT_DESCRIPTOR);
            final boolean on = data.readInt() != 0;
            final int w = data.readInt(), h = data.readInt();
            post(() -> {
                if (choice != MAP) return;   // notizia arrivata dopo aver lasciato MG4Link
                Diag.put("mappa.stato", (on ? "nel riquadro" : "non nel riquadro") + (w > 0 ? " · " + w + " × " + h : ""));
                stateSinceAttach = true;
                removeCallbacks(confirmMap);
                videoW = w;
                videoH = h;
                // senza misura non si sa cosa arriva (log 29/11: «nel riquadro» senza misura era tutto Android Auto)
                boolean map = on && w > 0 && h > 0 && (isMapOnly() || (w == mapW && h == mapH));
                if (map) {
                    mapW = w;
                    mapH = h;
                }
                show(map);
            });
            return true;
        }
    };

    private final ServiceConnection connection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder b) {
            service = b;
            attach();
        }

        @Override public void onServiceDisconnected(ComponentName name) {
            // MG4Link si è chiuso o si aggiorna: torna la scheda; Android ricollega da solo
            service = null;
            attachedToMg4Link = false;
            Diag.put("mappa.servizio", "MG4Link chiuso o in aggiornamento");
            show(false);
        }
    };

    private final SurfaceHolder.Callback holder = new SurfaceHolder.Callback() {
        @Override public void surfaceCreated(SurfaceHolder h) {
            surface = h.getSurface();
            attach();
        }

        @Override public void surfaceChanged(SurfaceHolder h, int format, int w, int hh) {
            // la superficie resta la stessa anche quando cambia misura: MG4Link continua a disegnarci
        }

        @Override public void surfaceDestroyed(SurfaceHolder h) {
            // va restituita prima di tornare: dopo, MG4Link non deve più disegnarci
            detach();
            surface = null;
            show(false);
        }
    };

    MapCardView(Context c, VehicleClient vehicle, Runnable onTap) {
        super(c);
        card = new NavCardView(c, vehicle, null);
        card.setClickable(false);   // il tocco lo prende il contenitore (e la pressione lunga resta della home)
        map = new SurfaceView(c);
        map.getHolder().addCallback(holder);
        addView(map, new LayoutParams(1, 1, Gravity.TOP | Gravity.START));
        addView(card, new LayoutParams(-1, -1));
        setClickable(true);
        setOnClickListener(v -> {
            if (onTap != null) onTap.run();
        });
        setContentDescription(L.it() ? "Navigazione" : "Navigation");
        prefs = c.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE);
    }

    /** la scelta delle Impostazioni: collega o lascia MG4Link, accende o spegne le indicazioni della scheda */
    private void applyChoice() {
        int v = choice(getContext());
        // l'utente 30/11 23:37: con la mappa sul quadro MG4Link la manda lì (un posto solo): qui i pittogrammi
        if (v == MAP && com.mg4.launcher.svc.ClusterWindow.navChoice(getContext())
                == com.mg4.launcher.svc.ClusterWindow.NAV_MAP) v = ICONS;
        if (v != choice) Diag.put("mappa.scelta", v == OFF ? "spento" : v == MAP ? "mappa" : "pittogrammi");
        choice = v;
        card.setGuidance(v != OFF);
        if (v == MAP) bindMg4Link();
        else unbindMg4Link();
    }

    private void bindMg4Link() {
        if (bound || !inWindow || !isInstalled()) return;
        try {
            bound = getContext().bindService(new Intent(ACTION).setPackage(MG4LINK), connection, Context.BIND_AUTO_CREATE);
        } catch (SecurityException e) {
            Diag.put("mappa.collega", "permesso negato: " + e.getMessage());
        }
        if (!bound) Diag.putQuiet("mappa.collega", "non riuscito (serve MG4Link 2.2.8-beta11 o più nuovo)");
    }

    /** restituisce la superficie e lascia il servizio: torna la scheda */
    private void unbindMg4Link() {
        removeCallbacks(reattach);
        removeCallbacks(confirmMap);
        detach();
        if (bound) {
            getContext().unbindService(connection);
            bound = false;
        }
        service = null;
        show(false);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        inWindow = true;
        behind.clear();
        for (android.view.ViewParent p = getParent(); p instanceof View; p = p.getParent()) behind.add(0, (View) p);
        prefs.registerOnSharedPreferenceChangeListener(prefsListener);
        choice = -1;   // si riapplica sempre all'entrata nella finestra
        applyChoice();
    }

    @Override
    protected void onDetachedFromWindow() {
        inWindow = false;
        prefs.unregisterOnSharedPreferenceChangeListener(prefsListener);
        behind.clear();
        removeCallbacks(reattach);
        removeCallbacks(confirmMap);
        detach();
        if (bound) {
            getContext().unbindService(connection);
            bound = false;
        }
        service = null;
        super.onDetachedFromWindow();
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        // angoli: il rettangolo del riquadro meno il rettangolo smussato (preparati qui, mai in onDraw)
        corners.reset();
        Path round = new Path();
        float r = Ui.dp(getContext(), CORNER_DP);
        round.addRoundRect(new RectF(0, 0, w, h), r, r, Path.Direction.CW);
        corners.addRect(0, 0, w, h, Path.Direction.CW);
        corners.op(round, Path.Op.DIFFERENCE);
        // la mappa resta: finché il telefono non la ridisegna, MG4Link la adatta intera alla forma nuova
        if (showing) resizeMap(true);
        // la forma nuova va detta a MG4Link (restituire e prestare di nuovo), ma solo a misura ferma
        if (attachedToMg4Link && (w != ow || h != oh)) {
            removeCallbacks(reattach);
            postDelayed(reattach, RESIZE_SETTLE_MS);
        }
    }

    private boolean isInstalled() {
        try {
            getContext().getPackageManager().getPackageInfo(MG4LINK, 0);
            return true;
        } catch (Exception e) {
            return false;   // MG4Link non c'è: resta la scheda, niente da collegare
        }
    }

    /** presta la superficie a MG4Link con la misura del riquadro */
    private void attach() {
        if (service == null || surface == null || !surface.isValid() || !inWindow) return;
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            data.writeInt(1);
            surface.writeToParcel(data, 0);
            data.writeStrongBinder(client);
            data.writeInt(getWidth());
            data.writeInt(getHeight());
            stateSinceAttach = false;
            removeCallbacks(confirmMap);
            service.transact(ATTACH, data, reply, 0);
            boolean now = reply.readInt() == 1;   // risposta semplice, senza intestazione delle eccezioni
            attachedToMg4Link = true;
            Diag.putQuiet("mappa.presta", getWidth() + " × " + getHeight() + (now ? " · mappa già nel riquadro" : ""));
            // 1 = c'è già un'immagine: è la mappa solo se MG4Link non manda notizie (vedi MAP_CONFIRM_MS).
            // 0 = si aspetta la sua notizia, che dice se arriva la sola mappa
            if (now) postDelayed(confirmMap, MAP_CONFIRM_MS);
        } catch (RemoteException | RuntimeException e) {
            Diag.put("mappa.presta", "errore: " + e);
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private void detach() {
        if (!attachedToMg4Link || service == null) {
            attachedToMg4Link = false;
            return;
        }
        attachedToMg4Link = false;
        removeCallbacks(confirmMap);
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            service.transact(DETACH, data, reply, 0);
        } catch (RemoteException | RuntimeException e) {
            Diag.put("mappa.restituisci", "errore: " + e);
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    @Override
    protected void dispatchDraw(Canvas c) {
        super.dispatchDraw(c);
        if (!showing || corners.isEmpty()) return;
        // sopra la mappa, nei soli angoli, gli sfondi dei contenitori dal più esterno al più vicino
        getLocationInWindow(here);
        c.save();
        c.clipPath(corners);
        for (int i = 0; i < behind.size(); i++) {
            View v = behind.get(i);
            Drawable bg = v.getBackground();
            if (bg == null) continue;
            v.getLocationInWindow(there);
            c.save();
            c.translate(there[0] - here[0], there[1] - here[1]);
            bg.draw(c);
            c.restore();
        }
        c.restore();
    }

    /** mappa a tutto riquadro, oppure la scheda di prima */
    private void show(boolean on) {
        if (on == showing) return;
        showing = on;
        invalidate();   // angoli smussati solo sopra la mappa
        resizeMap(on);
        card.setVisibility(on ? View.GONE : View.VISIBLE);
        if (on) Diag.putQuiet("mappa.mostra", "sola mappa " + videoW + " × " + videoH);
        else if (videoW > 0 && !isMapOnly()) Diag.putQuiet("mappa.mostra", "no: MG4Link manda tutto Android Auto ("
                + videoW + " × " + videoH + "); in MG4Link la «mappa extra» va messa sul riquadro");
    }

    /**
     * l'utente 29/11: nel riquadro va solo la mappa, mai tutto Android Auto (rimpicciolito non ha senso e stirato perde
     * le proporzioni). La «mappa extra» di MG4Link arriva già nella forma del riquadro: la riconosciamo dalla misura
     * che MG4Link ci dice: dalla 2.2.8-beta12 è la misura esatta del riquadro. Tutto Android Auto ha la misura del video
     * (1920 × 1080). Non bastano le proporzioni: a 4 colonne piena (928 × 535) il riquadro è quasi 16:9 come il video
     * intero (provato sull'emulatore 29/11 23:17). Si tollerano 2 px per gli arrotondamenti.
     */
    private boolean isMapOnly() {
        int tw = getWidth(), th = getHeight();
        if (videoW <= 0 || videoH <= 0 || tw <= 0 || th <= 0) return false;
        return Math.abs(videoW - tw) <= 2 && Math.abs(videoH - th) <= 2;
    }

    private void resizeMap(boolean big) {
        LayoutParams lp = (LayoutParams) map.getLayoutParams();
        int w = big ? LayoutParams.MATCH_PARENT : 1, h = big ? LayoutParams.MATCH_PARENT : 1;
        if (lp.width == w && lp.height == h) return;
        lp.width = w;
        lp.height = h;
        map.setLayoutParams(lp);
    }
}

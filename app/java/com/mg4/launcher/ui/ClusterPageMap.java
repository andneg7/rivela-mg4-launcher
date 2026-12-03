package com.mg4.launcher.ui;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.text.TextPaint;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.widget.FrameLayout;

import com.mg4.launcher.L;
import com.mg4.launcher.svc.Diag;

/**
 * Chat T 30/11/2026 (l'utente 23:37, «esatto, si mette il disclaimer»): la mappa di Android Auto nella finestra del quadro
 * (scheda Navigazione), al posto delle frecce. Stesso servizio di MG4Link del riquadro della home ({@link MapCardView}):
 * gli si presta la superficie di una SurfaceView con la misura della finestra (260 × 260) e MG4Link ci disegna la sua
 * «mappa extra». MG4Link la manda in un solo posto: con la mappa sul quadro il riquadro della home mostra i pittogrammi
 * (lo decide {@link MapCardView}).
 *
 * <p>Si vede la mappa solo quando MG4Link dice che è nel riquadro con la misura esatta della finestra (come nella home:
 * Android Auto intero ha la misura del video, 1920 × 1080). Altrimenti una scritta breve su fondo scuro dice cosa manca.
 * La superficie si restituisce prima che sparisca. In {@code onDraw} non si crea nessun oggetto.
 */
public final class ClusterPageMap extends FrameLayout {
    private static final String MG4LINK = "com.allgo.app.androidauto";
    private static final String ACTION = "com.allgo.app.androidauto.PROJECTION_TILE";
    private static final String DESCRIPTOR = "com.allgo.app.androidauto.IProjectionTile";
    private static final String CLIENT_DESCRIPTOR = "com.allgo.app.androidauto.IProjectionTileClient";
    private static final int ATTACH = IBinder.FIRST_CALL_TRANSACTION, DETACH = IBinder.FIRST_CALL_TRANSACTION + 1;
    private static final int STATE = IBinder.FIRST_CALL_TRANSACTION;
    /** risposta 1 e nessuna notizia entro poco = la mappa c'era già (stesso comportamento visto nella home, log 29/11) */
    private static final long MAP_CONFIRM_MS = 800;
    private static final int BG = 0xFF0C0C0C, SUB = 0xB3FFFFFF;
    private static final float REF = 260f, TEXT_SIZE = 17, LINE = 24;

    private final Context app;
    private final SurfaceView map;
    private final Hint hint;
    private IBinder service;
    private Surface surface;
    private boolean bound, lent, showing, inWindow, stateSinceAttach;

    private final Runnable confirmMap = () -> {
        if (lent && !stateSinceAttach) show(true);
    };

    /** MG4Link ci avvisa (one-way, thread del binder): il video è o non è nel riquadro, con la sua misura */
    private final Binder client = new Binder() {
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code != STATE) return super.onTransact(code, data, reply, flags);
            data.enforceInterface(CLIENT_DESCRIPTOR);
            final boolean on = data.readInt() != 0;
            final int w = data.readInt(), h = data.readInt();
            post(() -> {
                if (!lent) return;   // notizia arrivata dopo aver restituito la superficie
                stateSinceAttach = true;
                removeCallbacks(confirmMap);
                boolean exact = Math.abs(w - getWidth()) <= 2 && Math.abs(h - getHeight()) <= 2;
                Diag.put("quadro.mappa", (on ? "nel riquadro" : "non nel riquadro") + (w > 0 ? " · " + w + " × " + h : "")
                        + (on && !exact ? " · non è la sola mappa: in MG4Link «Extra map» acceso e «Show the map» su «Other»" : ""));
                show(on && exact);
            });
            return true;
        }
    };

    private final ServiceConnection connection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder b) {
            service = b;
            lend();
        }

        @Override public void onServiceDisconnected(ComponentName name) {
            service = null;
            lent = false;
            Diag.put("quadro.mappa", "MG4Link chiuso o in aggiornamento");
            show(false);
        }
    };

    private final SurfaceHolder.Callback holder = new SurfaceHolder.Callback() {
        @Override public void surfaceCreated(SurfaceHolder h) {
            surface = h.getSurface();
            lend();
        }

        @Override public void surfaceChanged(SurfaceHolder h, int format, int w, int hh) {
            // la finestra del quadro ha misura fissa: niente da ridire a MG4Link
        }

        @Override public void surfaceDestroyed(SurfaceHolder h) {
            giveBack();   // prima di tornare: dopo, MG4Link non deve più disegnarci
            surface = null;
            show(false);
        }
    };

    public ClusterPageMap(Context c) {
        super(c);
        app = c.getApplicationContext();
        setBackgroundColor(BG);
        map = new SurfaceView(c);
        map.getHolder().addCallback(holder);
        addView(map, new LayoutParams(-1, -1));
        hint = new Hint(c);
        addView(hint, new LayoutParams(-1, -1));
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        inWindow = true;
        if (!bound && installed()) {
            try {
                bound = app.bindService(new Intent(ACTION).setPackage(MG4LINK), connection, Context.BIND_AUTO_CREATE);
            } catch (SecurityException e) {
                Diag.put("quadro.mappa", "permesso negato: " + e.getMessage());
            }
            if (!bound) Diag.putQuiet("quadro.mappa", "collegamento a MG4Link non riuscito (serve 2.2.8-beta11 o più nuovo)");
        }
        hint.set(bound ? 1 : 0);
    }

    @Override
    protected void onDetachedFromWindow() {
        inWindow = false;
        removeCallbacks(confirmMap);
        giveBack();
        if (bound) {
            app.unbindService(connection);
            bound = false;
        }
        service = null;
        super.onDetachedFromWindow();
    }

    private boolean installed() {
        try {
            app.getPackageManager().getPackageInfo(MG4LINK, 0);
            return true;
        } catch (Exception e) {
            return false;   // MG4Link non c'è: resta la scritta, niente da collegare
        }
    }

    /** presta la superficie a MG4Link con la misura della finestra */
    private void lend() {
        if (service == null || surface == null || !surface.isValid() || !inWindow || getWidth() <= 0) return;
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
            boolean now = reply.readInt() == 1;
            lent = true;
            Diag.putQuiet("quadro.mappa", "superficie prestata " + getWidth() + " × " + getHeight() + (now ? " · immagine già pronta" : ""));
            if (now) postDelayed(confirmMap, MAP_CONFIRM_MS);
        } catch (RemoteException | RuntimeException e) {
            Diag.put("quadro.mappa", "prestito: errore " + e);
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private void giveBack() {
        removeCallbacks(confirmMap);
        if (!lent || service == null) {
            lent = false;
            return;
        }
        lent = false;
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            service.transact(DETACH, data, reply, 0);
        } catch (RemoteException | RuntimeException e) {
            Diag.put("quadro.mappa", "restituzione: errore " + e);
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private void show(boolean on) {
        if (on == showing) return;
        showing = on;
        hint.setVisibility(on ? View.GONE : View.VISIBLE);
        if (!on) hint.set(bound ? 1 : 0);
    }

    /** scritta quando la mappa non c'è: 0 = MG4Link assente, 1 = in attesa della mappa */
    private static final class Hint extends View {
        private final TextPaint p = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private String a = "", b = "";
        private float k = 1f;

        Hint(Context c) {
            super(c);
            p.setColor(SUB);
            p.setTypeface(Typeface.DEFAULT_BOLD);
            p.setTextAlign(Paint.Align.CENTER);
            setBackgroundColor(BG);
        }

        void set(int what) {
            boolean it = L.it();
            a = what == 0 ? (it ? "MG4Link non c'è" : "MG4Link missing") : (it ? "Mappa in arrivo" : "Waiting for the map");
            b = what == 0 ? "" : (it ? "da MG4Link" : "from MG4Link");
            invalidate();
        }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            k = Math.min(w, h) / REF;
            p.setTextSize(TEXT_SIZE * k);
        }

        @Override
        protected void onDraw(Canvas c) {
            float mid = getWidth() / 2f, cy = getHeight() / 2f;
            if (b.isEmpty()) c.drawText(a, mid, cy + TEXT_SIZE * k / 3f, p);
            else {
                c.drawText(a, mid, cy - LINE * k / 2f + TEXT_SIZE * k / 3f, p);
                c.drawText(b, mid, cy + LINE * k / 2f + TEXT_SIZE * k / 3f, p);
            }
        }
    }
}

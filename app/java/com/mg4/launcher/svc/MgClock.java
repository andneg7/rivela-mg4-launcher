package com.mg4.launcher.svc;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.IBinder;
import android.os.Parcel;

/**
 * Ora, data e fuso orario tramite il servizio delle impostazioni MG (21/12/2026, l'utente: schermata «Ora e data»).
 * <p>È lo stesso servizio che usa l'app Impostazioni di serie ({@code IGeneralService}, letto dal firmware R67): oltre
 * ad Android aggiorna anche l'orologio del quadro, che altrimenti rimetterebbe la sua ora. Il servizio è esportato senza
 * permessi; si chiama con il binder (numeri delle transazioni e formato presi dal suo codice). Le letture non passano
 * di qui: bastano le impostazioni di Android.
 */
public final class MgClock {
    private static final String PKG = "com.saicmotor.service.systemsettings";
    private static final String CLS = PKG + ".SettingsService";
    private static final String ACTION = PKG + ".IGeneralService";
    private static final String DESCRIPTOR = "com.saicmotor.sdk.systemsettings.IGeneralService";
    private static final int SET_TIME_AUTO = 5, SET_24_HOUR = 7, SET_TIME = 9, SET_TIME_ZONE = 10;

    private final Context app;
    private final Runnable onChange;
    private IBinder binder;
    private boolean bound;

    private final ServiceConnection connection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            binder = service;
            Diag.put("ora.servizio", "collegato");
            onChange.run();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            binder = null;
            Diag.put("ora.servizio", "scollegato");
            onChange.run();
        }
    };

    /** onChange: chiamato quando il servizio si collega o si scollega */
    public MgClock(Context c, Runnable onChange) {
        app = c.getApplicationContext();
        this.onChange = onChange;
    }

    public void bind() {
        if (bound) return;
        Intent i = new Intent(ACTION).setClassName(PKG, CLS);
        try {
            bound = app.bindService(i, connection, Context.BIND_AUTO_CREATE);
            if (!bound) Diag.put("ora.servizio", "collegamento non riuscito");
        } catch (RuntimeException e) {
            Diag.put("ora.servizio", "collegamento non riuscito: " + e);
        }
    }

    public void unbind() {
        if (!bound) return;
        bound = false;
        binder = null;
        try {
            app.unbindService(connection);
        } catch (RuntimeException e) {
            Diag.put("ora.servizio", "scollegamento non riuscito: " + e);
        }
    }

    public boolean ready() {
        return binder != null;
    }

    public void setAutomatic(boolean on) {
        call(SET_TIME_AUTO, "automatica " + on, p -> p.writeInt(on ? 1 : 0));
    }

    public void set24Hour(boolean on) {
        call(SET_24_HOUR, "24 ore " + on, p -> p.writeInt(on ? 1 : 0));
    }

    public void setTime(long millis) {
        call(SET_TIME, "ora " + new java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", java.util.Locale.ITALY)
                .format(new java.util.Date(millis)), p -> p.writeLong(millis));
    }

    public void setTimeZone(String id) {
        call(SET_TIME_ZONE, "fuso " + id, p -> p.writeString(id));
    }

    private interface Args {
        void write(Parcel p);
    }

    private void call(int code, String what, Args args) {
        IBinder b = binder;
        if (b == null) {
            Diag.put("ora.comando", what + " · servizio non collegato");
            return;
        }
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            args.write(data);
            b.transact(code, data, reply, 0);
            reply.readException();
            Diag.put("ora.comando", what);
        } catch (Exception e) {
            Diag.put("ora.comando", what + " · non riuscito: " + e);
        } finally {
            reply.recycle();
            data.recycle();
        }
    }
}

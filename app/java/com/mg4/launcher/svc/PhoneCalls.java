package com.mg4.launcher.svc;

import android.app.ActivityManager;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothProfile;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ComponentName;
import android.content.ServiceConnection;
import android.os.Handler;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Looper;
import android.os.SystemClock;
import android.telecom.TelecomManager;

import com.mg4.launcher.ui.Prefs;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Chiamate in corso sul vivavoce Bluetooth (profilo HFP lato auto, classi nascoste di Android 9 usate per
 * riflessione, permesse dalla firma di sistema):
 * <ul>
 * <li>stato: elenco delle chiamate del telefono collegato ({@code BluetoothHeadsetClient.getCurrentCalls}), letto a
 * ogni avviso {@code AG_CALL_CHANGED} e ogni secondo finché c'è una chiamata;</li>
 * <li>riaggancia / rispondi / rifiuta: {@code terminateCall} / {@code acceptCall} / {@code rejectCall} del profilo;
 * se non vanno, {@code TelecomManager.endCall} / {@code acceptRingingCall}.</li>
 * </ul>
 * Prima strada per i comandi: il servizio di chiamata dell'auto ({@code com.saicmotor.service.btcall}, interfaccia
 * {@code IBtCall}: 3 rispondi, 4 rifiuta, 5 riaggancia), lo stesso che usa la home MG.
 * Se l'elenco HFP non si legge, lo stato viene da Telecom ({@code isInCall} / {@code isRinging}).
 * Stati HFP: 0 attiva, 1 in attesa, 2 sto chiamando, 3 squilla dall'altra parte, 4 in arrivo, 5 in attesa di
 * risposta (seconda chiamata), 6 trattenuta, 7 chiusa.
 */
public final class PhoneCalls {
    public static final int ACTIVE = 0, HELD = 1, DIALING = 2, ALERTING = 3, INCOMING = 4, WAITING = 5, TERMINATED = 7;
    private static final String ACTION_CALL_CHANGED = "android.bluetooth.headsetclient.profile.action.AG_CALL_CHANGED";

    /** Una chiamata: stato HFP, numero, da quando è attiva (elapsedRealtime, 0 se non ancora). */
    public static final class Call {
        public final int state;
        public final String number;
        public final long activeSince;
        final Object raw;
        final BluetoothDevice device;

        Call(int state, String number, long activeSince, Object raw, BluetoothDevice device) {
            this.state = state;
            this.number = number == null ? "" : number;
            this.activeSince = activeSince;
            this.raw = raw;
            this.device = device;
        }

        public boolean incoming() { return state == INCOMING || state == WAITING; }
    }

    public interface Listener { void onCalls(List<Call> calls); }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final List<Listener> LISTENERS = new CopyOnWriteArrayList<>();
    private static volatile List<Call> calls = Collections.emptyList();
    private static volatile BluetoothProfile hfp;
    private static Context app;
    private static long activeAt;       // inizio della chiamata attiva (per il contatore)
    private static String activeNum = "";
    private static boolean polling;
    private static volatile IBinder saic;
    private static final String SAIC_DESC = "com.saicmotor.sdk.btcall.IBtCall";
    private static final int SAIC_ANSWER = 3, SAIC_REJECT = 4, SAIC_TERMINATE = 5, SAIC_DTMF = 10;

    private PhoneCalls() { }

    public static void start(Context c) {
        if (app != null) return;
        app = c.getApplicationContext();
        try {
            BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
            if (a != null) a.getProfileProxy(app, new BluetoothProfile.ServiceListener() {
                @Override public void onServiceConnected(int profile, BluetoothProfile proxy) {
                    hfp = proxy;
                    Diag.put("telefono.vivavoce", "profilo collegato");
                    refresh();
                }

                @Override public void onServiceDisconnected(int profile) { hfp = null; }
            }, PhoneBook.HEADSET_CLIENT);
        } catch (Throwable e) {
            Diag.put("telefono.vivavoce", "profilo non disponibile: " + e.getClass().getSimpleName());
        }
        // servizio di chiamata dell'auto
        try {
            Intent i = new Intent("com.saicmotor.service.btcall.BtCallService").setPackage("com.saicmotor.service.btcall");
            boolean b = app.bindService(i, new ServiceConnection() {
                @Override public void onServiceConnected(ComponentName n, IBinder s) { saic = s; Diag.put("telefono.servizioAuto", "collegato"); }

                @Override public void onServiceDisconnected(ComponentName n) { saic = null; }
            }, Context.BIND_AUTO_CREATE);
            if (!b) Diag.put("telefono.servizioAuto", "non collegabile");
        } catch (Throwable e) {
            Diag.put("telefono.servizioAuto", "non collegabile: " + e.getClass().getSimpleName());
        }
        try {
            IntentFilter f = new IntentFilter(ACTION_CALL_CHANGED);
            f.addAction("android.bluetooth.headsetclient.profile.action.CONNECTION_STATE_CHANGED");
            app.registerReceiver(new BroadcastReceiver() {
                @Override public void onReceive(Context c, Intent i) { refresh(); }
            }, f);
        } catch (Throwable e) {
            Diag.put("telefono.vivavoce", "avvisi non disponibili: " + e.getClass().getSimpleName());
        }
    }

    public static List<Call> current() { return calls; }

    /** 1.0.1.123: true se un telefono è collegato all'auto in vivavoce (Bluetooth della radio occupato col telefono). */
    @SuppressWarnings("MissingPermission")
    public static boolean phoneConnected() {
        BluetoothProfile p = hfp;
        if (p == null) return false;
        try {
            return !p.getConnectedDevices().isEmpty();
        } catch (Throwable e) {
            return false;
        }
    }

    public static void addListener(Listener l) { LISTENERS.add(l); l.onCalls(calls); }

    public static void removeListener(Listener l) { LISTENERS.remove(l); }

    /** Rilegge le chiamate dal profilo (sul thread principale: sono chiamate di binder veloci). */
    public static void refresh() {
        MAIN.post(PhoneCalls::read);
    }

    private static void read() {
        BluetoothProfile p = hfp;
        List<Call> out = new ArrayList<>();
        if (p != null) {
            try {
                for (BluetoothDevice d : p.getConnectedDevices()) {
                    Object l = p.getClass().getMethod("getCurrentCalls", BluetoothDevice.class).invoke(p, d);
                    if (!(l instanceof List)) continue;
                    for (Object o : (List<?>) l) {
                        int st = (Integer) o.getClass().getMethod("getState").invoke(o);
                        if (st == TERMINATED) continue;
                        String num = (String) o.getClass().getMethod("getNumber").invoke(o);
                        out.add(new Call(st, num, 0, o, d));
                    }
                }
            } catch (Throwable e) {
                Throwable t = e.getCause() != null ? e.getCause() : e;
                Diag.put("telefono.chiamate", "lettura non riuscita: " + t.getClass().getSimpleName() + " " + t.getMessage());
            }
        }
        // l'elenco HFP non c'è: chiamata vista da Telecom (senza numero)
        if (out.isEmpty()) {
            try {
                TelecomManager tm = (TelecomManager) app.getSystemService(Context.TELECOM_SERVICE);
                boolean ringing = (Boolean) tm.getClass().getMethod("isRinging").invoke(tm);   // nascosto in Android 9
                if (ringing) out.add(new Call(INCOMING, "", 0, null, null));
                else if (tm.isInCall()) out.add(new Call(ACTIVE, "", 0, null, null));
            } catch (Throwable ignored) {
            }
        }
        // contatore: parte quando la chiamata diventa attiva, si tiene finché resta la stessa
        Call act = null;
        for (Call c : out) if (c.state == ACTIVE) { act = c; break; }
        if (act == null) { activeAt = 0; activeNum = ""; }
        else if (activeAt == 0 || !activeNum.equals(act.number)) { activeAt = SystemClock.elapsedRealtime(); activeNum = act.number; }
        List<Call> fin = new ArrayList<>();
        for (Call c : out) fin.add(c.state == ACTIVE ? new Call(c.state, c.number, activeAt, c.raw, c.device) : c);
        if (calls.isEmpty() && !fin.isEmpty()) callStartedAt = SystemClock.elapsedRealtime();
        boolean changed = fin.size() != calls.size();
        for (int i = 0; !changed && i < fin.size(); i++) changed = fin.get(i).state != calls.get(i).state || !fin.get(i).number.equals(calls.get(i).number);
        calls = Collections.unmodifiableList(fin);
        if (changed) {
            StringBuilder s = new StringBuilder();
            for (Call c : fin) s.append(c.state).append(' ').append(c.number.isEmpty() ? "?" : "num").append(" · ");
            Diag.put("telefono.chiamate", fin.isEmpty() ? "nessuna" : s.toString());
            for (Listener l : LISTENERS) l.onCalls(calls);
            stockCallView(!fin.isEmpty());
        } else if (aaClaimed || hasIncomingCall()) {
            // Il primo piano può cambiare senza un evento HFP.
            updateAaCallView(StartGuard.topPackage(app), false);
        }
        // finché c'è una chiamata si rilegge ogni secondo (gli avvisi possono mancare)
        if (!fin.isEmpty() && !polling) {
            polling = true;
            MAIN.postDelayed(() -> { polling = false; read(); }, 1000);
        }
    }

    /** Riaggancia la chiamata attiva (o quella che sta partendo). */
    public static void hangup() {
        Call c = pick(ACTIVE, DIALING, ALERTING, HELD);
        boolean ok = saicCall(SAIC_TERMINATE);
        if (!ok && c != null && c.raw != null && hfp != null) {
            try {
                Class<?> callCls = Class.forName("android.bluetooth.BluetoothHeadsetClientCall");
                ok = (Boolean) hfp.getClass().getMethod("terminateCall", BluetoothDevice.class, callCls).invoke(hfp, c.device, c.raw);
            } catch (Throwable e) {
                Diag.put("telefono.riaggancia", "profilo: " + e.getClass().getSimpleName());
            }
        }
        if (!ok) ok = telecom("endCall");
        Diag.put("telefono.riaggancia", ok ? "ok" : "non riuscito");
        refresh();
    }

    /** Risponde alla chiamata in arrivo. */
    public static void answer() {
        Call c = pick(INCOMING, WAITING);
        boolean ok = saicCall(SAIC_ANSWER);
        if (!ok && c != null && c.device != null && hfp != null) {
            try {
                ok = (Boolean) hfp.getClass().getMethod("acceptCall", BluetoothDevice.class, int.class).invoke(hfp, c.device, 0);
            } catch (Throwable e) {
                Diag.put("telefono.rispondi", "profilo: " + e.getClass().getSimpleName());
            }
        }
        if (!ok) ok = telecom("acceptRingingCall");
        Diag.put("telefono.rispondi", ok ? "ok" : "non riuscito");
        refresh();
    }

    /** Rifiuta la chiamata in arrivo. */
    public static void reject() {
        Call c = pick(INCOMING, WAITING);
        boolean ok = saicCall(SAIC_REJECT);
        if (!ok && c != null && c.device != null && hfp != null) {
            try {
                ok = (Boolean) hfp.getClass().getMethod("rejectCall", BluetoothDevice.class).invoke(hfp, c.device);
            } catch (Throwable e) {
                Diag.put("telefono.rifiuta", "profilo: " + e.getClass().getSimpleName());
            }
        }
        if (!ok) ok = telecom("endCall");
        Diag.put("telefono.rifiuta", ok ? "ok" : "non riuscito");
        refresh();
    }

    /** Tono della tastiera durante la chiamata (0-9, *, #). */
    public static void dtmf(char ch) {
        boolean ok = saicCall(SAIC_DTMF, String.valueOf(ch));
        if (!ok && hfp != null) {
            Call c = pick(ACTIVE, DIALING, ALERTING, HELD);
            BluetoothDevice d = c != null ? c.device : null;
            try {
                if (d == null && !hfp.getConnectedDevices().isEmpty()) d = hfp.getConnectedDevices().get(0);
                if (d != null) ok = (Boolean) hfp.getClass().getMethod("sendDTMF", BluetoothDevice.class, byte.class).invoke(hfp, d, (byte) ch);
            } catch (Throwable e) {
                Diag.put("telefono.toni", "profilo: " + e.getClass().getSimpleName());
            }
        }
        Diag.put("telefono.toni", ok ? "ok" : "non riuscito");
    }

    // ---- 1.0.1.148 / 26/11/2026: niente banner di chiamata MG sopra la nostra schermata ----
    //
    // IBtCall.callViewHide(boolean) (transazione 19) dice alla SystemUI se la schermata di chiamata è nascosta
    // (letto nel firmware SWI68 R67, BtPhoneController: onCallViewHide imposta mIsInCallingView = !hide).
    // - hide = true  → «nessuna schermata di chiamata davanti»: la SystemUI mostra il suo banner e la pillola nella
    //   barra di sistema. Lo manda il servizio dell'auto stesso quando arriva una chiamata e l'app Telefono MG non è
    //   davanti (InCallServiceManager.onCallAdded).
    // - hide = false → «una schermata di chiamata è già davanti»: dopo 100 ms la SystemUI chiude il banner e la
    //   pillola (messaggi 7 e 2) e non li rimette quando si risponde.
    // Fino alla 1.0.3.9 il launcher mandava true all'inizio (il contrario di quello che serve). Ora, se davanti c'è
    // il launcher, manda false a ogni cambio delle chiamate (e ancora dopo 800 ms, perché il true del servizio può
    // arrivare dopo il nostro); a fine chiamata rimette true, il valore di quando si accende l'auto.
    // Con l'opzione attiva si interviene anche in squillo sulla sola proiezione MG4Link.
    // Il banner può comparire per un attimo: la SystemUI lo apre prima che il launcher veda la chiamata.
    // Log: telefono.schermataSerie, telefono.primoPiano.
    private static final int SAIC_CALL_VIEW_HIDE = 19;
    private static final String MG4LINK = "com.allgo.app.androidauto";
    private static final String MG4LINK_PROJECTION = "com.andrerinas.openheadunit.aap.AapProjectionActivity";
    private static boolean stockClaimed;
    private static boolean aaClaimed;
    private static final Runnable REASSERT = () -> {
        if (calls.isEmpty()) return;
        String top = StartGuard.topPackage(app);
        if (aaClaimed) {
            updateAaCallView(top, true);
        } else if (stockClaimed) {
            callViewHide(false, top, "riaffermazione a 800 ms");
        }
    };

    private static void stockCallView(boolean inCall) {
        if (app == null) return;
        if (inCall) {
            String top = StartGuard.topPackage(app);
            boolean ours = app.getPackageName().equals(top);
            boolean aaHandled = updateAaCallView(top, false);
            if (ours) {
                if (callViewHide(false, top, "cambio stato chiamata")) stockClaimed = true;
                scheduleReassert();
            } else if (!aaHandled) {
                Diag.put("telefono.schermataSerie", "lasciata: davanti c'è " + top + " · nessun callViewHide");
            }
            MAIN.postDelayed(() -> Diag.put("telefono.primoPiano", String.valueOf(StartGuard.topPackage(app))), 1500);
        } else {
            MAIN.removeCallbacks(REASSERT);
            if (stockClaimed || aaClaimed) callViewHide(true, StartGuard.topPackage(app), "fine chiamata");
            stockClaimed = false;
            aaClaimed = false;
        }
    }

    private static boolean updateAaCallView(String top, boolean reassert) {
        boolean ringing = hasIncomingCall();
        if (!ringing && !aaClaimed) return false;
        boolean projected = MG4LINK.equals(top) && isAaProjection();
        boolean enabled = projected && Prefs.hideAaCallBanner(app);
        if (aaClaimed && !enabled) {
            MAIN.removeCallbacks(REASSERT);
            aaClaimed = !callViewHide(true, top, projected ? "interruttore AA spento" : "uscita dalla proiezione AA");
            return true;
        }
        if (!projected) return false;
        if (!enabled) {
            Diag.put("telefono.schermataSerie", "non inviato: interruttore spento · davanti " + top);
        } else if (ringing && (!aaClaimed || reassert)) {
            if (callViewHide(false, top, reassert ? "riaffermazione AA a 800 ms" : "squillo in proiezione AA")) {
                aaClaimed = true;
                if (!reassert) scheduleReassert();
            }
        }
        return true;
    }

    private static boolean hasIncomingCall() {
        for (Call call : calls) if (call.incoming()) return true;
        return false;
    }

    @SuppressWarnings("deprecation")
    private static boolean isAaProjection() {
        try {
            ActivityManager am = (ActivityManager) app.getSystemService(Context.ACTIVITY_SERVICE);
            List<ActivityManager.RunningTaskInfo> tasks = am.getRunningTasks(1);
            if (tasks == null || tasks.isEmpty()) return false;
            ComponentName top = tasks.get(0).topActivity;
            return top != null && MG4LINK.equals(top.getPackageName()) && MG4LINK_PROJECTION.equals(top.getClassName());
        } catch (RuntimeException e) {
            Diag.put("telefono.schermataSerie", "errore lettura proiezione AA: " + errorText(e));
            return false;
        }
    }

    private static void scheduleReassert() {
        MAIN.removeCallbacks(REASSERT);
        MAIN.postDelayed(REASSERT, 800);
    }

    /** 03/12/2026: momento (elapsedRealtime) in cui è iniziata la chiamata in corso: distingue una chiamata dall'altra. */
    static volatile long callStartedAt;

    /** 03/12/2026: true se la chiamata in corso è partita col launcher davanti (la schermata della chiamata è la nostra). */
    static boolean ownsCallScreen() { return stockClaimed && !calls.isEmpty(); }

    /** 03/12/2026: dopo aver rimesso davanti il nostro Telefono si ridice al sistema che la schermata è la nostra. */
    static void reclaimCallScreen() {
        if (!ownsCallScreen()) return;
        callViewHide(false, StartGuard.topPackage(app), "ripristino Telefono launcher");
        scheduleReassert();
    }

    private static boolean callViewHide(boolean hide, String top, String phase) {
        String decision = "callViewHide " + hide + " · davanti " + top + " · " + phase;
        IBinder b = saic;
        if (b == null) {
            Diag.put("telefono.schermataSerie", "non inviato: " + decision + " · servizio dell'auto non collegato");
            return false;
        }
        try {
            transactSaic(b, SAIC_CALL_VIEW_HIDE, out -> out.writeInt(hide ? 1 : 0), false);
        } catch (Throwable e) {
            Diag.put("telefono.schermataSerie", "errore: " + decision + " · " + errorText(e));
            return false;
        }
        Diag.put("telefono.schermataSerie", "inviato: " + decision);
        return true;
    }

    private static String errorText(Throwable e) {
        return e.getClass().getSimpleName() + " " + e.getMessage();
    }

    /** argomenti della chiamata, dopo l'intestazione dell'interfaccia */
    private interface SaicArgs {
        void write(Parcel out);
    }

    /**
     * Una chiamata al servizio di chiamata dell'auto (IBtCall): intestazione SAIC_DESC, argomenti, eccezione remota.
     * Con withResult legge anche la risposta (int, diverso da 0 = accettato); senza, dà 1.
     */
    private static int transactSaic(IBinder b, int code, SaicArgs args, boolean withResult) throws Exception {
        Parcel out = Parcel.obtain();
        Parcel in = Parcel.obtain();
        try {
            out.writeInterfaceToken(SAIC_DESC);
            if (args != null) args.write(out);
            b.transact(code, out, in, 0);
            in.readException();
            return withResult ? in.readInt() : 1;
        } finally {
            out.recycle();
            in.recycle();
        }
    }

    /** Comando al servizio di chiamata dell'auto (IBtCall): true se l'ha accettato. */
    private static boolean saicCall(int code) {
        return saicCall(code, null);
    }

    private static boolean saicCall(int code, String arg) {
        IBinder b = saic;
        if (b == null) return false;
        boolean accepted;
        try {
            accepted = transactSaic(b, code, arg == null ? null : out -> out.writeString(arg), true) != 0;
        } catch (Throwable e) {
            Diag.put("telefono.servizioAuto.comando", code + " errore " + errorText(e));
            return false;
        }
        Diag.put("telefono.servizioAuto.comando", code + " → " + accepted);
        return accepted;
    }

    private static Call pick(int... states) {
        for (int st : states) for (Call c : calls) if (c.state == st) return c;
        return null;
    }

    /** Ripiego: TelecomManager.endCall() / acceptRingingCall() (Android 9). */
    private static boolean telecom(String method) {
        try {
            TelecomManager tm = (TelecomManager) app.getSystemService(Context.TELECOM_SERVICE);
            Object r = tm.getClass().getMethod(method).invoke(tm);
            return !(r instanceof Boolean) || (Boolean) r;
        } catch (Throwable e) {
            Throwable t = e.getCause() != null ? e.getCause() : e;
            Diag.put("telefono.telecom." + method, t.getClass().getSimpleName() + " " + t.getMessage());
            return false;
        }
    }
}

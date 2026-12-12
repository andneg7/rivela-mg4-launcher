package com.mg4.launcher.svc;

import android.app.Notification;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

/**
 * Chat T 06/12/2026: sonda solo log per «telefono in carica wireless» (Adu, gruppo Telegram). Sull'auto il segnale
 * non si trova nell'SDK SAIC: si vede solo una notifica push di sistema. Qui si ascolta quella, per sapere da quale
 * app arriva, con che categoria e che testo, e poi decidere dove mostrare l'icona.
 *
 * <p>Interruttore in Impostazioni › Sistema › Diagnostica e log, <b>spento di serie</b>. Da acceso si scrive questo
 * servizio tra gli ascoltatori di notifiche (WRITE_SECURE_SETTINGS), da spento lo si toglie. Nel log:
 * {@code notifSys.stato}, {@code notifSys.attive} (quelle già a schermo al collegamento), {@code notifSys.N} (prime
 * {@link #MAX_LOGGED} arrivate) e {@code notifSys.rimossa}. Le notifiche dei messaggi (WhatsApp, Telegram, SMS) non
 * si registrano. Niente va sullo schermo.
 */
public class NotifProbe extends NotificationListenerService {
    private static final String PREFS = "notifprobe";
    private static final String KEY_ON = "on";
    private static final int MAX_LOGGED = 60;
    private static final int MAX_TEXT = 80;
    private static int logged;

    public static boolean enabled(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ON, false);
    }

    /** dal thread principale (interruttore di Diagnostica) */
    public static void setEnabled(Context c, boolean on) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ON, on).apply();
        sync(c);
    }

    /** dal thread principale, all'avvio (da {@link CableProbe#start}): rimette l'ascolto se il sistema l'ha tolto */
    public static void sync(Context c) {
        try {
            String me = new ComponentName(c, NotifProbe.class).flattenToString();
            String cur = Settings.Secure.getString(c.getContentResolver(), "enabled_notification_listeners");
            StringBuilder out = new StringBuilder();
            boolean has = false;
            if (cur != null) {
                for (String part : cur.split(":")) {
                    if (part.isEmpty()) continue;
                    if (part.equalsIgnoreCase(me)) { has = true; if (!enabled(c)) continue; }
                    if (out.length() > 0) out.append(':');
                    out.append(part);
                }
            }
            boolean on = enabled(c);
            if (on && !has) {
                if (out.length() > 0) out.append(':');
                out.append(me);
            } else if (on == has) {
                Diag.put("notifSys.stato", on ? "acceso" : "spento");
                return;
            }
            Settings.Secure.putString(c.getContentResolver(), "enabled_notification_listeners", out.toString());
            Diag.put("notifSys.stato", on ? "acceso (ascolto aggiunto)" : "spento (ascolto tolto)");
        } catch (Throwable t) {
            Diag.put("notifSys.stato", "errore: " + t);
        }
    }

    @Override
    public void onListenerConnected() {
        try {
            StatusBarNotification[] now = getActiveNotifications();
            StringBuilder sb = new StringBuilder();
            if (now != null) {
                for (StatusBarNotification n : now) {
                    if (isMessaging(n.getPackageName())) continue;
                    if (sb.length() > 0) sb.append(" | ");
                    sb.append(describe(n));
                }
            }
            Diag.put("notifSys.attive", sb.length() == 0 ? "nessuna" : sb.toString());
        } catch (Throwable t) {
            Diag.put("notifSys.attive", "errore: " + t);
        }
    }

    @Override
    public void onNotificationPosted(StatusBarNotification n) {
        if (n == null || isMessaging(n.getPackageName()) || logged >= MAX_LOGGED) return;
        logged++;
        Diag.put("notifSys." + logged, describe(n));
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification n) {
        if (n == null || isMessaging(n.getPackageName()) || logged >= MAX_LOGGED) return;
        logged++;
        Diag.put("notifSys.rimossa." + logged, n.getPackageName() + " id " + n.getId());
    }

    private static boolean isMessaging(String pkg) {
        if (pkg == null) return false;
        return pkg.contains("whatsapp") || pkg.contains("telegram") || pkg.contains("messaging")
                || pkg.contains("mms") || pkg.contains("sms");
    }

    private static String describe(StatusBarNotification n) {
        Notification nf = n.getNotification();
        Bundle ex = nf == null ? null : nf.extras;
        CharSequence title = ex == null ? null : ex.getCharSequence(Notification.EXTRA_TITLE);
        CharSequence text = ex == null ? null : ex.getCharSequence(Notification.EXTRA_TEXT);
        return n.getPackageName() + " id " + n.getId() + " cat " + (nf == null ? null : nf.category)
                + " canale " + (nf == null ? null : nf.getChannelId())
                + " «" + cut(title) + "» «" + cut(text) + "»";
    }

    private static String cut(CharSequence s) {
        if (s == null) return "";
        String t = s.toString().replace('\n', ' ');
        return t.length() > MAX_TEXT ? t.substring(0, MAX_TEXT) : t;
    }
}

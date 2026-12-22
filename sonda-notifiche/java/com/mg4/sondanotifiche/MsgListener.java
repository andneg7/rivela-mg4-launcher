package com.mg4.sondanotifiche;

import android.app.Notification;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcelable;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

/**
 * Legge le notifiche del telefono e conta i messaggi di WhatsApp, Telegram e SMS: quante notifiche (o quanti messaggi
 * dentro una notifica di chat) ci sono per app. Quando i numeri cambiano, dopo 1 s di calma, li manda all'auto con
 * {@link CarLink}. Dalla v6 (l'utente 01/12: «Mittente e testo») manda anche mittente, testo e ora degli ultimi
 * {@link #TEXTS_PER_APP} messaggi di ogni app, per leggerli in home toccando l'icona. Restano solo in memoria.
 */
public final class MsgListener extends NotificationListenerService {
    static final String[] WHATSAPP = {"com.whatsapp", "com.whatsapp.w4b"};
    static final String[] TELEGRAM = {"org.telegram.messenger", "org.telegram.messenger.web", "org.thunderdog.challegram"};
    static final String[] SMS = {"com.samsung.android.messaging", "com.google.android.apps.messaging", "com.android.mms"};

    /** ultimi numeri letti (per la schermata dell'app) */
    static volatile int whatsapp, telegram, sms;
    /** ultimi messaggi da mandare all'auto (righe RIVELA-TXT già pronte), al massimo TEXTS_PER_APP per app */
    static volatile java.util.List<String> textLines = java.util.Collections.emptyList();
    static final int TEXTS_PER_APP = 3;
    /** v11: vocali di WhatsApp annunciati all'auto nelle righe qui sopra (solo id, ora e durata) */
    static volatile java.util.List<VoiceNotes.Note> voiceNotes = java.util.Collections.emptyList();
    private static final int MAX_FROM = 60, MAX_BODY = 300;
    static volatile boolean connected;
    /** v8: identificativo (8 cifre esadecimali dalla chiave della notifica) → chiave, per chiudere la notifica chiesta dall'auto */
    private static volatile java.util.Map<String, String> keyById = java.util.Collections.emptyMap();
    private static volatile MsgListener instance;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable recount = this::recount;
    /** finché ci sono messaggi, i numeri si ripetono ogni minuto (v8; prima 5 min): l'auto toglie le icone se non sente niente per 12 min.
     *  Senza auto collegata il giro costa solo un controllo: CarLink non apre il Bluetooth. Non sveglia il telefono. */
    private static final long REPEAT_MS = 60_000;   // v8: ogni minuto, così le chiusure chieste dall'auto arrivano presto
    private final Runnable repeat = new Runnable() {
        @Override public void run() {
            if (whatsapp + telegram + sms == 0) return;
            CarLink.send(MsgListener.this, "ripeto");
            handler.postDelayed(this, REPEAT_MS);
        }
    };

    /** v8: l'auto ha risposto «OK N del=id1,id2»: chiude le notifiche di quei messaggi (ogni chat si chiude intera) */
    static void dismissIds(String[] ids) {
        final MsgListener l = instance;
        if (l == null || !connected) return;
        final java.util.Map<String, String> map = keyById;
        l.handler.post(() -> {
            for (String id : ids) {
                String key = map.get(id);
                if (key == null) continue;   // già chiusa o non più tra le notifiche
                try {
                    l.cancelNotification(key);
                } catch (RuntimeException e) {
                    CarLink.status = "notifica non chiusa: " + e.getClass().getSimpleName();
                }
            }
        });
    }

    /** v11: permesso dei vocali appena dato: si rifanno le righe, così l'auto sa che può chiederli */
    static void refresh() {
        final MsgListener l = instance;
        if (l != null) l.schedule();
    }

    private static String idOf(StatusBarNotification sbn) {
        return String.format(java.util.Locale.US, "%08x", sbn.getKey().hashCode());
    }

    @Override public void onListenerConnected() {
        instance = this;
        connected = true;
        ObdBridge.apply(this);   // dopo un riavvio dell'app il ponte OBD riparte da solo, se l'interruttore è acceso
        schedule();
    }

    @Override public void onListenerDisconnected() {
        connected = false;
        if (instance == this) instance = null;
        handler.removeCallbacks(recount);
        handler.removeCallbacks(repeat);
        // accesso tolto: l'app non vede più i messaggi, quindi all'auto si manda zero e le icone in home spariscono
        // subito invece di aspettare 12 min. Se è solo l'ascolto staccato (Samsung) i numeri restano.
        String list = android.provider.Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        boolean granted = list != null && list.contains(getPackageName());
        if (!granted && whatsapp + telegram + sms > 0) {
            whatsapp = 0;
            telegram = 0;
            sms = 0;
            textLines = java.util.Collections.emptyList();
            voiceNotes = java.util.Collections.emptyList();
            CarLink.send(this, "accesso tolto");
        }
    }

    @Override public void onDestroy() {
        ObdBridge.stop();
        handler.removeCallbacks(recount);
        handler.removeCallbacks(repeat);
        connected = false;
        if (instance == this) instance = null;
        super.onDestroy();
    }

    @Override public void onNotificationPosted(StatusBarNotification sbn) {
        if (watched(sbn.getPackageName())) schedule();
    }

    @Override public void onNotificationRemoved(StatusBarNotification sbn) {
        if (watched(sbn.getPackageName())) schedule();
    }

    private void schedule() {
        handler.removeCallbacks(recount);
        handler.postDelayed(recount, 1000);
    }

    private void recount() {
        int w = 0, t = 0, s = 0;
        java.util.List<Msg> mw = new java.util.ArrayList<>(), mt = new java.util.ArrayList<>(), ms = new java.util.ArrayList<>();
        java.util.Map<String, String> ids = new java.util.HashMap<>();
        StatusBarNotification[] all;
        try {
            all = getActiveNotifications();
        } catch (RuntimeException e) {
            CarLink.status = "notifiche non leggibili: " + e.getClass().getSimpleName();
            return;
        }
        if (all != null) {
            for (StatusBarNotification sbn : all) {
                String pkg = sbn.getPackageName();
                int n = count(sbn);
                if (n == 0) continue;
                ids.put(idOf(sbn), sbn.getKey());
                if (in(pkg, WHATSAPP)) {
                    w += n;
                    collect(sbn, mw);
                } else if (in(pkg, TELEGRAM)) {
                    t += n;
                    collect(sbn, mt);
                } else if (in(pkg, SMS)) {
                    s += n;
                    collect(sbn, ms);
                }
            }
        }
        java.util.List<String> lines = new java.util.ArrayList<>();
        java.util.List<VoiceNotes.Note> notes = new java.util.ArrayList<>();
        addLines(lines, "whatsapp", mw, VoiceNotes.allowed(this) ? notes : null);
        addLines(lines, "telegram", mt, null);
        addLines(lines, "sms", ms, null);
        boolean changed = w != whatsapp || t != telegram || s != sms || !lines.equals(textLines);
        whatsapp = w;
        telegram = t;
        sms = s;
        textLines = java.util.Collections.unmodifiableList(lines);
        voiceNotes = java.util.Collections.unmodifiableList(notes);
        keyById = ids;
        if (changed) CarLink.send(this, "cambio");
        handler.removeCallbacks(repeat);
        if (w + t + s > 0) handler.postDelayed(repeat, REPEAT_MS);
    }

    /**
     * quanti messaggi vale una notifica: 0 per riepiloghi di gruppo e notifiche fisse (chiamate, servizi). Nelle chat
     * (MessagingStyle) contano solo i messaggi ricevuti: dalla v7 quelli scritti da te non contano (l'utente 01/12).
     */
    private static int count(StatusBarNotification sbn) {
        Notification n = sbn.getNotification();
        if (n == null) return 0;
        if ((n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return 0;
        if ((n.flags & Notification.FLAG_ONGOING_EVENT) != 0) return 0;
        Parcelable[] msgs = n.extras == null ? null : n.extras.getParcelableArray(Notification.EXTRA_MESSAGES);
        if (msgs == null || msgs.length == 0) return 1;
        java.util.List<Msg> in = new java.util.ArrayList<>();
        collect(sbn, in);
        return in.size();
    }

    /** un messaggio letto da una notifica */
    private static final class Msg {
        final String from, body;
        final long time;
        final String id;

        Msg(String from, String body, long time, String id) {
            this.from = from;
            this.body = body;
            this.time = time;
            this.id = id;
        }
    }

    /**
     * Mittente, testo e ora dei messaggi di una notifica. Nelle chat (MessagingStyle) ogni messaggio ha il suo mittente;
     * quelli scritti da te (mittente vuoto, o con il tuo nome: {@link #isSelf}) si saltano. Nei gruppi il mittente diventa «Gruppo · Persona».
     * Senza MessagingStyle (SMS di Samsung): titolo e testo della notifica.
     */
    private static void collect(StatusBarNotification sbn, java.util.List<Msg> out) {
        Notification n = sbn.getNotification();
        android.os.Bundle x = n == null ? null : n.extras;
        if (x == null) return;
        Parcelable[] msgs = x.getParcelableArray(Notification.EXTRA_MESSAGES);
        CharSequence conv = x.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE);
        boolean group = conv != null && (android.os.Build.VERSION.SDK_INT < 28
                || x.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, true));
        if (msgs != null && msgs.length > 0) {
            for (Parcelable p : msgs) {
                if (!(p instanceof android.os.Bundle)) continue;
                android.os.Bundle b = (android.os.Bundle) p;
                CharSequence text = b.getCharSequence("text");
                CharSequence sender = b.getCharSequence("sender");
                Parcelable person = android.os.Build.VERSION.SDK_INT >= 28 ? b.getParcelable("sender_person") : null;
                if (sender == null && person instanceof android.app.Person) sender = ((android.app.Person) person).getName();
                if (text == null || sender == null) continue;   // senza mittente è un messaggio tuo
                if (isSelf(x, sender, person)) continue;   // v7: messaggio tuo con il tuo nome («Tu», «You»…)
                String from = group ? conv + " · " + sender : sender.toString();
                out.add(new Msg(from, text.toString(), b.getLong("time", n.when), idOf(sbn)));
            }
            return;
        }
        CharSequence title = x.getCharSequence(Notification.EXTRA_TITLE);
        CharSequence text = x.getCharSequence(Notification.EXTRA_BIG_TEXT);
        if (text == null) text = x.getCharSequence(Notification.EXTRA_TEXT);
        if (title != null && text != null) out.add(new Msg(title.toString(), text.toString(), n.when, idOf(sbn)));
    }

    /** nomi che WhatsApp e Telegram danno ai tuoi messaggi quando non dicono chi sei (it, en) */
    private static final String[] SELF_NAMES = {"tu", "io", "you", "me"};

    /**
     * Messaggio scritto da te? (v7, l'utente 01/12: «I messaggi che invio io non metterli»). Quando rispondi, WhatsApp e
     * Telegram lasciano nella notifica anche la tua risposta, con mittente «te stesso»: la persona dell'utente della
     * chat ({@link Notification#EXTRA_MESSAGING_PERSON}, stessa chiave o stesso nome), il vecchio nome dell'utente
     * ({@link Notification#EXTRA_SELF_DISPLAY_NAME}) o semplicemente «Tu»/«You».
     */
    private static boolean isSelf(android.os.Bundle x, CharSequence sender, Parcelable person) {
        String name = sender.toString().trim();
        if (name.isEmpty()) return true;
        for (String s : SELF_NAMES) if (s.equalsIgnoreCase(name)) return true;
        CharSequence selfName = x.getCharSequence(Notification.EXTRA_SELF_DISPLAY_NAME);
        if (selfName != null && name.equalsIgnoreCase(selfName.toString().trim())) return true;
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            Parcelable me = x.getParcelable(Notification.EXTRA_MESSAGING_PERSON);
            if (me instanceof android.app.Person) {
                android.app.Person self = (android.app.Person) me;
                if (person instanceof android.app.Person) {
                    String k = ((android.app.Person) person).getKey(), sk = self.getKey();
                    if (k != null && k.equals(sk)) return true;
                }
                if (self.getName() != null && name.equalsIgnoreCase(self.getName().toString().trim())) return true;
            }
        }
        return false;
    }

    /** i più recenti per primi, al massimo TEXTS_PER_APP; righe {@code RIVELA-TXT 1 app=… t=… from=<base64> body=<base64> id=…};
     *  v11: per un vocale anche {@code voc=<id>} (con {@code notes} diverso da null: permesso dato), l'auto poi lo chiede */
    private static void addLines(java.util.List<String> lines, String app, java.util.List<Msg> msgs,
                                 java.util.List<VoiceNotes.Note> notes) {
        java.util.Collections.sort(msgs, (a, b) -> Long.compare(b.time, a.time));
        for (int i = 0; i < msgs.size() && i < TEXTS_PER_APP; i++) {
            Msg m = msgs.get(i);
            String voc = "";
            if (notes != null && VoiceNotes.isVoice(m.body)) {
                String id = String.format(java.util.Locale.US, "%08x", (m.time + "|" + m.from + "|" + m.body).hashCode());
                notes.add(new VoiceNotes.Note(id, m.time, VoiceNotes.seconds(m.body)));
                voc = " voc=" + id;
            }
            lines.add("RIVELA-TXT 1 app=" + app + " t=" + m.time + " from=" + b64(cut(m.from, MAX_FROM))
                    + " body=" + b64(cut(m.body, MAX_BODY)) + " id=" + m.id + voc);
        }
    }

    private static String cut(String s, int max) {
        s = s.replace('\n', ' ').replace('\r', ' ').trim();
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }

    private static String b64(String s) {
        return android.util.Base64.encodeToString(s.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                android.util.Base64.NO_WRAP);
    }

    private static boolean watched(String pkg) {
        return in(pkg, WHATSAPP) || in(pkg, TELEGRAM) || in(pkg, SMS);
    }

    private static boolean in(String pkg, String[] list) {
        for (String p : list) if (p.equals(pkg)) return true;
        return false;
    }
}

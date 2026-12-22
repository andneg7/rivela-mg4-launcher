package com.mg4.sondanotifiche;

import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.Set;

/**
 * Schermata di Rivela Notifiche (versione definitiva della sonda). Tre riquadri: accesso alle notifiche (il tasto
 * compare solo se manca), auto (scelta una volta, poi solo il nome e «Cambia»), messaggi adesso con l'ultimo invio.
 * Lo stato si aggiorna ogni secondo solo mentre la schermata è aperta.
 */
public final class MainActivity extends Activity {
    static final int VERSION = 12;

    private static final int BG = 0xFF0E1A2E;
    private static final int CARD = 0xFF17263F;
    private static final int TEXT = 0xFFFFFFFF;
    private static final int DIM = 0xFF9FB0C8;
    private static final int OK = 0xFF38D39F;
    private static final int WARN = 0xFFFF9A3D;
    private static final int ACCENT = 0xFFFF7A3D;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView accessState;
    private Button accessButton;
    private TextView carName;
    private Button carChange;
    private LinearLayout carList;
    private android.widget.Switch ecoSwitch;
    private TextView ecoState;
    private TextView voiceState, voiceSend;
    private Button voiceButton;
    /** quanti vocali si vedono; si conta una volta a ogni apertura, su un thread a parte */
    private volatile String voiceSummary = "Controllo…";
    private static final int REQ_VOICE = 2;
    private TextView countWhatsapp, countTelegram, countSms, lastSend;
    /** l'elenco dei dispositivi abbinati si vede solo se l'auto non è ancora scelta o dopo «Cambia» */
    private boolean choosing;
    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            showState();
            handler.postDelayed(this, 1000);
        }
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(24), dp(20), dp(24));

        // titolo con l'icona
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        ImageView icon = new ImageView(this);
        icon.setImageResource(R_ICON);
        head.addView(icon, new LinearLayout.LayoutParams(dp(56), dp(56)));
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setPadding(dp(14), 0, 0, 0);
        TextView title = text("Rivela Notifiche", 24, TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        titles.addView(title);
        titles.addView(text("Le icone dei messaggi sulla tua MG4", 14, DIM));
        head.addView(titles);
        root.addView(head);

        // 1. accesso alle notifiche
        LinearLayout access = card(root, "Accesso alle notifiche");
        accessState = text("", 17, TEXT);
        access.addView(accessState);
        accessButton = button("Dai l'accesso", true);
        accessButton.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));
        access.addView(accessButton, buttonParams());

        // 2. auto
        LinearLayout car = card(root, "Auto");
        LinearLayout carRow = new LinearLayout(this);
        carRow.setGravity(Gravity.CENTER_VERTICAL);
        carName = text("", 17, TEXT);
        carRow.addView(carName, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        carChange = button("Cambia", false);
        carChange.setOnClickListener(v -> {
            choosing = !choosing;
            fillCars();
        });
        carRow.addView(carChange, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(44)));
        car.addView(carRow);
        carList = new LinearLayout(this);
        carList.setOrientation(LinearLayout.VERTICAL);
        car.addView(carList);

        // 3. messaggi adesso
        LinearLayout msgs = card(root, "Messaggi adesso");
        countWhatsapp = countRow(msgs, "WhatsApp");
        countTelegram = countRow(msgs, "Telegram");
        countSms = countRow(msgs, "SMS");
        lastSend = text("", 14, DIM);
        lastSend.setPadding(0, dp(10), 0, 0);
        msgs.addView(lastSend);

        // vocali di WhatsApp (v11): permesso di leggere i file, quanti se ne vedono, esito dell'ultimo invio
        LinearLayout voice = card(root, "Vocali WhatsApp");
        voiceState = text("", 17, TEXT);
        voice.addView(voiceState);
        voiceSend = text("", 14, DIM);
        voiceSend.setPadding(0, dp(8), 0, 0);
        voice.addView(voiceSend);
        voiceButton = button("Permetti di leggere i vocali", true);
        voiceButton.setOnClickListener(v ->
                requestPermissions(new String[]{android.Manifest.permission.READ_EXTERNAL_STORAGE}, REQ_VOICE));
        voice.addView(voiceButton, buttonParams());

        // 4. ponte OBD (v10): il telefono tiene il dongle e gira i comandi all'auto; interruttore + ultimo esito
        LinearLayout eco = card(root, "Ponte OBD");
        ecoSwitch = new android.widget.Switch(this);
        ecoSwitch.setText("Collega il dongle OBD per l'auto");
        ecoSwitch.setTextColor(TEXT);
        ecoSwitch.setChecked(ObdBridge.enabled(this));
        ecoSwitch.setOnCheckedChangeListener((v, on) -> {
            ObdBridge.setEnabled(this, on);
            // la posizione serve solo alla breve ricerca del dongle prima del collegamento (senza, si prova con l'indirizzo)
            if (on && checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                requestPermissions(new String[]{android.Manifest.permission.ACCESS_FINE_LOCATION}, 1);
        });
        eco.addView(ecoSwitch);
        ecoState = text("", 14, DIM);
        ecoState.setPadding(0, dp(8), 0, 0);
        eco.addView(ecoState);

        TextView privacy = text("All'auto arrivano i numeri e, degli ultimi 3 messaggi per app, mittente e testo (dei vocali WhatsApp anche l'audio, se lo permetti), solo via Bluetooth. Nessun accesso a Internet.", 13, DIM);
        privacy.setPadding(dp(4), dp(18), dp(4), 0);
        root.addView(privacy);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        scroll.setFillViewport(true);
        scroll.addView(root);
        setContentView(scroll);
    }

    @Override protected void onResume() {
        super.onResume();
        choosing = false;
        fillCars();
        rebindIfNeeded();
        countVoices();
        ObdBridge.apply(this);
        handler.post(refresh);
    }

    @Override protected void onPause() {
        handler.removeCallbacks(refresh);
        super.onPause();
    }

    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (code != REQ_VOICE) return;
        if (VoiceNotes.allowed(this)) {
            countVoices();
            MsgListener.refresh();
        } else if (!shouldShowRequestPermissionRationale(android.Manifest.permission.READ_EXTERNAL_STORAGE)) {
            // negato per sempre: Android non lo chiede più, si può dare solo dalle informazioni dell'app
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.parse("package:" + getPackageName())));
        }
    }

    private void countVoices() {
        if (!VoiceNotes.allowed(this)) return;
        new Thread(() -> voiceSummary = VoiceNotes.summary(), "vocali").start();
    }

    /** nome dell'auto scelta; l'elenco dei dispositivi abbinati solo se l'auto manca o si è toccato «Cambia» */
    private void fillCars() {
        carList.removeAllViews();
        final SharedPreferences p = getSharedPreferences(CarLink.PREFS, MODE_PRIVATE);
        String chosen = p.getString(CarLink.KEY_CAR, "");
        BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
        Set<BluetoothDevice> bonded = a == null || !a.isEnabled() ? null : a.getBondedDevices();

        String name = null;
        if (bonded != null) {
            for (BluetoothDevice d : bonded) if (d.getAddress().equals(chosen)) name = label(d);
        }
        boolean has = !chosen.isEmpty();
        if (has) {
            carName.setText(name != null ? name : "scelta (accendi il Bluetooth per vedere il nome)");
            carName.setTextColor(TEXT);
        } else {
            carName.setText("Da scegliere");
            carName.setTextColor(WARN);
        }
        carChange.setVisibility(has ? View.VISIBLE : View.GONE);
        carChange.setText(choosing ? "Annulla" : "Cambia");
        if (has && !choosing) return;

        if (a == null || !a.isEnabled()) {
            carList.addView(text("Accendi il Bluetooth del telefono", 15, DIM));
            return;
        }
        if (bonded == null || bonded.isEmpty()) {
            carList.addView(text("Nessun dispositivo abbinato: abbina prima il telefono all'auto", 15, DIM));
            return;
        }
        TextView hint = text("Tocca l'auto tra i dispositivi abbinati:", 14, DIM);
        hint.setPadding(0, dp(10), 0, dp(2));
        carList.addView(hint);
        for (final BluetoothDevice d : bonded) {
            Button btn = button(label(d), d.getAddress().equals(chosen));
            btn.setOnClickListener(v -> {
                p.edit().putString(CarLink.KEY_CAR, d.getAddress()).apply();
                choosing = false;
                fillCars();
                // numeri subito all'auto appena scelta (stesso invio dei cambi, nessuna funzione nuova)
                CarLink.send(this, "auto scelta");
            });
            carList.addView(btn, buttonParams());
        }
    }

    /** permesso dato ma ascolto staccato (succede sui Samsung dopo che il sistema chiude l'app): si chiede di ricollegarlo */
    private void rebindIfNeeded() {
        if (MsgListener.connected || !accessGranted()) return;
        try {
            NotificationListenerService.requestRebind(new ComponentName(this, MsgListener.class));
        } catch (RuntimeException e) {
            CarLink.status = "ascolto delle notifiche da riavviare: togli e ridai l'accesso";
        }
    }

    private boolean accessGranted() {
        String list = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        return list != null && list.contains(getPackageName());
    }

    private void showState() {
        ecoState.setText(ObdBridge.status);
        boolean voices = VoiceNotes.allowed(this);
        voiceState.setText(voices ? voiceSummary : "Da permettere: serve a leggere i file dei vocali");
        voiceState.setTextColor(!voices ? WARN : voiceSummary.startsWith("✓") ? OK : WARN);
        voiceSend.setText("Ultimo invio: " + CarLink.voiceStatus);
        voiceButton.setVisibility(voices ? View.GONE : View.VISIBLE);
        boolean granted = accessGranted();
        if (!granted) {
            accessState.setText("Da dare: senza accesso l'app non vede i messaggi");
            accessState.setTextColor(WARN);
        } else if (MsgListener.connected) {
            accessState.setText("✓ Attivo");
            accessState.setTextColor(OK);
        } else {
            accessState.setText("Dato, ascolto in riavvio…");
            accessState.setTextColor(WARN);
        }
        // con l'accesso dato il tasto diventa «Disattiva» (l'utente 30/11 20:54): porta alla stessa pagina di Android,
        // perché solo lì si può togliere il permesso
        accessButton.setText(granted ? "Disattiva l'accesso" : "Dai l'accesso");
        styleButton(accessButton, !granted);
        countWhatsapp.setText(String.valueOf(MsgListener.whatsapp));
        countTelegram.setText(String.valueOf(MsgListener.telegram));
        countSms.setText(String.valueOf(MsgListener.sms));
        lastSend.setText("Ultimo invio: " + CarLink.status);
    }

    // ---- pezzi della grafica ----

    private static final int R_ICON = R.mipmap.ic_app;

    private LinearLayout card(LinearLayout root, String title) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(16), dp(14), dp(16), dp(16));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(CARD);
        bg.setCornerRadius(dp(16));
        c.setBackground(bg);
        TextView t = text(title.toUpperCase(), 12, DIM);
        t.setLetterSpacing(0.08f);
        t.setPadding(0, 0, 0, dp(6));
        c.addView(t);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(16);
        root.addView(c, lp);
        return c;
    }

    private TextView countRow(LinearLayout parent, String app) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(4), 0, dp(4));
        row.addView(text(app, 17, TEXT), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        TextView n = text("0", 20, TEXT);
        n.setTypeface(Typeface.DEFAULT_BOLD);
        row.addView(n);
        parent.addView(row);
        return n;
    }

    private Button button(String s, boolean filled) {
        Button btn = new Button(this);
        btn.setText(s);
        btn.setAllCaps(false);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        btn.setPadding(dp(16), 0, dp(16), 0);
        btn.setStateListAnimator(null);
        styleButton(btn, filled);
        return btn;
    }

    /** pieno (azione da fare) o solo bordo (azione secondaria); si ridisegna solo se cambia */
    private void styleButton(Button btn, boolean filled) {
        if (Boolean.valueOf(filled).equals(btn.getTag())) return;
        btn.setTag(filled);
        btn.setTextColor(filled ? Color.WHITE : ACCENT);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(12));
        if (filled) bg.setColor(ACCENT);
        else bg.setStroke(dp(1), ACCENT);
        btn.setBackground(bg);
    }

    private LinearLayout.LayoutParams buttonParams() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48));
        lp.topMargin = dp(10);
        return lp;
    }

    private static String label(BluetoothDevice d) {
        return d.getName() == null ? d.getAddress() : d.getName();
    }

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(color);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        return t;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}

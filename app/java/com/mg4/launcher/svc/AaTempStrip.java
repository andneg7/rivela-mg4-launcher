package com.mg4.launcher.svc;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.mg4.launcher.L;
import com.mg4.launcher.R;

/**
 * Striscia accanto ad Android Auto (l'utente 01-02/12/2026, Chat T).
 *
 * Con MG4Link davanti, a destra (o a sinistra, a scelta) resta una striscia di 120 dp con, dall'alto: termometro e temperatura esterna, clima
 * (tasti + e − in verticale, il numero accende il clima spento), ricircolo, sedili riscaldati (guida a sinistra, passeggero a
 * destra, 3 trattini per il livello) e volante riscaldato. Si toccano come i tasti della home (stessi comandi di
 * {@link VehicleClient}); i tocchi sulla striscia non arrivano ad Android Auto.
 *
 * Per non coprire la mappa si chiede a MG4Link di lasciare libera quella striscia: broadcast {@code RESERVE_RIGHT}
 * con i pixel (aggancio di MG4Link dalla 2.2.8-beta2, permesso «firma» {@code RESERVE_MARGIN}, al massimo 640 px;
 * 0 = ritirata). La richiesta resta ferma finché l'opzione è accesa (cambiare il margine può far rinegoziare il
 * video): si rimanda solo quando Android Auto torna davanti dopo almeno un minuto, nel caso MG4Link sia ripartito.
 * Senza MG4Link o senza il permesso la finestra non compare (coprirebbe Android Auto).
 * Opzione: Impostazioni › Home › «Temperatura accanto ad Android Auto» (di serie accesa). Log «aaStriscia.*».
 * Lato (l'utente 02/12/2026): destra di serie o sinistra; a sinistra la richiesta è {@code RESERVE_LEFT} (stesso permesso)
 * e MG4Link sposta da solo i tocchi di Android Auto della larghezza della striscia. Cambiando lato si ritira prima
 * la richiesta vecchia.
 */
public final class AaTempStrip {
    public static final String PREF = "aaStrisciaTemp";
    /** lato della striscia: true = sinistra (di serie destra) */
    public static final String PREF_LEFT = "aaStrisciaSinistra";
    private static final String MG4LINK = "com.allgo.app.androidauto";
    private static final String PERM_MARGIN = "com.allgo.app.androidauto.permission.RESERVE_MARGIN";
    private static final String ACTION_RESERVE_RIGHT = "com.allgo.app.androidauto.RESERVE_RIGHT";
    private static final String ACTION_RESERVE_LEFT = "com.allgo.app.androidauto.RESERVE_LEFT";
    /** larghezza della striscia in dp (1 dp = 1 px sulla radio) */
    private static final int WIDTH_DP = 120;
    private static final long TICK_MS = 1000, RESEND_MS = 60_000, HOLD_MS = 3000;
    private static final int LABEL = 0xFFA0AEC4, HEAT = 0xFFFF7A3D, WHITE = 0xFFFFFFFF, DIM_DOT = 0x59FFFFFF,
            KEY_BG = 0x1FFFFFFF, OFF_TEXT = 0x73FFFFFF;

    private static Context app;
    private static Handler h;
    private static WindowManager wm;
    private static View strip;
    private static TextView outTv, climaTv;
    private static View plusBtn, minusBtn;
    private static ImageView loopIv, seatLIv, seatRIv, wheelIv;
    private static LinearLayout seatLDots, seatRDots;
    private static Typeface semi;
    /** px chiesti a MG4Link l'ultima volta (-1 = mai) e quando */
    private static int reservedPx = -1;
    private static long reservedAt;
    private static boolean wasFront, overlayFailed;
    private static String lastCls;
    /** lato chiesto a MG4Link l'ultima volta (la finestra va dalla stessa parte) */
    private static boolean reservedLeft;
    /** gradi appena chiesti col + o il −: restano a schermo finché l'auto non li conferma (come in home) */
    private static int localTemp;
    private static long localTempUntil;
    /** un solo Runnable: così removeCallbacks toglie davvero il giro già in coda */
    private static final Runnable TICK = AaTempStrip::tick;

    private AaTempStrip() { }

    /** parte una volta sola, insieme alla guardia dei video (vive quanto il processo del launcher) */
    public static synchronized void start(Context c) {
        if (h != null) return;
        app = c.getApplicationContext();
        h = new Handler(Looper.getMainLooper());
        wm = (WindowManager) app.getSystemService(Context.WINDOW_SERVICE);
        h.postDelayed(TICK, 6000);
    }

    public static boolean enabled(Context c) {
        return prefs(c).getBoolean(PREF, true);
    }

    /** dalle Impostazioni: spenta toglie subito finestra e richiesta, accesa riparte al giro dopo */
    public static void setEnabled(Context c, boolean on) {
        prefs(c).edit().putBoolean(PREF, on).apply();
        Diag.put("aaStriscia.opzione", on ? "accesa" : "spenta");
        if (h != null) h.post(TICK);
    }

    public static boolean left(Context c) {
        return prefs(c).getBoolean(PREF_LEFT, false);
    }

    /** dalle Impostazioni: il giro dopo ritira la striscia dal lato vecchio e la chiede dall'altro */
    public static void setLeft(Context c, boolean left) {
        prefs(c).edit().putBoolean(PREF_LEFT, left).apply();
        Diag.put("aaStriscia.lato", left ? "sinistra" : "destra");
        if (h != null) h.post(TICK);
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE);
    }

    private static void tick() {
        h.removeCallbacks(TICK);
        try {
            boolean ready = enabled(app) && installed() && granted();
            if (!ready) {
                hide();
                if (reservedPx > 0) reserve(0, reservedLeft);   // opzione spenta o MG4Link tolto: Android Auto torna largo
            } else {
                int px = dp(WIDTH_DP);
                boolean left = left(app);
                if (reservedPx > 0 && reservedLeft != left) {
                    reserve(0, reservedLeft);   // lato cambiato: prima si libera quello vecchio
                    hide();                     // la finestra torna al giro sotto, dall'altra parte
                }
                // 03/12/2026 (Chat N): la striscia sta solo sulla proiezione; sulle impostazioni di MG4Link
                // (che non rispettano il margine) copriva i tasti «Sì» e i testi a destra
                boolean front = MG4LINK.equals(StartGuard.topPackage(app)) && onProjection();
                if (reservedPx != px || (front && !wasFront && SystemClock.elapsedRealtime() - reservedAt > RESEND_MS)) reserve(px, left);
                if (front) show(); else hide();
                wasFront = front;
                if (strip != null) update();
            }
        } catch (Throwable e) {
            Diag.error("aaStriscia", e.toString());
        }
        h.postDelayed(TICK, TICK_MS);
    }

    private static boolean installed() {
        try {
            app.getPackageManager().getPackageInfo(MG4LINK, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;   // MG4Link non c'è: niente striscia (caso previsto, non è un errore)
        }
    }

    private static boolean granted() {
        boolean ok = app.checkSelfPermission(PERM_MARGIN) == PackageManager.PERMISSION_GRANTED;
        Diag.putQuiet("aaStriscia.permesso", ok ? "concesso" : "NON concesso (MG4Link prima della 2.2.8-beta2, o va reinstallato il launcher dopo MG4Link)");
        return ok;
    }

    /** true se davanti c'è la proiezione di MG4Link; il nome della schermata si legge anche nel log per verificarlo */
    private static boolean onProjection() {
        String cls = null;
        try {
            @SuppressWarnings("deprecation")
            java.util.List<android.app.ActivityManager.RunningTaskInfo> t =
                    ((android.app.ActivityManager) app.getSystemService(Context.ACTIVITY_SERVICE)).getRunningTasks(1);
            if (t != null && !t.isEmpty() && t.get(0).topActivity != null) cls = t.get(0).topActivity.getClassName();
        } catch (RuntimeException e) {
            Diag.error("aaStriscia.schermata", e.toString());
        }
        if (cls == null) return true;   // schermata non leggibile: comportamento di prima
        if (!cls.equals(lastCls)) {
            lastCls = cls;
            Diag.put("aaStriscia.schermata", cls);
        }
        return cls.contains("Projection");
    }

    private static void reserve(int px, boolean left) {
        try {
            app.sendBroadcast(new Intent(left ? ACTION_RESERVE_LEFT : ACTION_RESERVE_RIGHT).setPackage(MG4LINK)
                    .putExtra("px", px).putExtra("package", app.getPackageName()));
            reservedPx = px;
            reservedLeft = left;
            reservedAt = SystemClock.elapsedRealtime();
            String side = left ? "sinistra" : "destra";
            Diag.put("aaStriscia.richiesta", px > 0 ? px + " px a " + side + " chiesti a MG4Link" : "ritirata a " + side);
        } catch (RuntimeException e) {
            Diag.error("aaStriscia.richiesta", e.toString());
        }
    }

    // ------------------------------------------------------------------ finestra

    private static void show() {
        if (strip != null || overlayFailed) return;
        boolean it = L.it();
        LinearLayout box = new LinearLayout(app);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF0E1422);
        bg.setStroke(Math.max(1, dp(2)), 0xFF28344A);   // filo tutto intorno, anche verso Android Auto
        box.setBackground(bg);

        // 1. temperatura esterna: termometro + gradi
        spacer(box);
        LinearLayout out = block(box);
        out.addView(icon(R.drawable.ic_termometro, WHITE), new LinearLayout.LayoutParams(dp(32), dp(32)));
        outTv = text("", 44, WHITE);
        outTv.setGravity(Gravity.CENTER_HORIZONTAL);
        out.addView(outTv, topMargin(-1, -2, 6));

        // 2. clima: + sopra, gradi (tocco = accende se spento), − sotto
        spacer(box);
        LinearLayout clima = block(box);
        label(clima, it ? "CLIMA" : "A/C");
        plusBtn = key("+", v -> stepTemp(+1));
        clima.addView(plusBtn, topMargin(dp(84), dp(48), 6));
        climaTv = text("", 44, WHITE);
        climaTv.setGravity(Gravity.CENTER);
        climaTv.setOnClickListener(v -> climateOn());
        clima.addView(climaTv, new LinearLayout.LayoutParams(dp(84), dp(59)));
        minusBtn = key("−", v -> stepTemp(-1));
        clima.addView(minusBtn, new LinearLayout.LayoutParams(dp(84), dp(48)));

        // 3. ricircolo
        spacer(box);
        LinearLayout loop = block(box);
        label(loop, it ? "RICIRCOLO" : "RECIRC.");
        loopIv = icon(R.drawable.ic_ricircolo_mg_auto, WHITE);
        loop.addView(loopIv, topMargin(dp(48), dp(48), 6));
        loop.setOnClickListener(v -> {
            VehicleClient vc = VehicleClient.instance;
            if (vc == null) return;
            vc.toggleRecirc();
            Diag.put("aaStriscia.tocco", "ricircolo");
        });

        // 4. sedili: guida a sinistra, passeggero a destra (disegno specchiato)
        spacer(box);
        LinearLayout seats = block(box);
        label(seats, it ? "SEDILI" : "SEATS");
        LinearLayout pair = new LinearLayout(app);
        pair.setOrientation(LinearLayout.HORIZONTAL);
        seatLDots = dots();
        seatRDots = dots();
        seatLIv = icon(R.drawable.clima_sedile_riscaldato, WHITE);
        seatRIv = icon(R.drawable.clima_sedile_riscaldato, WHITE);
        seatRIv.setScaleX(-1f);
        pair.addView(seat(seatLIv, seatLDots, true));
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-2, -2);
        rp.leftMargin = dp(4);
        pair.addView(seat(seatRIv, seatRDots, false), rp);
        seats.addView(pair, topMargin(-2, -2, 6));

        // 5. volante
        spacer(box);
        LinearLayout wheel = block(box);
        label(wheel, it ? "VOLANTE" : "WHEEL");
        wheelIv = icon(R.drawable.clima_volante_riscaldato, WHITE);
        wheel.addView(wheelIv, topMargin(dp(44), dp(44), 6));
        wheel.setOnClickListener(v -> {
            VehicleClient vc = VehicleClient.instance;
            if (vc == null) return;
            vc.toggleWheelHeat();
            Diag.put("aaStriscia.tocco", "volante");
            update();
        });
        spacer(box);

        // tocchi sì (solo dentro la striscia: il resto dello schermo resta ad Android Auto), fuoco no
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(dp(WIDTH_DP),
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.OPAQUE);
        lp.gravity = (reservedLeft ? Gravity.LEFT : Gravity.RIGHT) | Gravity.TOP;   // dove MG4Link ha lasciato lo spazio
        lp.setTitle("MG4 striscia accanto ad Android Auto");
        try {
            wm.addView(box, lp);
            strip = box;
            Diag.put("aaStriscia.finestra", "mostrata");
            readings(true);
        } catch (Throwable e) {
            overlayFailed = true;   // non si riprova a ogni giro: resta nel log
            clearRefs();
            Diag.error("aaStriscia.finestra", e.toString());
        }
    }

    private static void hide() {
        if (strip == null) return;
        try {
            wm.removeView(strip);
            Diag.put("aaStriscia.finestra", "tolta");
        } catch (Throwable e) {
            Diag.error("aaStriscia.finestra", "togliendola: " + e);
        }
        strip = null;
        clearRefs();
        readings(false);
    }

    /**
     * Letture dell'auto mentre la striscia è a schermo (l'utente 03/12/2026: impostati 20 °C, la striscia tornava a 21).
     * Con il launcher nascosto {@link VehicleClient} ferma le letture (onStop di MainActivity), così la striscia
     * mostrava l'ultima fotografia presa col launcher davanti. Si riaccendono finché la striscia c'è (ogni 2 s, come
     * col launcher davanti) e si rifermano quando sparisce, se davanti non c'è il launcher (lì le gestisce MainActivity).
     */
    private static void readings(boolean on) {
        VehicleClient vc = VehicleClient.instance;
        if (vc == null) return;
        if (on) {
            vc.resume();
            Diag.put("aaStriscia.letture", "accese con la striscia");
        } else if (!app.getPackageName().equals(StartGuard.topPackage(app))) {
            vc.pause();
            Diag.put("aaStriscia.letture", "fermate (striscia tolta, launcher non davanti)");
        }
    }

    private static void clearRefs() {
        outTv = climaTv = null;
        plusBtn = minusBtn = null;
        loopIv = seatLIv = seatRIv = wheelIv = null;
        seatLDots = seatRDots = null;
    }

    // ------------------------------------------------------------------ dati e tocchi

    private static void update() {
        if (strip == null) return;
        VehicleClient vc = VehicleClient.instance;
        VehicleClient.State s = vc == null ? null : vc.last();
        // temperatura esterna
        float t = s == null ? -10000f : s.outsideTemp;
        setDegrees(outTv, t > -100f ? Math.round(t) + "°" : "—");
        // clima
        boolean on = s != null && s.hvacPower == 1;
        int temp = SystemClock.uptimeMillis() < localTempUntil ? localTemp : (s == null ? -1 : s.acTemp);
        if (on) {
            climaTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 44);
            climaTv.setTextColor(WHITE);
            setDegrees(climaTv, temp >= VehicleClient.TEMP_MIN && temp <= VehicleClient.TEMP_MAX ? tempLabel(temp) : "—");
        } else {
            climaTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 32);
            climaTv.setTextColor(OFF_TEXT);
            setDegrees(climaTv, s == null || !s.connected ? "—" : "OFF");
        }
        plusBtn.setAlpha(on ? 1f : 0.45f);
        minusBtn.setAlpha(on ? 1f : 0.45f);
        // ricircolo: 0 interno, 1 esterno, 2 automatico; grigio se l'auto non lo dice
        int loop = s == null ? -1 : s.loopMode;
        loopIv.setImageResource(loop == 0 ? R.drawable.ic_ricircolo_mg_interno : loop == 1 ? R.drawable.ic_ricircolo_mg_esterno
                : R.drawable.ic_ricircolo_mg_auto);
        loopIv.setAlpha(loop >= 0 && loop <= 2 ? 1f : 0.35f);
        // sedili e volante: il valore previsto subito dopo un tocco, poi quello letto dall'auto
        heat(seatLIv, seatLDots, vc == null ? -1 : vc.seatShown(true));
        heat(seatRIv, seatRDots, vc == null ? -1 : vc.seatShown(false));
        heat(wheelIv, null, vc == null ? -1 : vc.wheelShown());
    }

    /** + e −: un grado alla volta, 17..33 (LO/HI), come i tasti della home */
    private static void stepTemp(int d) {
        VehicleClient vc = VehicleClient.instance;
        if (vc == null) return;
        VehicleClient.State s = vc.last();
        int cur = SystemClock.uptimeMillis() < localTempUntil ? localTemp : s.acTemp;
        if (cur < VehicleClient.TEMP_MIN || cur > VehicleClient.TEMP_MAX) return;
        int n = Math.max(VehicleClient.TEMP_MIN, Math.min(VehicleClient.TEMP_MAX, cur + d));
        localTemp = n;
        localTempUntil = SystemClock.uptimeMillis() + HOLD_MS;
        vc.setDriverTemp(n);
        Diag.put("aaStriscia.tocco", "clima " + n);
        update();
    }

    /**
     * tocco sui gradi: con il clima spento («OFF») lo accende; acceso non fa nulla (l'utente 03/12/2026: spegnerlo
     * toccando i gradi era scomodo, il dito vicino a + e − lo spegneva senza volerlo)
     */
    private static void climateOn() {
        VehicleClient vc = VehicleClient.instance;
        if (vc == null || !vc.last().connected) return;
        if (vc.last().hvacPower == 1) {
            Diag.put("aaStriscia.tocco", "gradi (clima già acceso: nessun comando)");
            return;
        }
        vc.setHvacPower(true);
        Diag.put("aaStriscia.tocco", "clima acceso");
    }

    private static String tempLabel(int v) {
        if (v == VehicleClient.TEMP_MIN) return "LO";
        if (v == VehicleClient.TEMP_MAX) return "HI";
        return v + "°";
    }

    /** icona arancione se acceso, bianca se spento, grigia se non noto; trattini del livello per i sedili */
    private static void heat(ImageView iv, LinearLayout dots, int level) {
        iv.setAlpha(level < 0 ? 0.35f : 1f);
        iv.setImageTintList(ColorStateList.valueOf(level > 0 ? HEAT : WHITE));
        if (dots == null) return;
        for (int i = 0; i < dots.getChildCount(); i++) {
            GradientDrawable g = (GradientDrawable) dots.getChildAt(i).getBackground();
            g.setColor(level > i ? HEAT : DIM_DOT);
        }
    }

    // ------------------------------------------------------------------ pezzi della grafica

    private static LinearLayout block(LinearLayout parent) {
        LinearLayout b = new LinearLayout(app);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setGravity(Gravity.CENTER_HORIZONTAL);
        parent.addView(b, new LinearLayout.LayoutParams(-1, -2));
        return b;
    }

    private static void spacer(LinearLayout parent) {
        parent.addView(new View(app), new LinearLayout.LayoutParams(1, 0, 1f));
    }

    /** titolo del blocco: largo quanto la striscia e centrato dentro (non dipende dalla misura del testo) */
    private static void label(LinearLayout parent, String s) {
        TextView t = text(s, 18, LABEL);
        t.setGravity(Gravity.CENTER_HORIZONTAL);
        parent.addView(t, new LinearLayout.LayoutParams(-1, -2));
    }

    /**
     * gradi centrati a occhio: il «°» resta fuori dal conto, così sono le cifre a stare al centro
     * (a sinistra si aggiunge tanto spazio quanto è largo il «°»)
     */
    private static void setDegrees(TextView tv, String s) {
        setText(tv, s);
        int pad = s.endsWith("°") ? Math.round(tv.getPaint().measureText("°")) : 0;
        if (tv.getPaddingLeft() != pad) tv.setPadding(pad, 0, 0, 0);
    }

    private static TextView text(String s, float sizeSp, int color) {
        TextView t = new TextView(app);
        t.setIncludeFontPadding(false);
        t.setSingleLine(true);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        t.setTextColor(color);
        t.setTypeface(font());
        t.setText(s);
        return t;
    }

    private static ImageView icon(int res, int color) {
        ImageView iv = new ImageView(app);
        iv.setImageResource(res);
        iv.setImageTintList(ColorStateList.valueOf(color));
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        return iv;
    }

    private static TextView key(String s, View.OnClickListener l) {
        TextView k = text(s, 36, WHITE);
        k.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setColor(KEY_BG);
        g.setCornerRadius(dp(14));
        k.setBackground(g);
        k.setOnClickListener(l);
        return k;
    }

    private static LinearLayout dots() {
        LinearLayout row = new LinearLayout(app);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < 3; i++) {
            View d = new View(app);
            GradientDrawable g = new GradientDrawable();
            g.setColor(DIM_DOT);
            g.setCornerRadius(dp(3));
            d.setBackground(g);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(10), dp(5));
            if (i > 0) p.leftMargin = dp(3);
            row.addView(d, p);
        }
        return row;
    }

    /** un sedile: icona 40 dp e i trattini sotto; tocco = livello dopo (3 → 2 → 1 → spento, come in home) */
    private static LinearLayout seat(ImageView iv, LinearLayout dots, boolean driver) {
        LinearLayout col = new LinearLayout(app);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.addView(iv, new LinearLayout.LayoutParams(dp(40), dp(40)));
        col.addView(dots, topMargin(-2, dp(5), 5));
        col.setOnClickListener(v -> {
            VehicleClient vc = VehicleClient.instance;
            if (vc == null) return;
            if (driver) vc.pressSeatLeft(); else vc.pressSeatRight();
            Diag.put("aaStriscia.tocco", driver ? "sedile guida" : "sedile passeggero");
            update();
        });
        return col;
    }

    private static LinearLayout.LayoutParams topMargin(int w, int h, int topDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.topMargin = dp(topDp);
        return p;
    }

    private static void setText(TextView tv, String s) {
        if (!s.contentEquals(tv.getText())) tv.setText(s);
    }

    private static int dp(float v) {
        return Math.round(v * app.getResources().getDisplayMetrics().density);
    }

    private static Typeface font() {
        if (semi == null) {
            try {
                semi = Typeface.createFromAsset(app.getAssets(), "fonts/Rajdhani-SemiBold.ttf");
            } catch (RuntimeException e) {
                Diag.error("aaStriscia.carattere", e.toString());
                semi = Typeface.DEFAULT_BOLD;
            }
        }
        return semi;
    }
}

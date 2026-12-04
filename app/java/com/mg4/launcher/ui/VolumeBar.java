package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.mg4.launcher.L;
import com.mg4.launcher.R;
import com.mg4.launcher.svc.Diag;
import com.mg4.launcher.svc.StartGuard;

/**
 * Barra del volume di Rivela (21/11/2026), sopra quella di MG.
 * <p><b>Quella di MG</b> (firmware SWI68, SystemUI {@code MuteController.showVolumeChangeDialog}): finestra di tipo
 * 2024 (pannello della barra di navigazione), larga tutto lo schermo e alta 221 px, in alto; resta 3 s dopo l'ultimo
 * scatto e non compare con la retrocamera, la modalità tecnica, la voce, la prima configurazione e la chiamata di
 * emergenza. Non si può spegnere: la si copre con una finestra di livello più alto (TYPE_SYSTEM_ERROR con il permesso
 * INTERNAL_SYSTEM_WINDOW della firma platform), della stessa misura e opaca, che resta un po' di più.
 * <p><b>I dati</b> arrivano da {@link com.mg4.launcher.svc.VolumeWatcher}: gruppo (0 media, 1 navigatore, …), valore e
 * massimo letti dall'auto, uso dell'audio (1 musica, 12 navigatore, 2 telefono). Volante e manopola sono uguali.
 * <p>Si accende e si spegne in Impostazioni › Sistema («Barra del volume Rivela», accesa di serie). Log
 * {@code volume.barra}.
 */
public final class VolumeBar {
    /** stessa misura della barra MG, per coprirla tutta */
    private static final int MG_HEIGHT = 221;
    /** MG la toglie 3 s dopo l'ultimo scatto: la nostra un po' dopo, così la sua non si vede sparire */
    private static final long SHOW_MS = 3400;
    /** con queste app davanti MG non mostra la sua barra: non la mostriamo neanche noi */
    private static final String[] QUIET = {"com.saicmotor.hmi.aroundview", "com.saicmotor.hmi.engmode", "com.saicmotor.voicevui",
            "com.saicvehicleservice", "com.saicmotor.hmi.setupwizard", "com.abupdate.ota"};
    private static final int TYPE_SYSTEM_ERROR = 2010;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static Panel panel;
    private static WindowManager wm;
    private static boolean added, failed;

    private VolumeBar() {}

    public static boolean enabled(Context c) {
        return new Prefs(c.getApplicationContext()).volumeBar();
    }

    /**
     * Uno scatto del volume (da qualsiasi thread). {@code usage}: uso dell'audio dell'auto (1 musica, 12 navigatore,
     * 2 telefono), -1 se non noto; {@code muted} per il muto.
     */
    public static void show(Context c, int group, int value, int max, int usage, boolean muted) {
        Context app = c.getApplicationContext();
        if (!enabled(app)) return;
        MAIN.post(() -> showNow(app, group, value, max, usage, muted));
    }

    private static void showNow(Context app, int group, int value, int max, int usage, boolean muted) {
        if (failed) return;
        String top = StartGuard.topPackage(app);
        if (top != null) for (String q : QUIET) if (q.equals(top)) return;
        if (panel == null) panel = new Panel(app);
        panel.set(group, value, max, usage, muted);
        if (!added && !add(app)) return;
        panel.setVisibility(View.VISIBLE);
        MAIN.removeCallbacks(HIDE);
        MAIN.postDelayed(HIDE, SHOW_MS);
    }

    private static final Runnable HIDE = () -> {
        if (panel != null) panel.setVisibility(View.GONE);
    };

    /** la finestra resta aggiunta (nascosta tra uno scatto e l'altro): così è sempre sopra quella MG */
    private static boolean add(Context app) {
        wm = (WindowManager) app.getSystemService(Context.WINDOW_SERVICE);
        int[] types = {TYPE_SYSTEM_ERROR, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY};
        for (int type : types) {
            if (type == WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY && Build.VERSION.SDK_INT >= 23
                    && !Settings.canDrawOverlays(app)) continue;
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT, MG_HEIGHT, type,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_FULLSCREEN,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP;
            lp.y = 0;
            lp.setTitle("RivelaVolume");
            try {
                wm.addView(panel, lp);
                added = true;
                Diag.put("volume.barra", "pronta (" + (type == TYPE_SYSTEM_ERROR ? "sopra la barra MG" : "solo come app, la barra MG resta sopra") + ")");
                return true;
            } catch (Throwable e) {
                Diag.put("volume.barra", "tipo " + type + " rifiutato: " + e.getClass().getSimpleName());
            }
        }
        failed = true;
        Diag.put("volume.barra", "non disponibile: resta la barra MG");
        return false;
    }

    /** interruttore spento: via la finestra */
    public static void remove() {
        MAIN.post(() -> {
            if (added && wm != null && panel != null) {
                try {
                    wm.removeViewImmediate(panel);
                } catch (Throwable ignored) {
                    // già tolta
                }
            }
            added = false;
        });
    }

    /** la barra: fascia scura alta come quella MG, con icona, nome, barra del livello e numero, su tutta la larghezza */
    private static final class Panel extends FrameLayout {
        private final ImageView icon;
        private final TextView name, number;
        private final Level level;

        Panel(Context c) {
            super(c);
            setVisibility(View.GONE);
            GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{0xFF06090E, 0xFF0B111A});
            setBackground(bg);
            LinearLayout card = new LinearLayout(c);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setPadding(dp(36), 0, dp(40), 0);
            GradientDrawable glass = new GradientDrawable();
            glass.setColor(0x1FFFFFFF);
            glass.setStroke(Math.max(1, dp(1)), 0x33FFFFFF);
            glass.setCornerRadius(dp(36));
            card.setBackground(glass);

            icon = new ImageView(c);
            icon.setColorFilter(0xFF6EDCFF);
            card.addView(icon, new LinearLayout.LayoutParams(dp(56), dp(56)));

            LinearLayout mid = new LinearLayout(c);
            mid.setOrientation(LinearLayout.VERTICAL);
            name = Ui.text(c, "", 22, 0xD9FFFFFF, Ui.MEDIUM);
            name.setLetterSpacing(0.12f);
            mid.addView(name);
            level = new Level(c);
            // la barra del livello prende tutto lo spazio libero: il riquadro va da un bordo all'altro (23/11/2026)
            LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(-1, dp(22));
            ll.topMargin = dp(12);
            mid.addView(level, ll);
            LinearLayout.LayoutParams ml = new LinearLayout.LayoutParams(0, -2, 1f);
            ml.leftMargin = dp(28);
            card.addView(mid, ml);

            number = Ui.text(c, "", 54, 0xFFFFFFFF, Ui.LIGHT);
            number.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(dp(110), -2);
            nl.leftMargin = dp(24);
            card.addView(number, nl);

            FrameLayout.LayoutParams cl = new FrameLayout.LayoutParams(-1, dp(150), Gravity.CENTER);
            cl.leftMargin = dp(24);
            cl.rightMargin = dp(24);
            addView(card, cl);
        }

        private int dp(float v) {
            return Ui.dp(getContext(), v);
        }

        void set(int group, int value, int max, int usage, boolean muted) {
            boolean it = L.it();
            boolean nav = usage == 12 || usage == 13 || (usage < 0 && group == 1);
            boolean phone = usage == 2 || usage == 3;
            icon.setImageResource(nav ? R.drawable.ic_nav : phone ? R.drawable.ic_phone : R.drawable.ic_music);
            String what = nav ? (it ? "NAVIGATORE" : "NAVIGATION") : phone ? (it ? "TELEFONO" : "PHONE") : (it ? "MEDIA" : "MEDIA");
            name.setText(muted ? what + (it ? " · MUTO" : " · MUTED") : what);
            number.setText(muted ? "0" : value < 0 ? "–" : String.valueOf(value));
            level.set(muted ? 0 : value, max);
        }
    }

    /** barra del livello: binario scuro e riempimento azzurro → viola, come gli altri indicatori del launcher */
    private static final class Level extends View {
        private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private float frac;

        Level(Context c) {
            super(c);
            track.setColor(0x33FFFFFF);
        }

        void set(int value, int max) {
            frac = max > 0 && value > 0 ? Math.min(1f, value / (float) max) : 0f;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float h = getHeight(), w = getWidth(), rad = h / 2f;
            r.set(0, 0, w, h);
            c.drawRoundRect(r, rad, rad, track);
            if (frac <= 0) return;
            float fw = Math.max(h, w * frac);
            fill.setShader(new LinearGradient(0, 0, fw, 0, 0xFF6EDCFF, 0xFF8F7CFF, Shader.TileMode.CLAMP));
            r.set(0, 0, fw, h);
            c.drawRoundRect(r, rad, rad, fill);
        }
    }
}

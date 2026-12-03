package com.mg4.launcher.svc;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.AssetFileDescriptor;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.SoundPool;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Suono dei tasti del launcher (chat D, 26/11/2026).
 * <p>
 * Scelte: «Nessun suono», «Originale» (il clic di sistema di fabbrica, come prima) e 2 suoni nostri in stile auto
 * (scelti dall'utente il 26/11/2026), creati per
 * sintesi da {@code tools/suoni-tasti/genera.py} e messi in {@code app/assets/keysound}.
 * <p>
 * I suoni nostri vanno sul canale dei suoni di sistema ({@code USAGE_ASSISTANCE_SONIFICATION}, cioè STREAM_SYSTEM,
 * lo stesso del clic di fabbrica) con un {@link SoundPool}, senza chiedere il fuoco audio: non fermano e non
 * abbassano la radio. Quando è scelto un suono nostro, il clic di sistema si spegne solo sulle viste toccate del
 * launcher ({@code setSoundEffectsEnabled(false)}); fuori dal launcher resta quello di fabbrica.
 * <p>
 * Come si riconosce un tasto: al tocco si cerca la vista più interna cliccabile sotto il dito (come fa Android per
 * scegliere chi riceve il clic); al rilascio, se il dito non si è mosso ed è ancora sul tasto, si suona.
 */
public final class KeySound {

    private KeySound() {}

    /** valori salvati: 0 nessuno, 1 originale, 2.. suoni nostri (indice in {@link #FILES} + 2) */
    public static final int NONE = 0, SYSTEM = 1;
    /** file in app/assets/keysound, nello stesso ordine dei nomi */
    private static final String[] FILES = {"tono_breve", "tono_basso"};
    /** livelli del volume del suono (moltiplicano il volume dei suoni di sistema dell'auto) */
    public static final float[] LEVELS = {0.4f, 0.7f, 1f};

    /** tag da mettere su un tasto che suona da solo (es. l'ascolto di prova): il tocco non aggiunge il suono scelto */
    public static final String TAG_SELF = "keysound.self";

    private static final String PREFS = "keysound", K_CHOICE = "choice", K_LEVEL = "level", K_ON = "on";

    private static SoundPool pool;
    private static int[] ids;
    private static int loaded;
    private static Context app;
    private static int choice = -1, level = -1, plays;

    // tocco in corso
    private static View target;
    private static float downX, downY;
    private static long downAt;
    private static boolean moved;

    public static String[] names(boolean it) {
        return it ? new String[]{"Nessun suono", "Originale", "Tono breve", "Tono basso"}
                : new String[]{"No sound", "Original", "Short tone", "Low tone"};
    }

    public static String[] descriptions(boolean it) {
        return it ? new String[]{"Tasti muti", "Il clic di fabbrica dell'auto", "Una nota pulita e corta", "Una nota morbida e più scura"}
                : new String[]{"Silent keys", "The car's factory click", "A clean, short note", "A soft, deeper note"};
    }

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static int choice(Context c) {
        if (choice < 0) {
            choice = prefs(c).getInt(K_CHOICE, SYSTEM);   // di serie resta il clic di fabbrica, come prima
            if (choice < 0 || choice >= FILES.length + 2) choice = SYSTEM;
        }
        return choice;
    }

    public static int level(Context c) {
        if (level < 0) {
            level = prefs(c).getInt(K_LEVEL, 0);   // di serie «Basso»: suoni discreti
            if (level < 0 || level >= LEVELS.length) level = 0;
        }
        return level;
    }

    public static void setChoice(Context c, int v) {
        choice = v;
        prefs(c).edit().putInt(K_CHOICE, v).apply();
        Diag.put("tasti.suono", names(false)[v] + " (scelto)");
    }

    /**
     * Interruttore «Suoni dei tasti» dell'auto (Impostazioni › Audio › Volumi): spento = anche il suono del launcher
     * tace (26/11/2026, l'utente). Si salva l'ultimo stato letto dall'auto, così vale anche prima di aprire la pagina.
     */
    public static void setEnabled(Context c, boolean on) {
        if (enabled == (on ? 1 : 0)) return;
        enabled = on ? 1 : 0;
        prefs(c).edit().putBoolean(K_ON, on).apply();
        Diag.put("tasti.interruttore", on ? "acceso" : "spento");
    }

    public static boolean enabled(Context c) {
        if (enabled < 0) enabled = prefs(c).getBoolean(K_ON, true) ? 1 : 0;
        return enabled == 1;
    }

    private static int enabled = -1;

    public static void setLevel(Context c, int v) {
        level = v;
        prefs(c).edit().putInt(K_LEVEL, v).apply();
        Diag.put("tasti.livello", v);
    }

    /** carica i suoni (una volta sola; i file sono piccoli, si caricano tutti per l'ascolto di prova) */
    private static void ensure(Context c) {
        if (pool != null) return;
        app = c.getApplicationContext();
        AudioAttributes aa = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build();
        pool = new SoundPool.Builder().setMaxStreams(3).setAudioAttributes(aa).build();
        pool.setOnLoadCompleteListener((p, id, status) -> {
            if (status == 0) loaded++;
            else Diag.put("tasti.errore", "caricamento suono " + id + ": stato " + status);
            if (loaded == FILES.length) Diag.put("tasti.caricati", loaded + " suoni, canale suoni di sistema");
        });
        Diag.put("tasti.suono", describe(app));
        ids = new int[FILES.length];
        for (int i = 0; i < FILES.length; i++) ids[i] = load(app, FILES[i]);
        try {
            AudioManager am = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
            if (am != null) Diag.put("tasti.volumeSistema", am.getStreamVolume(AudioManager.STREAM_SYSTEM)
                    + "/" + am.getStreamMaxVolume(AudioManager.STREAM_SYSTEM));
        } catch (RuntimeException e) {
            Diag.put("tasti.errore", "volume di sistema: " + e);
        }
    }

    private static int load(Context c, String name) {
        String asset = "keysound/tasto_" + name + ".wav";
        try (AssetFileDescriptor fd = c.getAssets().openFd(asset)) {
            return pool.load(fd, 1);
        } catch (Exception e) {
            // il file è compresso nell'APK (openFd non va): si copia nella cache e si carica da lì
            File f = new File(c.getCacheDir(), "tasto_" + name + ".wav");
            try (InputStream in = c.getAssets().open(asset); OutputStream out = new FileOutputStream(f)) {
                byte[] b = new byte[8192];
                for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
            } catch (Exception e2) {
                Diag.put("tasti.errore", asset + ": " + e2);
                return 0;
            }
            return pool.load(f.getPath(), 1);
        }
    }

    /** suona una scelta (anche per l'ascolto di prova) */
    public static void play(Context c, int v) {
        ensure(c);
        if (v == NONE) return;
        if (v == SYSTEM) {
            AudioManager am = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
            if (am != null) am.playSoundEffect(AudioManager.FX_KEY_CLICK);   // segue l'interruttore di fabbrica
            return;
        }
        int id = ids[v - 2];
        if (id == 0) return;
        float vol = LEVELS[level(c)];
        int stream = pool.play(id, vol, vol, 1, 0, 1f);
        if (plays++ == 0) Diag.put("tasti.primoSuono", names(false)[v] + (stream == 0 ? ": NON suonato (non pronto)" : ": suonato"));
    }

    /**
     * Da chiamare in {@code Activity.dispatchTouchEvent}, prima di passare il tocco alle viste.
     * Il clic di sistema parte al rilascio ({@code performClick}): al tocco si spegne (o si riaccende) sulle viste
     * sotto il dito, così non si sente due volte.
     */
    public static void onTouch(View root, MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                Context c = root.getContext();
                ensure(c);
                int ch = choice(c);
                target = find(root, e.getRawX(), e.getRawY(), ch == SYSTEM);
                downX = e.getRawX();
                downY = e.getRawY();
                downAt = e.getEventTime();
                moved = false;
                break;
            }
            case MotionEvent.ACTION_MOVE:
                if (target != null && !moved) {
                    int slop = ViewConfiguration.get(root.getContext()).getScaledTouchSlop();
                    moved = Math.abs(e.getRawX() - downX) > slop || Math.abs(e.getRawY() - downY) > slop;
                }
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
            case MotionEvent.ACTION_CANCEL:
                target = null;
                break;
            case MotionEvent.ACTION_UP: {
                View t = target;
                target = null;
                if (t == null || moved || !t.isEnabled() || !t.isAttachedToWindow() || TAG_SELF.equals(t.getTag())) break;
                if (t.isLongClickable() && e.getEventTime() - downAt >= ViewConfiguration.getLongPressTimeout()) break;
                if (!inside(t, e.getRawX(), e.getRawY())) break;
                int ch = choice(root.getContext());
                if (ch >= 2 && enabled(root.getContext())) play(root.getContext(), ch);
                break;
            }
            default:
                break;
        }
    }

    /** vista più interna cliccabile sotto il punto; intanto accende o spegne il clic di sistema lungo il percorso */
    private static View find(View v, float x, float y, boolean systemClick) {
        if (v.getVisibility() != View.VISIBLE || !inside(v, x, y)) return null;
        boolean self = TAG_SELF.equals(v.getTag());
        v.setSoundEffectsEnabled(systemClick && !self);
        View hit = v.isClickable() || v.isLongClickable() ? v : null;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            // dall'ultimo figlio (disegnato sopra) al primo, come Android
            for (int i = g.getChildCount() - 1; i >= 0; i--) {
                View inner = find(g.getChildAt(i), x, y, systemClick);
                if (inner != null) return inner;   // un figlio non cliccabile non prende il tocco: si prova quello sotto
            }
        }
        return hit;
    }

    private static final int[] LOC = new int[2];

    private static boolean inside(View v, float x, float y) {
        v.getLocationOnScreen(LOC);
        return x >= LOC[0] && y >= LOC[1] && x < LOC[0] + v.getWidth() * v.getScaleX() && y < LOC[1] + v.getHeight() * v.getScaleY();
    }

    /** da chiamare in onDestroy dell'attività: libera i suoni */
    public static void release() {
        target = null;
        if (pool != null) {
            pool.release();
            pool = null;
        }
        loaded = 0;
    }

    /** riga per il log dell'auto */
    public static String describe(Context c) {
        return names(false)[choice(c)] + ", livello " + level(c) + ", interruttore " + (enabled(c) ? "acceso" : "spento")
                + ", suonati " + plays;
    }
}

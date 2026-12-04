package com.mg4.launcher;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.os.UserManager;
import android.view.View;

import com.mg4.launcher.svc.Diag;

/**
 * Prima schermata dopo l'accensione (riscritta il 28/11/2026).
 * Finché l'utente Android è bloccato la memoria cifrata non si può leggere e Android avvia solo le home
 * «directBootAware»: questa (priorità −1 nel manifest, sopra l'attesa di Android e sotto la home vera) mostra il
 * disegno «Batteria», resta in attesa dello sblocco e poi passa a {@link MainActivity}.
 * Non legge preferenze né file: Diag tiene i valori solo in memoria, quindi si può usare.
 */
public final class BootSplashActivity extends Activity {
    /** ogni quanto si riguarda lo sblocco, nel caso l'avviso di Android non arrivi */
    private static final long CHECK_EVERY_MS = 500;

    private final Handler main = new Handler(Looper.getMainLooper());
    private boolean leaving;          // il passaggio alla home è già partito
    private boolean listening;        // il ricevitore dello sblocco è registrato

    private final BroadcastReceiver unlockReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            goHome("avviso");
        }
    };

    private final Runnable unlockCheck = () -> {
        if (userUnlocked()) goHome("controllo");
        else scheduleCheck();
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (userUnlocked()) {          // già sbloccato: niente disegno, si va subito alla home
            goHome("subito");
            return;
        }
        setContentView(new Splash(this));
        hideSystemBars();
        listenForUnlock();
        scheduleCheck();
    }

    /** Senza il servizio utenti si dà per sbloccato: meglio provare la home che restare fermi qui. */
    private boolean userUnlocked() {
        UserManager users = (UserManager) getSystemService(Context.USER_SERVICE);
        if (users == null) return true;
        try {
            return users.isUserUnlocked();
        } catch (RuntimeException e) {
            Diag.error("splash.sblocco", e.toString());
            return true;
        }
    }

    private void hideSystemBars() {
        int flags = View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;
        getWindow().getDecorView().setSystemUiVisibility(flags);
    }

    private void listenForUnlock() {
        try {
            registerReceiver(unlockReceiver, new IntentFilter(Intent.ACTION_USER_UNLOCKED));
            listening = true;
        } catch (RuntimeException e) {
            // resta il controllo ogni mezzo secondo
            Diag.error("splash.ricevitore", e.toString());
        }
    }

    private void scheduleCheck() {
        main.postDelayed(unlockCheck, CHECK_EVERY_MS);
    }

    /** Apre la home vera una volta sola, con una dissolvenza, e chiude questa schermata. */
    private void goHome(String why) {
        if (leaving) return;
        leaving = true;
        main.removeCallbacks(unlockCheck);
        Intent home = new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_HOME)
                .setComponent(new ComponentName(this, MainActivity.class))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        try {
            startActivity(home);
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
            Diag.put("splash.home", why);
        } catch (RuntimeException e) {
            Diag.error("splash.home", e.toString());
        }
        finish();
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacks(unlockCheck);
        if (listening) {
            listening = false;
            try {
                unregisterReceiver(unlockReceiver);
            } catch (RuntimeException e) {
                Diag.error("splash.ricevitore", e.toString());
            }
        }
        super.onDestroy();
    }

    /** Il tasto Indietro non fa niente: dietro c'è solo l'attesa di Android. */
    @Override
    public void onBackPressed() {
    }

    /**
     * Logo «Batteria» (scelta dell'utente, 26/11/2026): su fondo nero una batteria con cinque tacche che si caricano una
     * dopo l'altra nei colori del tramonto (viola → rosa → pesca), poi il fulmine al centro, il nome «Rivela» con lo
     * stesso gradiente e «MG4 Launcher» sotto. Se Android impiega di più a sbloccarsi, una luce passa piano sulle tacche
     * come durante la ricarica. Solo disegno: non legge niente dalla memoria (siamo prima dello sblocco).
     * Misure pensate per 1920 × 720 (k = altezza / 720; a 160 dpi k = 1, cioè 1 dp).
     */
    private static final class Splash extends View {
        private static final int C1 = 0xFFB79CFF, C2 = 0xFFF08FB5, C3 = 0xFFFFC98A;
        private static final int CELLS = 5;
        private static final float CELL_T = 0.28f;          // secondi per tacca
        private static final float FULL_T = CELLS * CELL_T;  // batteria piena a 1,4 s
        private final Paint shell = new Paint(Paint.ANTI_ALIAS_FLAG), cap = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint cell = new Paint(Paint.ANTI_ALIAS_FLAG), halo = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint bolt = new Paint(Paint.ANTI_ALIAS_FLAG), boltEdge = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint name = new Paint(Paint.ANTI_ALIAS_FLAG), sub = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF body = new RectF(), capR = new RectF(), cr = new RectF();
        private final Path boltPath = new Path();
        private final long t0 = SystemClock.uptimeMillis();
        private float lastW = -1, lastH = -1, cellX0, cellW, cellGap, cellTop, cellBot, cellRad, bodyRad;

        Splash(Context c) {
            super(c);
            setBackgroundColor(Color.BLACK);
            shell.setStyle(Paint.Style.STROKE);
            shell.setColor(0xFF46464F);
            cap.setColor(0xFF46464F);
            halo.setColor(C2);
            bolt.setColor(Color.WHITE);
            boltEdge.setColor(0xFF140E1E);
            boltEdge.setStyle(Paint.Style.STROKE);
            boltEdge.setStrokeJoin(Paint.Join.ROUND);
            name.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
            name.setTextAlign(Paint.Align.CENTER);
            sub.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
            sub.setTextAlign(Paint.Align.CENTER);
            sub.setColor(0x99FFFFFF);
        }

        private void sizes(float w, float h) {
            lastW = w;
            lastH = h;
            float k = h / 720f;
            float cx = w / 2f, cy = 300 * k, bw = 560 * k, bh = 170 * k, pad = 18 * k;
            body.set(cx - bw / 2, cy - bh / 2, cx + bw / 2, cy + bh / 2);
            bodyRad = 42 * k;
            shell.setStrokeWidth(6 * k);
            capR.set(body.right + 10 * k, cy - 34 * k, body.right + 30 * k, cy + 34 * k);
            cellGap = 14 * k;
            cellX0 = body.left + pad;
            cellW = (bw - 2 * pad - cellGap * (CELLS - 1)) / CELLS;
            cellTop = body.top + pad;
            cellBot = body.bottom - pad;
            cellRad = 16 * k;
            cell.setShader(new LinearGradient(cellX0, 0, body.right - pad, 0, new int[]{C1, C2, C3}, null, Shader.TileMode.CLAMP));
            // fulmine al centro della batteria
            boltPath.reset();
            boltPath.moveTo(cx + 14 * k, cy - 58 * k);
            boltPath.lineTo(cx - 34 * k, cy + 8 * k);
            boltPath.lineTo(cx - 4 * k, cy + 8 * k);
            boltPath.lineTo(cx - 16 * k, cy + 60 * k);
            boltPath.lineTo(cx + 34 * k, cy - 8 * k);
            boltPath.lineTo(cx + 4 * k, cy - 8 * k);
            boltPath.close();
            boltEdge.setStrokeWidth(12 * k);
            name.setTextSize(84 * k);
            sub.setTextSize(28 * k);
            float tw = name.measureText("Rivela");
            name.setShader(new LinearGradient(cx - tw / 2, 0, cx + tw / 2, 0, new int[]{C1, C2, C3}, null, Shader.TileMode.CLAMP));
        }

        private static float ease(float t) {
            t = Math.max(0f, Math.min(1f, t));
            return 1f - (1f - t) * (1f - t) * (1f - t);
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            if (w != lastW || h != lastH) sizes(w, h);
            float k = h / 720f, cx = w / 2f;
            float t = (SystemClock.uptimeMillis() - t0) / 1000f;
            c.drawRoundRect(body, bodyRad, bodyRad, shell);
            c.drawRoundRect(capR, 8 * k, 8 * k, cap);
            // tacche: ognuna cresce da sinistra e si accende; a batteria piena una luce le percorre ogni 2,4 s
            float wave = t > FULL_T + 0.4f ? ((t - FULL_T - 0.4f) % 2.4f) / 2.4f * (CELLS + 2) - 1 : -9f;
            for (int i = 0; i < CELLS; i++) {
                float p = ease((t - i * CELL_T) / CELL_T);
                if (p <= 0.002f) continue;
                float x = cellX0 + i * (cellW + cellGap);
                float lit = Math.max(0f, 1f - Math.abs(wave - i));      // 0..1 vicino alla luce che passa
                cr.set(x, cellTop, x + cellW * p, cellBot);
                halo.setAlpha(Math.round(p * (40 + 50 * lit)));
                c.drawRoundRect(cr.left - 8 * k, cr.top - 8 * k, cr.right + 8 * k, cr.bottom + 8 * k, cellRad + 8 * k, cellRad + 8 * k, halo);
                cell.setAlpha(Math.round(255 * p * (0.82f + 0.18f * lit)));
                c.drawRoundRect(cr, cellRad, cellRad, cell);
            }
            int ba = Math.round(255 * ease((t - FULL_T) / 0.35f));
            if (ba > 0) {
                boltEdge.setAlpha(ba);
                bolt.setAlpha(ba);
                c.drawPath(boltPath, boltEdge);
                c.drawPath(boltPath, bolt);
            }
            int na = Math.round(255 * ease((t - 0.4f) / 0.6f));
            if (na > 0) {
                name.setAlpha(na);
                c.drawText("Rivela", cx, 560 * k, name);
            }
            int sa = Math.round(153 * ease((t - 1.0f) / 0.6f));
            if (sa > 0) {
                sub.setAlpha(sa);
                c.drawText("MG4 Launcher", cx, 618 * k, sub);
            }
            postInvalidateOnAnimation();
        }
    }
}

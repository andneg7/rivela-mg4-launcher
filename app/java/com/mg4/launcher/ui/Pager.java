package com.mg4.launcher.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;

/**
 * Pagine affiancate che si sfogliano col dito, da sinistra a destra (Home, App). Riscritto da capo il 16/11/2026.
 * <p>Il contenitore prende il gesto solo quando è chiaramente orizzontale: i movimenti verticali restano alle pagine
 * (la griglia delle app scorre in su e in giù). Al rilascio: un colpo veloce va alla pagina accanto, altrimenti si va
 * alla pagina più vicina.
 * <p>Fluidità (16/11/2026): durante il movimento le pagine sono disegnate una volta sola in un'immagine della scheda
 * grafica (strato hardware) e poi solo spostate; al rilascio la pagina prosegue alla velocità del dito invece di
 * ripartire con un tempo fisso.
 */
public final class Pager extends ViewGroup {
    public interface Listener {
        void onPageChanged(int page);
    }

    private static final int ANIM_MS = 260, MIN_MS = 140, MAX_MS = 360;

    private final int touchSlop, flingSpeed;
    private Listener listener;
    private int page;
    /** scorrimento attuale in pixel: 0 = prima pagina, una larghezza = seconda… */
    private float scroll;
    private ValueAnimator settle;
    // gesto in corso
    private float startX, startY, prevX;
    private boolean swiping;
    private VelocityTracker speed;
    /** velocità del dito al rilascio (px/s), 0 se non c'è: la usa show() per proseguire alla stessa velocità */
    private float releaseSpeed;
    private boolean layered;

    public Pager(Context c) {
        super(c);
        ViewConfiguration vc = ViewConfiguration.get(c);
        touchSlop = 2 * vc.getScaledTouchSlop();               // un po' più del normale: niente sfogliate per sbaglio
        flingSpeed = 4 * vc.getScaledMinimumFlingVelocity();
    }

    public void setListener(Listener l) { listener = l; }

    /** Blocco dello scorrimento (chat D 25/11): finché dice true, il dito non cambia pagina. */
    public interface Lock {
        boolean locked();
    }

    private Lock lock;

    public void setLock(Lock l) { lock = l; }

    private boolean isLocked() { return lock != null && lock.locked() && page == 0; }

    public int page() { return page; }

    /** ogni pagina occupa il contenitore intero */
    @Override public void addView(View child) {
        super.addView(child, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int w = MeasureSpec.getSize(widthSpec), h = MeasureSpec.getSize(heightSpec);
        int ws = MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), hs = MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY);
        for (int i = 0; i < getChildCount(); i++) getChildAt(i).measure(ws, hs);
        setMeasuredDimension(w, h);
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int w = r - l, h = b - t;
        for (int i = 0; i < getChildCount(); i++) getChildAt(i).layout(i * w, 0, (i + 1) * w, h);
        scrollTo(page * w);   // dopo un cambio di misura si resta sulla stessa pagina
    }

    private void scrollTo(float x) {
        scroll = x;
        setScrollX(Math.round(x));
    }

    private float lastScroll() { return Math.max(0, (getChildCount() - 1) * getWidth()); }

    /** porta alla pagina p (limitata a quelle esistenti), con o senza animazione */
    public void show(int p, boolean animate) {
        int target = Math.max(0, Math.min(getChildCount() - 1, p));
        boolean moved = target != page;
        page = target;
        if (settle != null) settle.cancel();
        float to = target * getWidth(), dist = Math.abs(to - scroll);
        float v = releaseSpeed;
        releaseSpeed = 0;
        if (animate && getWidth() > 0 && dist >= 1) {
            // con DecelerateInterpolator(1) la velocità iniziale è 2 × distanza / durata: si sceglie la durata che
            // riparte alla velocità del dito (entro 140–360 ms); senza dito (tasto, codice) il tempo di sempre
            int ms = v > 1 ? Math.round(2000f * dist / v) : ANIM_MS;
            ms = Math.max(MIN_MS, Math.min(MAX_MS, ms));
            settle = ValueAnimator.ofFloat(scroll, to);
            settle.setDuration(ms);
            settle.setInterpolator(new DecelerateInterpolator(v > 1 ? 1f : 1.6f));
            settle.addUpdateListener(a -> scrollTo((float) a.getAnimatedValue()));
            settle.addListener(new android.animation.AnimatorListenerAdapter() {
                private boolean cancelled;
                @Override public void onAnimationCancel(android.animation.Animator a) { cancelled = true; }
                @Override public void onAnimationEnd(android.animation.Animator a) { if (!cancelled && !swiping) layers(false); }
            });
            layers(true);
            settle.start();
        } else {
            scrollTo(to);
            if (!swiping) layers(false);
        }
        if (moved && listener != null) listener.onPageChanged(target);
    }

    // ---------------------------------------------------------------- gesto

    @Override public boolean onInterceptTouchEvent(MotionEvent e) {
        // lettore radio/musica aperto: la pagina resta ferma (utente 25/11), i gesti vanno alla schermata
        if (isLocked() && !swiping) return false;
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            startX = prevX = e.getX();
            startY = e.getY();
            newSpeed();
            speed.addMovement(e);
            // dito appoggiato mentre la pagina sta ancora scivolando: la si riprende in mano
            swiping = settle != null && settle.isRunning();
            if (swiping) settle.cancel();
        } else if (action == MotionEvent.ACTION_MOVE) {
            if (speed != null) speed.addMovement(e);
            float dx = Math.abs(e.getX() - startX), dy = Math.abs(e.getY() - startY);
            if (!swiping && dx > touchSlop && dx > 1.5f * dy) {   // orizzontale e deciso
                swiping = true;
                layers(true);
                prevX = e.getX();
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
            }
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            if (!swiping) dropSpeed();
        }
        return swiping;
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (isLocked() && !swiping) return e.getActionMasked() == MotionEvent.ACTION_DOWN;   // tocco preso, nessuno scorrimento
        if (speed == null) newSpeed();
        speed.addMovement(e);
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_MOVE) {
            float x = e.getX();
            scrollTo(Math.max(0, Math.min(lastScroll(), scroll + (prevX - x))));
            prevX = x;
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            speed.computeCurrentVelocity(1000);
            float v = speed.getXVelocity();
            int target;
            if (v <= -flingSpeed) target = page + 1;          // colpo verso sinistra: pagina dopo
            else if (v >= flingSpeed) target = page - 1;      // colpo verso destra: pagina prima
            else target = Math.round(scroll / Math.max(1, getWidth()));
            // velocità verso la pagina di arrivo (se il dito andava dall'altra parte non conta)
            float toward = (target * getWidth() - scroll) * -v;
            releaseSpeed = toward > 0 ? Math.abs(v) : 0;
            swiping = false;
            dropSpeed();
            show(target, true);
        }
        return true;
    }

    /**
     * Strato hardware sulle pagine solo mentre si muovono: ogni fotogramma la scheda grafica sposta due immagini già
     * pronte invece di ridisegnare la home (auto, sfumature, scritte). Fermo lo strato si toglie: occupa memoria e
     * renderebbe più lenti gli aggiornamenti della home.
     */
    private void layers(boolean on) {
        if (on == layered) return;
        layered = on;
        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i);
            v.setLayerType(on ? LAYER_TYPE_HARDWARE : LAYER_TYPE_NONE, null);
            if (on && v.isAttachedToWindow() && v.getWidth() > 0) v.buildLayer();
        }
    }

    private void newSpeed() {
        dropSpeed();
        speed = VelocityTracker.obtain();
    }

    private void dropSpeed() {
        if (speed != null) {
            speed.recycle();
            speed = null;
        }
    }

    @Override public boolean shouldDelayChildPressedState() { return false; }
}

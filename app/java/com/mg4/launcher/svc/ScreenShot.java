package com.mg4.launcher.svc;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Handler;
import android.os.Looper;
import android.view.PixelCopy;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;

/**
 * Foto della finestra di Rivela per la diagnostica (29/11/2026, l'utente, scelta «A»): pulsante nella riga in alto della
 * home. Si fotografa solo la finestra del launcher (nessun permesso di sistema, nessuna conferma): la barra dell'auto
 * e i banner di sistema non compaiono. L'immagine va nel repository dei log, nella cartella del giorno, con
 * {@link LogUploader#sendImage}.
 * <p>30/11/2026 (l'utente): i video delle SurfaceView (es. la mappa di MG4Link nel riquadro Navigazione) nella foto della
 * finestra sono un buco nero: si copiano a parte (PixelCopy della SurfaceView) e si mettono al loro posto, solo sui
 * pixel del buco, così restano gli angoli e quello che il launcher disegna sopra.
 */
public final class ScreenShot {
    private ScreenShot() { }

    /** Scatta e manda. false se non si può (invio dei log non configurato o finestra non trovata). */
    public static boolean take(View any) {
        if (!LogUploader.configured()) {
            Diag.put("schermo.foto", "invio dei log non configurato");
            return false;
        }
        View root = any.getRootView();
        int w = root.getWidth(), h = root.getHeight();
        if (w <= 0 || h <= 0) {
            Diag.put("schermo.foto", "finestra senza misure");
            return false;
        }
        Bitmap bmp;
        try {
            bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        } catch (OutOfMemoryError e) {
            Diag.error("schermo.foto", "memoria esaurita " + w + "x" + h);
            return false;
        }
        Window win = window(any.getContext());
        if (win != null) {
            // PixelCopy (API 26): i pixel veri della finestra, compresi gli effetti disegnati dalla GPU
            try {
                PixelCopy.request(win, bmp, result -> {
                    if (result == PixelCopy.SUCCESS) {
                        java.util.ArrayList<SurfaceView> videos = new java.util.ArrayList<>();
                        findVideos(root, videos);
                        addVideos(bmp, videos, 0);
                    } else {
                        Diag.put("schermo.pixelcopy", "errore " + result + ": disegno della vista");
                        drawAndSend(root, bmp);
                    }
                }, new Handler(Looper.getMainLooper()));
                return true;
            } catch (Exception e) {
                Diag.error("schermo.pixelcopy", e.toString());
            }
        }
        drawAndSend(root, bmp);
        return true;
    }

    /** SurfaceView visibili e con misure vere (la mappa nascosta resta 1 × 1) */
    private static void findVideos(View v, java.util.List<SurfaceView> out) {
        if (!v.isShown()) return;
        if (v instanceof SurfaceView) {
            if (v.getWidth() > 1 && v.getHeight() > 1) out.add((SurfaceView) v);
            return;
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) findVideos(g.getChildAt(i), out);
        }
    }

    /** copia un video alla volta e lo mette nella foto; alla fine manda la foto */
    private static void addVideos(Bitmap shot, java.util.List<SurfaceView> videos, int i) {
        if (i >= videos.size()) {
            LogUploader.sendImage(shot);
            return;
        }
        SurfaceView sv = videos.get(i);
        Bitmap part;
        try {
            part = Bitmap.createBitmap(sv.getWidth(), sv.getHeight(), Bitmap.Config.ARGB_8888);
            PixelCopy.request(sv, part, result -> {
                if (result == PixelCopy.SUCCESS) paste(shot, part, sv);
                else Diag.put("schermo.video", "errore " + result + " (" + sv.getWidth() + "x" + sv.getHeight() + "): resta nero");
                part.recycle();
                addVideos(shot, videos, i + 1);
            }, new Handler(Looper.getMainLooper()));
        } catch (Throwable e) {   // superficie non valida o memoria: la foto parte lo stesso, con il buco nero
            Diag.error("schermo.video", e.toString());
            addVideos(shot, videos, i + 1);
        }
    }

    /** mette il video al suo posto, solo dove la foto della finestra ha il buco (pixel trasparenti o neri) */
    private static void paste(Bitmap shot, Bitmap part, SurfaceView sv) {
        int[] at = new int[2];
        sv.getLocationInWindow(at);
        int x0 = Math.max(0, at[0]), y0 = Math.max(0, at[1]);
        int x1 = Math.min(shot.getWidth(), at[0] + part.getWidth()), y1 = Math.min(shot.getHeight(), at[1] + part.getHeight());
        int w = x1 - x0, h = y1 - y0;
        if (w <= 0 || h <= 0) return;
        int[] win = new int[w * h], vid = new int[w * h];
        shot.getPixels(win, 0, w, x0, y0, w, h);
        part.getPixels(vid, 0, w, x0 - at[0], y0 - at[1], w, h);
        int n = 0;
        for (int k = 0; k < win.length; k++) {
            int p = win[k];
            if ((p >>> 24) == 0 || p == 0xFF000000) { win[k] = vid[k] | 0xFF000000; n++; }
        }
        shot.setPixels(win, 0, w, x0, y0, w, h);
        Diag.put("schermo.video", "messo nella foto " + w + "x" + h + " (" + (n * 100L / win.length) + "% dei pixel)");
    }

    /** riserva: la vista si ridisegna in un'immagine (senza le parti disegnate solo dalla GPU) */
    private static void drawAndSend(View root, Bitmap bmp) {
        try {
            root.draw(new Canvas(bmp));
            LogUploader.sendImage(bmp);
        } catch (Exception e) {
            Diag.error("schermo.disegno", e.toString());
            bmp.recycle();
        }
    }

    private static Window window(Context c) {
        while (c instanceof ContextWrapper) {
            if (c instanceof Activity) return ((Activity) c).getWindow();
            c = ((ContextWrapper) c).getBaseContext();
        }
        return null;
    }
}

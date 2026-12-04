package com.mg4.launcher;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.mg4.launcher.svc.AppInstall;
import com.mg4.launcher.svc.Diag;
import com.mg4.launcher.svc.SmartTube;
import com.mg4.launcher.svc.VehicleClient;
import com.mg4.launcher.ui.Prefs;
import com.mg4.launcher.ui.Ui;

/**
 * YouTube dentro il launcher: il sito mobile di YouTube in una WebView, con una barra coerente con il launcher.
 * Sicurezza: il video si vede e si sente solo ad auto parcheggiata (marcia P e ferma, {@link VehicleClient#parked()}).
 * Appena l'auto esce da P il video va in pausa e lo schermo si copre; quando torna in P riparte da solo se stava
 * suonando. Lasciando la schermata il video si ferma (niente audio in sottofondo).
 * 1.0.1.96: su questa unità la WebView non riesce a mostrare il video (si sente soltanto, vedi {@link SmartTube}).
 * Il pulsante YouTube apre quindi SmartTube, se installato; altrimenti propone di installarlo. Il sito resta
 * raggiungibile dalla stessa schermata («Apri il sito di YouTube»).
 * Schermo intero (1.0.1.93): le barre di sistema dell'auto restano sempre nascoste, come nel launcher; in più la
 * barra di YouTube si può nascondere (pulsante in alto a destra). A barra nascosta resta un piccolo pulsante per
 * uscire, che compare a ogni tocco e sparisce da solo dopo qualche secondo. La scelta resta salvata.
 */
public final class YouTubeActivity extends Activity {
    private static final String HOME_URL = "https://m.youtube.com/";
    /**
     * 1.0.1.95: solo H.264. Con il VP9 il decoder MTK dell'unità non riesce a disegnare sulla superficie della
     * WebView 66 (log: «OMX.MTK.VIDEO.DECODER.VP9 setPortMode ... DynamicANWBuffer failed») e il video resta nero
     * con audio e sottotitoli. Si dice al sito che VP9/VP8/AV1 non sono supportati, così YouTube manda l'H.264.
     */
    private static final String H264_ONLY = "(function(){if(window.__mg4h264)return;window.__mg4h264=1;"
            + "var bad=/vp0?9|vp8|av01|av1/i;"
            + "[window.MediaSource,window.WebKitMediaSource].forEach(function(m){if(m&&m.isTypeSupported){"
            + "var o=m.isTypeSupported.bind(m);m.isTypeSupported=function(t){return bad.test(t)?false:o(t);};}});"
            + "var c=HTMLMediaElement.prototype.canPlayType;"
            + "HTMLMediaElement.prototype.canPlayType=function(t){return bad.test(t)?'':c.call(this,t);};})()";

    private static final int WHITE = 0xFFFFFFFF, SUB = 0xB3FFFFFF, BG = 0xFF0E0E12, BAR = 0xFF17171D;

    private final Handler main = new Handler(Looper.getMainLooper());
    private FrameLayout root, webBox;
    private WebView web;
    private View blocker;
    private View fullView;
    private WebChromeClient.CustomViewCallback fullCb;
    private boolean blocked, resumeOnPark;
    private LinearLayout bar;
    private View exitFullBtn;
    private boolean full;
    private Prefs prefs;
    private boolean siteMode, installing;
    private TextView offerStatus;
    private View offerInstall, offerSite;

    private static final int IMMERSIVE = View.SYSTEM_UI_FLAG_FULLSCREEN
            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE;

    private final Runnable fadeExit = () -> {
        if (exitFullBtn != null) exitFullBtn.animate().alpha(0f).setDuration(400).withEndAction(() -> {
            if (exitFullBtn != null && exitFullBtn.getAlpha() == 0f) exitFullBtn.setVisibility(View.GONE);
        }).start();
    };

    private final Runnable guard = new Runnable() {
        @Override public void run() {
            applyPark(VehicleClient.parked());
            main.postDelayed(this, 500);
        }
    };

    private int dp(float v) { return Ui.dp(this, v); }

    private static String tr(String it, String en) { return L.it() ? it : en; }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = new Prefs(this);
        full = prefs.youtubeFull();
        hideSystemBars();
        getWindow().getDecorView().setOnSystemUiVisibilityChangeListener(vis -> {
            // se l'auto rimostra le sue barre (popup, trascinamento dal bordo) si rinascondono
            if ((vis & View.SYSTEM_UI_FLAG_FULLSCREEN) == 0) main.postDelayed(this::hideSystemBars, 2500);
        });
        root = new FrameLayout(this);
        root.setOnApplyWindowInsetsListener((v, in) -> in.consumeSystemWindowInsets());   // contenuto su tutti i 1920×720
        boolean site = (state != null && state.getBoolean("sito")) || getIntent().getBooleanExtra("sito", false);
        if (!site) {
            String st = SmartTube.installed(this);
            if (st != null && SmartTube.open(this, st)) {
                finish();
                return;
            }
            buildOffer();
            setContentView(root);
            return;
        }
        buildWeb(state);
    }

    /** Il sito mobile di YouTube nella WebView (su questa unità: audio sì, immagine no). */
    private void buildWeb(Bundle state) {
        siteMode = true;
        root.setBackgroundColor(BG);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        root.addView(col, new FrameLayout.LayoutParams(-1, -1));

        // ---- barra: chiudi, indietro, titolo, inizio, ricarica
        bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(BAR);
        bar.setPadding(dp(16), 0, dp(16), 0);
        bar.addView(barButton(R.drawable.ic_close, tr("Chiudi", "Close"), v -> finish()));
        bar.addView(barButton(R.drawable.ic_chev_left, tr("Indietro", "Back"), v -> { if (web != null && web.canGoBack()) web.goBack(); }));
        TextView title = new TextView(this);
        title.setText("YouTube");
        title.setTextColor(WHITE);
        title.setTextSize(26);
        title.setPadding(dp(20), 0, 0, 0);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(0, -2, 1f);
        bar.addView(title, tl);
        bar.addView(barButton(R.drawable.ic_home, tr("Pagina iniziale di YouTube", "YouTube start page"), v -> { if (web != null) web.loadUrl(HOME_URL); }));
        bar.addView(barButton(R.drawable.ic_refresh, tr("Ricarica", "Reload"), v -> { if (web != null) web.reload(); }));
        bar.addView(barButton(R.drawable.ic_fullscreen, tr("Schermo intero", "Full screen"), v -> setFull(true)));
        col.addView(bar, new LinearLayout.LayoutParams(-1, dp(84)));

        webBox = new FrameLayout(this);
        col.addView(webBox, new LinearLayout.LayoutParams(-1, 0, 1f));
        try {
            web = new WebView(this);
        } catch (Throwable e) {   // WebView assente o disattivata sull'auto
            Diag.error("youtube", "WebView non disponibile: " + e);
            TextView err = new TextView(this);
            err.setText(tr("Il componente WebView di Android non è disponibile su questa unità.", "Android WebView is not available on this unit."));
            err.setTextColor(SUB);
            err.setTextSize(22);
            err.setGravity(Gravity.CENTER);
            webBox.addView(err, new FrameLayout.LayoutParams(-1, -1));
            setContentView(root);
            return;
        }
        try {
            android.content.pm.PackageInfo wv = WebView.getCurrentWebViewPackage();
            Diag.put("youtube.webview", wv == null ? "?" : wv.packageName + " " + wv.versionName);
        } catch (Throwable ignored) {
        }
        WebSettings ws = web.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setDatabaseEnabled(true);
        ws.setMediaPlaybackRequiresUserGesture(true);   // niente partenze da sole
        ws.setLoadWithOverviewMode(true);
        ws.setUseWideViewPort(true);
        ws.setSupportMultipleWindows(false);
        ws.setTextZoom(125);   // schermo dell'auto: testi un po' più grandi
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        // tema scuro di YouTube (preferenza del sito «f6=400»), solo se l'utente non ha già le sue preferenze
        try {
            String ck = CookieManager.getInstance().getCookie("https://m.youtube.com");
            if (ck == null || !ck.contains("PREF=")) {
                CookieManager.getInstance().setCookie("https://m.youtube.com",
                        "PREF=f6=400&hl=" + (L.it() ? "it" : "en") + "; domain=.youtube.com; path=/; max-age=31536000");
            }
        } catch (Throwable ignored) {
        }
        web.setBackgroundColor(BG);
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest req) {
                Uri u = req.getUrl();
                String scheme = u.getScheme() == null ? "" : u.getScheme();
                // link che proverebbero ad aprire l'app di YouTube o altro (intent:, vnd.youtube:): si restano qui
                return !(scheme.equals("https") || scheme.equals("http"));
            }

            @Override public void onPageStarted(WebView v, String url, Bitmap fav) {
                Diag.put("youtube.pagina", url);
                v.evaluateJavascript(H264_ONLY, null);
            }

            @Override public void onPageCommitVisible(WebView v, String url) {
                v.evaluateJavascript(H264_ONLY, null);
            }

            @Override public void onPageFinished(WebView v, String url) {
                v.evaluateJavascript(H264_ONLY, null);
                if (blocked) pauseAll(false);   // pagina nuova mentre si guida: niente video
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override public void onProgressChanged(WebView v, int p) {   // il prima possibile, prima del lettore
                if (p < 100) v.evaluateJavascript(H264_ONLY, null);
            }

            @Override public void onShowCustomView(View view, CustomViewCallback cb) {   // video a schermo intero
                if (fullView != null) { cb.onCustomViewHidden(); return; }
                fullView = view;
                fullCb = cb;
                root.addView(view, new FrameLayout.LayoutParams(-1, -1));
                if (exitFullBtn != null) exitFullBtn.setVisibility(View.GONE);   // il video ha già i suoi comandi
                if (blocker != null) blocker.bringToFront();
                hideSystemBars();
                Diag.put("youtube.schermoIntero", "video");
            }

            @Override public void onHideCustomView() {
                exitFull();
            }
        });
        webBox.addView(web, new FrameLayout.LayoutParams(-1, -1));

        exitFullBtn = buildExitFull();
        root.addView(exitFullBtn, new FrameLayout.LayoutParams(dp(64), dp(64), Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        applyFull(false);

        blocker = buildBlocker();
        blocker.setVisibility(View.GONE);
        root.addView(blocker, new FrameLayout.LayoutParams(-1, -1));

        setContentView(root);
        if (state != null) web.restoreState(state);
        else web.loadUrl(HOME_URL);
        Diag.put("youtube.aperto", "sì");
    }

    /** SmartTube non c'è: spiegazione, pulsante per installarlo e, in piccolo, il sito. */
    private void buildOffer() {
        LinearLayout b = new LinearLayout(this);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(120), 0, dp(120), 0);
        ImageView iv = new ImageView(this);
        iv.setImageResource(R.drawable.ic_play);
        iv.setColorFilter(SUB);
        b.addView(iv, new LinearLayout.LayoutParams(dp(64), dp(64)));
        TextView t1 = new TextView(this);
        t1.setText(tr("Per vedere YouTube serve SmartTube", "Watching YouTube needs SmartTube"));
        t1.setTextColor(WHITE);
        t1.setTextSize(30);
        t1.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams l1 = new LinearLayout.LayoutParams(-2, -2);
        l1.topMargin = dp(16);
        b.addView(t1, l1);
        TextView t2 = new TextView(this);
        t2.setText(tr("Su questa unità il sito di YouTube si sente ma non si vede. SmartTube è un lettore di YouTube "
                        + "a codice aperto per schermi grandi: video a schermo intero e accesso all'account con un codice "
                        + "dal telefono, senza scrivere la password. Si scarica da F-Droid (circa 50 MB) e durante la guida resta bloccato.",
                "On this unit the YouTube website plays sound but no picture. SmartTube is an open-source YouTube player "
                        + "for large screens: full-screen video and sign-in with a code from your phone, no password typing. "
                        + "It is downloaded from F-Droid (about 50 MB) and stays blocked while driving."));
        t2.setTextColor(SUB);
        t2.setTextSize(21);
        t2.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams l2 = new LinearLayout.LayoutParams(-2, -2);
        l2.topMargin = dp(12);
        b.addView(t2, l2);
        offerInstall = pill(tr("Installa SmartTube", "Install SmartTube"), 0xFFE53935, v -> startInstall());
        LinearLayout.LayoutParams l3 = new LinearLayout.LayoutParams(-2, dp(64));
        l3.topMargin = dp(28);
        b.addView(offerInstall, l3);
        offerStatus = new TextView(this);
        offerStatus.setTextColor(WHITE);
        offerStatus.setTextSize(22);
        offerStatus.setGravity(Gravity.CENTER);
        offerStatus.setVisibility(View.GONE);
        LinearLayout.LayoutParams l4 = new LinearLayout.LayoutParams(-2, -2);
        l4.topMargin = dp(28);
        b.addView(offerStatus, l4);
        offerSite = pill(tr("Apri il sito di YouTube (solo audio)", "Open the YouTube website (sound only)"), 0x24FFFFFF, v -> {
            if (installing) return;
            root.removeAllViews();
            buildWeb(null);
            startWeb();
        });
        LinearLayout.LayoutParams l5 = new LinearLayout.LayoutParams(-2, dp(52));
        l5.topMargin = dp(16);
        b.addView(offerSite, l5);
        root.addView(b, new FrameLayout.LayoutParams(-1, -1));
        View x = barButton(R.drawable.ic_close, tr("Chiudi", "Close"), v -> finish());
        FrameLayout.LayoutParams lx = new FrameLayout.LayoutParams(dp(64), dp(64), Gravity.TOP | Gravity.START);
        lx.setMargins(dp(16), dp(10), 0, 0);
        root.addView(x, lx);
        Diag.put("youtube.aperto", "proposta di installare SmartTube");
    }

    private TextView pill(String text, int color, View.OnClickListener l) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(WHITE);
        t.setTextSize(22);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(40), 0, dp(40), 0);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(32));
        t.setBackground(bg);
        t.setClickable(true);
        t.setOnClickListener(l);
        return t;
    }

    private void startInstall() {
        if (installing) return;
        installing = true;
        offerInstall.setVisibility(View.GONE);
        offerSite.setVisibility(View.GONE);
        offerStatus.setVisibility(View.VISIBLE);
        offerStatus.setText(tr("Scaricamento…", "Downloading…"));
        SmartTube.install(this, new AppInstall.Listener() {
            @Override public void progress(long done, long total) {
                String mb = String.format(java.util.Locale.ROOT, "%.0f", done / 1048576f);
                offerStatus.setText(total > 0
                        ? tr("Scaricamento… ", "Downloading… ") + (done * 100 / total) + "% (" + mb + " MB)"
                        : tr("Scaricamento… ", "Downloading… ") + mb + " MB");
            }

            @Override public void installing() {
                offerStatus.setText(tr("Installazione…", "Installing…"));
            }

            @Override public void done(boolean ok, String why) {
                installing = false;
                String st = ok ? SmartTube.installed(YouTubeActivity.this) : null;
                if (st != null) {
                    if (isFinishing() || isDestroyed()) return;   // schermata già chiusa: si aprirà al prossimo tocco
                    if (SmartTube.open(YouTubeActivity.this, st)) finish();
                    return;
                }
                offerStatus.setText(tr("Non è stato possibile installare SmartTube: ", "SmartTube could not be installed: ")
                        + (why == null ? "?" : why));
                offerInstall.setVisibility(View.VISIBLE);
                offerSite.setVisibility(View.VISIBLE);
            }
        });
    }

    private View barButton(int icon, String desc, View.OnClickListener l) {
        FrameLayout f = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x1FFFFFFF);
        bg.setCornerRadius(dp(18));
        f.setBackground(bg);
        f.setClickable(true);
        f.setContentDescription(desc);
        f.setOnClickListener(l);
        ImageView iv = new ImageView(this);
        iv.setImageResource(icon);
        iv.setColorFilter(WHITE);
        f.addView(iv, new FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(64), dp(64));
        lp.setMargins(0, 0, dp(12), 0);
        f.setLayoutParams(lp);
        return f;
    }

    private void hideSystemBars() {
        View d = getWindow().getDecorView();
        if (d.getSystemUiVisibility() != IMMERSIVE) d.setSystemUiVisibility(IMMERSIVE);
    }

    /** Pulsante per uscire dallo schermo intero: tondo, semitrasparente, in alto al centro. */
    private View buildExitFull() {
        FrameLayout f = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(0x99000000);
        bg.setStroke(dp(1), 0x40FFFFFF);
        f.setBackground(bg);
        f.setClickable(true);
        f.setContentDescription(tr("Esci dallo schermo intero", "Exit full screen"));
        f.setOnClickListener(v -> setFull(false));
        ImageView iv = new ImageView(this);
        iv.setImageResource(R.drawable.ic_fullscreen_exit);
        iv.setColorFilter(WHITE);
        f.addView(iv, new FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER));
        ((View) f).setTranslationY(dp(12));
        return f;
    }

    private void setFull(boolean on) {
        if (full == on) return;
        full = on;
        prefs.setYoutubeFull(on);
        applyFull(true);
        Diag.put("youtube.schermoIntero", on ? "sì" : "no");
    }

    private void applyFull(boolean showExitHint) {
        bar.setVisibility(full ? View.GONE : View.VISIBLE);
        main.removeCallbacks(fadeExit);
        if (exitFullBtn == null) return;
        exitFullBtn.animate().cancel();
        if (full && fullView == null && showExitHint) {
            showExitBtn();
        } else {
            exitFullBtn.setAlpha(0f);
            exitFullBtn.setVisibility(View.GONE);
        }
        hideSystemBars();
    }

    /** A schermo intero: un tocco qualsiasi fa ricomparire per 4 s il pulsante per uscire. */
    private void showExitBtn() {
        if (!full || fullView != null || exitFullBtn == null || blocked) return;
        exitFullBtn.animate().cancel();
        exitFullBtn.setVisibility(View.VISIBLE);
        exitFullBtn.bringToFront();
        if (blocker != null && blocker.getVisibility() == View.VISIBLE) blocker.bringToFront();
        exitFullBtn.animate().alpha(1f).setDuration(150).start();
        main.removeCallbacks(fadeExit);
        main.postDelayed(fadeExit, 4000);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) showExitBtn();
        return super.dispatchTouchEvent(e);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemBars();
    }

    /** Copertura in marcia: prende tutti i tocchi e nasconde il video. */
    private View buildBlocker() {
        LinearLayout b = new LinearLayout(this);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setGravity(Gravity.CENTER);
        b.setBackgroundColor(0xF20E0E12);
        b.setClickable(true);
        b.setFocusable(true);
        ImageView iv = new ImageView(this);
        iv.setImageResource(R.drawable.ic_play);
        iv.setColorFilter(SUB);
        b.addView(iv, new LinearLayout.LayoutParams(dp(72), dp(72)));
        TextView t1 = new TextView(this);
        t1.setText(tr("YouTube in pausa durante la guida", "YouTube is paused while driving"));
        t1.setTextColor(WHITE);
        t1.setTextSize(30);
        t1.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams l1 = new LinearLayout.LayoutParams(-2, -2);
        l1.topMargin = dp(20);
        b.addView(t1, l1);
        TextView t2 = new TextView(this);
        t2.setText(tr("Riparte da solo quando l'auto è in P.", "It resumes on its own when the car is in P."));
        t2.setTextColor(SUB);
        t2.setTextSize(22);
        t2.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams l2 = new LinearLayout.LayoutParams(-2, -2);
        l2.topMargin = dp(8);
        b.addView(t2, l2);
        TextView close = new TextView(this);
        close.setText(tr("Chiudi YouTube", "Close YouTube"));
        close.setTextColor(WHITE);
        close.setTextSize(22);
        close.setGravity(Gravity.CENTER);
        close.setPadding(dp(36), 0, dp(36), 0);
        GradientDrawable cb = new GradientDrawable();
        cb.setColor(0x2EFFFFFF);
        cb.setCornerRadius(dp(30));
        close.setBackground(cb);
        close.setClickable(true);
        close.setOnClickListener(v -> finish());
        LinearLayout.LayoutParams l3 = new LinearLayout.LayoutParams(-2, dp(60));
        l3.topMargin = dp(32);
        b.addView(close, l3);
        return b;
    }

    private void applyPark(boolean parked) {
        if (web == null) return;
        if (!parked && !blocked) {
            blocked = true;
            pauseAll(true);
            blocker.setVisibility(View.VISIBLE);
            blocker.bringToFront();
            Diag.put("youtube.guida", "in pausa (auto non in P)");
        } else if (parked && blocked) {
            blocked = false;
            blocker.setVisibility(View.GONE);
            if (resumeOnPark) {
                resumeOnPark = false;
                web.evaluateJavascript("(function(){var v=document.querySelector('video');if(v){v.play();}})()", null);
            }
            Diag.put("youtube.guida", "auto in P: video disponibile");
        } else if (blocked) {
            pauseAll(false);   // qualunque cosa riparta (pubblicità, video successivo) si ferma di nuovo
        }
    }

    /** Mette in pausa tutti i video; remember: ricorda se qualcuno stava suonando, per farlo ripartire in P. */
    private void pauseAll(boolean remember) {
        if (web == null) return;
        web.evaluateJavascript("(function(){var p=false;document.querySelectorAll('video,audio').forEach(function(v){"
                + "if(!v.paused){p=true;v.pause();}});return p;})()", res -> {
            if (remember && "true".equals(res)) resumeOnPark = true;
        });
    }

    private void exitFull() {
        if (fullView == null) return;
        root.removeView(fullView);
        fullView = null;
        if (fullCb != null) fullCb.onCustomViewHidden();
        fullCb = null;
        hideSystemBars();
        Diag.put("youtube.schermoIntero", full ? "sì" : "no");
    }

    @Override
    public void onBackPressed() {
        if (!siteMode) { super.onBackPressed(); return; }
        if (fullView != null) { exitFull(); return; }
        if (full && (web == null || !web.canGoBack())) { setFull(false); return; }   // indietro: prima si rimostra la barra
        if (web != null && web.canGoBack()) { web.goBack(); return; }
        super.onBackPressed();
    }

    @Override
    protected void onResume() {
        super.onResume();
        hideSystemBars();
        if (!siteMode && !installing) {   // tornati qui con SmartTube nel frattempo installato: si apre quello
            String st = SmartTube.installed(this);
            if (st != null && SmartTube.open(this, st)) {
                finish();
                return;
            }
        }
        startWeb();
    }

    private void startWeb() {
        if (web != null) {
            web.onResume();
            web.resumeTimers();
            applyPark(VehicleClient.parked());
            main.removeCallbacks(guard);
            main.postDelayed(guard, 500);
        }
    }

    @Override
    protected void onPause() {
        main.removeCallbacks(guard);
        main.removeCallbacks(fadeExit);
        if (web != null) {
            pauseAll(false);   // niente audio in sottofondo fuori da questa schermata
            resumeOnPark = false;
            web.onPause();
        }
        CookieManager.getInstance().flush();   // l'accesso a YouTube resta salvato
        super.onPause();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean("sito", siteMode);
        if (web != null) web.saveState(out);
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacks(guard);
        main.removeCallbacks(fadeExit);
        if (web != null) {
            ViewGroup p = (ViewGroup) web.getParent();
            if (p != null) p.removeView(web);
            web.destroy();
            web = null;
        }
        super.onDestroy();
    }
}

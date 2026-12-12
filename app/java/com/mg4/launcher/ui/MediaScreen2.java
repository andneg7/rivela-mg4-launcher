package com.mg4.launcher.ui;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.SystemClock;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.util.LruCache;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.VelocityTracker;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;

import com.mg4.launcher.L;
import com.mg4.launcher.R;
import com.mg4.launcher.svc.MediaClient;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Versione privata: schermata Musica della home "Nuova".
 *
 * In alto le sorgenti a schede grandi (Radio | USB | Bluetooth | Online, piu' CarPlay/Android Auto se ci sono) e a
 * destra i comandi della sorgente. Sotto due schede di vetro:
 * - Radio: griglia dei preferiti (3x6, scorre se sono di piu') e stazione in onda con logo, testo RDS/DLS e comandi;
 *   "Tutte le stazioni" apre l'elenco A–Z a due colonne con l'indice delle lettere a destra.
 * - USB: carosello degli album (copertine dal MediaStore) oppure le cartelle / tutti i brani (UsbPanel), e il brano in
 *   riproduzione con avanzamento, casuale, ripeti.
 * - Bluetooth / Online: riquadro del brano e comandi; Online senza brano mostra "Apri Amazon Music / Spotify".
 * - CarPlay / Android Auto: riquadro semplice con "Apri".
 * Le viste si ricostruiscono solo quando cambia la loro "firma" (onMedia arriva spesso: la centralina e' lenta).
 */
final class MediaScreen2 extends FrameLayout {
    private static final int WHITE = 0xFFFFFFFF, SUB = 0xD9FFFFFF, DIM = 0x99FFFFFF;
    private static final int SEG = 0x29FFFFFF, TILE = 0x1FFFFFFF, TILE_ON = 0x57FFFFFF, CHIP = 0x2EFFFFFF;
    private static final int BLUE = 0xFF1F6BFF, PLAY_ICON = 0xFF4A2F86, STAR = 0xFFFFD34D;
    private static final int[] PALETTE = {0xFFE8443A, 0xFF2C7BE5, 0xFF1BA672, 0xFFF2A93B, 0xFF7A4FD6, 0xFFE0559B, 0xFF14A3B8, 0xFFB08968};
    private static final int M_NONE = 0, M_RADIO = 1, M_USB = 2, M_BT = 3, M_ONLINE = 4, M_PROJ = 5, M_WEB = 6;
    private static final int USB_ALBUMS = 0, USB_FOLDERS = 1, USB_TRACKS = 2;

    private final Theme t;
    private final NewHomeView home;
    private final MediaClient media;
    private final LinearLayout main, srcSeg, topLeft, topRight;
    /** chat D 01/12: tasto «Audio ›» nello spazio libero della riga in alto (apre Impostazioni › Audio) */
    private final View audioBtn;
    private final HorizontalScrollView srcScroll;
    /** mostra o nasconde «Audio ›» fuori dal passo di layout (tolto in onDetachedFromWindow) */
    private final Runnable audioFit = this::fitAudioButton;
    private final FrameLayout body;
    private MediaClient.State lastM;
    private String srcSig = "", topSig = "";
    private int mode = -1;

    // radio
    private LinearLayout radioBody;
    private Grid4 favGrid;
    private TuneBar tuner;
    private TextView favEmpty;
    private ScrollView favScroll;
    private FrameLayout nowLogo;
    private ImageView nowLogoIv;
    private TextView nowLogoTx, nowName, nowBand, nowRt, nowHint;
    private ImageView radioPlay;
    private String favSig = "", nowLogoKey = "";
    private final Prefs prefs;
    // elenco A–Z
    private LinearLayout listCard;
    private LinearLayout listBand;
    private ListView stList;
    private TextView stEmpty;
    private AlphaIndex alpha;
    private final List<Entry> entries = new ArrayList<>();
    private final StAdapter stAdapter = new StAdapter();
    private String listSig = "";
    private int listBandShown = -1;
    // USB
    private LinearLayout usbBody;
    private FrameLayout usbLeft;
    private Carousel carousel;
    private TextView usbMsg;
    private UsbPanel usbPanel;
    private Now usbNow;
    private int usbView = USB_ALBUMS;
    private List<MediaClient.Track> library;
    /** cartelle della chiavetta (una copertina per cartella, 27/11) */
    private final List<Album> albums = new ArrayList<>();
    /** cartella aperta nel carosello (-1 = si vedono le cartelle) e le sue canzoni, una copertina ciascuna */
    private int openFolder = -1;
    private String openKey = "";
    private final List<Album> songs = new ArrayList<>();
    /** tasto «‹ Cartelle · nome» in alto a sinistra, dentro una cartella */
    private TextView folderBack;
    private boolean libLoading;
    private long libAt;
    // 1.0.1.126: radio online
    private WebRadioView webBody;
    // Bluetooth / Online
    private LinearLayout extBody;
    private FrameLayout extCover;
    private TextView extCoverTx;
    /** copertina vera (Bluetooth / Online) sopra la tessera colorata, se il telefono o l'app la mandano */
    private ImageView extArt;
    private Now extNow;
    private String extCoverKey = "";
    // vuoto (Online senza brano, CarPlay/AA, nessuna sorgente)
    private LinearLayout emptyBody;
    private ImageView emptyIcon;
    private TextView emptyTitle, emptyText, emptyBtn;
    private Runnable emptyAction;
    // dispositivo Bluetooth collegato (letto fuori dal thread principale)
    private static volatile String btName = "";
    private static volatile long btAt;
    private TextView btChipTx;
    private Intent btSettings;
    private boolean btSettingsChecked;

    /** Copertine degli album (condivise tra un'apertura e l'altra della schermata). */
    /** copertine già ridotte (max 300 px), al massimo ~10 MB in memoria */
    private static final LruCache<String, Bitmap> ART = new LruCache<String, Bitmap>(10 << 20) {
        @Override
        protected int sizeOf(String k, Bitmap b) {
            return Math.max(1, b.getByteCount());
        }
    };
    private static final Set<String> NO_ART = Collections.synchronizedSet(new HashSet<>());
    private static ExecutorService artExec;

    MediaScreen2(Context c, Theme t, NewHomeView home, MediaClient media) {
        super(c);
        this.t = t;
        this.home = home;
        this.media = media;
        this.prefs = new Prefs(c);

        main = Ui.column(c);
        addView(main, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout top = Ui.row(c);
        top.setGravity(Gravity.CENTER_VERTICAL);
        HorizontalScrollView hs = new HorizontalScrollView(c);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setOverScrollMode(OVER_SCROLL_NEVER);
        srcSeg = seg(c);
        // chat D 01/12 (l'utente: «spazio libero sotto al ricircolo»): dopo le sorgenti, «Audio ›» al centro dello spazio
        // che resta fino ai tasti di destra (due spazi uguali ai lati); se non ci sta con 16 px per lato si nasconde
        LinearLayout srcRow = Ui.row(c);
        srcRow.setGravity(Gravity.CENTER_VERTICAL);
        srcRow.addView(srcSeg, new LinearLayout.LayoutParams(-2, dp(84)));
        srcRow.addView(new View(c), Ui.lpWeight(0, 1, 1));
        audioBtn = audioPill(c);
        srcRow.addView(audioBtn, new LinearLayout.LayoutParams(-2, dp(84)));
        srcRow.addView(new View(c), Ui.lpWeight(0, 1, 1));
        hs.setFillViewport(true);
        hs.addView(srcRow, new FrameLayout.LayoutParams(-2, dp(84), Gravity.CENTER_VERTICAL));
        srcScroll = hs;
        hs.addOnLayoutChangeListener((v, l, tp, r, b, ol, ot, or, ob) -> {
            removeCallbacks(audioFit);
            post(audioFit);
        });
        // FM/DAB a sinistra, dal lato del guidatore (prima delle sorgenti)
        topLeft = Ui.row(c);
        topLeft.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(topLeft, Ui.margins(new LinearLayout.LayoutParams(-2, dp(84)), 0, 0, dp(12), 0));
        top.addView(hs, Ui.lpWeight(0, dp(84), 1));
        topRight = Ui.row(c);
        topRight.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        top.addView(topRight, Ui.margins(new LinearLayout.LayoutParams(-2, dp(84)), dp(12), 0, 0, 0));
        main.addView(top, new LinearLayout.LayoutParams(-1, dp(84)));

        body = new FrameLayout(c);
        main.addView(body, Ui.margins(Ui.lpWeight(-1, 0, 1), 0, dp(8), 0, 0));
    }

    private int dp(float v) {
        return Ui.dp(getContext(), v);
    }

    private static String tr(String it, String en) {
        return L.it() ? it : en;
    }

    /** setText solo se il testo cambia (evita misure inutili a ogni aggiornamento). */
    private static void setT(TextView tv, CharSequence s) {
        if (s == null) s = "";
        if (!TextUtils.equals(tv.getText(), s)) tv.setText(s);
    }

    // =========================================================================================
    // API per NewHomeView
    // =========================================================================================

    /** Chiude l'elenco A–Z se aperto. */
    void closePopup() {
        showList(false);
    }

    /** Tasto Indietro: chiude l'elenco A–Z o torna agli album; false se non c'era niente da chiudere. */
    boolean back() {
        if (listCard != null && listCard.getVisibility() == VISIBLE) { showList(false); return true; }
        if (mode == M_WEB && webBody != null && webBody.back()) { topSig = ""; if (lastM != null) showTop(lastM); return true; }
        if (mode == M_USB && usbView == USB_ALBUMS && openFolder >= 0) { closeFolder(); return true; }   // cartella aperta
        if (mode == M_USB && usbView != USB_ALBUMS) {
            // Cartelle: prima si risale una cartella alla volta (o si chiude l'artista/album aperto), poi gli Album
            if (usbPanel != null && usbPanel.getVisibility() == VISIBLE && usbPanel.back()) return true;
            setUsbView(USB_ALBUMS);
            return true;
        }
        return false;
    }

    void onMedia(MediaClient.State m) {
        if (m == null) return;
        lastM = m;
        showSources(m);
        int md = modeOf(m.source);
        if (md != mode) {
            mode = md;
            topSig = "";
            if (md != M_RADIO) showList(false);
            showBody(md);
        }
        switch (md) {
            case M_RADIO: updateRadio(m); break;
            case M_USB: updateUsb(m); break;
            case M_BT: updateExt(m); break;
            case M_WEB: break;   // la scheda si aggiorna da sola (ascolta WebRadio)
            case M_ONLINE:
                if (m.title == null || m.title.trim().isEmpty()) { showBody(-M_ONLINE); updateEmpty(m); }
                else { showBody(M_ONLINE); updateExt(m); }
                break;
            case M_PROJ:
                // chat D 30/11: con un brano vero (es. Spotify da Android Auto) la stessa scheda di Bluetooth/Online
                if (projTrack(m)) { showBody(M_PROJ); updateExt(m); }
                else { showBody(-M_PROJ); updateEmpty(m); }
                break;
            default: updateEmpty(m); break;
        }
        showTop(m);
    }

    private static int modeOf(int src) {
        switch (src) {
            case MediaClient.SRC_RADIO: return M_RADIO;
            case MediaClient.SRC_USB: return M_USB;
            case MediaClient.SRC_BT: return M_BT;
            case MediaClient.SRC_ONLINE: return M_ONLINE;
            case MediaClient.SRC_CARPLAY:
            case MediaClient.SRC_AAUTO: return M_PROJ;
            case MediaClient.SRC_WEB: return M_WEB;
            default: return M_NONE;
        }
    }

    /** CarPlay / Android Auto: true se c'e' un brano vero (non solo il nome messo da MediaClient quando manca). */
    private static boolean projTrack(MediaClient.State m) {
        String tt = m.title == null ? "" : m.title.trim();
        return !tt.isEmpty() && !tt.equals("CarPlay") && !tt.equals("Android Auto");
    }

    private String projName(MediaClient.State m) {
        return m.source == MediaClient.SRC_CARPLAY ? "CarPlay" : "Android Auto";
    }

    /** Mostra la scheda della sorgente (negativo = scheda "vuota" per quella sorgente). */
    private void showBody(int md) {
        View want;
        if (md == M_RADIO) want = radioBody();
        else if (md == M_USB) want = usbBody();
        else if (md == M_BT || md == M_ONLINE || md == M_PROJ) want = extBody();
        else if (md == M_WEB) want = webBody();
        else want = emptyBody();
        for (int i = 0; i < body.getChildCount(); i++) {
            View v = body.getChildAt(i);
            if (v != want && v.getVisibility() != GONE) v.setVisibility(GONE);
        }
        if (want.getVisibility() != VISIBLE) want.setVisibility(VISIBLE);
    }

    // =========================================================================================
    // Pezzi comuni
    // =========================================================================================

    /** Contenitore dei pulsanti a segmenti (pillola di vetro). */
    private LinearLayout seg(Context c) {
        LinearLayout l = Ui.row(c);
        l.setPadding(dp(6), dp(6), dp(6), dp(6));
        l.setBackground(NewHomeView.chipBg(SEG, dp(30)));
        return l;
    }

    private View segTab(Context c, LinearLayout seg, int icon, String label, boolean on, View.OnClickListener l) {
        LinearLayout b = Ui.row(c);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(28), 0, dp(28), 0);
        b.setBackground(on ? Ui.round(BLUE, dp(24)) : Ui.pressable(c, 0, 24, t));
        b.setClickable(true);
        b.setOnClickListener(l);
        if (icon != 0) {
            b.addView(Ui.icon(c, icon, WHITE, 36), new LinearLayout.LayoutParams(dp(36), dp(36)));
        }
        b.addView(Ui.text(c, label, 25, WHITE, Ui.MEDIUM), Ui.margins(new LinearLayout.LayoutParams(-2, -2), icon != 0 ? dp(12) : 0, 0, 0, 0));
        seg.addView(b, Ui.margins(new LinearLayout.LayoutParams(-2, dp(72)), seg.getChildCount() == 0 ? 0 : dp(6), 0, 0, 0));
        return b;
    }

    /** Pulsante "… ›" in alto a destra. */
    private TextView pill(Context c, String label, int bg, View.OnClickListener l) {
        TextView tv = Ui.oneLine(Ui.text(c, label, 25, WHITE, Ui.MEDIUM));
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(30), 0, dp(30), 0);
        tv.setBackground(NewHomeView.pressChip(c, bg, 30, t));
        tv.setClickable(true);
        tv.setOnClickListener(l);
        return tv;
    }

    /** «Audio ›»: stessa pillola di «Tutti i brani ›», con l'icona della sezione Audio delle Impostazioni. */
    private View audioPill(Context c) {
        LinearLayout b = Ui.row(c);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(28), 0, dp(30), 0);
        b.setBackground(NewHomeView.pressChip(c, SEG, 30, t));
        b.setClickable(true);
        b.setContentDescription(tr("Impostazioni audio", "Audio settings"));
        b.setOnClickListener(v -> openAudioSettings());
        b.addView(Ui.icon(c, R.drawable.ic_set_audio, WHITE, 36), new LinearLayout.LayoutParams(dp(36), dp(36)));
        b.addView(Ui.oneLine(Ui.text(c, "Audio \u203a", 25, WHITE, Ui.MEDIUM)),
                Ui.margins(new LinearLayout.LayoutParams(-2, -2), dp(12), 0, 0, 0));
        return b;
    }

    /** «Audio ›» si vede solo se tra le sorgenti e i tasti di destra restano almeno 16 px per lato. */
    private void fitAudioButton() {
        if (srcScroll.getWidth() == 0) return;
        audioBtn.measure(MeasureSpec.UNSPECIFIED, MeasureSpec.UNSPECIFIED);
        boolean fit = srcScroll.getWidth() - srcSeg.getWidth() - audioBtn.getMeasuredWidth() >= dp(32);
        int vis = fit ? VISIBLE : GONE;
        if (audioBtn.getVisibility() != vis) audioBtn.setVisibility(vis);
    }

    /** Apre le Impostazioni sulla sezione Audio (come la tendina rapida apre ABRP). */
    private void openAudioSettings() {
        SettingsView.openAt(SettingsView.SEC_AUDIO);
        if (getContext() instanceof com.mg4.launcher.MainActivity) {
            com.mg4.launcher.MainActivity m = (com.mg4.launcher.MainActivity) getContext();
            m.closeSettings();
            m.openSettings();
        } else {
            com.mg4.launcher.svc.Diag.put("media.audioTasto", "Impostazioni non apribili da qui");
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(audioFit);
        super.onDetachedFromWindow();
    }

    /** Etichetta con icona (dispositivo Bluetooth, app online). */
    private LinearLayout infoChip(Context c, int icon, String label) {
        LinearLayout r = Ui.row(c);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(24), 0, dp(24), 0);
        r.setBackground(NewHomeView.chipBg(SEG, dp(24)));
        r.addView(Ui.icon(c, icon, WHITE, 30), new LinearLayout.LayoutParams(dp(30), dp(30)));
        TextView tv = Ui.oneLine(Ui.text(c, label, 22, WHITE, Ui.MEDIUM));
        tv.setMaxWidth(dp(360));
        r.addView(tv, Ui.margins(new LinearLayout.LayoutParams(-2, -2), dp(10), 0, 0, 0));
        r.setTag(tv);
        return r;
    }

    /** Pulsante tondo: main = bianco (play/pausa). */
    private FrameLayout roundBtn(Context c, int res, int size, boolean main, View.OnClickListener l) {
        FrameLayout f = new FrameLayout(c);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        if (main) g.setColor(WHITE);
        else NewHomeView.setChipColor(g, CHIP);   // segue giorno/notte
        f.setBackground(new RippleDrawable(android.content.res.ColorStateList.valueOf(0x33FFFFFF), g, null));
        f.setClickable(true);
        f.setOnClickListener(l);
        // l'icona cresce col pulsante solo oltre le misure di sempre (76/92): gli altri pulsanti restano uguali
        int s = Math.round((main ? 38 : 30) * Math.max(1f, size / (main ? 92f : 76f)));
        f.addView(Ui.icon(c, res, main ? PLAY_ICON : WHITE, s), new FrameLayout.LayoutParams(dp(s), dp(s), Gravity.CENTER));
        f.setTag(g);
        return f;
    }

    static int colorFor(String s) {
        return PALETTE[(s == null ? 0 : s.hashCode() & 0x7fffffff) % PALETTE.length];
    }

    private static GradientDrawable gradientFor(String s, float radius) {
        int a = (s == null ? 0 : s.hashCode() & 0x7fffffff) % PALETTE.length;
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{PALETTE[a], PALETTE[(a + 2) % PALETTE.length]});
        g.setCornerRadius(radius);
        return g;
    }

    /** Sigla della stazione quando manca il logo (es. "Radio 24 +1" → "R2+", "M2O" → "M2O"). */
    static String initials(String name) {
        if (name == null) return "";
        name = name.trim();
        if (name.isEmpty()) return "";
        if (Character.isDigit(name.charAt(0))) return name.length() > 5 ? name.substring(0, 5) : name;
        String[] w = name.split("\\s+");
        StringBuilder b = new StringBuilder();
        if (w.length == 1) b.append(w[0].length() > 3 ? w[0].substring(0, 3) : w[0]);
        else for (String s : w) if (!s.isEmpty() && b.length() < 3) b.append(s.charAt(0));
        return b.toString().toUpperCase(L.locale());
    }

    /** Logo della stazione (immagine su fondo bianco) o sigla su fondo colorato. */
    private View stationLogo(Context c, MediaClient.Station s, int size, float radius) {
        FrameLayout b = new FrameLayout(c);
        b.setClipToOutline(true);
        String n = s.label();
        if (s.logo != null) {
            b.setBackground(Ui.round(WHITE, dp(radius)));
            ImageView iv = new ImageView(c);
            iv.setImageBitmap(s.logo);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            b.addView(iv, new FrameLayout.LayoutParams(-1, -1));
        } else {
            b.setBackground(Ui.round(colorFor(n), dp(radius)));
            TextView tv = Ui.oneLine(Ui.text(c, initials(n), Math.round(size * 0.3f), WHITE, Typeface.DEFAULT_BOLD));
            tv.setGravity(Gravity.CENTER);
            b.addView(tv, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        }
        return b;
    }

    private static String time(long ms) {
        long s = Math.max(0, ms / 1000);
        return (s / 60) + ":" + String.format(java.util.Locale.ROOT, "%02d", s % 60);
    }

    // =========================================================================================
    // Sorgenti (in alto a sinistra) e comandi in alto a destra
    // =========================================================================================

    private static final int[] SRC_ORDER = {MediaClient.SRC_RADIO, MediaClient.SRC_WEB, MediaClient.SRC_USB, MediaClient.SRC_BT,
            MediaClient.SRC_ONLINE, MediaClient.SRC_CARPLAY, MediaClient.SRC_AAUTO};

    private static int srcIcon(int src) {
        switch (src) {
            case MediaClient.SRC_RADIO: return R.drawable.ic_src_radio;
            case MediaClient.SRC_USB: return R.drawable.ic_src_usb;
            case MediaClient.SRC_BT: return R.drawable.ic_bluetooth;
            case MediaClient.SRC_ONLINE: return R.drawable.ic_src_online;
            case MediaClient.SRC_WEB: return R.drawable.ic_src_web;
            default: return R.drawable.ic_smartphone;
        }
    }

    private void showSources(MediaClient.State m) {
        List<Integer> list = new ArrayList<>();
        for (int s : SRC_ORDER) if (m.sources.contains(s)) list.add(s);
        if (list.isEmpty()) for (int i = 0; i < 5; i++) list.add(SRC_ORDER[i]);
        StringBuilder sig = new StringBuilder();
        for (int s : list) sig.append(s).append(',');
        sig.append('|').append(m.source);
        if (sig.toString().equals(srcSig)) return;
        srcSig = sig.toString();
        srcSeg.removeAllViews();
        Context c = getContext();
        for (final int s : list) {
            String label = s == MediaClient.SRC_ONLINE ? "Online" : NewHomeView.sourceLabel(s);
            segTab(c, srcSeg, srcIcon(s), label, s == m.source, v -> { if (lastM == null || lastM.source != s) media.selectSource(s); });
        }
    }

    private void showTop(MediaClient.State m) {
        boolean hasTrack = m.title != null && !m.title.trim().isEmpty();
        if (mode == M_PROJ) hasTrack = projTrack(m);
        String sig = mode + "|" + m.source + "|" + m.radioBand + "|" + usbView + "|" + onlineName() + "|" + hasTrack
                + "|" + (webBody == null ? -1 : webBody.page()) + "|" + com.mg4.launcher.svc.WebRadio.get(getContext()).country();
        if (sig.equals(topSig)) {
            if (mode == M_BT && btChipTx != null) setT(btChipTx, btDevice(m));
            return;
        }
        topSig = sig;
        topRight.removeAllViews();
        topLeft.removeAllViews();
        topLeft.setVisibility(mode == M_RADIO ? VISIBLE : GONE);
        btChipTx = null;
        Context c = getContext();
        if (mode == M_RADIO) {
            topLeft.addView(bandSeg(c, m.radioBand), new LinearLayout.LayoutParams(-2, dp(84)));
            topRight.addView(pill(c, tr("Tutte le stazioni ›", "All stations ›"), SEG, v -> showList(true)),
                    new LinearLayout.LayoutParams(-2, dp(84)));
        } else if (mode == M_USB) {
            LinearLayout s = seg(c);
            segTab(c, s, 0, "Album", usbView == USB_ALBUMS, v -> setUsbView(USB_ALBUMS));
            segTab(c, s, 0, tr("Cartelle", "Folders"), usbView == USB_FOLDERS, v -> setUsbView(USB_FOLDERS));
            topRight.addView(s, new LinearLayout.LayoutParams(-2, dp(84)));
            topRight.addView(pill(c, tr("Tutti i brani ›", "All tracks ›"), usbView == USB_TRACKS ? BLUE : SEG,
                    v -> setUsbView(usbView == USB_TRACKS ? USB_ALBUMS : USB_TRACKS)),
                    Ui.margins(new LinearLayout.LayoutParams(-2, dp(84)), dp(12), 0, 0, 0));
        } else if (mode == M_BT) {
            LinearLayout chip = infoChip(c, R.drawable.ic_bluetooth, btDevice(m));
            btChipTx = (TextView) chip.getTag();
            topRight.addView(chip, new LinearLayout.LayoutParams(-2, dp(72)));
            // chat D 18/11: «Cambia ›» apre la nostra schermata Bluetooth (prima: Telefono MG)
            topRight.addView(pill(c, tr("Cambia ›", "Change ›"), SEG, v -> openBtDevices()),
                    Ui.margins(new LinearLayout.LayoutParams(-2, dp(84)), dp(12), 0, 0, 0));
        } else if (mode == M_WEB) {
            WebRadioView w = webBody();
            if (w.page() == WebRadioView.PAGE_FIND) {
                com.mg4.launcher.svc.WebRadio wr = com.mg4.launcher.svc.WebRadio.get(c);
                topRight.addView(pill(c, com.mg4.launcher.svc.WebRadio.countryName(wr.country(), L.it()) + "  ›", SEG, v -> pickCountry()),
                        Ui.margins(new LinearLayout.LayoutParams(-2, dp(84)), 0, 0, dp(12), 0));
            }
            LinearLayout s = seg(c);
            segTab(c, s, 0, tr("Preferiti", "Favourites"), w.page() == WebRadioView.PAGE_FAVS, v -> setWebPage(WebRadioView.PAGE_FAVS));
            segTab(c, s, 0, tr("Scopri", "Discover"), w.page() == WebRadioView.PAGE_FIND, v -> setWebPage(WebRadioView.PAGE_FIND));
            topRight.addView(s, new LinearLayout.LayoutParams(-2, dp(84)));
        } else if (mode == M_ONLINE) {
            String name = onlineName();
            topRight.addView(infoChip(c, R.drawable.ic_src_online, name), new LinearLayout.LayoutParams(-2, dp(72)));
            if (hasTrack && media.onlinePackage() != null)
                topRight.addView(pill(c, tr("Apri " + name + " ›", "Open " + name + " ›"), SEG, v -> media.openOnlineApp("schermata musica")),
                        Ui.margins(new LinearLayout.LayoutParams(-2, dp(84)), dp(12), 0, 0, 0));
        } else if (mode == M_PROJ && hasTrack) {
            // con il brano a vista il tasto «Apri» della scheda vuota passa qui in alto, come per Online
            String name = projName(m);
            topRight.addView(infoChip(c, R.drawable.ic_smartphone, name), new LinearLayout.LayoutParams(-2, dp(72)));
            topRight.addView(pill(c, tr("Apri " + name + " ›", "Open " + name + " ›"), SEG, v -> media.openProjection()),
                    Ui.margins(new LinearLayout.LayoutParams(-2, dp(84)), dp(12), 0, 0, 0));
        }
    }

    // =========================================================================================
    // Radio online (1.0.1.126)
    // =========================================================================================

    private WebRadioView webBody() {
        if (webBody != null) return webBody;
        webBody = new WebRadioView(getContext(), t, home, media);
        body.addView(webBody, new FrameLayout.LayoutParams(-1, -1));
        return webBody;
    }

    private void setWebPage(int p) {
        webBody().setPage(p);
        topSig = "";
        if (lastM != null) showTop(lastM);
    }

    private void pickCountry() {
        com.mg4.launcher.svc.WebRadio wr = com.mg4.launcher.svc.WebRadio.get(getContext());
        String[] codes = WebRadioView.countryCodes();
        String[] names = new String[codes.length];
        int sel = -1;
        for (int i = 0; i < codes.length; i++) {
            names[i] = com.mg4.launcher.svc.WebRadio.countryName(codes[i], L.it());
            if (codes[i].equals(wr.country())) sel = i;
        }
        Confirm.pick(home.overlayRoot(), home.theme(), tr("Paese delle radio", "Station country"),
                tr("Per «Più ascoltate» e i generi; la ricerca per nome cerca anche nel resto del mondo",
                        "For \"Most popular\" and genres; search by name also looks worldwide"),
                names, sel, tr("Annulla", "Cancel"), i -> {
                    wr.setCountry(codes[i]);
                    webBody().countryChanged();
                    topSig = "";
                    if (lastM != null) showTop(lastM);
                });
    }

    private LinearLayout bandSeg(Context c, int band) {
        LinearLayout s = seg(c);
        segTab(c, s, 0, "FM", band == MediaClient.BAND_FM, v -> { if (lastM == null || lastM.radioBand != MediaClient.BAND_FM) media.switchBand(MediaClient.BAND_FM); });
        segTab(c, s, 0, "DAB", band == MediaClient.BAND_DAB, v -> { if (lastM == null || lastM.radioBand != MediaClient.BAND_DAB) media.switchBand(MediaClient.BAND_DAB); });
        return s;
    }

    private String onlineName() {
        String p = media.onlinePackage();
        if (MediaClient.ONLINE_AMAZON.equals(p)) return "Amazon Music";
        if (MediaClient.ONLINE_SPOTIFY.equals(p)) return "Spotify";
        return "Online";
    }

    private void startSafe(Intent i) {
        try {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(i);
        } catch (Throwable ignored) {
            // app non installata o non avviabile: il tasto non fa niente
        }
    }

    private BtDevicesView btView;

    /** Schermata Bluetooth del launcher sopra la schermata Musica; «Abbina un nuovo telefono» apre quella MG. */
    private void openBtDevices() {
        if (btView != null) return;
        btView = new BtDevicesView(getContext(), t, home.overlayRoot(), this::closeBtDevices, () -> {
            Intent i = btSettings();
            if (i != null) startSafe(i);
            else Confirm.toast(home.overlayRoot(), t, tr("Abbinamento dell'MG non trovato", "MG pairing screen not found"));
        });
        main.setVisibility(INVISIBLE);
        addView(btView, new FrameLayout.LayoutParams(-1, -1));
    }

    private void closeBtDevices() {
        if (btView == null) return;
        removeView(btView);
        btView = null;
        main.setVisibility(VISIBLE);
    }

    /** App per cambiare telefono: Telefono dell'auto (btcall) o impostazioni Bluetooth di Android, se presenti. */
    private Intent btSettings() {
        if (btSettingsChecked) return btSettings;
        btSettingsChecked = true;
        android.content.pm.PackageManager pm = getContext().getPackageManager();
        Intent a = new Intent().setClassName("com.saicmotor.hmi.btcall", "com.saicmotor.hmi.btcall.BtCallActivity");
        Intent b = new Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS);
        try {
            if (pm.resolveActivity(a, 0) != null) btSettings = a;
            else if (pm.resolveActivity(b, 0) != null) btSettings = b;
        } catch (Throwable ignored) {
            // nessuna schermata Bluetooth: resta null
        }
        return btSettings;
    }

    /** Nome del telefono collegato in Bluetooth (letto ogni 15 s al massimo, su un thread a parte). */
    private String btDevice(MediaClient.State m) {
        long now = SystemClock.uptimeMillis();
        if (now - btAt > 15_000) {
            btAt = now;
            new Thread(() -> {
                String found = "";
                try {
                    android.bluetooth.BluetoothAdapter a = android.bluetooth.BluetoothAdapter.getDefaultAdapter();
                    if (a != null && a.isEnabled()) {
                        for (android.bluetooth.BluetoothDevice d : a.getBondedDevices()) {
                            Object on = d.getClass().getMethod("isConnected").invoke(d);
                            if (Boolean.TRUE.equals(on)) { found = d.getName() == null ? "" : d.getName(); break; }
                        }
                    }
                } catch (Throwable ignored) {
                    // Bluetooth non leggibile: nessun nome
                }
                final String f = found;
                post(() -> {
                    btName = f;
                    if (btChipTx != null && lastM != null) setT(btChipTx, btDevice(lastM));
                });
            }, "mg4-bt-nome").start();
        }
        if (!btName.isEmpty()) return btName;
        if (m.deviceName != null && !m.deviceName.trim().isEmpty()) return m.deviceName.trim();
        return tr("Telefono", "Phone");
    }

    // =========================================================================================
    // Radio
    // =========================================================================================

    private View radioBody() {
        if (radioBody != null) return radioBody;
        Context c = getContext();
        radioBody = Ui.row(c);
        radioBody.setGravity(Gravity.TOP);

        FrameLayout favCard = new FrameLayout(c);
        favCard.setBackground(NewHomeView.glass(c, 30));
        favCard.setPadding(dp(20), dp(18), dp(20), dp(18));
        favScroll = new ScrollView(c);
        favScroll.setVerticalScrollBarEnabled(false);
        favScroll.setOverScrollMode(OVER_SCROLL_NEVER);
        favGrid = new Grid4(c);
        favScroll.addView(favGrid, new FrameLayout.LayoutParams(-1, -2));
        favCard.addView(favScroll, new FrameLayout.LayoutParams(-1, -1));
        favEmpty = Ui.text(c, tr("Nessuna stazione preferita su questa banda.\nAggiungile dall'app Radio dell'auto oppure scegli da \"Tutte le stazioni\".",
                "No favourite stations on this band.\nAdd them in the car's Radio app or pick one from \"All stations\"."), 21, SUB, Ui.REGULAR);
        favEmpty.setGravity(Gravity.CENTER);
        favEmpty.setLineSpacing(0, 1.3f);
        favEmpty.setVisibility(GONE);
        favCard.addView(favEmpty, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        // chat D 11/12: il player sta a sinistra; a destra la barra di sintonia FM sotto i preferiti (più piccoli)
        LinearLayout right = Ui.column(c);
        tuner = new TuneBar(c);
        right.addView(favCard, Ui.lpWeight(-1, 0, 1));
        right.addView(tuner, Ui.margins(new LinearLayout.LayoutParams(-1, dp(96)), 0, dp(14), 0, 0));

        LinearLayout now = Ui.column(c);
        now.setGravity(Gravity.CENTER_HORIZONTAL);
        now.setBackground(NewHomeView.glass(c, 30));
        now.setPadding(dp(26), dp(20), dp(26), dp(16));
        nowLogo = new FrameLayout(c);
        nowLogo.setClipToOutline(true);
        nowLogo.setElevation(dp(8));
        nowLogoTx = Ui.oneLine(Ui.text(c, "", 45, WHITE, Typeface.DEFAULT_BOLD));
        nowLogoTx.setGravity(Gravity.CENTER);
        nowLogo.addView(nowLogoTx, new FrameLayout.LayoutParams(-1, -1));
        nowLogoIv = new ImageView(c);
        nowLogoIv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        nowLogo.addView(nowLogoIv, new FrameLayout.LayoutParams(-1, -1));
        now.addView(nowLogo, new LinearLayout.LayoutParams(dp(140), dp(140)));
        nowName = Ui.oneLine(Ui.text(c, "", 38, WHITE, Ui.MEDIUM));
        nowName.setGravity(Gravity.CENTER);
        now.addView(nowName, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(12), 0, 0));
        nowBand = Ui.oneLine(Ui.text(c, "", 19, SUB, Ui.REGULAR));
        nowBand.setGravity(Gravity.CENTER);
        now.addView(nowBand, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(6), 0, 0));
        nowRt = Ui.text(c, "", 19, SUB, Ui.REGULAR);
        nowRt.setGravity(Gravity.CENTER);
        nowRt.setMaxLines(2);
        nowRt.setEllipsize(TextUtils.TruncateAt.END);
        now.addView(nowRt, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(10), 0, 0));
        // chat D: come salvare o togliere il preferito (la pressione lunga non si scopre da sola)
        nowHint = Ui.oneLine(Ui.text(c, "", 17, SUB, Ui.REGULAR));
        nowHint.setGravity(Gravity.CENTER);
        nowHint.setAlpha(0.8f);
        now.addView(nowHint, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(10), 0, 0));
        now.addView(new View(c), Ui.lpWeight(-1, 0, 1));
        LinearLayout ctl = Ui.row(c);
        ctl.setGravity(Gravity.CENTER);
        ctl.addView(roundBtn(c, R.drawable.ic_prev, 76, false, v -> media.skip(false)), new LinearLayout.LayoutParams(dp(76), dp(76)));
        FrameLayout play = roundBtn(c, R.drawable.ic_pause, 92, true, v -> media.playPause());
        radioPlay = (ImageView) play.getChildAt(0);
        ctl.addView(play, Ui.margins(new LinearLayout.LayoutParams(dp(92), dp(92)), dp(22), 0, dp(22), 0));
        ctl.addView(roundBtn(c, R.drawable.ic_next, 76, false, v -> media.skip(true)), new LinearLayout.LayoutParams(dp(76), dp(76)));
        now.addView(ctl, new LinearLayout.LayoutParams(-1, dp(92)));
        // chat D: tenendo premuta la stazione in ascolto si salva o si toglie dai preferiti
        now.setOnLongClickListener(v -> {
            favoriteDialog();
            return true;
        });
        radioBody.addView(now, Ui.margins(new LinearLayout.LayoutParams(dp(480), -1), 0, 0, dp(14), 0));
        radioBody.addView(right, Ui.lpWeight(0, -1, 1));
        body.addView(radioBody, new FrameLayout.LayoutParams(-1, -1));
        return radioBody;
    }

    /** Preferiti della banda in ascolto (tutti, se nessuno e' di questa banda). */
    private static List<MediaClient.Station> favsFor(MediaClient.State m) {
        List<MediaClient.Station> out = new ArrayList<>();
        for (MediaClient.Station s : m.favorites) if (s.band == m.radioBand) out.add(s);
        if (out.isEmpty() && m.radioBand != MediaClient.BAND_FM && m.radioBand != MediaClient.BAND_DAB) out.addAll(m.favorites);
        return out;
    }

    private static boolean sameStation(MediaClient.Station a, MediaClient.Station b) {
        if (!a.key.isEmpty() && a.key.equals(b.key)) return true;
        return !a.name.isEmpty() && a.name.equalsIgnoreCase(b.name) && a.band == b.band;
    }

    /** La stazione si riceve? Solo se c'e' un elenco delle stazioni trovate per questa banda. */
    private static boolean receivable(MediaClient.State m, MediaClient.Station s) {
        if (m.stations.isEmpty() || s.band != m.radioBand) return true;
        for (MediaClient.Station x : m.stations) if (sameStation(x, s)) return true;
        return false;
    }

    private boolean isFavorite(MediaClient.State m, String key) {
        if (key == null || key.isEmpty()) return false;
        for (MediaClient.Station s : m.favorites) if (key.equals(s.key)) return true;
        return false;
    }

    private void updateRadio(MediaClient.State m) {
        // stazione in onda
        String name = m.title == null || m.title.trim().isEmpty()
                ? (m.radioFreq.isEmpty() ? NewHomeView.sourceLabel(MediaClient.SRC_RADIO) : m.radioFreq) : m.title.trim();
        setT(nowName, name);
        String band = m.radioBand == MediaClient.BAND_DAB ? "DAB"
                : m.radioFreq.isEmpty() ? "FM" : "FM " + m.radioFreq + (m.radioUnit == null || m.radioUnit.isEmpty() ? "" : " " + m.radioUnit);
        SpannableStringBuilder sb = new SpannableStringBuilder(band);
        if (isFavorite(m, m.stationKey)) {
            sb.append(" · ");
            int st = sb.length();
            sb.append("★");
            sb.setSpan(new ForegroundColorSpan(STAR), st, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        if (!TextUtils.equals(nowBand.getText().toString(), sb.toString())) nowBand.setText(sb);
        setT(nowRt, m.subtitle);
        boolean canFav = !m.stationKey.isEmpty() && (m.radioBand == MediaClient.BAND_FM || m.radioBand == MediaClient.BAND_DAB);
        setT(nowHint, !canFav ? "" : isFavorite(m, m.stationKey)
                ? tr("Tieni premuto qui per togliere dai preferiti", "Press and hold here to remove from favorites")
                : tr("Tieni premuto qui per salvare nei preferiti", "Press and hold here to save to favorites"));
        int pi = m.playing ? R.drawable.ic_pause : R.drawable.ic_play;
        if (!Integer.valueOf(pi).equals(radioPlay.getTag())) { radioPlay.setTag(pi); radioPlay.setImageResource(pi); }
        String lk = (m.logo != null ? System.identityHashCode(m.logo) : 0) + "|" + name;
        if (!lk.equals(nowLogoKey)) {
            nowLogoKey = lk;
            if (m.logo != null) {
                nowLogo.setBackground(Ui.round(WHITE, dp(30)));
                nowLogoIv.setImageBitmap(m.logo);
                nowLogoIv.setVisibility(VISIBLE);
                nowLogoTx.setVisibility(GONE);
            } else {
                nowLogo.setBackground(Ui.round(colorFor(name), dp(30)));
                nowLogoIv.setImageBitmap(null);
                nowLogoIv.setVisibility(GONE);
                nowLogoTx.setText(initials(name));
                nowLogoTx.setVisibility(VISIBLE);
            }
        }
        showFavorites(m);
        tuner.update(m);
        if (listCard != null && listCard.getVisibility() == VISIBLE) showStations(m);
    }

    /** Pressione lunga sulla stazione in ascolto: «Salva nei preferiti» / «Togli dai preferiti» (solo FM e DAB). */
    private void favoriteDialog() {
        final MediaClient.State m = lastM;
        if (m == null || m.stationKey == null || m.stationKey.isEmpty()) return;
        if (m.radioBand != MediaClient.BAND_FM && m.radioBand != MediaClient.BAND_DAB) return;
        final boolean on = isFavorite(m, m.stationKey);
        String name = m.title == null || m.title.trim().isEmpty() ? m.radioFreq : m.title.trim();
        Confirm.show(home.overlayRoot(), home.theme(),
                on ? tr("Togli dai preferiti", "Remove from favorites") : tr("Salva nei preferiti", "Save to favorites"),
                on ? tr("Togliere «" + name + "» dai preferiti della radio?", "Remove \u201c" + name + "\u201d from the radio favorites?")
                        : tr("Salvare «" + name + "» tra i preferiti della radio?", "Save \u201c" + name + "\u201d to the radio favorites?"),
                tr("Annulla", "Cancel"), on ? tr("Togli", "Remove") : tr("Salva", "Save"),
                () -> media.setFavorite(!on, ok -> Confirm.toast(home.overlayRoot(), home.theme(),
                        ok ? (on ? tr("Tolta dai preferiti", "Removed from favorites") : tr("Salvata nei preferiti", "Saved to favorites"))
                                : tr("Non è riuscito, riprova", "It didn't work, try again"))));
    }

    private void showFavorites(MediaClient.State m) {
        List<MediaClient.Station> all = favsFor(m);
        // Impostazioni › "Preferiti sempre visibili" spento: le stazioni non ricevibili si nascondono (solo se c'è
        // l'elenco delle stazioni trovate); il numero sulla casella resta quello del preferito
        boolean keep = prefs.favsAlwaysVisible();
        List<MediaClient.Station> favs = new ArrayList<>();
        List<Integer> nums = new ArrayList<>();
        for (int i = 0; i < all.size(); i++) {
            MediaClient.Station s = all.get(i);
            if (!keep && !m.stations.isEmpty() && !receivable(m, s)) continue;
            favs.add(s);
            nums.add(i + 1);
        }
        StringBuilder sig = new StringBuilder().append(keep ? 'v' : 'h').append('|').append(m.radioBand).append('|').append(m.stationKey).append('|');
        for (MediaClient.Station s : favs) sig.append(s.key).append(s.logo != null ? '+' : '-').append(receivable(m, s) ? 'r' : 'x').append(',');
        if (sig.toString().equals(favSig)) return;
        favSig = sig.toString();
        favGrid.removeAllViews();
        boolean none = favs.isEmpty();
        favEmpty.setVisibility(none ? VISIBLE : GONE);
        favScroll.setVisibility(none ? GONE : VISIBLE);
        if (none) return;
        Context c = getContext();
        int n = Math.max(Grid4.COLS * Grid4.ROWS, (favs.size() + Grid4.COLS - 1) / Grid4.COLS * Grid4.COLS);
        for (int i = 0; i < n; i++) {
            FrameLayout tile = new FrameLayout(c);
            int no = i < nums.size() ? nums.get(i) : (nums.isEmpty() ? 0 : nums.get(nums.size() - 1)) + (i - nums.size() + 1);
            TextView num = Ui.text(c, String.valueOf(no), 15, SUB, Ui.MEDIUM);
            if (i >= favs.size()) {
                tile.setBackground(NewHomeView.chipBg(TILE, dp(16)));
                tile.setAlpha(0.35f);
                tile.addView(num, tileNumLp());
                favGrid.addView(tile);
                continue;
            }
            final MediaClient.Station s = favs.get(i);
            boolean on = !m.stationKey.isEmpty() && s.key.equals(m.stationKey);
            tile.setBackground(tileBg(c, on));
            tile.setClickable(true);
            tile.setOnClickListener(v -> media.tune(s));
            if (!receivable(m, s)) tile.setAlpha(0.45f);
            LinearLayout col = Ui.column(c);
            col.setGravity(Gravity.CENTER);
            col.addView(stationLogo(c, s, 48, 12), new LinearLayout.LayoutParams(dp(48), dp(48)));
            TextView nm = Ui.oneLine(Ui.text(c, s.label(), 18, WHITE, Ui.MEDIUM));
            nm.setGravity(Gravity.CENTER);
            nm.setPadding(dp(10), 0, dp(10), 0);
            col.addView(nm, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(6), 0, 0));
            tile.addView(col, new FrameLayout.LayoutParams(-1, -1));
            tile.addView(num, tileNumLp());
            favGrid.addView(tile);
        }
    }

    private FrameLayout.LayoutParams tileNumLp() {
        FrameLayout.LayoutParams l = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        l.setMargins(dp(10), dp(6), 0, 0);
        return l;
    }

    private Drawable tileBg(Context c, boolean on) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(16));
        int day = on ? TILE_ON : TILE, line = on ? 0xCCFFFFFF : 0;
        NewHomeView.trackMix(g, new int[]{day}, new int[]{NewHomeView.nightOf(day)}, line, NewHomeView.nightOf(line), on ? dp(2) : 0);
        GradientDrawable mask = Ui.round(WHITE, dp(16));
        return new RippleDrawable(android.content.res.ColorStateList.valueOf(0x33FFFFFF), g, mask);
    }

    // =========================================================================================
    // Barra di sintonia manuale FM
    // =========================================================================================

    /** Barra di sintonia FM: frequenza grande, ‹ › di 0,1 MHz e righello da 87,5 a 108,0 MHz (tocco o trascinamento). */
    private final class TuneBar extends LinearLayout {
        static final int MIN = 87_500, MAX = 108_000, STEP = 100;
        private final TextView readout;
        private final Ruler ruler;
        private int curKhz = MIN;
        /** frequenza scelta col dito/tasti e non ancora confermata dall'auto (0 = nessuna) */
        private int wantKhz;
        private long wantAt;
        private final Runnable send = () -> {
            if (wantKhz >= MIN) media.tuneFreq(wantKhz);
        };

        TuneBar(Context c) {
            super(c);
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            setBackground(NewHomeView.glass(c, 30));
            setPadding(dp(22), dp(8), dp(22), dp(8));
            readout = Ui.oneLine(Ui.text(c, "", 40, WHITE, Ui.MEDIUM));
            readout.setGravity(Gravity.CENTER_VERTICAL);
            addView(readout, new LinearLayout.LayoutParams(dp(210), -1));
            addView(roundBtn(c, R.drawable.ic_chev_left, 72, false, v -> nudge(-STEP)), new LinearLayout.LayoutParams(dp(72), dp(72)));
            ruler = new Ruler(c);
            addView(ruler, Ui.margins(Ui.lpWeight(0, -1, 1), dp(12), 0, dp(12), 0));
            addView(roundBtn(c, R.drawable.ic_chev_right, 72, false, v -> nudge(STEP)), new LinearLayout.LayoutParams(dp(72), dp(72)));
        }

        private void nudge(int d) {
            pick(Math.max(MIN, Math.min(MAX, (wantKhz >= MIN ? wantKhz : curKhz) + d)), false);
        }

        /** Sceglie la frequenza: i tasti la inviano dopo 350 ms dall'ultimo tocco, il dito al rilascio. */
        private void pick(int khz, boolean sendNow) {
            wantKhz = khz;
            wantAt = SystemClock.uptimeMillis();
            show(khz);
            removeCallbacks(send);
            if (sendNow) send.run();
            else postDelayed(send, 350);
        }

        private void show(int khz) {
            String f = String.format(com.mg4.launcher.L.locale(), "%.1f", khz / 1000f);
            readout.setText(f + " MHz");
            ruler.setKhz(khz);
        }

        void update(MediaClient.State m) {
            boolean fm = m.radioBand == MediaClient.BAND_FM;
            setVisibility(fm ? VISIBLE : GONE);
            if (!fm) return;
            try {
                if (m.radioFreq != null && !m.radioFreq.isEmpty()) {
                    int k = Math.round(Float.parseFloat(m.radioFreq.replace(',', '.')) * 1000f);
                    if (k >= MIN && k <= MAX) curKhz = k;
                }
            } catch (NumberFormatException e) {
                com.mg4.launcher.svc.Diag.put("radio.sintonia.barra", "frequenza non leggibile: " + m.radioFreq);
            }
            // finché l'auto non ha raggiunto la frequenza scelta (al massimo 4 s) si mostra la scelta
            if (wantKhz >= MIN && curKhz != wantKhz && SystemClock.uptimeMillis() - wantAt < 4000) return;
            wantKhz = 0;
            show(curKhz);
        }

        @Override
        protected void onDetachedFromWindow() {
            removeCallbacks(send);
            super.onDetachedFromWindow();
        }

        /** Righello: tacche ogni 0,1 MHz, più alte ogni 1 e con il numero ogni 2 MHz; l'indicatore segue la frequenza. */
        private final class Ruler extends View {
            private final Paint tick = new Paint(Paint.ANTI_ALIAS_FLAG), txt = new Paint(Paint.ANTI_ALIAS_FLAG), mark = new Paint(Paint.ANTI_ALIAS_FLAG);
            private int khz = MIN;

            Ruler(Context c) {
                super(c);
                tick.setStrokeWidth(dp(2));
                tick.setColor(0x80FFFFFF);
                txt.setColor(SUB);
                txt.setTextSize(dp(18));
                txt.setTextAlign(Paint.Align.CENTER);
                mark.setColor(WHITE);
                mark.setStrokeWidth(dp(4));
                mark.setStrokeCap(Paint.Cap.ROUND);
            }

            void setKhz(int k) {
                if (k == khz) return;
                khz = k;
                invalidate();
            }

            private float xOf(int k, float pad) {
                return pad + (getWidth() - 2 * pad) * (k - MIN) / (float) (MAX - MIN);
            }

            @Override
            protected void onDraw(Canvas cv) {
                float pad = dp(14);
                float top = dp(10);
                for (int k = MIN; k <= MAX; k += STEP) {
                    float x = xOf(k, pad);
                    boolean mhz = k % 1000 == 0;
                    tick.setAlpha(mhz ? 0xCC : 0x66);
                    cv.drawLine(x, top, x, top + dp(mhz ? 30 : 16), tick);
                    if (mhz && (k / 1000) % 2 == 0) cv.drawText(String.valueOf(k / 1000), x, top + dp(54), txt);
                }
                float x = xOf(khz, pad);
                cv.drawLine(x, dp(2), x, dp(46), mark);
            }

            @Override
            public boolean onTouchEvent(MotionEvent e) {
                int a = e.getActionMasked();
                if (a == MotionEvent.ACTION_DOWN) getParent().requestDisallowInterceptTouchEvent(true);
                if (a == MotionEvent.ACTION_DOWN || a == MotionEvent.ACTION_MOVE || a == MotionEvent.ACTION_UP) {
                    float pad = dp(14);
                    float f = (e.getX() - pad) / Math.max(1f, getWidth() - 2 * pad);
                    int k = MIN + Math.round(Math.max(0f, Math.min(1f, f)) * (MAX - MIN) / STEP) * STEP;
                    if (a == MotionEvent.ACTION_UP) pick(k, true);
                    else {
                        wantKhz = k;
                        wantAt = SystemClock.uptimeMillis();
                        show(k);
                    }
                    return true;
                }
                return a == MotionEvent.ACTION_CANCEL;
            }
        }
    }

    /** Griglia dei preferiti: 6 colonne x 3 righe visibili (caselle piccole, chat D 11/12), scorre se sono di piu'. */
    private final class Grid4 extends ViewGroup {
        static final int COLS = 6, ROWS = 3;
        private int rowH;

        Grid4(Context c) {
            super(c);
        }

        @Override
        protected void onMeasure(int ws, int hs) {
            int w = MeasureSpec.getSize(ws), gap = dp(12);
            int vh = MeasureSpec.getSize(hs);
            rowH = vh > dp(100) ? (vh - (ROWS - 1) * gap) / ROWS : dp(94);
            int colW = (w - (COLS - 1) * gap) / COLS, n = getChildCount(), rows = (n + COLS - 1) / COLS;
            for (int i = 0; i < n; i++)
                getChildAt(i).measure(MeasureSpec.makeMeasureSpec(colW, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(rowH, MeasureSpec.EXACTLY));
            setMeasuredDimension(w, rows == 0 ? 0 : rows * rowH + (rows - 1) * gap);
        }

        @Override
        protected void onLayout(boolean changed, int l, int tp, int r, int b) {
            int gap = dp(12), colW = (r - l - (COLS - 1) * gap) / COLS;
            for (int i = 0; i < getChildCount(); i++) {
                int x = (i % COLS) * (colW + gap), y = (i / COLS) * (rowH + gap);
                getChildAt(i).layout(x, y, x + colW, y + rowH);
            }
        }
    }

    // =========================================================================================
    // Elenco A–Z delle stazioni
    // =========================================================================================

    private static final String LETTERS = "#ABCDEFGHIJKLMNOPQRSTUVWXYZ";

    /** Una stazione nell'elenco. */
    private static final class Entry {
        MediaClient.Station st;
        boolean fav, off, on;
        char letter;
        String sortKey;
    }

    private void showList(boolean show) {
        if (!show) {
            if (listCard != null && listCard.getVisibility() != GONE) {
                listCard.setVisibility(GONE);
                main.setVisibility(VISIBLE);
            }
            return;
        }
        if (listCard == null) buildList();
        listSig = "";
        listBandShown = -1;
        listCard.setVisibility(VISIBLE);
        main.setVisibility(INVISIBLE);
        if (lastM != null) showStations(lastM);
        int cur = -1;
        for (int i = 0; i < entries.size(); i++) if (entries.get(i).on) { cur = i; break; }
        final int row = Math.max(0, cur / 2);
        final int off = cur >= 0 ? dp(90) : 0;
        stList.post(() -> stList.setSelectionFromTop(row, off));
    }

    private void buildList() {
        Context c = getContext();
        listCard = Ui.column(c);
        listCard.setBackground(NewHomeView.glass(c, 30));
        listCard.setPadding(dp(22), dp(18), dp(22), dp(18));
        listCard.setClickable(true);   // i tocchi non passano alla schermata sotto
        LinearLayout head = Ui.row(c);
        head.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout back = roundBtn(c, R.drawable.ic_chev_left, 72, false, v -> showList(false));
        ImageView bi = (ImageView) back.getChildAt(0);
        bi.setLayoutParams(new FrameLayout.LayoutParams(dp(40), dp(40), Gravity.CENTER));
        back.setContentDescription(tr("Indietro", "Back"));
        head.addView(back, new LinearLayout.LayoutParams(dp(72), dp(72)));
        listBand = Ui.row(c);   // FM/DAB a sinistra, dal lato del guidatore
        head.addView(listBand, Ui.margins(new LinearLayout.LayoutParams(-2, dp(84)), dp(14), 0, 0, 0));
        head.addView(Ui.text(c, tr("Tutte le stazioni", "All stations"), 24, WHITE, Ui.MEDIUM), Ui.margins(new LinearLayout.LayoutParams(-2, -2), dp(18), 0, 0, 0));
        head.addView(Ui.spacer(c));
        listCard.addView(head, new LinearLayout.LayoutParams(-1, dp(84)));

        LinearLayout lw = Ui.row(c);
        lw.setGravity(Gravity.TOP);
        FrameLayout lf = new FrameLayout(c);
        stList = new ListView(c);
        stList.setAdapter(stAdapter);
        stList.setDivider(null);
        stList.setDividerHeight(dp(8));
        stList.setSelector(new ColorDrawable(0));
        stList.setCacheColorHint(0);
        stList.setVerticalScrollBarEnabled(false);
        stList.setOverScrollMode(OVER_SCROLL_NEVER);
        stList.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(AbsListView v, int state) {
            }

            @Override
            public void onScroll(AbsListView v, int first, int visible, int total) {
                int i = first * 2;
                if (i < entries.size()) alpha.setActive(entries.get(i).letter);
            }
        });
        lf.addView(stList, new FrameLayout.LayoutParams(-1, -1));
        stEmpty = Ui.text(c, tr("Nessuna stazione trovata su questa banda.", "No stations found on this band."), 21, SUB, Ui.REGULAR);
        stEmpty.setGravity(Gravity.CENTER);
        stEmpty.setVisibility(GONE);
        lf.addView(stEmpty, new FrameLayout.LayoutParams(-1, -1));
        lw.addView(lf, Ui.lpWeight(0, -1, 1));
        alpha = new AlphaIndex(c);
        lw.addView(alpha, Ui.margins(new LinearLayout.LayoutParams(dp(56), -1), dp(8), 0, 0, 0));
        listCard.addView(lw, Ui.margins(Ui.lpWeight(-1, 0, 1), 0, dp(12), 0, 0));
        listCard.setVisibility(GONE);
        addView(listCard, new FrameLayout.LayoutParams(-1, -1));
    }

    private static char letterOf(String s) {
        if (s == null || s.isEmpty()) return '#';
        String n = java.text.Normalizer.normalize(s.substring(0, 1), java.text.Normalizer.Form.NFD);
        char ch = Character.toUpperCase(n.charAt(0));
        return ch >= 'A' && ch <= 'Z' ? ch : '#';
    }

    private void showStations(MediaClient.State m) {
        if (listBandShown != m.radioBand) {
            listBandShown = m.radioBand;
            listBand.removeAllViews();
            listBand.addView(bandSeg(getContext(), m.radioBand), new LinearLayout.LayoutParams(-2, dp(84)));
        }
        StringBuilder sig = new StringBuilder().append(m.radioBand).append('|').append(m.stationKey).append('|');
        for (MediaClient.Station s : m.stations) sig.append(s.key).append(s.logo != null ? '+' : '-').append(',');
        sig.append('|');
        for (MediaClient.Station s : m.favorites) sig.append(s.key).append(',');
        if (sig.toString().equals(listSig)) return;
        listSig = sig.toString();
        // stazioni trovate + preferiti della banda che ora non si ricevono
        List<MediaClient.Station> all = new ArrayList<>();
        for (MediaClient.Station s : m.stations) if (s.band == m.radioBand || s.band == 0) all.add(s);
        for (MediaClient.Station f : m.favorites) {
            if (f.band != m.radioBand) continue;
            boolean found = false;
            for (MediaClient.Station s : all) if (sameStation(s, f)) { found = true; break; }
            if (!found) all.add(f);
        }
        entries.clear();
        for (MediaClient.Station s : all) {
            Entry e = new Entry();
            e.st = s;
            e.fav = isFavorite(m, s.key);
            e.off = !receivable(m, s);
            e.on = !m.stationKey.isEmpty() && s.key.equals(m.stationKey);
            String label = s.label();
            e.letter = letterOf(label);
            e.sortKey = (e.letter == '#' ? "0" : "1") + java.text.Normalizer.normalize(label, java.text.Normalizer.Form.NFD).toLowerCase(java.util.Locale.ROOT);
            entries.add(e);
        }
        Collections.sort(entries, (a, b) -> a.sortKey.compareTo(b.sortKey));
        stEmpty.setVisibility(entries.isEmpty() ? VISIBLE : GONE);
        stList.setVisibility(entries.isEmpty() ? GONE : VISIBLE);
        Set<Character> have = new HashSet<>();
        for (Entry e : entries) have.add(e.letter);
        alpha.setAvailable(have);
        stAdapter.notifyDataSetChanged();
    }

    /** Va alla prima stazione con quella lettera (o la successiva che c'e'). */
    private void jumpTo(char letter) {
        int li = LETTERS.indexOf(letter);
        for (int i = 0; i < entries.size(); i++) {
            if (LETTERS.indexOf(entries.get(i).letter) >= li) { stList.setSelection(i / 2); return; }
        }
        if (!entries.isEmpty()) stList.setSelection((entries.size() - 1) / 2);
    }

    /** Righe dell'elenco: due stazioni per riga. */
    private final class StAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return (entries.size() + 1) / 2;
        }

        @Override
        public Object getItem(int p) {
            return p;
        }

        @Override
        public long getItemId(int p) {
            return p;
        }

        @Override
        public View getView(int p, View cv, ViewGroup parent) {
            LinearLayout row = (LinearLayout) cv;
            if (row == null) {
                Context c = getContext();
                row = Ui.row(c);
                row.addView(new StItem(c), Ui.lpWeight(0, dp(76), 1));
                row.addView(new StItem(c), Ui.margins(Ui.lpWeight(0, dp(76), 1), dp(18), 0, 0, 0));
                row.setLayoutParams(new AbsListView.LayoutParams(-1, dp(76)));
            }
            for (int k = 0; k < 2; k++) {
                int i = p * 2 + k;
                StItem it = (StItem) row.getChildAt(k);
                if (i < entries.size()) { it.setVisibility(VISIBLE); it.bind(entries.get(i)); }
                else it.setVisibility(INVISIBLE);
            }
            return row;
        }
    }

    /** Una stazione dell'elenco: logo, nome (frequenza per FM), stella dei preferiti. */
    private final class StItem extends LinearLayout {
        private final FrameLayout logo;
        private final ImageView logoIv;
        private final TextView logoTx, name, freq, star;
        private Entry e;

        StItem(Context c) {
            super(c);
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            setPadding(dp(16), 0, dp(20), 0);
            setClickable(true);
            setOnClickListener(v -> {
                if (e == null) return;
                media.tune(e.st);
                showList(false);
            });
            logo = new FrameLayout(c);
            logo.setClipToOutline(true);
            logoTx = Ui.oneLine(Ui.text(c, "", 17, WHITE, Typeface.DEFAULT_BOLD));
            logoTx.setGravity(Gravity.CENTER);
            logo.addView(logoTx, new FrameLayout.LayoutParams(-1, -1));
            logoIv = new ImageView(c);
            logoIv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            logo.addView(logoIv, new FrameLayout.LayoutParams(-1, -1));
            addView(logo, new LinearLayout.LayoutParams(dp(56), dp(56)));
            LinearLayout tx = Ui.column(c);
            name = Ui.oneLine(Ui.text(c, "", 22, WHITE, Ui.MEDIUM));
            freq = Ui.oneLine(Ui.text(c, "", 14, SUB, Ui.REGULAR));
            tx.addView(name);
            tx.addView(freq, Ui.margins(new LinearLayout.LayoutParams(-2, -2), 0, dp(4), 0, 0));
            addView(tx, Ui.margins(Ui.lpWeight(0, -2, 1), dp(16), 0, dp(10), 0));
            star = Ui.text(c, "", 26, WHITE, Ui.REGULAR);
            addView(star);
        }

        void bind(Entry en) {
            e = en;
            MediaClient.Station s = en.st;
            String label = s.label();
            setBackground(NewHomeView.pressChip(getContext(), en.on ? 0x4DFFFFFF : 0x1AFFFFFF, 20, t));
            setAlpha(en.off ? 0.45f : 1f);
            if (s.logo != null) {
                logo.setBackground(Ui.round(WHITE, dp(14)));
                logoIv.setImageBitmap(s.logo);
                logoIv.setVisibility(VISIBLE);
                logoTx.setVisibility(GONE);
            } else {
                logo.setBackground(Ui.round(colorFor(label), dp(14)));
                logoIv.setImageBitmap(null);
                logoIv.setVisibility(GONE);
                logoTx.setText(initials(label));
                logoTx.setVisibility(VISIBLE);
            }
            name.setText(label);
            boolean fm = s.band == MediaClient.BAND_FM && !s.name.isEmpty();
            freq.setText(fm ? String.format(L.locale(), "%.1f MHz", s.khz / 1000f) : "");
            freq.setVisibility(fm ? VISIBLE : GONE);
            star.setText(en.fav ? "★" : "☆");
            star.setTextColor(en.fav ? STAR : 0x8CFFFFFF);
        }
    }

    /** Indice delle lettere sul bordo destro: tocca o trascina per saltare. */
    private final class AlphaIndex extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private char active = 0;
        private Set<Character> available = new HashSet<>();

        AlphaIndex(Context c) {
            super(c);
            p.setTextSize(dp(13));
            p.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            p.setTextAlign(Paint.Align.CENTER);
            bg.setColor(BLUE);
        }

        void setActive(char ch) {
            if (ch != active) { active = ch; invalidate(); }
        }

        void setAvailable(Set<Character> s) {
            available = s;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            int n = LETTERS.length();
            float step = (getHeight() - dp(8)) / (float) n, cx = getWidth() / 2f;
            for (int i = 0; i < n; i++) {
                char ch = LETTERS.charAt(i);
                float cy = dp(4) + step * (i + 0.5f);
                if (ch == active) {
                    r.set(cx - dp(11), cy - step / 2f, cx + dp(11), cy + step / 2f);
                    c.drawRoundRect(r, dp(7), dp(7), bg);
                    p.setColor(WHITE);
                } else p.setColor(available.contains(ch) ? SUB : 0x4DFFFFFF);
                c.drawText(String.valueOf(ch), cx, cy - (p.descent() + p.ascent()) / 2f, p);
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent ev) {
            int a = ev.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN || a == MotionEvent.ACTION_MOVE) {
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                int n = LETTERS.length();
                int i = (int) ((ev.getY() - dp(4)) / ((getHeight() - dp(8)) / (float) n));
                i = Math.max(0, Math.min(n - 1, i));
                char ch = LETTERS.charAt(i);
                if (ch != active || a == MotionEvent.ACTION_DOWN) { jumpTo(ch); setActive(ch); }
                return true;
            }
            return a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL;
        }
    }

    // =========================================================================================
    // Brano in riproduzione (USB, Bluetooth, Online): scheda di destra
    // =========================================================================================

    private final class Now extends LinearLayout {
        final ImageView hdrIcon, playIv;
        static final int BTN = 91, BIG = 110, GAP = 22;
        final TextView hdr, title, artist, album, pos, dur;
        final Bars.Progress prog;
        private boolean seeking;
        final FrameLayout progBox;
        final LinearLayout times;
        FrameLayout shuffle, repeat;
        private final boolean usb;
        /** chat D 24/11: verso del prossimo cambio brano (1 avanti, -1 indietro) per l'animazione del titolo */
        private int skipDir = 1;
        /** testi del brano mostrati / in arrivo mentre l'animazione è in corso */
        private String shownTitle;
        private boolean sliding;
        private String[] pending;
        private long durMs;

        Now(Context c, boolean usb) {
            super(c);
            this.usb = usb;
            setOrientation(VERTICAL);
            setBackground(NewHomeView.glass(c, 30));
            setPadding(dp(30), dp(26), dp(30), dp(14));
            LinearLayout h = Ui.row(c);
            // chat D 16/11: riga in alto più leggibile (era 19, icona 30)
            hdrIcon = Ui.icon(c, R.drawable.ic_src_usb, WHITE, 34);
            h.addView(hdrIcon, new LinearLayout.LayoutParams(dp(34), dp(34)));
            hdr = Ui.oneLine(Ui.text(c, "", 22, SUB, Ui.REGULAR));
            h.addView(hdr, Ui.margins(Ui.lpWeight(0, -2, 1), dp(12), 0, 0, 0));
            addView(h, new LinearLayout.LayoutParams(-1, -2));
            title = Ui.oneLine(Ui.text(c, "", 40, WHITE, Ui.MEDIUM));
            addView(title, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(18), 0, 0));
            artist = Ui.oneLine(Ui.text(c, "", 26, SUB, Ui.REGULAR));
            addView(artist, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(8), 0, 0));
            album = Ui.oneLine(Ui.text(c, "", 19, SUB, Ui.REGULAR));
            addView(album, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(4), 0, 0));
            // avanzamento: la fascia toccabile e' piu' alta della barra (USB: tocca per spostarti)
            progBox = new FrameLayout(c);
            prog = new Bars.Progress(c);
            prog.setColors(0x40FFFFFF, WHITE);
            progBox.addView(prog, new FrameLayout.LayoutParams(-1, dp(8), Gravity.CENTER_VERTICAL));
            // 1.0.1.149: la barra si trascina col dito (prima solo tocco): mentre si trascina segue il dito e mostra il
            // tempo di arrivo, al rilascio si sposta il brano; gli aggiornamenti dal lettore non la riportano indietro
            if (usb) progBox.setOnTouchListener((v, ev) -> {
                if (durMs <= 0 || v.getWidth() <= 0) return true;
                float f = Math.max(0f, Math.min(1f, ev.getX() / v.getWidth()));
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        seeking = true;
                        if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(true);
                        // fall through
                    case MotionEvent.ACTION_MOVE:
                        seekPreview(f);
                        break;
                    case MotionEvent.ACTION_UP:
                        seekPreview(f);
                        media.seekUsb((long) (f * durMs));
                        // un attimo prima di riprendere gli aggiornamenti: il lettore impiega un po' a spostarsi
                        v.postDelayed(() -> seeking = false, 1200);
                        break;
                    case MotionEvent.ACTION_CANCEL:
                        seeking = false;
                        break;
                    default:
                        break;
                }
                return true;
            });
            addView(progBox, Ui.margins(new LinearLayout.LayoutParams(-1, dp(36)), 0, dp(8), 0, 0));
            times = Ui.row(c);
            // chat D 16/11: tempi più grandi (erano 17); il trascorso bianco, la durata grigia
            pos = Ui.text(c, "", 23, WHITE, Ui.REGULAR);
            dur = Ui.text(c, "", 23, SUB, Ui.REGULAR);
            times.addView(pos);
            times.addView(Ui.spacer(c));
            times.addView(dur);
            addView(times, new LinearLayout.LayoutParams(-1, -2));
            addView(new View(c), Ui.lpWeight(-1, 0, 1));

            // chat D 16/11: pulsanti del lettore +20% (76→91, 92→110); spazi 28→22 perché i cinque pulsanti
            // stiano nella scheda (4×91 + 110 + 4×22 = 562 dp)
            LinearLayout ctl = Ui.row(c);
            ctl.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.TOP);
            if (usb) {
                shuffle = roundBtn(c, R.drawable.ic_shuffle, BTN, false, v -> toggleShuffle());
                shuffle.setContentDescription(tr("Casuale", "Shuffle"));
                ctl.addView(withLabel(c, shuffle, null, BTN), new LinearLayout.LayoutParams(-2, -2));
            }
            ctl.addView(withLabel(c, roundBtn(c, R.drawable.ic_prev, BTN, false, v -> { skipDir = -1; media.skip(false); }), null, BTN),
                    Ui.margins(new LinearLayout.LayoutParams(-2, -2), usb ? dp(GAP) : 0, 0, 0, 0));
            FrameLayout play = roundBtn(c, R.drawable.ic_pause, BIG, true, v -> media.playPause());
            playIv = (ImageView) play.getChildAt(0);
            ctl.addView(withLabel(c, play, null, BIG), Ui.margins(new LinearLayout.LayoutParams(-2, -2), dp(GAP), 0, dp(GAP), 0));
            ctl.addView(withLabel(c, roundBtn(c, R.drawable.ic_next, BTN, false, v -> { skipDir = 1; media.skip(true); }), null, BTN), new LinearLayout.LayoutParams(-2, -2));
            if (usb) {
                repeat = roundBtn(c, R.drawable.ic_repeat, BTN, false, v -> cycleRepeat());
                repeat.setContentDescription(tr("Ripeti", "Repeat"));
                // chat D 16/11: niente scritta sotto Ripeti: lo stato si vede dal colore (blu = acceso) e dall'icona («1»)
                ctl.addView(withLabel(c, repeat, null, BTN), Ui.margins(new LinearLayout.LayoutParams(-2, -2), dp(GAP), 0, 0, 0));
            }
            addView(ctl, new LinearLayout.LayoutParams(-1, -2));
        }

        /** Pulsante con una riga sotto (per "tutto / brano / off" sotto Ripeti); allinea i centri dei tondi. */
        private View withLabel(Context c, View btn, TextView label, int size) {
            LinearLayout col = Ui.column(c);
            col.setGravity(Gravity.CENTER_HORIZONTAL);
            int slot = BIG;
            col.setPadding(0, dp((slot - size) / 2f), 0, 0);
            col.addView(btn, new LinearLayout.LayoutParams(dp(size), dp(size)));
            TextView l = label != null ? label : Ui.text(c, "", 15, SUB, Ui.REGULAR);
            l.setGravity(Gravity.CENTER);
            col.addView(l, Ui.margins(new LinearLayout.LayoutParams(-2, dp(20)), 0, dp((slot - size) / 2f + 4), 0, 0));
            if (label == null) l.setVisibility(INVISIBLE);
            return col;
        }

        void update(MediaClient.State m, int icon, String header, String albumLine) {
            if (!Integer.valueOf(icon).equals(hdrIcon.getTag())) { hdrIcon.setTag(icon); hdrIcon.setImageResource(icon); }
            setT(hdr, header);
            String tt = m.title == null ? "" : m.title.trim();
            String newTitle = tt.isEmpty() ? NewHomeView.sourceLabel(m.source) : tt;
            String sub = m.subtitle == null ? "" : m.subtitle.trim();
            if (sub.isEmpty() && !m.playing) sub = tr("In pausa", "Paused");
            // chat D 16/11: l'album della cartella non si ripete se c'è già nella riga «Artista · Album»
            boolean dupAlbum = albumLine != null && !albumLine.isEmpty()
                    && sub.toLowerCase(java.util.Locale.ROOT).contains(albumLine.trim().toLowerCase(java.util.Locale.ROOT));
            String[] texts = {newTitle, sub, albumLine == null ? "" : albumLine,
                    albumLine == null || albumLine.isEmpty() || dupAlbum ? "" : "1"};
            // chat D 24/11 (utente: «cambio brano animato»): brano nuovo = il titolo vecchio scivola via verso il lato
            // del tasto premuto ed entra il nuovo dall'altro lato; il primo brano mostrato compare senza animazione
            boolean changed = shownTitle != null && !shownTitle.equals(newTitle) && isShown();
            if (sliding) pending = texts;
            else if (changed) slide(texts);
            else showTexts(texts);
            boolean p = m.durationMs > 0 && m.positionMs >= 0;
            int vis = p ? VISIBLE : INVISIBLE;
            if (progBox.getVisibility() != vis) { progBox.setVisibility(vis); times.setVisibility(vis); }
            durMs = p ? m.durationMs : 0;
            if (p && !seeking) {
                prog.setValue(Math.min(1f, m.positionMs / (float) m.durationMs));
                setT(pos, time(m.positionMs));
                setT(dur, time(m.durationMs));
            }
            int pi = m.playing ? R.drawable.ic_pause : R.drawable.ic_play;
            if (!Integer.valueOf(pi).equals(playIv.getTag())) { playIv.setTag(pi); playIv.setImageResource(pi); }
            if (usb) showModes(m.usbMode);
        }

        private boolean scaleLogged;

        private void showTexts(String[] t) {
            if (!scaleLogged) {
                scaleLogged = true;
                try {
                    float sc = android.provider.Settings.Global.getFloat(getContext().getContentResolver(),
                            android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f);
                    com.mg4.launcher.svc.Diag.put("ui.animazioni", "scala di sistema " + sc + (sc == 0f ? " (spente: il lettore anima a fotogrammi)" : ""));
                } catch (RuntimeException e) {
                    com.mg4.launcher.svc.Diag.put("ui.animazioni", "scala non letta: " + e);
                }
            }
            shownTitle = t[0];
            setT(title, t[0]);
            setT(artist, t[1]);
            setT(album, t[2]);
            album.setVisibility(t[3].isEmpty() ? GONE : VISIBLE);
        }

        private static final long OUT_MS = 200, IN_MS = 340;
        /** fotogramma dell'animazione in corso (tolto in onDetachedFromWindow) */
        private Runnable slideFrame;

        /**
         * uscita 200 ms verso il lato del tasto, poi i testi nuovi entrano dall'altro lato in 340 ms.
         * 25/11: fatta a fotogrammi con l'orologio (postOnAnimation) e non con ViewPropertyAnimator: sull'unità
         * dell'auto la scala animazioni di sistema può essere 0 e Android salta subito alla fine (nella 1.0.2.51
         * l'utente non vedeva nessuna animazione).
         */
        private void slide(String[] t) {
            sliding = true;
            pending = t;
            final int dir = skipDir;
            skipDir = 1;   // il cambio da solo (fine del brano) va «avanti»
            final float d = dp(240);
            final View[] vs = {title, artist, album};
            final long start = SystemClock.uptimeMillis();
            final boolean[] swapped = {false};
            slideFrame = new Runnable() {
                @Override
                public void run() {
                    long el = SystemClock.uptimeMillis() - start;
                    float tx, al;
                    if (el < OUT_MS) {
                        float f = el / (float) OUT_MS;
                        f = f * f;   // accelera
                        tx = -dir * d * f;
                        al = 1f - f;
                    } else {
                        if (!swapped[0]) {
                            swapped[0] = true;
                            if (pending != null) showTexts(pending);
                            pending = null;
                        }
                        float g = Math.min(1f, (el - OUT_MS) / (float) IN_MS);
                        g = 1f - (1f - g) * (1f - g);   // rallenta
                        tx = dir * d * (1f - g);
                        al = g;
                    }
                    for (View v : vs) {
                        v.setTranslationX(tx);
                        v.setAlpha(al);
                    }
                    if (el < OUT_MS + IN_MS) {
                        title.postOnAnimation(this);
                        return;
                    }
                    slideFrame = null;
                    sliding = false;
                    String[] late = pending;   // un altro cambio arrivato durante l'animazione
                    if (late != null) {
                        pending = null;
                        if (!late[0].equals(shownTitle)) slide(late);
                        else showTexts(late);
                    }
                }
            };
            title.postOnAnimation(slideFrame);
        }

        /** avviso del tasto mostrato adesso (uno solo alla volta) */
        private TextView bubble;

        /**
         * Avviso sopra il tasto toccato (25/11, utente: «in trasparenza, coerente col tema, sopra il tasto stesso»):
         * vetro del tema ({@link NewHomeView#glass}, segue giorno e notte), centrato sul tasto, 12 dp sopra; dentro lo
         * schermo con 16 dp di margine; compare in 160 ms, resta 1,6 s, sparisce in 220 ms.
         */
        private void hint(View anchor, String text) {
            FrameLayout root = home.overlayRoot();
            if (root == null || anchor == null || !anchor.isAttachedToWindow()) return;
            Context c = getContext();
            if (bubble != null && bubble.getParent() == root) root.removeView(bubble);
            TextView b = Ui.text(c, text, 22, WHITE, Ui.MEDIUM);
            b.setSingleLine(true);
            b.setGravity(Gravity.CENTER);
            b.setPadding(dp(24), dp(12), dp(24), dp(12));
            b.setBackground(NewHomeView.glass(c, 22));
            b.setClickable(false);
            b.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
            int w = b.getMeasuredWidth(), hgt = b.getMeasuredHeight();
            int[] a = new int[2], r = new int[2], me = new int[2];
            anchor.getLocationInWindow(a);
            root.getLocationInWindow(r);
            getLocationInWindow(me);
            // centrato sul tasto, ma dentro il pannello del brano con 16 dp di margine (25/11: usciva a destra)
            int x = a[0] - r[0] + anchor.getWidth() / 2 - w / 2;
            int minX = me[0] - r[0] + dp(16), maxX = me[0] - r[0] + getWidth() - w - dp(16);
            x = Math.max(minX, Math.min(maxX, x));
            // 12 dp sopra il tasto più alto della fila (il Play è più grande e può stare sotto l'avviso)
            int top = a[1];
            View playBtn = (View) playIv.getParent();
            if (playBtn != null) {
                int[] pb = new int[2];
                playBtn.getLocationInWindow(pb);
                top = Math.min(top, pb[1]);
            }
            int y = Math.max(dp(16), top - r[1] - hgt - dp(12));
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
            lp.leftMargin = x;
            lp.topMargin = y;
            b.setAlpha(0f);
            b.setTranslationY(dp(8));
            root.addView(b, lp);
            bubble = b;
            // il vetro è trasparente: la riga dei tempi sotto l'avviso si attenua, così non si legge attraverso
            times.animate().alpha(0.12f).setDuration(160).start();
            b.animate().alpha(1f).translationY(0f).setDuration(160).start();
            b.postDelayed(() -> b.animate().alpha(0f).setDuration(220).withEndAction(() -> {
                if (b.getParent() == root) root.removeView(b);
                if (bubble == b) {
                    bubble = null;
                    times.animate().alpha(1f).setDuration(200).start();
                }
            }).start(), 1600);
        }

        @Override
        protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            if (bubble != null && bubble.getParent() instanceof ViewGroup) ((ViewGroup) bubble.getParent()).removeView(bubble);
            bubble = null;
            times.animate().cancel();
            times.setAlpha(1f);
            // pulizia: animazioni ferme e testi al loro posto
            if (slideFrame != null) title.removeCallbacks(slideFrame);
            slideFrame = null;
            for (View v : new View[]{title, artist, album}) {
                v.animate().cancel();
                v.setTranslationX(0f);
                v.setAlpha(1f);
            }
            sliding = false;
            if (pending != null) showTexts(pending);
            pending = null;
        }

        /** Barra e tempo dove si sta trascinando (1.0.1.149). */
        private void seekPreview(float f) {
            prog.setValue(f);
            setT(pos, time((long) (f * durMs)));
        }

        private int shownMode = -2;

        private void showModes(int md) {
            if (md == shownMode) return;
            shownMode = md;
            boolean sh = md == 3, rep = md == 0 || md == 1;
            NewHomeView.setChipColor((GradientDrawable) shuffle.getTag(), sh ? BLUE : CHIP);
            NewHomeView.setChipColor((GradientDrawable) repeat.getTag(), rep ? BLUE : CHIP);
            shuffle.invalidate();
            repeat.invalidate();
            ImageView ri = (ImageView) repeat.getChildAt(0);
            ri.setImageResource(md == 1 ? R.drawable.ic_repeat_one : R.drawable.ic_repeat);
            ri.setColorFilter(WHITE);
            repeat.setContentDescription(md == 0 ? tr("Ripeti: tutto", "Repeat: all") : md == 1 ? tr("Ripeti: brano", "Repeat: one")
                    : tr("Ripeti: spento", "Repeat: off"));
            shuffle.setAlpha(md < 0 ? 0.5f : 1f);
            repeat.setAlpha(md < 0 ? 0.5f : 1f);
        }

        private void toggleShuffle() {
            int md = lastM == null ? -1 : lastM.usbMode;
            int next = md == 3 ? 2 : 3;
            showModes(next);
            media.setUsbMode(next);
            // chat D 24/11: avviso a comparsa con lo stato scelto (prima non si capiva cosa si toccava)
            hint(shuffle, next == 3 ? tr("Casuale: acceso", "Shuffle: on") : tr("Casuale: spento", "Shuffle: off"));
        }

        /** Ripeti: tutto → brano → off → tutto (dalla modalita' casuale si passa a "tutto"). */
        private void cycleRepeat() {
            int md = lastM == null ? -1 : lastM.usbMode;
            int next = md == 0 ? 1 : md == 1 ? 2 : 0;
            showModes(next);
            media.setUsbMode(next);
            hint(repeat, next == 0 ? tr("Ripeti: tutti i brani", "Repeat: all tracks")
                    : next == 1 ? tr("Ripeti: questo brano", "Repeat: this track") : tr("Ripeti: spento", "Repeat: off"));
        }
    }

    // =========================================================================================
    // USB
    // =========================================================================================

    /**
     * Copertina del carosello USB: una cartella della chiavetta oppure, dentro una cartella aperta, una canzone.
     * 27/11 (utente): prima erano gli album del MediaStore, ma i brani scaricati hanno etichette «album» sbagliate.
     */
    private static final class Album {
        String key = "", id = "", name = "", artist = "";
        /** cartella sulla chiavetta (solo per le copertine delle cartelle) */
        String dir;
        /** true = copertina di una canzone */
        boolean song;
        final List<MediaClient.Track> tracks = new ArrayList<>();
    }

    private View usbBody() {
        if (usbBody != null) return usbBody;
        Context c = getContext();
        usbBody = Ui.row(c);
        usbLeft = new FrameLayout(c);
        usbLeft.setBackground(NewHomeView.glass(c, 30));
        carousel = new Carousel(c);
        usbLeft.addView(carousel, new FrameLayout.LayoutParams(-1, -1));
        usbMsg = Ui.text(c, "", 22, SUB, Ui.REGULAR);
        usbMsg.setGravity(Gravity.CENTER);
        usbMsg.setVisibility(GONE);
        usbLeft.addView(usbMsg, new FrameLayout.LayoutParams(-1, -1));
        // dentro una cartella: «‹ Cartelle · nome» (alto 52, al massimo 420: restano 17 px sopra la copertina grande)
        folderBack = Ui.oneLine(Ui.text(c, "", 24, WHITE, Typeface.DEFAULT_BOLD));
        folderBack.setGravity(Gravity.CENTER_VERTICAL);
        folderBack.setMaxWidth(dp(420));
        folderBack.setPadding(dp(24), 0, dp(24), 0);
        GradientDrawable fb = new GradientDrawable();
        fb.setColor(CHIP);
        fb.setCornerRadius(dp(26));
        folderBack.setBackground(fb);
        folderBack.setClickable(true);
        folderBack.setOnClickListener(v -> closeFolder());
        folderBack.setVisibility(GONE);
        usbLeft.addView(folderBack, Ui.margins(new FrameLayout.LayoutParams(-2, dp(52), Gravity.TOP | Gravity.START), dp(16), dp(10), 0, 0));
        // chat D 11/12: player a sinistra, carosello a destra
        usbNow = new Now(c, true);
        usbBody.addView(usbNow, Ui.margins(new LinearLayout.LayoutParams(dp(640), -1), 0, 0, dp(14), 0));
        usbBody.addView(usbLeft, Ui.lpWeight(0, -1, 1));
        body.addView(usbBody, new FrameLayout.LayoutParams(-1, -1));
        return usbBody;
    }

    private void setUsbView(int v) {
        usbView = v;
        topSig = "";
        if (v != USB_ALBUMS && usbPanel == null) {
            usbPanel = new UsbPanel(getContext(), Theme.glass(t), media);   // colori del vetro (testo bianco), non del tema classico
            usbPanel.setBackground(null);
            usbPanel.setPadding(dp(14), dp(14), dp(14), dp(10));
            usbLeft.addView(usbPanel, new FrameLayout.LayoutParams(-1, -1));
        }
        if (usbPanel != null) {
            usbPanel.setVisibility(v == USB_ALBUMS ? GONE : VISIBLE);
            if (v != USB_ALBUMS) {
                usbPanel.setTab(v == USB_TRACKS ? 1 : 0);
                if (lastM != null) usbPanel.onState(lastM);
            }
        }
        showAlbumsArea();
        if (lastM != null) showTop(lastM);
    }

    private void showAlbumsArea() {
        boolean alb = usbView == USB_ALBUMS;
        boolean have = !albums.isEmpty();
        carousel.setVisibility(alb && have ? VISIBLE : GONE);
        folderBack.setVisibility(alb && have && openFolder >= 0 ? VISIBLE : GONE);
        usbMsg.setVisibility(alb && !have ? VISIBLE : GONE);
        if (alb && !have) usbMsg.setText(libLoading || library == null ? tr("Lettura della chiavetta…", "Reading the USB drive…")
                : tr("Nessun brano trovato sulla chiavetta", "No tracks found on the USB drive"));
    }

    private void loadLibrary() {
        libLoading = true;
        showAlbumsArea();
        media.loadUsbLibrary(tracks -> {
            libLoading = false;
            libAt = SystemClock.uptimeMillis();
            library = tracks == null ? new ArrayList<>() : tracks;
            buildAlbums();
            if (lastM != null && mode == M_USB) updateUsb(lastM);
        });
    }

    private void buildAlbums() {
        // una copertina per cartella (27/11, utente): le etichette «album» dei brani scaricati non sono affidabili
        Map<String, Album> map = new LinkedHashMap<>();
        for (MediaClient.Track tr : library) {
            String f = tr.folder();
            Album a = map.get(f);
            if (a == null) {
                a = new Album();
                a.key = "d:" + f;
                a.dir = f;
                a.id = tr.avatar;
                String n = f.substring(f.lastIndexOf('/') + 1);
                a.name = n.isEmpty() ? tr("Chiavetta USB", "USB drive") : n;
                map.put(f, a);
            }
            a.tracks.add(tr);
        }
        albums.clear();
        albums.addAll(map.values());
        for (Album a : albums) {
            Collections.sort(a.tracks, (x, y) -> x.path.compareToIgnoreCase(y.path));
            int n = a.tracks.size();
            a.artist = n + (n == 1 ? tr(" brano", " track") : tr(" brani", " tracks"));
            if (!a.tracks.isEmpty()) a.id = a.tracks.get(0).avatar;   // copertina del MediaStore del primo brano
        }
        Collections.sort(albums, (x, y) -> x.name.compareToIgnoreCase(y.name));
        // elenco nuovo (chiavetta cambiata o riletta): la cartella aperta resta aperta se c'è ancora
        int again = -1;
        for (int i = 0; i < albums.size(); i++) if (albums.get(i).key.equals(openKey)) { again = i; break; }
        openFolder = again;
        if (again >= 0) buildSongs(albums.get(again)); else { openKey = ""; songs.clear(); }
        carousel.reset();
        showAlbumsArea();
    }

    /** una copertina per canzone della cartella aperta */
    private void buildSongs(Album folder) {
        songs.clear();
        for (MediaClient.Track tr : folder.tracks) {
            Album s = new Album();
            s.song = true;
            s.key = "t:" + tr.path;
            s.id = tr.avatar;
            s.name = cleanTitle(tr.title());
            s.artist = tr.artist == null ? "" : tr.artist;
            s.tracks.add(tr);
            songs.add(s);
        }
        setT(folderBack, "\u2039  " + tr("Cartelle", "Folders") + " \u00b7 " + folder.name);
    }

    /** copertine mostrate dal carosello: le cartelle o le canzoni della cartella aperta */
    private List<Album> items() {
        return openFolder >= 0 ? songs : albums;
    }

    /** apre la cartella ai: il carosello mostra le sue canzoni, centrato su quella che suona (se è di questa cartella) */
    private void openFolder(int ai) {
        if (ai < 0 || ai >= albums.size()) return;
        Album f = albums.get(ai);
        openFolder = ai;
        openKey = f.key;
        buildSongs(f);
        showAlbumsArea();
        carousel.open(Math.max(0, playIndex()));
    }

    /** torna alle cartelle, centrato su quella appena chiusa */
    private void closeFolder() {
        if (openFolder < 0) return;
        int was = openFolder;
        openFolder = -1;
        openKey = "";
        songs.clear();
        showAlbumsArea();
        carousel.open(was);
    }

    /** posizione nel carosello del brano che suona (-1 se non è fra le copertine mostrate) */
    private int playIndex() {
        String path = lastM == null ? "" : lastM.usbPath;
        int ai = albumOf(path);
        if (openFolder < 0) return ai;
        if (ai != openFolder) return -1;
        for (int i = 0; i < songs.size(); i++) if (songs.get(i).tracks.get(0).path.equals(path)) return i;
        return -1;
    }

    /**
     * Titolo senza il nome del sito da cui è stato scaricato il brano (27/11, utente): «X2Download.app - Canzone»
     * diventa «Canzone». Se dopo il taglio non resta niente si tiene il titolo intero.
     */
    static String cleanTitle(String t) {
        if (t == null) return "";
        String c = SITE_PREFIX.matcher(t).replaceFirst("").trim();
        return c.isEmpty() ? t : c;
    }

    private static final java.util.regex.Pattern SITE_PREFIX = java.util.regex.Pattern.compile(
            "^\\s*(x2download|y2mate|ytmp3|savefrom|ssyoutube|mp3juices|yt1s|onlymp3|ytbsave|notube|flvto|y2down)"
                    + "\\s*\\.\\s*[a-z]{2,4}\\s*[-\u2013\u2014_|:]+\\s*",
            java.util.regex.Pattern.CASE_INSENSITIVE);

    private int albumOf(String path) {
        if (path == null || path.isEmpty()) return -1;
        for (int i = 0; i < albums.size(); i++) for (MediaClient.Track tr : albums.get(i).tracks) if (tr.path.equals(path)) return i;
        return -1;
    }

    private void updateUsb(MediaClient.State m) {
        long now = SystemClock.uptimeMillis();
        if (!libLoading) {
            boolean have = library != null && !library.isEmpty();
            if (library == null || (!have && now - libAt > 10_000)) loadLibrary();
            else if (have && !m.usbPath.isEmpty() && albumOf(m.usbPath) < 0 && now - libAt > 10_000) loadLibrary();   // chiavetta cambiata
        }
        int ai = albumOf(m.usbPath);
        String header = tr("Chiavetta USB", "USB drive");
        String albumLine = "";
        if (ai >= 0) {
            Album a = albums.get(ai);
            int k = 0;
            for (int i = 0; i < a.tracks.size(); i++) if (a.tracks.get(i).path.equals(m.usbPath)) { k = i; break; }
            header += " · " + (k + 1) + tr(" di ", " of ") + a.tracks.size();
            albumLine = a.name;
        }
        usbNow.update(m, R.drawable.ic_src_usb, header, albumLine);
        showAlbumsArea();
        if (usbView == USB_ALBUMS) carousel.follow(playIndex());
        else if (usbPanel != null) usbPanel.onState(m);
    }

    private static synchronized ExecutorService artExec() {
        if (artExec == null) artExec = Executors.newSingleThreadExecutor(r -> {
            Thread th = new Thread(r, "mg4-copertine");
            th.setDaemon(true);
            th.setPriority(Thread.MIN_PRIORITY);
            return th;
        });
        return artExec;
    }

    /**
     * Copertina dell'album: dalla cache, altrimenti letta su un thread a parte (MediaStore; se manca, immagine nel
     * primo brano o cover.jpg della cartella) e poi si ridisegna il carosello.
     */
    private Bitmap art(Album a) {
        final String key = a.key;
        Bitmap b = ART.get(key);
        if (b != null || NO_ART.contains(key)) return b;
        NO_ART.add(key);   // in lettura (o senza copertina): non chiederla due volte
        final String id = a.id, first = a.tracks.isEmpty() ? "" : a.tracks.get(0).path, dir = a.dir;
        final int want = dp(300);
        artExec().execute(() -> {
            Bitmap bmp = null;
            try {
                if (dir != null) bmp = folderImage(dir, want);   // cartella: prima cover.jpg / folder.jpg
                if (bmp == null) bmp = shrink(media.usbAlbumArt(id), want);
                if (bmp == null && !first.isEmpty()) bmp = embeddedArt(first, want);   // sullo stesso thread, uno alla volta
            } catch (Throwable ignored) {
                // copertina non leggibile: resta quella di serie
            }
            if (bmp != null) {
                ART.put(key, bmp);          // la cache è condivisa: resta anche se la schermata nel frattempo si chiude
                NO_ART.remove(key);
                post(() -> { if (carousel != null) carousel.bind(); });
            }
        });
        return null;
    }

    /** riduce la copertina al lato massimo richiesto (le copertine del MediaStore possono essere grandi) */
    private static Bitmap shrink(Bitmap b, int max) {
        if (b == null) return null;
        int w = b.getWidth(), h = b.getHeight(), m = Math.max(w, h);
        if (m <= max || m <= 0) return b;
        float f = max / (float) m;
        Bitmap out = Bitmap.createScaledBitmap(b, Math.max(1, Math.round(w * f)), Math.max(1, Math.round(h * f)), true);
        if (out != b) b.recycle();
        return out;
    }

    /** immagine dentro il brano, poi cover.jpg / folder.jpg della cartella (sul thread delle copertine) */
    private static Bitmap embeddedArt(String path, int want) {
        Bitmap bmp = null;
        if (new java.io.File(path).canRead()) {
            android.media.MediaMetadataRetriever r = new android.media.MediaMetadataRetriever();
            try {
                r.setDataSource(path);
                byte[] pic = r.getEmbeddedPicture();
                if (pic != null) bmp = decodeSampled(null, pic, want);
            } catch (Throwable ignored) {
                // file senza copertina o non leggibile: resta quella di serie
            } finally {
                try { r.release(); } catch (Throwable ignored) { /* già rilasciato */ }
            }
        }
        if (bmp == null && path.lastIndexOf('/') > 0) return folderImage(path.substring(0, path.lastIndexOf('/')), want);
        return shrink(bmp, want);
    }

    /** cover.jpg / folder.jpg della cartella (sul thread delle copertine), null se non c'è */
    private static Bitmap folderImage(String dir, int want) {
        Bitmap bmp = null;
        for (String n : new String[]{"cover.jpg", "folder.jpg", "Cover.jpg", "Folder.jpg", "cover.png", "front.jpg"}) {
            java.io.File f = new java.io.File(dir, n);
            if (f.canRead()) { bmp = decodeSampled(f.getPath(), null, want); if (bmp != null) break; }
        }
        return shrink(bmp, want);
    }

    private static Bitmap decodeSampled(String file, byte[] bytes, int want) {
        android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        if (file != null) android.graphics.BitmapFactory.decodeFile(file, o);
        else android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.length, o);
        int side = Math.min(o.outWidth, o.outHeight), sample = 1;
        if (side <= 0) return null;
        while (side / (sample * 2) >= want) sample *= 2;
        o = new android.graphics.BitmapFactory.Options();
        o.inSampleSize = sample;
        return file != null ? android.graphics.BitmapFactory.decodeFile(file, o) : android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.length, o);
    }

    /**
     * Carosello degli album: 5 copertine, quella al centro grande; frecce, trascinamento, tocco per suonare.
     * 27/11 (utente: «quando passo col dito non c'è uno scorrimento morbido»): le copertine seguono il dito, poi con
     * l'inerzia si fermano centrate su un album con un'animazione morbida; anche le frecce scorrono animate.
     * La posizione è un numero con la virgola ({@link #pos}): ogni copertina prende spostamento, scala e trasparenza
     * dalla sua distanza dal centro. Si muovono solo proprietà di disegno (translation, scale, alpha, Z): niente
     * misure né oggetti nuovi a ogni fotogramma. Animazione a fotogrammi con l'orologio (postOnAnimation) e non con
     * ValueAnimator: sull'unità dell'auto la scala animazioni di sistema può essere 0 (vedi «ui.animazioni»).
     */
    private final class Carousel extends LinearLayout {
        /** 5 copertine visibili + 2 che entrano ed escono dai lati */
        private static final int SLOTS = 7;
        /** lato della copertina centrale (dp): le altre sono la stessa vista ridotta con la scala */
        private static final int FULL = 300;
        /** passo fra due album (dp): distanza fra la copertina centrale e la vicina, come prima (150 + 12 + 105) */
        private static final int STEP = 267;
        // per distanza dal centro 0, 1, 2, 3: spostamento (dp), scala, trasparenza (come le misure 300/210/150 di prima)
        private final float[] offX = {0f, 267f, 459f, 590f};
        private final float[] scl = {1f, 0.7f, 0.5f, 0.36f};
        private final float[] alp = {1f, 0.7f, 0.4f, 0f};
        private final FrameLayout stage;
        private final FrameLayout[] slots = new FrameLayout[SLOTS];
        private final ImageView[] imgs = new ImageView[SLOTS];
        private final TextView[] names = new TextView[SLOTS];
        private final TextView[] subs = new TextView[SLOTS];
        /** cosa mostra ogni copertina (per ridisegnarla solo quando cambia) */
        private final Album[] slotAlbum = new Album[SLOTS];
        private final Bitmap[] slotArt = new Bitmap[SLOTS];
        private final String[] slotTitle = new String[SLOTS];
        private final int[] slotAi = new int[SLOTS];
        private final FrameLayout left, right;
        private final View leftIcon, rightIcon;
        /** album al centro, con la parte frazionaria mentre scorre */
        private float pos;
        /** album dove il carosello si ferma */
        private int center;
        /** album in riproduzione (-1 = nessuno) */
        private int playAi = -1;
        private boolean placed;
        private long touchedAt;
        // dito
        private final int slop;
        private final float minFling, maxFling;
        private VelocityTracker vt;
        private float downX, downPos;
        private boolean dragging, layers;
        // animazione a fotogrammi (tolta in onDetachedFromWindow e quando la vista si nasconde)
        private boolean animating;
        private float animFrom, animTo;
        private long animStart;
        private int animMs;
        private View nudgeView;
        private int nudgeDir;
        private long nudgeStart;
        private final Runnable frame = this::onFrame;

        Carousel(Context c) {
            super(c);
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            setPadding(dp(4), 0, dp(4), 0);
            ViewConfiguration vc = ViewConfiguration.get(c);
            slop = vc.getScaledTouchSlop() * 2;
            minFling = vc.getScaledMinimumFlingVelocity();
            maxFling = vc.getScaledMaximumFlingVelocity();
            left = arrow(c, R.drawable.ic_chev_left, -1);
            leftIcon = left.getChildAt(0);
            addView(left, new LinearLayout.LayoutParams(dp(64), dp(120)));
            stage = new FrameLayout(c);   // ritaglia le copertine che escono ai lati (sotto le frecce)
            addView(stage, Ui.lpWeight(0, -1, 1));
            for (int i = 0; i < SLOTS; i++) {
                final int k = i;
                FrameLayout s = new FrameLayout(c);
                s.setClipToOutline(true);
                ImageView iv = new ImageView(c);
                iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                s.addView(iv, new FrameLayout.LayoutParams(-1, -1));
                LinearLayout tx = Ui.column(c);
                tx.setGravity(Gravity.CENTER);
                tx.setPadding(dp(16), 0, dp(16), 0);
                // 44 sp sulla copertina grande: ridotta a 0,7 / 0,5 diventa ~31 / ~22 (prima 28,6 / 20,4; al centro 48)
                TextView nm = Ui.text(c, "", 44, WHITE, Typeface.DEFAULT_BOLD);
                nm.setGravity(Gravity.CENTER);
                nm.setMaxLines(2);
                nm.setEllipsize(TextUtils.TruncateAt.END);
                tx.addView(nm, new LinearLayout.LayoutParams(-1, -2));
                TextView sb = Ui.oneLine(Ui.text(c, "", 20, SUB, Ui.REGULAR));
                sb.setGravity(Gravity.CENTER);
                tx.addView(sb, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(8), 0, 0));
                s.addView(tx, new FrameLayout.LayoutParams(-1, -1));
                s.setClickable(true);
                s.setOnClickListener(v -> tap(k));
                s.setVisibility(INVISIBLE);
                slots[i] = s;
                imgs[i] = iv;
                names[i] = nm;
                subs[i] = sb;
                slotAi[i] = -1;
                stage.addView(s, new FrameLayout.LayoutParams(dp(FULL), dp(FULL), Gravity.CENTER));
            }
            right = arrow(c, R.drawable.ic_chev_right, 1);
            rightIcon = right.getChildAt(0);
            addView(right, new LinearLayout.LayoutParams(dp(64), dp(120)));
        }

        private FrameLayout arrow(Context c, int res, int dir) {
            FrameLayout f = new FrameLayout(c);
            f.setBackground(Ui.pressable(c, 0, 24, t));
            f.addView(Ui.icon(c, res, 0xD9FFFFFF, 56), new FrameLayout.LayoutParams(dp(56), dp(56), Gravity.CENTER));
            f.setClickable(true);
            f.setOnClickListener(v -> step(dir));
            return f;
        }

        void reset() {
            stopAnim();
            placed = false;
            playAi = playIndex();
            center = Math.max(0, Math.min(center, items().size() - 1));
            pos = center;
            bind();
        }

        /** Segue l'album in riproduzione, se l'utente non sta sfogliando. */
        void follow(int ai) {
            playAi = ai;
            if (ai >= 0 && !dragging && (!placed || SystemClock.uptimeMillis() - touchedAt > 20_000)) {
                boolean first = !placed;
                placed = true;
                if (ai != center) {
                    if (first) jumpTo(ai); else animateTo(ai, 0f);
                    return;
                }
            }
            if (ai < 0) placed = true;
            // brano cambiato: la copertina senza immagine dell'album che suona mostra il titolo nuovo
            bind();
        }

        void step(int d) {
            touchedAt = SystemClock.uptimeMillis();
            int from = animating ? Math.round(animTo) : Math.round(pos);
            int n = Math.max(0, Math.min(items().size() - 1, from + d));
            nudge(d < 0 ? leftIcon : rightIcon, d < 0 ? -1 : 1);
            if (n != from || pos != n) animateTo(n, 0f);
        }

        private void tap(int k) {
            int ai = slotAi[k];
            if (ai < 0 || ai >= items().size()) return;
            touchedAt = SystemClock.uptimeMillis();
            if (ai != Math.round(pos)) { animateTo(ai, 0f); return; }
            if (animating) return;
            // cartella: si apre (27/11, utente); canzone: suona da lì e poi continua con la cartella
            if (openFolder < 0) { openFolder(ai); return; }
            if (lastM != null && playAi == ai) {
                if (!lastM.playing) media.playPause();
                return;
            }
            media.playUsb(albums.get(openFolder).tracks, ai);
        }

        /** nuovo elenco (cartella aperta o chiusa): copertine ridisegnate e carosello fermo su ai */
        void open(int ai) {
            stopAnim();
            java.util.Arrays.fill(slotAlbum, null);
            playAi = playIndex();
            placed = true;
            touchedAt = SystemClock.uptimeMillis();
            jumpTo(ai);
        }

        /** ridisegna (copertine caricate, brano cambiato, elenco nuovo) senza fermare lo scorrimento */
        void bind() {
            int n = items().size();
            if (!dragging && !animating) {
                center = n == 0 ? 0 : Math.max(0, Math.min(center, n - 1));
                pos = center;
            }
            place();   // fill() ricontrolla copertine arrivate nel frattempo e titolo del brano
        }

        private void jumpTo(int ai) {
            stopAnim();
            center = Math.max(0, Math.min(ai, items().size() - 1));
            pos = center;
            place();
        }

        /** posiziona le copertine per la posizione attuale (ogni fotogramma: solo proprietà di disegno) */
        private void place() {
            int n = items().size();
            int c0 = Math.round(pos);
            float u = dp(STEP) / (float) STEP;   // px per dp
            for (int j = 0; j < SLOTS; j++) {
                // album in questa copertina: nella finestra c0-3..c0+3 ogni album ha la sua copertina (ai mod 7),
                // così scorrendo si ridisegna solo quella che entra dal lato
                int ai = c0 - 3 + Math.floorMod(j - (c0 - 3), SLOTS);
                FrameLayout s = slots[j];
                if (ai < 0 || ai >= n) {
                    slotAi[j] = -1;
                    if (s.getVisibility() != INVISIBLE) s.setVisibility(INVISIBLE);
                    continue;
                }
                slotAi[j] = ai;
                fill(j, items().get(ai), ai);
                float d = ai - pos, ad = Math.min(3f, Math.abs(d));
                int i0 = Math.min(2, (int) ad);
                float f = ad - i0;
                float ox = offX[i0] + (offX[i0 + 1] - offX[i0]) * f;
                float sc = scl[i0] + (scl[i0 + 1] - scl[i0]) * f;
                float al = alp[i0] + (alp[i0 + 1] - alp[i0]) * f;
                s.setTranslationX((d < 0 ? -ox : ox) * u);
                s.setScaleX(sc);
                s.setScaleY(sc);
                s.setAlpha(al);
                // la copertina più vicina al centro sta sopra; ombra piena solo al centro
                s.setTranslationZ(dp(10) * Math.max(0f, 1f - ad) + (3f - ad) * u);
                // sottotitolo (artista o album) solo vicino al centro
                subs[j].setAlpha(Math.max(0f, 1f - ad * 2f));   // setAlpha non fa niente se il valore è uguale
                int vis = al <= 0.01f ? INVISIBLE : VISIBLE;
                if (s.getVisibility() != vis) s.setVisibility(vis);
            }
            // frecce: si accendono e spengono seguendo la posizione
            left.setAlpha(0.3f + 0.7f * Math.max(0f, Math.min(1f, pos)));
            right.setAlpha(0.3f + 0.7f * Math.max(0f, Math.min(1f, n - 1 - pos)));
        }

        /** contenuto di una copertina: si cambia solo se cambia album, immagine o titolo del brano */
        private void fill(int j, Album a, int ai) {
            Bitmap b = art(a);   // solo una lettura dalla cache (la prima volta avvia il caricamento in sottofondo)
            // copertina senza immagine: cartella = nome e numero di brani (44 sp); canzone = titolo (34 sp, fino a
            // 3 righe) e sotto l'artista
            String tt = b == null && a.song ? a.name : "";
            if (slotAlbum[j] == a && slotArt[j] == b && tt.equals(slotTitle[j])) return;
            FrameLayout s = slots[j];
            if (slotAlbum[j] != a) s.setBackground(gradientFor(a.name, dp(26)));
            slotAlbum[j] = a;
            slotArt[j] = b;
            slotTitle[j] = tt;
            if (b != null) {
                imgs[j].setImageBitmap(b);
                imgs[j].setVisibility(VISIBLE);
                names[j].setVisibility(GONE);
                subs[j].setVisibility(GONE);
            } else {
                imgs[j].setImageBitmap(null);
                imgs[j].setVisibility(GONE);
                names[j].setVisibility(VISIBLE);
                if (!tt.isEmpty()) {
                    names[j].setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 34);
                    names[j].setMaxLines(3);
                    names[j].setText(tt);
                    subs[j].setText(a.artist);
                    subs[j].setVisibility(a.artist.isEmpty() ? GONE : VISIBLE);
                } else {
                    names[j].setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 44);
                    names[j].setMaxLines(2);
                    names[j].setText(a.name);
                    subs[j].setText(a.artist);
                    subs[j].setVisibility(a.artist.isEmpty() ? GONE : VISIBLE);
                }
            }
        }

        // ---------------------------------------------------------------------------------------------
        // animazione

        /** scorre fino all'album ai; v = velocità del dito in album al secondo (0 = da fermo) */
        private void animateTo(int ai, float v) {
            int n = items().size();
            if (n == 0) return;
            ai = Math.max(0, Math.min(ai, n - 1));
            center = ai;
            touchedAt = SystemClock.uptimeMillis();
            float dist = ai - pos;
            if (!isShown() || !isAttachedToWindow() || Math.abs(dist) < 0.002f) { jumpTo(ai); return; }
            // da molto lontano (es. album in riproduzione in fondo all'elenco) si parte da 3 album prima
            if (Math.abs(dist) > 6f) { pos = ai - Math.signum(dist) * 3f; dist = ai - pos; }
            int ms;
            if (v != 0f && Math.signum(v) == Math.signum(dist))
                ms = Math.round(3000f * Math.abs(dist) / Math.abs(v));   // parte alla velocità del dito (pendenza 3·d/T)
            else ms = Math.round(280f + 120f * Math.abs(dist));
            animMs = Math.max(240, Math.min(760, ms));
            animFrom = pos;
            animTo = ai;
            animStart = SystemClock.uptimeMillis();
            if (!animating) {
                animating = true;
                setLayers(true);
                postOnAnimation(frame);
            }
        }

        /** piccola spinta della freccia premuta verso il suo lato (220 ms) */
        private void nudge(View icon, int dir) {
            if (!isShown()) return;
            if (nudgeView != null && nudgeView != icon) nudgeView.setTranslationX(0f);
            nudgeView = icon;
            nudgeDir = dir;
            nudgeStart = SystemClock.uptimeMillis();
            if (!animating) postOnAnimation(frame);
        }

        private void onFrame() {
            long now = SystemClock.uptimeMillis();
            if (animating) {
                float tt = Math.min(1f, (now - animStart) / (float) animMs);
                float k = 1f - tt;
                pos = animFrom + (animTo - animFrom) * (1f - k * k * k);   // frenata morbida (cubica)
                if (tt >= 1f) {
                    pos = animTo;
                    animating = false;
                    setLayers(false);
                }
                place();
            }
            if (nudgeView != null) {
                float tt = Math.min(1f, (now - nudgeStart) / 220f);
                nudgeView.setTranslationX(nudgeDir * dp(8) * (float) Math.sin(Math.PI * tt));
                if (tt >= 1f) { nudgeView.setTranslationX(0f); nudgeView = null; }
            }
            if (animating || nudgeView != null) postOnAnimation(frame);
        }

        /** ferma l'animazione e mette il carosello al suo posto finale */
        private void stopAnim() {
            removeCallbacks(frame);
            if (animating) {
                animating = false;
                pos = animTo;
            }
            if (nudgeView != null) { nudgeView.setTranslationX(0f); nudgeView = null; }
            setLayers(false);
        }

        /** livello hardware sulle copertine solo mentre si muovono (trasparenza e scala senza ridisegnarle) */
        private void setLayers(boolean on) {
            if (layers == on) return;
            layers = on;
            for (FrameLayout s : slots) s.setLayerType(on ? LAYER_TYPE_HARDWARE : LAYER_TYPE_NONE, null);
        }

        // ---------------------------------------------------------------------------------------------
        // dito

        @Override
        public boolean dispatchTouchEvent(MotionEvent ev) {
            if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
                if (vt == null) vt = VelocityTracker.obtain(); else vt.clear();
            }
            if (vt != null) vt.addMovement(ev);
            return super.dispatchTouchEvent(ev);
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent ev) {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = ev.getX();
                    dragging = false;
                    // il dito sulle copertine ferma il carosello che scorre e lo riprende in mano (le frecce no:
                    // premute di seguito aggiungono un album ciascuna)
                    if (animating && downX >= stage.getLeft() && downX < stage.getRight()) {
                        removeCallbacks(frame);
                        animating = false;
                        startDrag(ev.getX());
                        return true;
                    }
                    return false;
                case MotionEvent.ACTION_MOVE:
                    if (Math.abs(ev.getX() - downX) > slop) { startDrag(ev.getX()); return true; }
                    return false;
                default:
                    return false;
            }
        }

        private void startDrag(float x) {
            dragging = true;
            downX = x;          // riparte da qui: niente salto della soglia
            downPos = pos;
            touchedAt = SystemClock.uptimeMillis();
            setLayers(true);
            if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
        }

        @Override
        public boolean onTouchEvent(MotionEvent ev) {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = ev.getX();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (!dragging) {
                        if (Math.abs(ev.getX() - downX) <= slop) return true;
                        startDrag(ev.getX());
                    }
                    int n = items().size();
                    float p = downPos - (ev.getX() - downX) / dp(STEP);
                    // oltre il primo e l'ultimo album resiste (elastico), al massimo 0,35 album
                    float lo = 0f, hi = Math.max(0, n - 1);
                    if (p < lo) p = lo - Math.min(0.35f, (lo - p) * 0.4f);
                    else if (p > hi) p = hi + Math.min(0.35f, (p - hi) * 0.4f);
                    pos = p;
                    touchedAt = SystemClock.uptimeMillis();
                    place();
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    boolean was = dragging;
                    dragging = false;
                    float v = 0f;
                    if (vt != null && ev.getActionMasked() == MotionEvent.ACTION_UP) {
                        vt.computeCurrentVelocity(1000, maxFling);
                        float vx = vt.getXVelocity();
                        if (Math.abs(vx) >= minFling) v = -vx / dp(STEP);   // album al secondo
                    }
                    if (was || pos != Math.round(pos)) {
                        // inerzia: dove arriverebbe il carosello lanciato (al massimo 6 album), poi si aggancia
                        int target = Math.round(pos + Math.max(-6f, Math.min(6f, v * 0.25f)));
                        if (target == Math.round(pos) && Math.abs(v) > 2.5f && Math.abs(target - pos) < 0.5f)
                            target += v > 0 ? 1 : -1;   // lancio corto ma deciso: almeno un album
                        if (!was) target = center;
                        animateTo(target, v);
                        if (!animating) setLayers(false);
                    }
                    return true;
                default:
                    return true;
            }
        }

        // ---------------------------------------------------------------------------------------------
        // pulizia: animazione ferma quando la vista si nasconde o si chiude

        @Override
        protected void onVisibilityChanged(View changedView, int visibility) {
            super.onVisibilityChanged(changedView, visibility);
            if (visibility != VISIBLE && (animating || nudgeView != null)) { stopAnim(); place(); }
        }

        @Override
        protected void onWindowVisibilityChanged(int visibility) {
            super.onWindowVisibilityChanged(visibility);
            if (visibility != VISIBLE && (animating || nudgeView != null)) { stopAnim(); place(); }
        }

        @Override
        protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            stopAnim();
            dragging = false;
            if (vt != null) { vt.recycle(); vt = null; }
            place();
        }
    }

    // =========================================================================================
    // Bluetooth / Online con brano
    // =========================================================================================

    private View extBody() {
        if (extBody != null) return extBody;
        Context c = getContext();
        extBody = Ui.row(c);
        FrameLayout left = new FrameLayout(c);
        left.setBackground(NewHomeView.glass(c, 30));
        extCover = new FrameLayout(c);
        extCover.setClipToOutline(true);
        extCover.setElevation(dp(10));
        extCoverTx = Ui.text(c, "", 52, WHITE, Typeface.DEFAULT_BOLD);
        extCoverTx.setGravity(Gravity.CENTER);
        extCoverTx.setMaxLines(3);
        extCoverTx.setEllipsize(TextUtils.TruncateAt.END);
        extCoverTx.setPadding(dp(20), 0, dp(20), 0);
        extCover.addView(extCoverTx, new FrameLayout.LayoutParams(-1, -1));
        extArt = new ImageView(c);
        extArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
        extArt.setVisibility(GONE);
        extCover.addView(extArt, new FrameLayout.LayoutParams(-1, -1));
        left.addView(extCover, new FrameLayout.LayoutParams(dp(340), dp(340), Gravity.CENTER));
        // chat D 11/12: player a sinistra, copertina a destra
        extNow = new Now(c, false);
        extBody.addView(extNow, Ui.margins(new LinearLayout.LayoutParams(dp(640), -1), 0, 0, dp(14), 0));
        extBody.addView(left, Ui.lpWeight(0, -1, 1));
        body.addView(extBody, new FrameLayout.LayoutParams(-1, -1));
        return extBody;
    }

    private void updateExt(MediaClient.State m) {
        boolean bt = mode == M_BT;
        boolean proj = mode == M_PROJ;
        String srcName = proj ? projName(m) : onlineName();
        String header = bt ? "Bluetooth · " + btDevice(m) : srcName;
        extNow.update(m, bt ? R.drawable.ic_bluetooth : proj ? R.drawable.ic_smartphone : R.drawable.ic_src_online, header, "");
        String who = m.subtitle != null && !m.subtitle.trim().isEmpty() ? m.subtitle.trim() : m.title == null ? "" : m.title.trim();
        String key = mode + "|" + who + "|" + (m.art == null ? 0 : System.identityHashCode(m.art));
        if (!key.equals(extCoverKey)) {
            extCoverKey = key;
            extCover.setBackground(gradientFor(who.isEmpty() ? (bt ? "Bluetooth" : proj ? srcName : "Online") : who, dp(26)));
            extCoverTx.setText(who.isEmpty() ? (bt ? "Bluetooth" : srcName) : who);
            // copertina vera se c'e' (MediaClient.State.art), altrimenti la tessera colorata con il nome
            extArt.setImageBitmap(m.art);
            extArt.setVisibility(m.art != null ? VISIBLE : GONE);
            extCoverTx.setVisibility(m.art != null ? INVISIBLE : VISIBLE);
        }
    }

    // =========================================================================================
    // Scheda "vuota": Online senza brano, CarPlay / Android Auto, nessuna sorgente
    // =========================================================================================

    private View emptyBody() {
        if (emptyBody != null) return emptyBody;
        Context c = getContext();
        emptyBody = Ui.column(c);
        emptyBody.setGravity(Gravity.CENTER);
        emptyBody.setBackground(NewHomeView.glass(c, 30));
        emptyBody.setPadding(dp(60), dp(20), dp(60), dp(20));
        emptyIcon = Ui.icon(c, R.drawable.ic_src_online, WHITE, 84);
        emptyBody.addView(emptyIcon, new LinearLayout.LayoutParams(dp(84), dp(84)));
        emptyTitle = Ui.oneLine(Ui.text(c, "", 36, WHITE, Ui.MEDIUM));
        emptyTitle.setGravity(Gravity.CENTER);
        emptyBody.addView(emptyTitle, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(20), 0, 0));
        emptyText = Ui.text(c, "", 21, SUB, Ui.REGULAR);
        emptyText.setGravity(Gravity.CENTER);
        emptyText.setMaxLines(2);
        emptyBody.addView(emptyText, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(18), 0, 0));
        emptyBtn = Ui.oneLine(Ui.text(c, "", 27, WHITE, Ui.MEDIUM));
        emptyBtn.setGravity(Gravity.CENTER);
        emptyBtn.setPadding(dp(40), 0, dp(40), 0);
        emptyBtn.setBackground(Ui.pressable(c, BLUE, 30, t));
        emptyBtn.setClickable(true);
        emptyBtn.setOnClickListener(v -> { if (emptyAction != null) emptyAction.run(); });
        emptyBody.addView(emptyBtn, Ui.margins(new LinearLayout.LayoutParams(-2, dp(88)), 0, dp(22), 0, 0));
        body.addView(emptyBody, new FrameLayout.LayoutParams(-1, -1));
        return emptyBody;
    }

    private void updateEmpty(MediaClient.State m) {
        int icon;
        String title, text, btn = null;
        Runnable act = null;
        if (mode == M_ONLINE) {
            String name = onlineName();
            icon = R.drawable.ic_src_online;
            boolean app = media.onlinePackage() != null;
            title = tr("Nessun brano in riproduzione", "Nothing playing");
            text = app ? tr("Scegli la musica nell'app " + name + ": qui trovi i comandi appena parte un brano.",
                    "Pick some music in the " + name + " app: the controls appear here as soon as a track starts.")
                    : tr("Su questa auto non c'è un'app di musica online.", "There is no online music app on this car.");
            if (app) {
                btn = tr("Apri ", "Open ") + name;
                act = () -> media.openOnlineApp("schermata musica");
            }
        } else if (mode == M_PROJ) {
            boolean cp = m.source == MediaClient.SRC_CARPLAY;
            String name = cp ? "CarPlay" : "Android Auto";
            icon = R.drawable.ic_smartphone;
            String tt = m.title == null ? "" : m.title.trim();
            title = tt.isEmpty() ? name : tt;
            String sub = m.subtitle == null ? "" : m.subtitle.trim();
            text = !sub.isEmpty() ? sub : tr("La musica arriva dal telefono collegato con " + name + ".",
                    "Music comes from the phone connected with " + name + ".");
            btn = tr("Apri ", "Open ") + name;
            act = media::openProjection;
        } else {
            icon = R.drawable.ic_music;
            title = tr("Nessuna sorgente attiva", "No active source");
            text = tr("Scegli una sorgente qui sopra.", "Pick a source above.");
        }
        if (!Integer.valueOf(icon).equals(emptyIcon.getTag())) { emptyIcon.setTag(icon); emptyIcon.setImageResource(icon); }
        setT(emptyTitle, title);
        setT(emptyText, text);
        emptyAction = act;
        emptyBtn.setVisibility(btn == null ? GONE : VISIBLE);
        if (btn != null) setT(emptyBtn, btn);
    }
}

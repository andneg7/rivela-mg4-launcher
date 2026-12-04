package com.mg4.launcher.ui;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.pdf.PdfRenderer;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.ParcelFileDescriptor;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.LruCache;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.mg4.launcher.svc.Diag;
import com.mg4.launcher.svc.ManualPack;

import java.util.ArrayList;
import java.util.List;

/**
 * Manuale di uso e manutenzione (23/11/2026, chat B, richiesta dell'utente; dati della chat A): pannello sopra «La tua
 * MG4». A sinistra capitoli e voci (o i risultati della ricerca nei titoli), a destra la pagina del PDF a tutta altezza;
 * ‹ › e il trascinamento sulla pagina per sfogliare. Il launcher ricorda l'ultima pagina letta. Il PDF si scarica la
 * prima volta ({@link ManualPack}); le pagine le disegna {@link PdfRenderer} (Android, nessuna libreria nuova) in un
 * thread a parte, con le due vicine già pronte.
 *
 * 24/11/2026 (chat N, richiesta dell'utente: «aumenta la grandezza del manuale il più possibile e introduci una lente:
 * zoom più, zoom meno e adatta»): la pagina era limitata dall'altezza (titolo e ricerca sopra, ‹ › sotto). Ora titolo,
 * ricerca e indice stanno nella colonna di sinistra e i comandi in una colonna stretta a destra, così la pagina prende
 * tutta l'altezza del pannello. Lente con − / + (anche a due dita e col doppio tocco) e «Adatta» per tornare alla
 * pagina intera; l'ingrandimento resta sfogliando, dall'alto della pagina.
 */
final class ManualView extends FrameLayout {
    private static final int SOFT = 0xFFB9CDEB, WHITE = 0xFFFFFFFF, DIM = 0x99FFFFFF, ON = 0xFF6EDCFF, ON_TEXT = 0xFF06223A;
    private static final int CHIP = 0x24FFFFFF, HEAD_BG = 0x1AFFFFFF, CUR_BG = 0x336EDCFF;

    private final boolean it = com.mg4.launcher.L.it();
    private final Prefs prefs;
    private final Runnable onClose;
    private final SharedPreferences sp;
    private final TextView subTv, pageTv, stateTv, retryTv;
    private final EditText search;
    private final LinearLayout list, body, side;
    private final TextView bigTv, zoomTv;
    /** «Pagina grande»: indice e titolo nascosti, la pagina prende tutta l'altezza */
    private boolean big;
    private final ScrollView listScroll;
    private final PageView pageView;
    private final FrameLayout state;
    private ManualPack.Index index;
    private int page = 1;
    private String query = "";

    // ---- disegno delle pagine (thread «mg4-manuale-pagine»)
    private HandlerThread thread;
    private Handler worker;
    private ParcelFileDescriptor fd;
    private PdfRenderer renderer;
    /** le pagine si disegnano a 2,5 volte la misura sullo schermo: nitide anche ingrandite con la lente */
    private static final float RENDER_SCALE = 2.5f;
    /** gradini della lente (1 = pagina intera nel riquadro) */
    private static final float[] ZOOMS = {1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f};
    private final LruCache<Integer, Bitmap> cache = new LruCache<Integer, Bitmap>(3) {
        @Override protected void entryRemoved(boolean evicted, Integer k, Bitmap old, Bitmap neu) {
            if (old != neu && old != null && old != pageView.bmp) old.recycle();
        }
    };
    private int targetW, targetH;

    ManualView(Context c, Prefs prefs, Runnable onClose) {
        super(c);
        this.prefs = prefs;
        this.onClose = onClose;
        sp = c.getSharedPreferences("manuale", Context.MODE_PRIVATE);
        // quasi coprente (24/11/2026, utente): sotto il vetro non si devono vedere i valori della scheda (batteria, gomme)
        setBackgroundColor(0xF5000000);
        setClickable(true);   // i tocchi non passano alla scheda sotto

        // pannello: colonna dell'indice | pagina a tutta altezza | colonna dei comandi
        LinearLayout panel = Ui.row(c);
        panel.setGravity(Gravity.NO_GRAVITY);
        panel.setBackground(NewHomeView.glass(c, 30));
        panel.setPadding(dp(18), dp(10), dp(14), dp(10));
        panel.setClickable(true);
        LayoutParams pl = new LayoutParams(-1, -1);
        pl.setMargins(dp(12), dp(6), dp(12), dp(6));
        addView(panel, pl);

        // ---- a sinistra: titolo, ricerca, indice (via con «Pagina grande»)
        side = Ui.column(c);
        TextView title = Ui.oneLine(Ui.text(c, it ? "MANUALE" : "OWNER'S MANUAL", 17, SOFT, MyCarScreen.semi(c)));
        title.setLetterSpacing(0.2f);
        side.addView(title, Ui.lp(-1, -2));
        subTv = Ui.oneLine(Ui.text(c, "", 21, WHITE, Ui.MEDIUM));
        side.addView(subTv, Ui.margins(Ui.lp(-1, -2), 0, dp(2), 0, 0));
        search = new EditText(c);
        search.setSingleLine(true);
        search.setTextSize(20);
        search.setTextColor(WHITE);
        search.setHintTextColor(DIM);
        search.setHint(it ? "Cerca nei titoli" : "Search the titles");
        search.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        search.setBackground(Ui.round(CHIP, dp(28)));
        search.setPadding(dp(24), 0, dp(24), 0);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int d) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int d) { }
            @Override public void afterTextChanged(Editable s) { query = s.toString(); buildList(); }
        });
        search.setOnEditorActionListener((v, a, e) -> { keyboard(false); return true; });
        side.addView(search, Ui.margins(new LinearLayout.LayoutParams(-1, dp(56)), 0, dp(10), 0, dp(8)));
        listScroll = new ScrollView(c);
        listScroll.setVerticalScrollBarEnabled(false);
        listScroll.setOverScrollMode(OVER_SCROLL_NEVER);
        list = Ui.column(c);
        listScroll.addView(list, new ScrollView.LayoutParams(-1, -2));
        side.addView(listScroll, Ui.lpWeight(-1, 0, 1));
        panel.addView(side, new LinearLayout.LayoutParams(dp(400), -1));

        // ---- al centro la pagina, a destra i comandi
        FrameLayout content = new FrameLayout(c);
        body = Ui.row(c);
        body.setGravity(Gravity.NO_GRAVITY);
        pageView = new PageView(c);
        body.addView(pageView, Ui.lpWeight(0, -1, 1));
        LinearLayout tools = Ui.column(c);
        tools.setGravity(Gravity.CENTER_HORIZONTAL);
        tools.addView(closeButton(c), new LinearLayout.LayoutParams(-1, dp(56)));
        LinearLayout nav = Ui.row(c);
        TextView prev = button(c, "‹", false);
        prev.setTextSize(30);
        prev.setOnClickListener(v -> go(page - 1));
        nav.addView(prev, Ui.lpWeight(0, dp(56), 1));
        TextView next = button(c, "›", false);
        next.setTextSize(30);
        next.setOnClickListener(v -> go(page + 1));
        nav.addView(next, Ui.margins(Ui.lpWeight(0, dp(56), 1), dp(8), 0, 0, 0));
        tools.addView(nav, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(14), 0, 0));
        pageTv = Ui.text(c, "", 17, WHITE, Ui.MEDIUM);
        pageTv.setGravity(Gravity.CENTER);
        tools.addView(pageTv, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(6), 0, 0));
        tools.addView(new View(c), Ui.lpWeight(-1, 0, 1));
        // lente: icona e ingrandimento, poi − e +
        LinearLayout lens = Ui.row(c);
        lens.setGravity(Gravity.CENTER);
        lens.addView(Ui.icon(c, com.mg4.launcher.R.drawable.ic_search, SOFT, 24), new LinearLayout.LayoutParams(dp(24), dp(24)));
        zoomTv = Ui.oneLine(Ui.text(c, "100 %", 18, WHITE, Ui.MEDIUM));
        lens.addView(zoomTv, Ui.margins(Ui.lp(-2, -2), dp(8), 0, 0, 0));
        tools.addView(lens, Ui.lp(-1, -2));
        LinearLayout zoom = Ui.row(c);
        TextView out = button(c, "−", false);
        out.setTextSize(30);
        out.setOnClickListener(v -> pageView.step(-1));
        zoom.addView(out, Ui.lpWeight(0, dp(56), 1));
        TextView in = button(c, "+", false);
        in.setTextSize(30);
        in.setOnClickListener(v -> pageView.step(1));
        zoom.addView(in, Ui.margins(Ui.lpWeight(0, dp(56), 1), dp(8), 0, 0, 0));
        tools.addView(zoom, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(8), 0, 0));
        TextView fit = button(c, it ? "Adatta" : "Fit", false);
        fit.setTextSize(18);
        fit.setOnClickListener(v -> pageView.resetZoom());
        tools.addView(fit, Ui.margins(new LinearLayout.LayoutParams(-1, dp(56)), 0, dp(8), 0, 0));
        bigTv = button(c, it ? "Pagina grande" : "Large page", false);
        bigTv.setTextSize(18);
        bigTv.setPadding(dp(8), 0, dp(8), 0);
        bigTv.setOnClickListener(v -> setBig(!big));
        tools.addView(bigTv, Ui.margins(new LinearLayout.LayoutParams(-1, dp(56)), 0, dp(8), 0, 0));
        body.addView(tools, Ui.margins(new LinearLayout.LayoutParams(dp(156), -1), dp(14), 0, 0, 0));
        content.addView(body, new LayoutParams(-1, -1));
        panel.addView(content, Ui.margins(Ui.lpWeight(0, -1, 1), dp(18), 0, 0, 0));

        // ---- manuale non ancora scaricato: avviso, avanzamento, «Riprova»
        state = new FrameLayout(c);
        LinearLayout sc = Ui.column(c);
        sc.setGravity(Gravity.CENTER_HORIZONTAL);
        stateTv = Ui.text(c, "", 24, WHITE, Ui.MEDIUM);
        stateTv.setGravity(Gravity.CENTER);
        sc.addView(stateTv, Ui.lp(-2, -2));
        retryTv = button(c, it ? "Riprova" : "Retry", true);
        retryTv.setOnClickListener(v -> download());
        sc.addView(retryTv, Ui.margins(new LinearLayout.LayoutParams(-2, dp(60)), 0, dp(22), 0, 0));
        state.addView(sc, new LayoutParams(-2, -2, Gravity.CENTER));
        // durante lo scaricamento la colonna dei comandi è nascosta
        state.addView(closeButton(c), new LayoutParams(dp(60), dp(56), Gravity.TOP | Gravity.END));
        content.addView(state, new LayoutParams(-1, -1));

        page = Math.max(1, sp.getInt("pagina", 0));
        if (ManualPack.ready(c)) open();
        else download();
    }

    private int dp(float v) { return Ui.dp(getContext(), v); }

    /** chiudi con la X disegnata (26/11, chat B): il «✕» scritto in un tasto da 60 dp spariva sotto il padding */
    private FrameLayout closeButton(Context c) {
        FrameLayout x = new FrameLayout(c);
        x.setBackground(Ui.round(CHIP, dp(28)));
        x.setClickable(true);
        x.setOnClickListener(v -> close());
        x.addView(Ui.icon(c, com.mg4.launcher.R.drawable.ic_close, WHITE, 30), new FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER));
        return x;
    }

    private TextView button(Context c, String s, boolean accent) {
        TextView b = Ui.oneLine(Ui.text(c, s, 21, accent ? ON_TEXT : WHITE, Ui.MEDIUM));
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(24), 0, dp(24), 0);
        b.setBackground(Ui.round(accent ? ON : CHIP, dp(28)));
        b.setClickable(true);
        return b;
    }

    /** pagina grande: niente indice, titolo e ricerca (si torna con «Indice») */
    private void setBig(boolean on) {
        big = on;
        side.setVisibility(on ? GONE : VISIBLE);
        bigTv.setText(on ? (it ? "Indice" : "Contents") : (it ? "Pagina grande" : "Large page"));
        if (on) keyboard(false);
        pageView.resetZoom();
    }

    // ---- scaricamento

    private void showState(String text, boolean retry) {
        body.setVisibility(GONE);
        search.setVisibility(GONE);
        state.setVisibility(VISIBLE);
        stateTv.setText(text);
        retryTv.setVisibility(retry ? VISIBLE : GONE);
        subTv.setText(it ? "MG4 Electric MY23 · uso e manutenzione" : "MG4 Electric MY23 · use and maintenance");
    }

    private void download() {
        showState(it ? "Scarico il manuale (8 MB, una volta sola)…" : "Downloading the manual (8 MB, only once)…", false);
        if (ManualPack.busy()) return;
        ManualPack.fetch(getContext(), prefs.updateRepo(), prefs.githubToken(),
                pct -> stateTv.setText((it ? "Scarico il manuale (8 MB, una volta sola)… " : "Downloading the manual (8 MB, only once)… ") + pct + " %"),
                (ok, err) -> {
                    if (!isAttachedToWindow()) return;
                    if (ok) open();
                    else showState((it ? "Manuale non scaricato: " : "Manual not downloaded: ") + err
                            + (it ? "\nControlla la connessione e riprova." : "\nCheck the connection and try again."), true);
                });
    }

    // ---- apertura del PDF

    private void open() {
        index = ManualPack.index(getContext());
        if (index == null) { download(); return; }
        state.setVisibility(GONE);
        body.setVisibility(VISIBLE);
        search.setVisibility(VISIBLE);
        if (thread == null) {
            thread = new HandlerThread("mg4-manuale-pagine");
            thread.start();
            worker = new Handler(thread.getLooper());
        }
        final java.io.File f = ManualPack.pdf(getContext());
        worker.post(() -> {
            try {
                fd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
                renderer = new PdfRenderer(fd);
                final int n = renderer.getPageCount();
                post(() -> { if (index.pages <= 0) index.pages = n; go(page); });
            } catch (Throwable e) {   // anche gli errori gravi (memoria, PDF rovinato): avviso, non un thread morto
                Diag.error("manuale.apertura", e.toString());
                post(() -> showState((it ? "Il manuale non si apre: " : "The manual does not open: ") + e.getMessage(), true));
            }
        });
        buildList();
    }

    /** va alla pagina (del PDF, da 1) e la ricorda */
    private void go(int p) {
        if (index == null) return;
        int n = Math.max(1, index.pages);
        page = Math.max(1, Math.min(n, p));
        sp.edit().putInt("pagina", page).apply();
        pageView.toTop();   // l'ingrandimento resta: si riparte dall'alto della pagina
        int printed = page - index.offset;
        pageTv.setText((it ? "Pagina " : "Page ") + (printed > 0 ? printed : "—") + "\n" + page + " / " + n);
        ManualPack.Item ch = index.chapterOf(page);
        subTv.setText(ch == null ? index.title : ch.chapter + " · " + ch.title);
        render(page);
        markCurrent();
    }

    private void render(int p) {
        if (worker == null || targetW <= 0) return;
        Bitmap b = cache.get(p);
        if (b != null) pageView.show(b);
        final int w = Math.round(targetW * RENDER_SCALE), h = Math.round(targetH * RENDER_SCALE);
        worker.post(() -> {
            draw(p, w, h, true);
            draw(p + 1, w, h, false);   // la pagina dopo e quella prima, già pronte
            draw(p - 1, w, h, false);
        });
    }

    /** disegna una pagina (thread delle pagine) adattata a w × h; {@code show}: la mette sullo schermo */
    private void draw(int p, int w, int h, boolean show) {
        if (renderer == null || p < 1 || p > renderer.getPageCount()) return;
        Bitmap b = cache.get(p);
        if (b == null || b.getWidth() > w || b.getHeight() > h || (b.getWidth() < w - 2 && b.getHeight() < h - 2)) {
            try (PdfRenderer.Page pg = renderer.openPage(p - 1)) {
                float s = Math.min(w / (float) pg.getWidth(), h / (float) pg.getHeight());
                b = Bitmap.createBitmap(Math.max(1, Math.round(pg.getWidth() * s)), Math.max(1, Math.round(pg.getHeight() * s)), Bitmap.Config.ARGB_8888);
                b.eraseColor(0xFFFFFFFF);
                pg.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
            } catch (Throwable e) {   // pagina che non si disegna (anche memoria): si salta, resta quella di prima
                Diag.error("manuale.pagina", p + ": " + e);
                return;
            }
            cache.put(p, b);
        }
        if (show) {
            final Bitmap fb = b;
            post(() -> { if (page == p) pageView.show(fb); });
        }
    }

    // ---- elenco a sinistra: capitoli e voci, oppure i risultati della ricerca

    private final List<View> rows = new ArrayList<>();
    private final List<ManualPack.Item> rowItems = new ArrayList<>();

    private void buildList() {
        list.removeAllViews();
        rows.clear();
        rowItems.clear();
        if (index == null) return;
        Context c = getContext();
        List<ManualPack.Item> items;
        if (query.trim().isEmpty()) {
            items = index.items;
        } else {
            items = ManualPack.search(index, query);
            listScroll.scrollTo(0, 0);   // i risultati partono dall'alto
            TextView n = Ui.oneLine(Ui.text(c, items.isEmpty() ? (it ? "Nessun titolo trovato" : "No title found")
                    : items.size() + (it ? (items.size() == 1 ? " titolo trovato" : " titoli trovati") : (items.size() == 1 ? " title found" : " titles found")), 17, SOFT, Ui.REGULAR));
            list.addView(n, Ui.margins(Ui.lp(-1, -2), dp(14), dp(4), 0, dp(8)));
        }
        for (ManualPack.Item e : items) {
            LinearLayout r = Ui.row(c);
            r.setPadding(dp(14), 0, dp(14), 0);
            boolean head = e.head && query.trim().isEmpty();
            TextView t = Ui.text(c, head ? e.chapter + "   " + e.title : e.title, head ? 21 : 18, head ? WHITE : 0xE6FFFFFF,
                    head ? Ui.MEDIUM : Ui.REGULAR);
            t.setMaxLines(2);   // i titoli lunghi vanno a capo (al massimo due righe)
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
            t.setPadding(0, dp(8), 0, dp(8));
            r.addView(t, Ui.lpWeight(0, -2, 1));
            int printed = e.page - index.offset;
            r.addView(Ui.oneLine(Ui.text(c, printed > 0 ? String.valueOf(printed) : "", 16, DIM, Ui.REGULAR)),
                    Ui.margins(Ui.lp(-2, -2), dp(10), 0, 0, 0));
            r.setClickable(true);
            r.setOnClickListener(v -> { keyboard(false); go(e.page); });
            r.setBackground(rowBg(head ? HEAD_BG : 0));
            r.setMinimumHeight(dp(head ? 58 : 48));
            list.addView(r, Ui.margins(Ui.lp(-1, -2), 0, head && !rows.isEmpty() ? dp(10) : 0, 0, 0));
            rows.add(r);
            rowItems.add(e);
        }
        markCurrent();
    }

    /** evidenzia la voce che contiene la pagina aperta e la porta in vista */
    private void markCurrent() {
        if (index == null || rows.isEmpty()) return;
        int cur = -1;
        for (int i = 0; i < rowItems.size(); i++) if (rowItems.get(i).page <= page) cur = i;
        for (int i = 0; i < rows.size(); i++) {
            ManualPack.Item e = rowItems.get(i);
            boolean head = e.head && query.trim().isEmpty();
            rows.get(i).setBackground(rowBg(i == cur ? CUR_BG : head ? HEAD_BG : 0));
        }
        if (cur >= 0 && query.trim().isEmpty()) {
            final View v = rows.get(cur);
            listScroll.post(() -> {
                int top = v.getTop(), h = listScroll.getHeight(), y = listScroll.getScrollY();
                if (top < y || top + v.getHeight() > y + h) listScroll.smoothScrollTo(0, Math.max(0, top - h / 3));
            });
        }
    }

    /** sfondo di una riga con l'onda del tocco (il pannello è sempre scuro: onda chiara) */
    private android.graphics.drawable.Drawable rowBg(int color) {
        int r = dp(14);
        return new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x33FFFFFF),
                color != 0 ? Ui.round(color, r) : null, Ui.round(0xFFFFFFFF, r));
    }

    private void keyboard(boolean show) {
        InputMethodManager im = (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (im == null) return;
        if (show) im.showSoftInput(search, 0);
        else im.hideSoftInputFromWindow(search.getWindowToken(), 0);
    }

    private void close() {
        keyboard(false);
        if (onClose != null) onClose.run();
    }

    /**
     * 24/11/2026 (utente 01:34): con il manuale aperto la schermata non deve scorrere verso le applicazioni. A ogni
     * dito appoggiato sul manuale si chiede alle viste sopra (la pagina della home, {@code Pager}) di non prendersi il
     * gesto: sfogliare, trascinare la pagina ingrandita e scorrere l'indice restano al manuale.
     */
    @Override public boolean dispatchTouchEvent(android.view.MotionEvent e) {
        if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN && getParent() != null)
            getParent().requestDisallowInterceptTouchEvent(true);
        return super.dispatchTouchEvent(e);
    }

    @Override protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        // pulizia: renderer, file e thread delle pagine
        if (worker != null) {
            worker.removeCallbacksAndMessages(null);
            worker.post(() -> {
                try {
                    if (renderer != null) renderer.close();
                    if (fd != null) fd.close();
                } catch (Exception e) {
                    Diag.put("manuale.chiusura", e.toString());
                }
                renderer = null;
                fd = null;
                post(cache::evictAll);
            });
            thread.quitSafely();
            worker = null;
            thread = null;
        }
    }

    /**
     * la pagina: bianca, a tutta altezza, al centro. Trascinando a destra o a sinistra si sfoglia, un tocco ai lati va
     * alla pagina dopo o prima. Lente: − / + a gradini ({@link #ZOOMS}), due dita, doppio tocco (×2 dove si tocca);
     * ingranditi, trascinando ci si sposta.
     */
    private final class PageView extends View {
        Bitmap bmp;
        private final Paint p = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final GestureDetector g;
        private final android.view.ScaleGestureDetector pinch;
        private static final float ZOOM = 2f;
        private float zoom = 1f, px, py;   // ingrandimento e spostamento (pixel dello schermo)

        PageView(Context c) {
            super(c);
            pinch = new android.view.ScaleGestureDetector(c, new android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override public boolean onScale(android.view.ScaleGestureDetector d) {
                    zoomAt(zoom * d.getScaleFactor(), d.getFocusX(), d.getFocusY());
                    return true;
                }
            });
            g = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
                @Override public boolean onDown(MotionEvent e) { return true; }

                @Override public boolean onFling(MotionEvent a, MotionEvent b, float vx, float vy) {
                    if (zoom > 1f || a == null || b == null) return false;
                    float dx = b.getX() - a.getX();
                    if (Math.abs(dx) < dp(60) || Math.abs(dx) < Math.abs(b.getY() - a.getY())) return false;
                    go(dx < 0 ? page + 1 : page - 1);
                    return true;
                }

                @Override public boolean onScroll(MotionEvent a, MotionEvent b, float dx, float dy) {
                    if (zoom <= 1f) return false;
                    px -= dx;
                    py -= dy;
                    clamp();
                    invalidate();
                    return true;
                }

                @Override public boolean onDoubleTap(MotionEvent e) {
                    if (zoom > 1f) { resetZoom(); return true; }
                    zoomAt(ZOOM, e.getX(), e.getY());   // il punto toccato resta sotto il dito
                    return true;
                }

                @Override public boolean onSingleTapConfirmed(MotionEvent e) {   // tocco ai lati della pagina
                    if (zoom > 1f) return false;
                    if (e.getX() > getWidth() * 0.8f) go(page + 1);
                    else if (e.getX() < getWidth() * 0.2f) go(page - 1);
                    return true;
                }
            });
        }

        void resetZoom() {
            zoom = 1f;
            px = py = 0;
            showZoom();
            invalidate();
        }

        /** un gradino della lente in su (+1) o in giù (−1), tenendo fermo il centro del riquadro */
        void step(int dir) {
            float z = zoom;
            if (dir > 0) { for (float v : ZOOMS) if (v > zoom + 0.01f) { z = v; break; } }
            else { for (int i = ZOOMS.length - 1; i >= 0; i--) if (ZOOMS[i] < zoom - 0.01f) { z = ZOOMS[i]; break; } }
            zoomAt(z, getWidth() / 2f, getHeight() / 2f);
        }

        /** ingrandimento {@code z} (tra 1 e l'ultimo gradino) con il punto (fx, fy) del riquadro che resta fermo */
        void zoomAt(float z, float fx, float fy) {
            z = Math.max(1f, Math.min(ZOOMS[ZOOMS.length - 1], z));
            float k = z / zoom, cx = getWidth() / 2f, cy = getHeight() / 2f;
            px = (px + cx - fx) * k - (cx - fx);
            py = (py + cy - fy) * k - (cy - fy);
            zoom = z;
            if (zoom <= 1.001f) { zoom = 1f; px = py = 0; }
            clamp();
            showZoom();
            invalidate();
        }

        /** pagina nuova con la lente: stesso ingrandimento, si parte dall'alto */
        void toTop() {
            if (zoom <= 1f) { resetZoom(); return; }
            py = Float.MAX_VALUE;
            clamp();
            invalidate();
        }

        private void showZoom() {
            if (zoomTv != null) zoomTv.setText(Math.round(zoom * 100) + " %");
        }

        /** lo spostamento non porta mai la pagina fuori dal riquadro */
        private void clamp() {
            if (bmp == null) return;
            float[] wh = fit();
            float mx = Math.max(0, (wh[0] * zoom - getWidth()) / 2f), my = Math.max(0, (wh[1] * zoom - getHeight()) / 2f);
            px = Math.max(-mx, Math.min(mx, px));
            py = Math.max(-my, Math.min(my, py));
        }

        /** misura della pagina adattata al riquadro, senza ingrandimento */
        private float[] fit() {
            float s = Math.min(getWidth() / (float) bmp.getWidth(), getHeight() / (float) bmp.getHeight());
            return new float[]{bmp.getWidth() * s, bmp.getHeight() * s};
        }

        void show(Bitmap b) {
            boolean other = bmp != null && b != null && (b.getWidth() != bmp.getWidth() || b.getHeight() != bmp.getHeight());
            bmp = b;
            if (other) clamp();
            invalidate();
        }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            targetW = w;
            targetH = h;
            resetZoom();
            if (renderer != null) render(page);
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            pinch.onTouchEvent(e);
            if (pinch.isInProgress() || e.getPointerCount() > 1) return true;   // due dita: solo la lente
            return g.onTouchEvent(e) || super.onTouchEvent(e);
        }

        @Override protected void onDraw(Canvas cv) {
            if (bmp == null || bmp.isRecycled()) return;
            float[] wh = fit();
            float w = wh[0] * zoom, h = wh[1] * zoom;
            float cx = getWidth() / 2f + px, cy = getHeight() / 2f + py;
            r.set(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2);
            cv.save();
            cv.clipRect(0, 0, getWidth(), getHeight());
            cv.drawBitmap(bmp, null, r, p);
            cv.restore();
        }
    }
}

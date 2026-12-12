package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.Editable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.EditText;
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
import com.mg4.launcher.svc.WebRadio;

import java.util.ArrayList;
import java.util.List;

/**
 * 1.0.1.126: scheda «Radio online» della schermata Musica (sorgente {@link MediaClient#SRC_WEB}).
 * A sinistra due pagine, scelte in alto a destra: Preferiti (griglia a 4 colonne come la radio) e Scopri (ricerca per
 * nome, generi e più ascoltate del paese scelto). A destra la stazione in onda con titolo del brano, stella e comandi.
 */
final class WebRadioView extends LinearLayout implements WebRadio.Listener {
    static final int PAGE_FAVS = 0, PAGE_FIND = 1;
    private static final int WHITE = 0xFFFFFFFF, SUB = 0xD9FFFFFF, DIM = 0x99FFFFFF;
    private static final int SEG = 0x29FFFFFF, TILE = 0x1FFFFFFF, TILE_ON = 0x57FFFFFF, CHIP = 0x2EFFFFFF;
    private static final int BLUE = 0xFF1F6BFF, PLAY_ICON = 0xFF4A2F86, STAR = 0xFFFFD34D;
    /** generi: etichetta italiana, inglese, tag di radio-browser ("" = più ascoltate) */
    private static final String[][] GENRES = {
            {"Più ascoltate", "Most popular", ""}, {"Pop", "Pop", "pop"}, {"Rock", "Rock", "rock"},
            {"Notizie", "News", "news"}, {"Dance", "Dance", "dance"}, {"Anni 80", "80s", "80s"},
            {"Jazz", "Jazz", "jazz"}, {"Classica", "Classical", "classical"}, {"Sport", "Sport", "sport"}};
    /** paesi proposti per «Scopri» (il primo vuoto = tutto il mondo) */
    private static final String[] COUNTRIES = {"IT", "", "SM", "CH", "AT", "DE", "FR", "ES", "PT", "GB", "IE", "NL", "BE",
            "SI", "HR", "GR", "PL", "US", "BR", "AR",
            "TH", "JP", "PH", "IN", "AU", "CA", "MX"};   // 1.0.1.132: Thailandia (richiesta) e altri paesi lontani

    private final Theme t;
    private final NewHomeView home;
    private final MediaClient media;
    private final WebRadio web;
    private int page = PAGE_FAVS;

    // sinistra
    private final FrameLayout left;
    private final ScrollView favScroll;
    private final Grid favGrid;
    private final TextView favEmpty;
    private final LinearLayout findPage;
    private final EditText search;
    private final LinearLayout chips;
    private final ListView list;
    private final TextView listMsg;
    private final ResAdapter adapter = new ResAdapter();
    private List<WebRadio.Station> results = new ArrayList<>();
    private int genre;
    private String loadedFor = "";
    private String favSig = "";

    // destra
    private final FrameLayout nowLogo, nowBadge;
    /** copertina del brano (1.0.1.127), sopra il logo; il logo diventa un tondino in basso a destra */
    private final ImageView nowCoverIv;
    private final ImageView nowLogoIv, starIv;
    private final TextView nowLogoTx, nowName, nowDetail, nowSong;
    private final ImageView playIv;
    private String nowLogoKey = "";

    WebRadioView(Context c, Theme t, NewHomeView home, MediaClient media) {
        super(c);
        this.t = t;
        this.home = home;
        this.media = media;
        this.web = WebRadio.get(c);
        boolean it = L.it();
        setOrientation(HORIZONTAL);
        setGravity(Gravity.TOP);

        // ---------------- sinistra: preferiti / scopri
        left = new FrameLayout(c);
        left.setBackground(NewHomeView.glass(c, 30));
        left.setPadding(dp(20), dp(18), dp(20), dp(18));

        favScroll = new ScrollView(c);
        favScroll.setVerticalScrollBarEnabled(false);
        favScroll.setOverScrollMode(OVER_SCROLL_NEVER);
        favGrid = new Grid(c);
        favScroll.addView(favGrid, new FrameLayout.LayoutParams(-1, -2));
        left.addView(favScroll, new FrameLayout.LayoutParams(-1, -1));
        favEmpty = Ui.text(c, it ? "Nessuna radio online tra i preferiti.\nApri «Scopri», scegli una stazione e tocca la stella ☆."
                : "No web radio favourites yet.\nOpen \"Discover\", pick a station and tap the star ☆.", 21, SUB, Ui.REGULAR);
        favEmpty.setGravity(Gravity.CENTER);
        favEmpty.setLineSpacing(0, 1.3f);
        left.addView(favEmpty, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));

        findPage = Ui.column(c);
        LinearLayout sr = Ui.row(c);
        sr.setGravity(Gravity.CENTER_VERTICAL);
        sr.setPadding(dp(20), 0, dp(12), 0);
        sr.setBackground(NewHomeView.chipBg(0x24FFFFFF, dp(26)));
        sr.addView(Ui.icon(c, R.drawable.ic_search, SUB, 26), new LayoutParams(dp(26), dp(26)));
        search = new EditText(c);
        search.setBackground(null);
        search.setSingleLine(true);
        search.setTextColor(WHITE);
        search.setHintTextColor(DIM);
        search.setTextSize(22);
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        search.setHint(it ? "Cerca una radio per nome" : "Search a station by name");
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int n) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int n) { }
            @Override public void afterTextChanged(Editable e) {
                removeCallbacks(searchRun);
                postDelayed(searchRun, 700);
            }
        });
        search.setOnEditorActionListener((v, id, ev) -> {
            if (id == EditorInfo.IME_ACTION_SEARCH || (ev != null && ev.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                removeCallbacks(searchRun);
                searchRun.run();
                hideKeyboard();
                return true;
            }
            return false;
        });
        sr.addView(search, Ui.margins(Ui.lpWeight(0, -2, 1), dp(12), 0, 0, 0));
        FrameLayout clear = new FrameLayout(c);
        clear.addView(Ui.icon(c, R.drawable.ic_close, SUB, 24), new FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER));
        clear.setBackground(NewHomeView.pressChip(c, 0, 24, t));
        clear.setOnClickListener(v -> { search.setText(""); hideKeyboard(); });
        sr.addView(clear, new LayoutParams(dp(48), dp(48)));
        findPage.addView(sr, new LayoutParams(-1, dp(60)));

        HorizontalScrollView hs = new HorizontalScrollView(c);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setOverScrollMode(OVER_SCROLL_NEVER);
        chips = Ui.row(c);
        hs.addView(chips, new FrameLayout.LayoutParams(-2, dp(54)));
        findPage.addView(hs, Ui.margins(new LayoutParams(-1, dp(54)), 0, dp(12), 0, 0));
        buildChips();

        FrameLayout lf = new FrameLayout(c);
        list = new ListView(c);
        list.setDivider(null);
        list.setSelector(new android.graphics.drawable.ColorDrawable(0));
        list.setVerticalScrollBarEnabled(false);
        list.setOverScrollMode(OVER_SCROLL_NEVER);
        list.setAdapter(adapter);
        lf.addView(list, new FrameLayout.LayoutParams(-1, -1));
        listMsg = Ui.text(c, "", 21, SUB, Ui.REGULAR);
        listMsg.setGravity(Gravity.CENTER);
        listMsg.setLineSpacing(0, 1.3f);
        lf.addView(listMsg, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        findPage.addView(lf, Ui.margins(new LayoutParams(-1, 0, 1f), 0, dp(10), 0, 0));
        left.addView(findPage, new FrameLayout.LayoutParams(-1, -1));

        // ---------------- destra: in onda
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
        nowCoverIv = new ImageView(c);
        nowCoverIv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        nowCoverIv.setVisibility(GONE);
        nowLogo.addView(nowCoverIv, new FrameLayout.LayoutParams(-1, -1));
        nowBadge = new FrameLayout(c);
        nowBadge.setClipToOutline(true);
        nowBadge.setElevation(dp(4));
        nowBadge.setVisibility(GONE);
        FrameLayout.LayoutParams bl = new FrameLayout.LayoutParams(dp(46), dp(46), Gravity.BOTTOM | Gravity.END);
        bl.setMargins(0, 0, dp(8), dp(8));
        nowLogo.addView(nowBadge, bl);
        now.addView(nowLogo, new LayoutParams(dp(140), dp(140)));
        nowName = Ui.oneLine(Ui.text(c, "", 36, WHITE, Ui.MEDIUM));
        nowName.setGravity(Gravity.CENTER);
        now.addView(nowName, Ui.margins(new LayoutParams(-1, -2), 0, dp(12), 0, 0));
        nowDetail = Ui.oneLine(Ui.text(c, "", 19, SUB, Ui.REGULAR));
        nowDetail.setGravity(Gravity.CENTER);
        now.addView(nowDetail, Ui.margins(new LayoutParams(-1, -2), 0, dp(6), 0, 0));
        nowSong = Ui.text(c, "", 19, SUB, Ui.REGULAR);
        nowSong.setGravity(Gravity.CENTER);
        nowSong.setMaxLines(2);
        nowSong.setEllipsize(TextUtils.TruncateAt.END);
        now.addView(nowSong, Ui.margins(new LayoutParams(-1, -2), 0, dp(10), 0, 0));
        now.addView(new View(c), Ui.lpWeight(-1, 0, 1));
        LinearLayout ctl = Ui.row(c);
        ctl.setGravity(Gravity.CENTER);
        FrameLayout star = roundBtn(c, R.drawable.ic_star, false, v -> {
            WebRadio.Station s = web.current();
            if (s != null) web.toggleFavorite(s);
        });
        starIv = (ImageView) star.getChildAt(0);
        ctl.addView(star, new LayoutParams(dp(64), dp(64)));
        ctl.addView(roundBtn(c, R.drawable.ic_prev, false, v -> media.skip(false)),
                Ui.margins(new LayoutParams(dp(76), dp(76)), dp(16), 0, 0, 0));
        FrameLayout play = roundBtn(c, R.drawable.ic_play, true, v -> media.playPause());
        playIv = (ImageView) play.getChildAt(0);
        ctl.addView(play, Ui.margins(new LayoutParams(dp(92), dp(92)), dp(18), 0, dp(18), 0));
        ctl.addView(roundBtn(c, R.drawable.ic_next, false, v -> media.skip(true)), new LayoutParams(dp(76), dp(76)));
        ctl.addView(new View(c), new LayoutParams(dp(64 + 16), 1));   // bilancia la stella a sinistra
        now.addView(ctl, new LayoutParams(-1, dp(92)));
        // chat D 11/12: player a sinistra, preferiti e «Scopri» a destra
        addView(now, Ui.margins(new LayoutParams(dp(480), -1), 0, 0, dp(14), 0));
        addView(left, Ui.lpWeight(0, -1, 1));

        // si apre su Scopri se non c'è ancora nessun preferito
        page = web.favorites().isEmpty() ? PAGE_FIND : PAGE_FAVS;
        showPage();
        refresh();
    }

    private int dp(float v) {
        return Ui.dp(getContext(), v);
    }

    private static String tr(String it, String en) {
        return L.it() ? it : en;
    }

    private static void setT(TextView tv, CharSequence s) {
        if (s == null) s = "";
        if (!TextUtils.equals(tv.getText(), s)) tv.setText(s);
    }

    // =========================================================================================
    // pagina, ciclo di vita
    // =========================================================================================

    int page() {
        return page;
    }

    void setPage(int p) {
        if (p == page) return;
        page = p;
        if (p != PAGE_FIND) hideKeyboard();
        showPage();
    }

    /** Indietro: da Scopri si torna ai Preferiti */
    boolean back() {
        if (page == PAGE_FIND && !web.favorites().isEmpty()) { setPage(PAGE_FAVS); return true; }
        return false;
    }

    /** paese cambiato in alto: si ricarica l'elenco */
    void countryChanged() {
        loadedFor = "";
        if (page == PAGE_FIND) load();
    }

    private void showPage() {
        boolean find = page == PAGE_FIND;
        findPage.setVisibility(find ? VISIBLE : GONE);
        favScroll.setVisibility(find ? GONE : VISIBLE);
        favEmpty.setVisibility(GONE);
        if (find) load();
        else showFavorites();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        web.addListener(this);
        refresh();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        web.removeListener(this);
        removeCallbacks(searchRun);
    }

    @Override
    public void onWebRadio() {
        refresh();
    }

    private void refresh() {
        updateNow();
        if (page == PAGE_FAVS) showFavorites();
        else adapter.notifyDataSetChanged();
    }

    private void hideKeyboard() {
        try {
            InputMethodManager im = (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
            im.hideSoftInputFromWindow(search.getWindowToken(), 0);
        } catch (Throwable ignored) {
        }
        search.clearFocus();
    }

    // =========================================================================================
    // in onda (destra)
    // =========================================================================================

    private void updateNow() {
        WebRadio.Station s = web.current();
        boolean it = L.it();
        String name = s == null ? tr("Radio online", "Web radio") : s.name;
        setT(nowName, name);
        SpannableStringBuilder sb = new SpannableStringBuilder(s == null ? tr("Scegli una stazione da «Scopri»", "Pick a station in \"Discover\"") : s.detail(it));
        boolean fav = web.isFavorite(s);
        if (fav) {
            if (sb.length() > 0) sb.append(" · ");
            int st = sb.length();
            sb.append("★");
            sb.setSpan(new ForegroundColorSpan(STAR), st, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        if (!TextUtils.equals(nowDetail.getText().toString(), sb.toString())) nowDetail.setText(sb);
        String status = web.status(), song = web.songTitle();
        String line = web.state() == WebRadio.ERROR ? status : web.isWanted() && !status.isEmpty() ? status
                : !song.isEmpty() ? song : web.isWanted() ? "" : s == null ? "" : tr("In pausa", "Paused");
        setT(nowSong, line);
        int pi = web.isWanted() ? R.drawable.ic_pause : R.drawable.ic_play;
        if (!Integer.valueOf(pi).equals(playIv.getTag())) { playIv.setTag(pi); playIv.setImageResource(pi); }
        starIv.setColorFilter(fav ? STAR : WHITE);
        starIv.setImageResource(fav ? R.drawable.ic_star_on : R.drawable.ic_star);
        Bitmap logo = web.logo(s), cover = web.cover();
        String lk = (logo != null ? System.identityHashCode(logo) : 0) + "|" + (cover != null ? System.identityHashCode(cover) : 0) + "|" + name;
        if (!lk.equals(nowLogoKey)) {
            nowLogoKey = lk;
            // copertina del brano: occupa il riquadro, il logo della stazione resta piccolo nell'angolo
            nowCoverIv.setImageBitmap(cover);
            nowCoverIv.setVisibility(cover != null ? VISIBLE : GONE);
            nowBadge.removeAllViews();
            nowBadge.setVisibility(cover != null && s != null ? VISIBLE : GONE);
            if (cover != null && s != null) nowBadge.addView(logoView(getContext(), s, 46, 12), new FrameLayout.LayoutParams(-1, -1));
            if (logo != null) {
                nowLogo.setBackground(Ui.round(WHITE, dp(30)));
                nowLogoIv.setImageBitmap(logo);
                nowLogoIv.setVisibility(VISIBLE);
                nowLogoTx.setVisibility(GONE);
            } else {
                nowLogo.setBackground(Ui.round(MediaScreen2.colorFor(name), dp(30)));
                nowLogoIv.setImageBitmap(null);
                nowLogoIv.setVisibility(GONE);
                nowLogoTx.setText(s == null ? "" : webInitials(name));
                nowLogoTx.setVisibility(VISIBLE);
            }
            if (s == null) {
                // nessuna stazione: icona della sorgente
                nowLogoIv.setImageResource(R.drawable.ic_src_web);
                nowLogoIv.setColorFilter(WHITE);
                nowLogoIv.setPadding(dp(30), dp(30), dp(30), dp(30));
                nowLogoIv.setVisibility(VISIBLE);
            } else {
                nowLogoIv.clearColorFilter();
                nowLogoIv.setPadding(0, 0, 0, 0);
            }
        }
    }

    // =========================================================================================
    // preferiti (griglia)
    // =========================================================================================

    private void showFavorites() {
        List<WebRadio.Station> favs = web.favorites();
        WebRadio.Station cur = web.current();
        StringBuilder sig = new StringBuilder(cur == null ? "-" : cur.id).append('|');
        for (WebRadio.Station s : favs) sig.append(s.id).append(web.logo(s) != null ? '+' : '-').append(',');
        boolean none = favs.isEmpty();
        favEmpty.setVisibility(none ? VISIBLE : GONE);
        favScroll.setVisibility(none ? GONE : VISIBLE);
        if (sig.toString().equals(favSig)) return;
        favSig = sig.toString();
        favGrid.removeAllViews();
        if (none) return;
        Context c = getContext();
        int n = Math.max(8, (favs.size() + 3) / 4 * 4);
        for (int i = 0; i < n; i++) {
            FrameLayout tile = new FrameLayout(c);
            TextView num = Ui.text(c, String.valueOf(i + 1), 15, SUB, Ui.MEDIUM);
            FrameLayout.LayoutParams nl = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
            nl.setMargins(dp(12), dp(9), 0, 0);
            if (i >= favs.size()) {
                tile.setBackground(NewHomeView.chipBg(TILE, dp(22)));
                tile.setAlpha(0.35f);
                tile.addView(num, nl);
                favGrid.addView(tile);
                continue;
            }
            final WebRadio.Station s = favs.get(i);
            boolean on = cur != null && cur.id.equals(s.id);
            tile.setBackground(tileBg(c, on));
            tile.setClickable(true);
            tile.setOnClickListener(v -> media.playWeb(s, favs));
            tile.setOnLongClickListener(v -> {
                Confirm.show(home.overlayRoot(), home.theme(), tr("Togliere dai preferiti?", "Remove from favourites?"), s.name,
                        tr("Annulla", "Cancel"), tr("Togli", "Remove"), () -> web.toggleFavorite(s));
                return true;
            });
            LinearLayout col = Ui.column(c);
            col.setGravity(Gravity.CENTER);
            col.addView(logoView(c, s, 86, 20), new LayoutParams(dp(86), dp(86)));
            TextView nm = Ui.oneLine(Ui.text(c, s.name, 18, WHITE, Ui.MEDIUM));
            nm.setGravity(Gravity.CENTER);
            nm.setPadding(dp(10), 0, dp(10), 0);
            col.addView(nm, Ui.margins(new LayoutParams(-1, -2), 0, dp(12), 0, 0));
            tile.addView(col, new FrameLayout.LayoutParams(-1, -1));
            tile.addView(num, nl);
            favGrid.addView(tile);
        }
    }

    private Drawable tileBg(Context c, boolean on) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(22));
        int day = on ? TILE_ON : TILE, line = on ? 0xCCFFFFFF : 0;
        NewHomeView.trackMix(g, new int[]{day}, new int[]{NewHomeView.nightOf(day)}, line, NewHomeView.nightOf(line), on ? dp(2) : 0);
        return new RippleDrawable(android.content.res.ColorStateList.valueOf(0x33FFFFFF), g, Ui.round(WHITE, dp(22)));
    }

    /** logo (su fondo bianco) o sigla su fondo colorato */
    private View logoView(Context c, WebRadio.Station s, int size, float radius) {
        return logoView(c, s, size, radius, true);
    }

    private View logoView(Context c, WebRadio.Station s, int size, float radius, boolean deep) {
        FrameLayout b = new FrameLayout(c);
        b.setClipToOutline(true);
        Bitmap bm = web.logo(s, deep);
        if (bm != null) {
            b.setBackground(Ui.round(WHITE, dp(radius)));
            ImageView iv = new ImageView(c);
            iv.setImageBitmap(bm);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            b.addView(iv, new FrameLayout.LayoutParams(-1, -1));
        } else {
            b.setBackground(Ui.round(MediaScreen2.colorFor(s.name), dp(radius)));
            TextView tv = Ui.oneLine(Ui.text(c, webInitials(s.name), Math.round(size * 0.3f), WHITE, Typeface.DEFAULT_BOLD));
            tv.setGravity(Gravity.CENTER);
            b.addView(tv, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        }
        return b;
    }

    private static final java.util.Set<String> GENERIC = new java.util.HashSet<>(java.util.Arrays.asList(
            "radio", "network", "fm", "web", "online", "the", "il", "la", "lo", "le", "di", "de", "del", "della", "e", "and", "-", "&"));

    /**
     * Sigla quando manca il logo, senza le parole generiche e con i numeri interi:
     * «Radio 105 Network» → 105, «Rai Radio 1» → R1, «Virgin Radio Classic Rock» → VCR.
     */
    static String webInitials(String name) {
        if (name == null || name.trim().isEmpty()) return "";
        StringBuilder b = new StringBuilder();
        for (String w : name.trim().split("[\\s/|]+")) {
            if (w.isEmpty() || GENERIC.contains(w.toLowerCase(java.util.Locale.ROOT))) continue;
            if (Character.isDigit(w.charAt(0))) {
                String num = w.replaceAll("[^0-9.,]", "");
                if (b.length() + num.length() <= 4) b.append(num);
            } else if (Character.isLetterOrDigit(w.charAt(0))) b.append(w.charAt(0));
            if (b.length() >= 3) break;
        }
        if (b.length() == 0) return MediaScreen2.initials(name);
        if (b.length() == 1) {
            // una sola parola: le prime tre lettere («Deejay» → DEE)
            for (String w : name.trim().split("\\s+")) {
                if (!GENERIC.contains(w.toLowerCase(java.util.Locale.ROOT)) && w.length() > 1 && Character.isLetter(w.charAt(0))) {
                    return (w.length() > 3 ? w.substring(0, 3) : w).toUpperCase(L.locale());
                }
            }
        }
        return b.toString().toUpperCase(L.locale());
    }

    /** griglia a 4 colonne: due righe riempiono l'altezza visibile, le altre si scorrono */
    private final class Grid extends ViewGroup {
        private int rowH;

        Grid(Context c) {
            super(c);
        }

        @Override
        protected void onMeasure(int ws, int hs) {
            int w = MeasureSpec.getSize(ws), gap = dp(12);
            int vh = MeasureSpec.getSize(hs);   // dentro lo ScrollView: altezza visibile
            rowH = vh > dp(100) ? (vh - gap) / 2 : dp(190);
            int colW = (w - 3 * gap) / 4, n = getChildCount(), rows = (n + 3) / 4;
            for (int i = 0; i < n; i++)
                getChildAt(i).measure(MeasureSpec.makeMeasureSpec(colW, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(rowH, MeasureSpec.EXACTLY));
            setMeasuredDimension(w, rows == 0 ? 0 : rows * rowH + (rows - 1) * gap);
        }

        @Override
        protected void onLayout(boolean changed, int l, int tp, int r, int b) {
            int gap = dp(12), colW = (r - l - 3 * gap) / 4;
            for (int i = 0; i < getChildCount(); i++) {
                int x = (i % 4) * (colW + gap), y = (i / 4) * (rowH + gap);
                getChildAt(i).layout(x, y, x + colW, y + rowH);
            }
        }
    }

    // =========================================================================================
    // scopri: generi, ricerca, elenco
    // =========================================================================================

    private final Runnable searchRun = this::load;

    private void buildChips() {
        chips.removeAllViews();
        Context c = getContext();
        boolean it = L.it();
        boolean searching = search.getText().toString().trim().length() >= 2;
        for (int i = 0; i < GENRES.length; i++) {
            final int idx = i;
            boolean on = !searching && i == genre;
            TextView tv = Ui.oneLine(Ui.text(c, it ? GENRES[i][0] : GENRES[i][1], 21, WHITE, Ui.MEDIUM));
            tv.setGravity(Gravity.CENTER);
            tv.setPadding(dp(24), 0, dp(24), 0);
            tv.setBackground(on ? Ui.round(BLUE, dp(27)) : NewHomeView.pressChip(c, SEG, 27, t));
            tv.setOnClickListener(v -> {
                genre = idx;
                if (search.getText().length() > 0) search.setText("");   // il testo vuoto ricarica da solo
                else { loadedFor = ""; load(); }
                hideKeyboard();
            });
            chips.addView(tv, Ui.margins(new LayoutParams(-2, dp(54)), i == 0 ? 0 : dp(10), 0, 0, 0));
        }
    }

    private void load() {
        String q = search.getText().toString().trim();
        String key = (q.length() >= 2 ? "n:" + q : "g:" + GENRES[genre][2]) + "|" + web.country();
        buildChips();
        if (key.equals(loadedFor)) return;
        loadedFor = key;
        results = new ArrayList<>();
        adapter.notifyDataSetChanged();
        listMsg.setText(tr("Caricamento…", "Loading…"));
        listMsg.setVisibility(VISIBLE);
        WebRadio.Results cb = (found, err) -> {
            if (!key.equals(loadedFor)) return;
            results = found;
            adapter.notifyDataSetChanged();
            scrollTop();
            if (err != null) { listMsg.setText(err); loadedFor = ""; }
            else if (found.isEmpty()) listMsg.setText(tr("Nessuna stazione trovata", "No stations found"));
            listMsg.setVisibility(err != null || found.isEmpty() ? VISIBLE : GONE);
        };
        if (q.length() >= 2) web.search(q, cb);
        else web.browse(GENRES[genre][2], cb);
    }

    private void scrollTop() {
        try {
            list.setSelection(0);
        } catch (Throwable ignored) {
        }
    }

    private final class ResAdapter extends BaseAdapter {
        @Override public int getCount() { return results.size(); }

        @Override public Object getItem(int p) { return results.get(p); }

        @Override public long getItemId(int p) { return p; }

        @Override
        public View getView(int p, View conv, ViewGroup parent) {
            Context c = getContext();
            Row h;
            if (conv == null) {
                h = new Row();
                LinearLayout r = Ui.row(c);
                r.setGravity(Gravity.CENTER_VERTICAL);
                r.setPadding(dp(14), dp(8), dp(8), dp(8));
                r.setLayoutParams(new ListView.LayoutParams(-1, dp(96)));
                h.logo = new FrameLayout(c);
                r.addView(h.logo, new LayoutParams(dp(68), dp(68)));
                LinearLayout txt = Ui.column(c);
                h.name = Ui.oneLine(Ui.text(c, "", 22, WHITE, Ui.MEDIUM));
                txt.addView(h.name, new LayoutParams(-1, -2));
                h.detail = Ui.oneLine(Ui.text(c, "", 17, SUB, Ui.REGULAR));
                txt.addView(h.detail, Ui.margins(new LayoutParams(-1, -2), 0, dp(4), 0, 0));
                r.addView(txt, Ui.margins(Ui.lpWeight(0, -2, 1), dp(18), 0, dp(10), 0));
                h.star = new FrameLayout(c);
                h.starIv = Ui.icon(c, R.drawable.ic_star, WHITE, 32);
                h.star.addView(h.starIv, new FrameLayout.LayoutParams(dp(32), dp(32), Gravity.CENTER));
                h.star.setBackground(NewHomeView.pressChip(c, 0, 32, t));
                h.star.setClickable(true);
                r.addView(h.star, new LayoutParams(dp(72), dp(72)));
                r.setTag(h);
                conv = r;
            } else h = (Row) conv.getTag();
            final WebRadio.Station s = results.get(p);
            WebRadio.Station cur = web.current();
            boolean on = cur != null && cur.id.equals(s.id);
            conv.setBackground(on ? NewHomeView.chipBg(TILE_ON, dp(20)) : NewHomeView.pressChip(c, 0, 20, t));
            setT(h.name, s.name);
            String g = s.genres();
            setT(h.detail, s.detail(L.it()) + (g.isEmpty() ? "" : " · " + g));
            String lk = s.id + (web.logo(s, false) != null ? "+" : "-");
            if (!lk.equals(h.logoKey)) {
                h.logoKey = lk;
                h.logo.removeAllViews();
                h.logo.addView(logoView(c, s, 68, 16, false), new FrameLayout.LayoutParams(-1, -1));
            }
            boolean fav = web.isFavorite(s);
            h.starIv.setImageResource(fav ? R.drawable.ic_star_on : R.drawable.ic_star);
            h.starIv.setColorFilter(fav ? STAR : DIM);
            h.star.setOnClickListener(v -> {
                if (!web.isFavorite(s) && web.favorites().size() >= 48) {
                    Confirm.toast(home.overlayRoot(), home.theme(), tr("Massimo 48 preferiti", "48 favourites at most"));
                    return;
                }
                web.toggleFavorite(s);
            });
            conv.setOnClickListener(v -> {
                hideKeyboard();
                media.playWeb(s, results);
            });
            return conv;
        }
    }

    private static final class Row {
        FrameLayout logo, star;
        ImageView starIv;
        TextView name, detail;
        String logoKey = "";
    }

    /** pulsante tondo come nella radio: main = bianco (play/pausa) */
    private FrameLayout roundBtn(Context c, int res, boolean main, View.OnClickListener l) {
        FrameLayout f = new FrameLayout(c);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        if (main) g.setColor(WHITE);
        else NewHomeView.setChipColor(g, CHIP);
        f.setBackground(new RippleDrawable(android.content.res.ColorStateList.valueOf(0x33FFFFFF), g, null));
        f.setClickable(true);
        f.setOnClickListener(l);
        int s = main ? 38 : 30;
        f.addView(Ui.icon(c, res, main ? PLAY_ICON : WHITE, s), new FrameLayout.LayoutParams(dp(s), dp(s), Gravity.CENTER));
        return f;
    }

    /** elenco dei paesi per la scelta in alto (nomi nella lingua del launcher) */
    static String[] countryCodes() {
        return COUNTRIES.clone();
    }
}

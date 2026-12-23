package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.mg4.launcher.L;
import com.mg4.launcher.R;

import java.util.List;

/**
 * 23/12/2026 (l'utente, Chat N, variante B «Schede con miniatura»): Impostazioni › Home e barra › Layout.
 * Tre schede per riga: miniatura della home (riquadri e tasti della barra), nome, tre puntini. Tocco = si usa.
 * L'ultima scheda è sempre la disposizione di serie. I dati sono in {@link HomeLayouts}.
 */
final class HomeLayoutsPage extends LinearLayout {
    /** pezzi grafici delle impostazioni (vetro, testi giorno/notte) e azioni sulla home */
    interface Kit {
        Drawable card(boolean selected);

        Drawable ripple(Drawable content, float radiusDp);

        Drawable dotsBg();

        TextView text(String s, float size, boolean sub, Typeface tf);

        /** simbolo di un tasto della barra ({@code app} "" = tasto di serie); null = in home non si vede */
        View barGlyph(String key, String app, int sizeDp);

        /** le preferenze della home sono cambiate: va ricostruita */
        void homeChanged();

        /** solo l'elenco è cambiato: si ridisegna la pagina */
        void refresh();
    }

    private static final int PER_ROW = 3, GAP = 16, PAD = 14, BAR_H = 28, DOTS = 56;

    private final Kit kit;
    private final Prefs prefs;
    private final FrameLayout popups;
    private final Theme gt;
    private final List<HomeLayouts.Layout> list;
    private final HomeLayouts.Layout now, standard = HomeLayouts.standard();
    /** false = il tasto 360 non è nella barra */
    private final boolean cam360;

    HomeLayoutsPage(Context c, Kit kit, Prefs prefs, FrameLayout popups, Theme gt) {
        super(c);
        this.kit = kit;
        this.prefs = prefs;
        this.popups = popups;
        this.gt = gt;
        setOrientation(VERTICAL);
        standard.name = tr("Disposizione di serie", "Standard layout");
        list = HomeLayouts.load(prefs);
        now = HomeLayouts.current(prefs);
        cam360 = Cam360.resolve(c, prefs).kind != Cam360.HIDDEN;
        HomeLayouts.Layout used = inUse();
        LinearLayout line = null;
        int cards = list.size() + 1;
        for (int i = 0; i < cards; i++) {
            if (i % PER_ROW == 0) {
                line = Ui.row(c);
                addView(line, Ui.margins(new LayoutParams(-1, -2), 0, i == 0 ? dp(4) : dp(12), 0, 0));
            }
            HomeLayouts.Layout l = i < list.size() ? list.get(i) : standard;
            line.addView(card(c, l, l == used), Ui.margins(Ui.lpWeight(0, -2, 1), i % PER_ROW == 0 ? 0 : dp(GAP), 0, 0, 0));
        }
        // posti vuoti dell'ultima riga: le schede restano larghe uguali
        for (int i = cards; i % PER_ROW != 0; i++) line.addView(new View(c), Ui.margins(Ui.lpWeight(0, 1, 1), dp(GAP), 0, 0, 0));
        // spazio per il bordo della scheda in uso in fondo alla pagina
        addView(new View(c), new LayoutParams(-1, dp(8)));
    }

    private int dp(float v) { return Ui.dp(getContext(), v); }

    private static String tr(String it, String en) { return L.it() ? it : en; }

    /** il layout uguale alla home di adesso (prima quelli salvati, poi quello di serie); null = home non salvata */
    private HomeLayouts.Layout inUse() {
        for (HomeLayouts.Layout l : list) if (l.looksLike(now, cam360)) return l;
        return standard.looksLike(now, cam360) ? standard : null;
    }

    private View card(Context c, HomeLayouts.Layout l, boolean used) {
        LinearLayout card = Ui.column(c);
        card.setPadding(dp(PAD), dp(PAD), dp(PAD), dp(PAD));
        card.setBackground(kit.ripple(kit.card(used), 22));
        card.setClickable(true);
        card.setContentDescription(l.name);
        card.setOnClickListener(v -> { if (!used) use(l); });

        Thumb thumb = new Thumb(c);
        for (HomeLayouts.Tile t : HomeLayouts.tiles(l)) thumb.add(t, tileGlyph(c, t.key));
        card.addView(thumb, new LayoutParams(-1, -2));

        LinearLayout bar = Ui.row(c);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackground(Ui.round(0x40000000, dp(8)));
        for (List<String> k : HomeLayouts.bar(l, cam360)) {
            View g = kit.barGlyph(k.get(0), k.get(1), 18);
            if (g == null) continue;
            FrameLayout cell = new FrameLayout(c);
            cell.addView(g, new FrameLayout.LayoutParams(g.getLayoutParams().width, g.getLayoutParams().height, Gravity.CENTER));
            boolean wide = k.get(1).isEmpty() && (k.get(0).equals("ventola") || k.get(0).equals("temperatura"));
            bar.addView(cell, Ui.lpWeight(0, -1, wide ? 1.4f : 1));
        }
        card.addView(bar, Ui.margins(new LayoutParams(-1, dp(BAR_H)), 0, dp(6), 0, 0));

        LinearLayout foot = Ui.row(c);
        foot.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout names = Ui.column(c);
        names.addView(Ui.oneLine(kit.text(l.name, 23, false, Ui.MEDIUM)));
        names.addView(Ui.oneLine(kit.text(used ? tr("In uso", "In use") : tr("Tocca per usarlo", "Tap to use it"), 16, true, Ui.REGULAR)),
                Ui.margins(new LayoutParams(-2, -2), 0, dp(2), 0, 0));
        foot.addView(names, Ui.margins(Ui.lpWeight(0, -2, 1), 0, 0, dp(10), 0));
        if (l != standard) {   // quella di serie non si cambia e non si elimina
            Dots dots = new Dots(c);
            dots.setBackground(kit.ripple(kit.dotsBg(), 18));
            dots.setContentDescription(tr("Altro", "More"));
            dots.setOnClickListener(v -> menu(l));
            foot.addView(dots, new LayoutParams(dp(DOTS), dp(DOTS)));
        }
        card.addView(foot, Ui.margins(new LayoutParams(-1, dp(DOTS)), 0, dp(10), 0, 0));
        return card;
    }

    // ------------------------------------------------------------------ azioni

    /** «Salva layout attuale»: chiede il nome e aggiunge la home di adesso all'elenco */
    void saveCurrent() {
        String proposed = HomeLayouts.cleanName("", "Layout " + (list.size() + 1), list, null);
        Confirm.input(popups, gt, tr("Salva layout attuale", "Save current layout"),
                tr("Widget e tasti della barra come sono adesso", "Widgets and bar buttons as they are now"),
                proposed, tr("Nome del layout", "Layout name"), L.s(R.string.btn_cancel), tr("Salva", "Save"), true, typed -> {
                    HomeLayouts.Layout l = HomeLayouts.current(prefs);
                    l.name = HomeLayouts.cleanName(typed, proposed, list, null);
                    list.add(l);
                    store();
                });
    }

    private void use(HomeLayouts.Layout l) {
        if (inUse() != null) {
            applyNow(l);
            return;
        }
        // la home di adesso non è in nessun layout: cambiandola si perderebbe
        Confirm.show(popups, gt, tr("Usare «", "Use \"") + l.name + tr("»?", "\"?"),
                tr("La home di adesso non è salvata: se continui la perdi. Per tenerla, tocca prima «Salva layout attuale».",
                        "The current home isn't saved: if you continue you lose it. To keep it, tap \"Save current layout\" first."),
                L.s(R.string.btn_cancel), tr("Usa", "Use"), () -> applyNow(l));
    }

    private void applyNow(HomeLayouts.Layout l) {
        HomeLayouts.apply(prefs, l);
        kit.homeChanged();
    }

    private void menu(HomeLayouts.Layout l) {
        Confirm.pick(popups, gt, l.name, "", new String[]{tr("Rinomina", "Rename"), tr("Aggiorna con la home di adesso", "Update with the current home")},
                -1, L.s(R.string.btn_cancel), i -> {
                    if (i == 0) rename(l);
                    else update(l);
                }, tr("Elimina", "Delete"), () -> delete(l));
    }

    private void rename(HomeLayouts.Layout l) {
        Confirm.input(popups, gt, tr("Rinomina layout", "Rename layout"), "", l.name, tr("Nome del layout", "Layout name"),
                L.s(R.string.btn_cancel), tr("Salva", "Save"), true, typed -> {
                    l.name = HomeLayouts.cleanName(typed, l.name, list, l);
                    store();
                });
    }

    private void update(HomeLayouts.Layout l) {
        Confirm.show(popups, gt, tr("Aggiornare «", "Update \"") + l.name + tr("»?", "\"?"),
                tr("Il layout salvato viene sostituito con i widget e i tasti di adesso.",
                        "The saved layout is replaced with the current widgets and buttons."),
                L.s(R.string.btn_cancel), tr("Aggiorna", "Update"), () -> {
                    HomeLayouts.Layout fresh = HomeLayouts.current(prefs);
                    fresh.name = l.name;
                    list.set(list.indexOf(l), fresh);
                    store();
                });
    }

    private void delete(HomeLayouts.Layout l) {
        Confirm.show(popups, gt, tr("Eliminare «", "Delete \"") + l.name + tr("»?", "\"?"),
                tr("Si elimina solo il layout salvato: la home resta com'è.", "Only the saved layout is deleted: the home stays as it is."),
                L.s(R.string.btn_cancel), tr("Elimina", "Delete"), () -> {
                    list.remove(l);
                    store();
                });
    }

    private void store() {
        HomeLayouts.save(prefs, list);
        kit.refresh();
    }

    // ------------------------------------------------------------------ miniatura

    private View tileGlyph(Context c, String key) {
        switch (key) {
            case "batteria": return new Ring(c, 0xFF5CE0A0, 285);
            case "gomme": return new Ring(c, 0xFFFFFFFF, 360);
            case "meteo": return glyph(c, R.drawable.ic_cloud, 0xFFFFFFFF, null, 0);
            case "auto": return glyph(c, R.drawable.ic_bar_car, 0xFFFF9A2E, null, 0);
            case "navigazione": return glyph(c, R.drawable.ic_bar_nav, 0xFFFFFFFF, Ui.round(0xFF2F7BEA, dp(10)), 10);
            default:
                GradientDrawable disc = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0xFFA98BFF, 0xFFFF6FB0, 0xFFFFA07A});
                disc.setShape(GradientDrawable.OVAL);
                return glyph(c, R.drawable.ic_bar_music, 0xFFFFFFFF, disc, 12);
        }
    }

    private ImageView glyph(Context c, int res, int color, Drawable bg, int padDp) {
        ImageView iv = new ImageView(c);
        iv.setImageResource(res);
        iv.setColorFilter(color);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        iv.setBackground(bg);
        iv.setPadding(dp(padDp), dp(padDp), dp(padDp), dp(padDp));
        return iv;
    }

    /** riquadri della home in piccolo, con le proporzioni vere (area 1872 × 535, 8 colonne × 2 mezze righe) */
    private static final class Thumb extends ViewGroup {
        private final List<HomeLayouts.Tile> tiles = new java.util.ArrayList<>();
        private final int gap;

        Thumb(Context c) {
            super(c);
            gap = Ui.dp(c, 4);
        }

        void add(HomeLayouts.Tile t, View glyph) {
            tiles.add(t);
            FrameLayout box = new FrameLayout(getContext());
            box.setBackground(Ui.round(0x21FFFFFF, Ui.dp(getContext(), 8)));
            int side = Ui.dp(getContext(), t.key.equals("auto") ? (t.cols > 2 && !t.half ? 76 : t.half ? 44 : 56)
                    : t.key.equals("navigazione") || t.key.equals("media") ? (t.half ? 38 : t.cols == 1 ? 36 : 50) : 24);
            box.addView(glyph, new FrameLayout.LayoutParams(side, side, Gravity.CENTER));
            addView(box);
        }

        @Override protected void onMeasure(int ws, int hs) {
            int w = MeasureSpec.getSize(ws), h = Math.round(w * 535f / 1872f);
            setMeasuredDimension(w, h);
            for (int i = 0; i < getChildCount(); i++) {
                HomeLayouts.Tile t = tiles.get(i);
                getChildAt(i).measure(MeasureSpec.makeMeasureSpec(x(w, t.col + t.cols) - gap - x(w, t.col), MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(t.half ? (h - gap) / 2 : h, MeasureSpec.EXACTLY));
            }
        }

        /** bordo sinistro della colonna */
        private int x(int w, int col) { return Math.round(col * (w + gap) / (float) HomeGrid.COLS); }

        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
            for (int i = 0; i < getChildCount(); i++) {
                View v = getChildAt(i);
                int left = x(r - l, tiles.get(i).col), top = tiles.get(i).bottom ? b - t - v.getMeasuredHeight() : 0;
                v.layout(left, top, left + v.getMeasuredWidth(), top + v.getMeasuredHeight());
            }
        }
    }

    /** anello: batteria (aperto) e gomma (chiuso) */
    private static final class Ring extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF oval = new RectF();
        private final int sweep;

        Ring(Context c, int color, int sweep) {
            super(c);
            this.sweep = sweep;
            p.setColor(color);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeWidth(Ui.dp(c, sweep == 360 ? 4 : 3));
        }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            float in = p.getStrokeWidth() / 2 + 1;
            oval.set(in, in, w - in, h - in);
        }

        @Override protected void onDraw(Canvas c) { c.drawArc(oval, -90, sweep, false, p); }
    }

    /** i tre puntini */
    private static final class Dots extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        Dots(Context c) {
            super(c);
            p.setColor(0xFFFFFFFF);
            setClickable(true);
        }

        @Override protected void onDraw(Canvas c) {
            float r = Ui.dp(getContext(), 2.6f), step = Ui.dp(getContext(), 9);
            for (int i = -1; i <= 1; i++) c.drawCircle(getWidth() / 2f + i * step, getHeight() / 2f, r, p);
        }
    }
}

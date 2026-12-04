package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.mg4.launcher.L;
import com.mg4.launcher.R;
import com.mg4.launcher.apps.AppCatalog;
import com.mg4.launcher.apps.IconStyler;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Griglia di tutte le app: sezione "Auto" (icone disegnate) e "Installate da te" (icone ridisegnate in automatico). */
public final class AppsView extends LinearLayout {

    /** Chi ospita la pagina App (MainActivity). */
    public interface Host {
        /** 1.0.1.125: apre l'app o una nostra schermata (tessere del gruppo «Rivela») */
        boolean launchApp(AppCatalog.App a);

        /** pacchetto del navigatore preferito, per metterlo tra le app dell'auto */
        String navPackageHint();

        void openSettings();

        void closeApps();
    }

    // ---- misure della pagina (dp, prima della scala k) ----
    private static final int PAGE_PAD = 20, HEAD_H = 60, TILE_ROW_H = 124, TILE_BOX = 72, BADGE = 28;

    private final AppCatalog catalog;
    private final Prefs prefs;
    private final Host host;
    private final Theme t;
    private final int COLUMNS;   // 8, icone «Molto grande» (Prefs.appsColumns)
    private final float k;       // scala della schermata App (dimensioneApp)
    private final TextView editBtn;
    private final LinearLayout content;
    private ScrollView scroll;
    private boolean editing;
    /** app di ogni tessera a video (per il menu della pressione lunga) */
    private final java.util.Map<View, AppCatalog.App> tileApp = new java.util.HashMap<>();
    /** le icone ricolorate arrivano dal thread «mg4-icon» */
    private final Handler main = new Handler(Looper.getMainLooper());

    public AppsView(Context c, Theme t, AppCatalog catalog, Prefs prefs, Host host) {
        super(c);
        this.catalog = catalog;
        this.prefs = prefs;
        this.host = host;
        this.t = t;
        COLUMNS = prefs.appsColumns();
        k = prefs.appsScaleFactor();
        setOrientation(VERTICAL);
        setBackgroundColor(t.bg);
        setPadding(dp(PAGE_PAD), dp(PAGE_PAD), dp(PAGE_PAD), dp(PAGE_PAD));

        editBtn = makeEditButton(c);
        addView(makeHeader(c));
        content = Ui.column(c);
        content.setPadding(dp(20), dp(16), dp(20), dp(20));
        scroll = makeScroll(c, content);
        addView(scroll, Ui.margins(Ui.lpWeight(-1, 0, 1), 0, dp(16), 0, 0));
        setEditing(false);
    }

    /** Pulsante «Modifica» / «Fine» in alto a destra. */
    private TextView makeEditButton(Context c) {
        TextView b = Ui.text(c, L.s(R.string.edit), 19, t.text, Ui.MEDIUM);
        b.setContentDescription(L.s(R.string.edit_desc));
        b.setPadding(dp(26), 0, dp(26), 0);
        b.setGravity(Gravity.CENTER);
        b.setClickable(true);
        b.setOnClickListener(v -> setEditing(!editing));
        return b;
    }

    /** Riga del titolo: «App» a sinistra, Modifica e rotella delle impostazioni a destra. */
    private LinearLayout makeHeader(Context c) {
        // alla home si torna scorrendo verso destra (o con il tasto Home): niente tasto indietro
        TextView title = Ui.text(c, L.s(R.string.apps_title), 32, t.text, Ui.MEDIUM);
        View gear = Ui.iconButton(c, t, R.drawable.ic_gear, t.text, t.panel, HEAD_H, 28, 18, L.s(R.string.settings_desc),
                v -> host.openSettings());
        LinearLayout bar = Ui.row(c);
        bar.setPadding(dp(8), dp(4), dp(8), dp(4));
        bar.addView(title, Ui.margins(Ui.lp(-2, -2), dp(12), 0, 0, 0));
        bar.addView(Ui.spacer(c));
        bar.addView(editBtn, Ui.margins(Ui.lp(-2, dp(HEAD_H)), 0, 0, dp(12), 0));
        bar.addView(gear);
        return bar;
    }

    /** Pannello che scorre con i gruppi di app. */
    private ScrollView makeScroll(Context c, LinearLayout inner) {
        ScrollView sv = new ScrollView(c);
        sv.setVerticalScrollBarEnabled(false);
        // pagina App della home Nuova: stesso vetro delle schede della home (segue la miscela giorno/notte);
        // con un tema a colori pieni basta il riquadro arrotondato
        boolean seeThrough = Color.alpha(t.panel) < 255;
        sv.setBackground(seeThrough ? NewHomeView.glass(c, 30) : Ui.round(t.panel, dp(24)));
        sv.setClipToOutline(true);
        sv.addView(inner, new FrameLayout.LayoutParams(-1, -2));
        return sv;
    }

    private void setEditing(boolean on) {
        editing = on;
        int fill = on ? t.accent : t.panel;
        editBtn.setBackground(Ui.pressable(getContext(), fill, 30, t));
        editBtn.setTextColor(on ? t.onAccent : t.text);
        editBtn.setText(L.s(on ? R.string.done : R.string.edit));
        reload();
    }

    /** Chiave salvata nelle preferenze (app nascoste, ordine): pacchetto più attività, o «@schermata» per le nostre. */
    private static String key(AppCatalog.App a) {
        String screen = AppCatalog.screenOf(a);
        String tail;
        if (screen != null) tail = "@" + screen;
        else if (a.component == null) tail = "";
        else tail = a.component.getClassName();
        return a.packageName + "/" + tail;
    }

    private int dp(float v) {
        return Ui.dp(getContext(), v);
    }

    /** Ricostruisce i pannelli (anche quando si installa o si rimuove un'app). */
    public void reload() {
        content.removeAllViews();
        tileApp.clear();
        Context c = getContext();
        Set<String> hidden = prefs.hiddenApps();
        String note = editing ? L.s(R.string.edit_note) : null;
        // 18/11/2026: tre pannelli a vetro (Rivela, Auto, Altre app), senza frasi di spiegazione sotto i titoli.
        // In Modifica si nascondono (tocco) e si riordinano trascinandole dentro il loro pannello.
        boolean it = L.it();
        String hint = host.navPackageHint();
        addGroup(c, "rivela", "RIVELA", editing ? note : null, catalog.rivelaApps(hint), hidden, 0);
        addGroup(c, "mg", L.s(R.string.section_car), editing ? note : null, catalog.factoryApps(hint), hidden, dp(14));
        String mineNote = editing ? note + (it ? " · tieni premuto per spostare o per il menu" : " · hold to move or for the menu") : null;
        addGroup(c, "mie", L.s(R.string.section_mine), mineNote, catalog.userApps(), hidden, dp(14));
    }

    private void addGroup(Context c, String group, String title, String note, List<AppCatalog.App> apps, Set<String> hidden, int top) {
        List<AppCatalog.App> shown = new ArrayList<>();
        for (AppCatalog.App a : ordered(group, apps)) if (editing || !hidden.contains(key(a))) shown.add(a);
        if (shown.isEmpty()) return;
        LinearLayout pn = Ui.column(c);
        pn.setTag("pnl");
        pn.setPadding(dp(18), dp(12), dp(18), dp(6));
        pn.setBackground(panelBg());
        pn.addView(section(c, title, note));
        curPanel = pn;
        curGroup = group;
        addGrid(c, shown, hidden);
        curGroup = null;
        curPanel = null;
        content.addView(pn, Ui.margins(new LayoutParams(-1, -2), 0, top, 0, 0));
    }

    private LinearLayout curPanel;

    /** fondo del pannello di un gruppo: velo chiaro con bordo sottile, nel colore del testo del tema */
    private android.graphics.drawable.GradientDrawable panelBg() {
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setCornerRadius(dp(26));
        g.setColor((t.text & 0xFFFFFF) | 0x12000000);
        g.setStroke(Math.max(1, dp(1)), (t.text & 0xFFFFFF) | 0x22000000);
        return g;
    }

    /** righe della griglia, dentro i pannelli dei gruppi */
    private List<LinearLayout> gridRows() {
        List<LinearLayout> out = new ArrayList<>();
        for (int i = 0; i < content.getChildCount(); i++) {
            View p = content.getChildAt(i);
            if (!(p instanceof LinearLayout)) continue;
            LinearLayout pn = (LinearLayout) p;
            for (int j = 0; j < pn.getChildCount(); j++) {
                View r = pn.getChildAt(j);
                if (r instanceof LinearLayout && r.getTag() == null) out.add((LinearLayout) r);
            }
        }
        return out;
    }

    private String curGroup;

    /** app nell'ordine salvato per il gruppo; le nuove in fondo nell'ordine di serie */
    private List<AppCatalog.App> ordered(String group, List<AppCatalog.App> apps) {
        List<AppCatalog.App> out = new ArrayList<>();
        String o = prefs.appOrder(group);
        if (!o.isEmpty()) {
            for (String k : o.split("\n")) {
                for (AppCatalog.App a : apps) if (k.equals(key(a)) && !out.contains(a)) out.add(a);
            }
        }
        for (AppCatalog.App a : apps) if (!out.contains(a)) out.add(a);
        return out;
    }

    // ---- 22/11/2026: spostamento come sugli smartphone ----
    // Tieni premuta un'app (anche senza Modifica): si solleva, la trascini e le altre del suo pannello si spostano
    // mentre muovi il dito; quando lo lasci resta lì. Tenuta premuta senza muoverla: menu (Disinstalla, Nascondi,
    // Informazioni). In Modifica si solleva anche trascinando subito, come prima. Solo dentro il proprio pannello.

    private static final long LIFT_MS = 450;
    private float dx0, dy0;
    private View pressTile, dragTile;
    private float dragAlpha = 1f;
    private ImageView ghost;
    private float ghostX0, ghostY0;
    private boolean moved;
    private List<View> liveTiles;
    private final Runnable lift = () -> {
        if (pressTile != null && ghost == null) liftTile(pressTile);
    };

    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent e) {
        if (ghost != null) {
            dragTouch(e);
            return true;
        }
        switch (e.getActionMasked()) {
            case android.view.MotionEvent.ACTION_DOWN:
                dx0 = e.getRawX();
                dy0 = e.getRawY();
                pressTile = tileAt(dx0, dy0);
                removeCallbacks(lift);
                if (pressTile != null) postDelayed(lift, LIFT_MS);
                break;
            case android.view.MotionEvent.ACTION_MOVE:
                float d = (float) Math.hypot(e.getRawX() - dx0, e.getRawY() - dy0);
                if (editing && pressTile != null && d > dp(18)) {   // in Modifica: si trascina subito
                    removeCallbacks(lift);
                    liftTile(pressTile);
                    if (ghost != null) {
                        moved = true;
                        dragTouch(e);
                        return true;
                    }
                }
                if (d > android.view.ViewConfiguration.get(getContext()).getScaledTouchSlop()) removeCallbacks(lift);
                break;
            case android.view.MotionEvent.ACTION_UP:
            case android.view.MotionEvent.ACTION_CANCEL:
                removeCallbacks(lift);
                pressTile = null;
                break;
        }
        return super.dispatchTouchEvent(e);
    }

    /** tessera (app) sotto il punto, dentro la griglia */
    private View tileAt(float rx, float ry) {
        for (LinearLayout row : gridRows()) {
            for (int j = 0; j < row.getChildCount(); j++) {
                View v = row.getChildAt(j);
                if (!(v.getTag() instanceof String[])) continue;
                int[] p = new int[2];
                v.getLocationOnScreen(p);
                if (rx >= p[0] && rx < p[0] + v.getWidth() && ry >= p[1] && ry < p[1] + v.getHeight()) return v;
            }
        }
        return null;
    }

    /** tessere del pannello di {@code v}, nell'ordine a video */
    private List<View> groupTiles(View v) {
        List<View> out = new ArrayList<>();
        String g = ((String[]) v.getTag())[0];
        for (LinearLayout row : gridRows()) {
            for (int j = 0; j < row.getChildCount(); j++) {
                Object tg = row.getChildAt(j).getTag();
                if (tg instanceof String[] && ((String[]) tg)[0].equals(g)) out.add(row.getChildAt(j));
            }
        }
        return out;
    }

    private void liftTile(View v) {
        View rv = getRootView();
        if (!(rv instanceof FrameLayout)) return;
        // il tocco non è più dell'app: niente apertura al rilascio
        long now = android.os.SystemClock.uptimeMillis();
        android.view.MotionEvent cancel = android.view.MotionEvent.obtain(now, now, android.view.MotionEvent.ACTION_CANCEL, 0, 0, 0);
        super.dispatchTouchEvent(cancel);
        cancel.recycle();
        v.setPressed(false);

        dragTile = v;
        moved = false;
        liveTiles = groupTiles(v);
        Bitmap bm = Bitmap.createBitmap(Math.max(1, v.getWidth()), Math.max(1, v.getHeight()), Bitmap.Config.ARGB_8888);
        v.draw(new android.graphics.Canvas(bm));
        ghost = new ImageView(getContext());
        ghost.setImageBitmap(bm);
        int[] p = new int[2], ro = new int[2];
        v.getLocationOnScreen(p);
        rv.getLocationOnScreen(ro);
        ((FrameLayout) rv).addView(ghost, new FrameLayout.LayoutParams(v.getWidth(), v.getHeight()));
        ghostX0 = p[0] - ro[0];
        ghostY0 = p[1] - ro[1];
        ghost.setX(ghostX0);
        ghost.setY(ghostY0);
        ghost.setElevation(dp(12));
        ghost.animate().scaleX(1.15f).scaleY(1.15f).setDuration(120).start();
        dragAlpha = v.getAlpha();
        v.setAlpha(0f);   // al suo posto resta lo spazio vuoto, come sui telefoni
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);   // niente scorrimento o cambio pagina
        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
    }

    private void dragTouch(android.view.MotionEvent e) {
        switch (e.getActionMasked()) {
            case android.view.MotionEvent.ACTION_MOVE: {
                ghost.setX(ghostX0 + e.getRawX() - dx0);
                ghost.setY(ghostY0 + e.getRawY() - dy0);
                if (Math.hypot(e.getRawX() - dx0, e.getRawY() - dy0) > dp(12)) moved = true;
                autoScroll(e.getRawY());
                View over = tileAt(e.getRawX(), e.getRawY());
                if (over != null && over != dragTile && liveTiles.contains(over)) {
                    int to = liveTiles.indexOf(over);
                    liveTiles.remove(dragTile);
                    liveTiles.add(to, dragTile);
                    reflow();
                }
                break;
            }
            case android.view.MotionEvent.ACTION_UP:
                if (!moved) {
                    View v = dragTile;
                    endDrag(false);
                    AppCatalog.App app = tileApp.get(v);
                    if (app != null) showMenu(app);
                } else endDrag(true);
                break;
            case android.view.MotionEvent.ACTION_CANCEL:
                endDrag(false);
                reload();
                break;
        }
    }

    /** vicino al bordo alto o basso della griglia la pagina scorre da sola */
    private void autoScroll(float ry) {
        if (scroll == null) return;
        int[] p = new int[2];
        scroll.getLocationOnScreen(p);
        int edge = dp(70);
        if (ry < p[1] + edge) scroll.scrollBy(0, -dp(14));
        else if (ry > p[1] + scroll.getHeight() - edge) scroll.scrollBy(0, dp(14));
    }

    /** rimette le tessere del pannello nell'ordine di liveTiles, con un breve scorrimento delle altre al loro posto */
    private void reflow() {
        if (!(dragTile.getParent() instanceof LinearLayout) || !(dragTile.getParent().getParent() instanceof LinearLayout)) return;
        LinearLayout panel = (LinearLayout) dragTile.getParent().getParent();
        final java.util.Map<View, int[]> before = new java.util.HashMap<>();
        for (View v : liveTiles) {
            int[] p = new int[2];
            v.getLocationOnScreen(p);
            before.put(v, p);
        }
        List<LinearLayout> rows = new ArrayList<>();
        for (int j = 0; j < panel.getChildCount(); j++) {
            View r = panel.getChildAt(j);
            if (r instanceof LinearLayout && r.getTag() == null) rows.add((LinearLayout) r);
        }
        for (LinearLayout r : rows) r.removeAllViews();
        int n = 0;
        for (LinearLayout r : rows) {
            for (int c = 0; c < COLUMNS; c++) {
                if (n < liveTiles.size()) r.addView(liveTiles.get(n++));
                else r.addView(new View(getContext()), Ui.lpWeight(0, -1, 1));
            }
        }
        panel.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                panel.getViewTreeObserver().removeOnPreDrawListener(this);
                for (View v : liveTiles) {
                    int[] old = before.get(v), now = new int[2];
                    if (old == null || v == dragTile) continue;
                    v.getLocationOnScreen(now);
                    float tx = old[0] - now[0] + v.getTranslationX(), ty = old[1] - now[1] + v.getTranslationY();
                    if (tx == 0 && ty == 0) continue;
                    v.setTranslationX(tx);
                    v.setTranslationY(ty);
                    v.animate().translationX(0).translationY(0).setDuration(160).start();
                }
                return true;
            }
        });
    }

    private void endDrag(boolean save) {
        if (ghost != null && ghost.getParent() instanceof android.view.ViewGroup) ((android.view.ViewGroup) ghost.getParent()).removeView(ghost);
        ghost = null;
        if (dragTile != null) dragTile.setAlpha(dragAlpha);
        if (save && dragTile != null && liveTiles != null) {
            String group = ((String[]) dragTile.getTag())[0];
            List<String> order = new ArrayList<>();
            for (View v : liveTiles) order.add(((String[]) v.getTag())[1]);
            prefs.setAppOrder(group, android.text.TextUtils.join("\n", order));
            com.mg4.launcher.svc.Diag.put("app.ordine." + group, order.size() + " app");
        }
        dragTile = null;
        pressTile = null;
        liveTiles = null;
    }

    /** menu della pressione lunga senza spostare: Disinstalla (app installate da fuori), Nascondi, Informazioni */
    private void showMenu(AppCatalog.App app) {
        View rv = getRootView().findViewById(android.R.id.content);
        if (!(rv instanceof FrameLayout)) return;
        FrameLayout root = (FrameLayout) rv;
        boolean it = L.it();
        Context c = getContext();
        List<String> opts = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();
        if (app.packageName != null && com.mg4.launcher.svc.AppUninstall.removable(c, app.packageName)) {
            opts.add(it ? "Disinstalla" : "Uninstall");
            acts.add(() -> askUninstall(app));
        }
        opts.add(it ? "Nascondi" : "Hide");
        acts.add(() -> {
            prefs.setAppHidden(key(app), true);
            reload();
            Confirm.toast(root, t, it ? "Nascosta: la rimetti da «Modifica»" : "Hidden: bring it back from \u201cEdit\u201d");
        });
        if (app.packageName != null && AppCatalog.screenOf(app) == null) {
            opts.add(it ? "Informazioni app" : "App info");
            acts.add(() -> {
                try {
                    c.startActivity(new android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            android.net.Uri.parse("package:" + app.packageName)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
                } catch (Throwable e) {
                    Confirm.toast(root, t, it ? "Informazioni non disponibili sull'auto" : "App info not available on the car");
                }
            });
        }
        Confirm.pick(root, t, app.label, "", opts.toArray(new String[0]), -1, L.s(R.string.btn_cancel), i -> acts.get(i).run());
    }

    /** Conferma e disinstalla un'app installata da fuori. */
    private void askUninstall(AppCatalog.App app) {
        View rv = getRootView().findViewById(android.R.id.content);
        if (!(rv instanceof FrameLayout)) return;
        FrameLayout root = (FrameLayout) rv;
        boolean it = L.it();
        Confirm.show(root, t, it ? "Disinstallare «" + app.label + "»?" : "Uninstall \u201c" + app.label + "\u201d?",
                it ? "L'app e i suoi dati vengono rimossi dall'auto. Per riaverla va reinstallata."
                        : "The app and its data are removed from the car. To get it back it must be installed again.",
                L.s(R.string.btn_cancel), it ? "Disinstalla" : "Uninstall",
                () -> com.mg4.launcher.svc.AppUninstall.run(getContext(), app.packageName, (ok, why) -> {
                    if (ok) {
                        prefs.setAppHidden(key(app), false);
                        reload();
                        Confirm.toast(root, t, (it ? "Disinstallata: " : "Uninstalled: ") + app.label);
                    } else {
                        Confirm.toast(root, t, (it ? "Non disinstallata: " : "Not uninstalled: ") + why);
                    }
                }));
    }

    /** Titolo del gruppo (maiuscoletto spaziato) con, in Modifica, la nota accanto. */
    private View section(Context c, String title, String note) {
        TextView name = Ui.text(c, title, 15, t.sub, Ui.MEDIUM);
        name.setLetterSpacing(0.07f);
        LinearLayout line = Ui.row(c);
        line.setTag("sec");   // gridRows salta questa riga
        line.setGravity(Gravity.BOTTOM);
        line.setPadding(dp(8), 0, 0, dp(4));
        line.addView(name);
        if (note == null) return line;
        line.addView(Ui.text(c, note, 14, t.sub, Ui.REGULAR), Ui.margins(Ui.lp(-2, -2), dp(12), 0, 0, 0));
        return line;
    }

    /**
     * Righe di COLUMNS tessere nel pannello del gruppo; l'ultima riga si completa con celle vuote, così le tessere
     * hanno sempre la stessa larghezza. hidden: app nascoste (in Modifica si possono nascondere tutte).
     */
    private void addGrid(Context c, List<AppCatalog.App> apps, Set<String> hidden) {
        for (int first = 0; first < apps.size(); first += COLUMNS) {
            LinearLayout line = Ui.row(c);
            curPanel.addView(line, new LayoutParams(-1, dp(TILE_ROW_H * k)));
            for (int n = first; n < first + COLUMNS; n++) {
                View cell;
                if (n < apps.size()) {
                    AppCatalog.App app = apps.get(n);
                    cell = tile(c, app, hidden);
                    cell.setTag(new String[]{curGroup, key(app)});
                    tileApp.put(cell, app);
                } else {
                    cell = new View(c);
                }
                line.addView(cell, Ui.lpWeight(0, -1, 1));
            }
        }
    }

    /** Una tessera: icona colorata (con il segno ✓/× in Modifica) e nome sotto. */
    private View tile(Context c, AppCatalog.App app, Set<String> hidden) {
        final boolean canToggle = editing && hidden != null;
        final boolean off = canToggle && hidden.contains(key(app));
        LinearLayout cell = Ui.column(c);
        cell.setContentDescription(app.label);
        cell.setBackground(Ui.pressable(c, 0, 20, t));
        cell.setGravity(Gravity.CENTER);
        cell.setClickable(true);
        if (!editing) {
            cell.setOnClickListener(v -> {
                if (host.launchApp(app)) host.closeApps();
            });
        } else if (canToggle) {
            cell.setOnClickListener(v -> {   // tocco in Modifica: nascondi / rimetti
                prefs.setAppHidden(key(app), !off);
                reload();
            });
        } else {
            // in Modifica senza elenco delle nascoste: tessera spenta, non si tocca
            cell.setClickable(false);
            cell.setAlpha(0.3f);
        }

        FrameLayout box = iconBox(c, app);
        if (canToggle) {
            if (off) box.setAlpha(0.35f);
            FrameLayout holder = new FrameLayout(c);
            holder.addView(box, new FrameLayout.LayoutParams(dp(TILE_BOX * k), dp(TILE_BOX * k), Gravity.CENTER));
            holder.addView(editBadge(c, off), new FrameLayout.LayoutParams(dp(BADGE * k), dp(BADGE * k), Gravity.TOP | Gravity.END));
            cell.addView(holder, new LayoutParams(dp(88 * k), dp(80 * k)));
        } else {
            cell.addView(box, new LayoutParams(dp(TILE_BOX * k), dp(TILE_BOX * k)));
        }
        // 22/11/2026: la pressione lunga la gestisce dispatchTouchEvent (solleva e sposta, o menu)
        TextView name = Ui.oneLine(Ui.text(c, app.label, 16 * k, off ? t.sub : t.text, Ui.MEDIUM));
        name.setGravity(Gravity.CENTER);
        cell.addView(name, Ui.margins(new LayoutParams(-1, -2), dp(4), dp(10), dp(4), 0));
        return cell;
    }

    /** Segno in alto a destra in Modifica: ✓ app visibile, × app nascosta. */
    private View editBadge(Context c, boolean off) {
        FrameLayout dot = new FrameLayout(c);
        dot.setBackground(Ui.round(off ? t.track : t.accent, dp(14)));
        int res = off ? R.drawable.ic_close : R.drawable.ic_check;
        dot.addView(Ui.icon(c, res, off ? t.text : t.onAccent, 18),
                new FrameLayout.LayoutParams(dp(18 * k), dp(18 * k), Gravity.CENTER));
        return dot;
    }

    /**
     * 1.0.1.102: tessera a superellisse colorata con il simbolo bianco (AppIcon). Le nostre icone si colorano subito;
     * per le app installate simbolo e colore si ricavano dall'icona originale in un thread (qualche ms per app).
     */
    private FrameLayout iconBox(Context c, AppCatalog.App app) {
        FrameLayout box = new FrameLayout(c);
        box.setOutlineAmbientShadowColor(0x33000000);
        box.setOutlineSpotShadowColor(0x66000000);
        box.setElevation(dp(4 * k));
        ImageView glyph = new ImageView(c);
        glyph.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int side;
        if (app.iconRes == 0) {
            side = 42;
            box.setBackground(new AppIcon.Tile(0xFF6B7385, 0xFF9AA3B5));   // grigio finché non arriva il colore vero
            loadInstalledIcon(app, box, glyph);
        } else {
            side = 40;
            int[] pair = AppIcon.colorsFor(c, app.iconRes);
            box.setBackground(new AppIcon.Tile(pair[0], pair[1]));
            glyph.setImageResource(app.iconRes);
            glyph.setColorFilter(0xFFFFFFFF);
        }
        box.addView(glyph, new FrameLayout.LayoutParams(dp(side * k), dp(side * k), Gravity.CENTER));
        return box;
    }

    /** Icona di un'app installata: simbolo bianco se si riesce a isolarlo, altrimenti l'originale nella stessa forma. */
    private void loadInstalledIcon(AppCatalog.App app, FrameLayout box, ImageView glyph) {
        new Thread(() -> {
            String id = app.packageName + "/" + app.label;
            Drawable src = catalog.originalIcon(app);
            Bitmap white = IconStyler.style(id, src, 0xFFFFFFFF);
            boolean isolated = IconStyler.isGlyph(white);
            int[] pair = AppIcon.fromAccent(IconStyler.accent(id, src));
            Bitmap shown = isolated ? white : IconStyler.squircled(src);
            main.post(() -> {
                box.setBackground(new AppIcon.Tile(pair[0], pair[1]));
                glyph.setImageBitmap(shown);
                if (!isolated) glyph.setLayoutParams(new FrameLayout.LayoutParams(-1, -1));   // a tutta tessera
            });
        }, "mg4-icon").start();
    }
}

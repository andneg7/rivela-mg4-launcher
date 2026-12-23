package com.mg4.launcher.ui;

import com.mg4.launcher.svc.Diag;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 23/12/2026 (l'utente, Chat N): layout salvati della home. Un layout è la copia delle preferenze che descrivono i
 * riquadri (ordine, nascosti, mezze altezze, colonne, celle) e i tasti della barra (ordine, app, nascosti), con un nome.
 * Stanno tutti in Prefs.homeLayouts come elenco JSON, quindi entrano anche nel salvataggio su chiavetta.
 */
final class HomeLayouts {
    static final int NAME_MAX = 24;

    static final class Layout {
        String name = "";
        String tileOrder = "", tileHidden = "", tileHalf = "", tileCols = "", tilePos = "";
        String barOrder = "", barApps = "", barHidden = "";

        /** stesso contenuto, nome escluso: conta quello che si vede, non come è scritto nelle preferenze */
        boolean looksLike(Layout o, boolean cam360) {
            return tiles(this).toString().equals(tiles(o).toString()) && bar(this, cam360).equals(bar(o, cam360));
        }
    }

    /** riquadro visibile: cella e misura nella griglia 8 × 2 mezze righe di {@link HomeGrid} */
    static final class Tile {
        final String key;
        final int cols;
        final boolean half;
        int col;
        boolean bottom;

        Tile(String key, int cols, boolean half) {
            this.key = key;
            this.cols = cols;
            this.half = half;
        }

        @Override public String toString() { return key + ":" + col + ":" + (bottom ? 1 : 0) + ":" + cols + (half ? "h" : ""); }
    }

    private HomeLayouts() {}

    // ------------------------------------------------------------------ elenco salvato

    static List<Layout> load(Prefs prefs) {
        List<Layout> out = new ArrayList<>();
        String saved = prefs.homeLayouts();
        if (saved.isEmpty()) return out;
        try {
            JSONArray all = new JSONArray(saved);
            for (int i = 0; i < all.length(); i++) {
                JSONObject j = all.getJSONObject(i);
                Layout l = new Layout();
                l.name = j.optString("nome");
                l.tileOrder = j.optString("tileOrder");
                l.tileHidden = j.optString("tileNascosti");
                l.tileHalf = j.optString("tileMezzi");
                l.tileCols = j.optString("tileColonne");
                l.tilePos = j.optString("tilePosizioni");
                l.barOrder = j.optString("barOrder");
                l.barApps = j.optString("barApps");
                l.barHidden = j.optString("barHidden");
                out.add(l);
            }
        } catch (JSONException e) {
            Diag.put("home.layout", "elenco non leggibile: " + e);
        }
        return out;
    }

    static void save(Prefs prefs, List<Layout> list) {
        JSONArray all = new JSONArray();
        try {
            for (Layout l : list)
                all.put(new JSONObject().put("nome", l.name)
                        .put("tileOrder", l.tileOrder).put("tileNascosti", l.tileHidden).put("tileMezzi", l.tileHalf)
                        .put("tileColonne", l.tileCols).put("tilePosizioni", l.tilePos)
                        .put("barOrder", l.barOrder).put("barApps", l.barApps).put("barHidden", l.barHidden));
        } catch (JSONException e) {
            Diag.put("home.layout", "elenco non salvato: " + e);
            return;
        }
        prefs.setHomeLayouts(all.toString());
    }

    /** la home di adesso */
    static Layout current(Prefs p) {
        Layout l = new Layout();
        l.tileOrder = p.tileOrder();
        l.tileHidden = p.tileHidden();
        l.tileHalf = p.tileHalf();
        l.tileCols = p.tileCols();
        l.tilePos = p.tilePos();
        l.barOrder = p.barOrder();
        l.barApps = p.barApps();
        l.barHidden = p.barHidden();
        return l;
    }

    /** disposizione di serie, come «Ripristina» in modalità «sposta» (le Gomme non ne fanno parte) */
    static Layout standard() {
        Layout l = new Layout();
        l.tileHidden = "gomme";
        return l;
    }

    /** scrive il layout nelle preferenze; poi la home va ricostruita */
    static void apply(Prefs p, Layout l) {
        p.setTileOrder(l.tileOrder);
        p.setTileHidden(l.tileHidden);
        p.setTileHalf(l.tileHalf);
        p.setTileCols(l.tileCols);
        p.setTilePos(l.tilePos);
        p.setBarOrder(l.barOrder);
        p.setBarApps(l.barApps);
        p.setBarHidden(l.barHidden);
        Diag.put("home.layout", "usato «" + l.name + "»");
    }

    /** nome senza spazi inutili, al massimo {@link #NAME_MAX} caratteri e diverso da quelli degli altri layout */
    static String cleanName(String typed, String fallback, List<Layout> list, Layout self) {
        String base = typed == null ? "" : typed.replaceAll("\\s+", " ").trim();
        if (base.isEmpty()) base = fallback;
        if (base.length() > NAME_MAX) base = base.substring(0, NAME_MAX).trim();
        String name = base;
        for (int n = 2; taken(name, list, self); n++) {
            String tail = " " + n;
            name = (base.length() + tail.length() > NAME_MAX ? base.substring(0, NAME_MAX - tail.length()).trim() : base) + tail;
        }
        return name;
    }

    private static boolean taken(String name, List<Layout> list, Layout self) {
        for (Layout l : list) if (l != self && l.name.equalsIgnoreCase(name)) return true;
        return false;
    }

    // ------------------------------------------------------------------ cosa si vede (stesse regole di NewHomeView)

    /** ordine di costruzione dei riquadri in NewHomeView */
    private static final String[] TILES = {"batteria", "meteo", "auto", "navigazione", "media", "gomme"};
    /** ordine di serie dei tasti della barra */
    private static final String[] BAR = {"sedileS", "volante", "ventola", "navigatore", "home", "temperatura",
            "musica", "360", "veicolo", "telefono", "androidauto", "sedileD"};

    /** riquadri visibili nelle loro celle, da sinistra */
    static List<Tile> tiles(Layout l) {
        List<String> hidden = Arrays.asList(l.tileHidden.split(","));
        Map<String, int[]> cells = new LinkedHashMap<>();
        for (String e : l.tilePos.split(",")) {
            String[] f = e.split(":");
            if (f.length != 3) continue;
            try {
                cells.put(f[0], new int[]{Integer.parseInt(f[1]), Integer.parseInt(f[2])});
            } catch (NumberFormatException ex) {
                Diag.put("home.layout", "cella non valida: " + e);
            }
        }
        List<Tile> shown = new ArrayList<>();
        for (String k : ordered(TILES, tileOrder(l.tileOrder))) {
            // le Gomme restano nascoste finché non hanno una cella
            if (!hidden.contains(k) && !(k.equals("gomme") && !cells.containsKey(k))) shown.add(tile(l, k));
        }
        if (cells.isEmpty()) flow(shown);
        else place(shown, cells);
        Collections.sort(shown, (a, b) -> a.col != b.col ? Integer.compare(a.col, b.col) : Boolean.compare(a.bottom, b.bottom));
        return shown;
    }

    private static Tile tile(Layout l, String k) {
        if (k.equals("auto") || k.equals("navigazione")) {
            String size = "2";
            for (String e : l.tileCols.split(",")) if (e.startsWith(k + ":")) size = e.substring(k.length() + 1);
            int cols = size.isEmpty() ? 2 : size.charAt(0) - '0';
            if (cols < (k.equals("auto") ? 2 : 1) || cols > 4) cols = 2;
            return new Tile(k, cols, size.endsWith("h"));
        }
        boolean half = k.equals("gomme") || Arrays.asList(l.tileHalf.split(",")).contains(k);
        return new Tile(k, k.equals("media") ? 2 : 1, half);
    }

    /** ordini salvati prima di Meteo e Navigazione, come in NewHomeView */
    private static String tileOrder(String o) {
        if (o.isEmpty()) return o;
        if (!o.contains("meteo")) o = o.contains("auto") ? o.replace("auto", "meteo,auto") : o + ",meteo";
        if (o.equals("batteria,media,meteo,auto")) return "";
        if (!o.contains("navigazione")) o = o.contains("media") ? o.replace("media", "navigazione,media") : o + ",navigazione";
        return o;
    }

    /** nessuna cella salvata: da sinistra, come HomeGrid.flow */
    private static void flow(List<Tile> shown) {
        int col = 0, pendCol = -1, pendCols = -1;
        for (Tile t : shown) {
            if (t.half && pendCols == t.cols) {
                t.col = pendCol;
                t.bottom = true;
                pendCols = -1;
            } else {
                t.col = Math.min(HomeGrid.COLS - 1, col);
                pendCol = col;
                pendCols = t.half ? t.cols : -1;
                col += t.cols;
            }
        }
    }

    /** celle salvate; chi non ha posto va nella prima libera, se non ce n'è non si vede (NewHomeView.loadPositions) */
    private static void place(List<Tile> shown, Map<String, int[]> cells) {
        boolean[][] busy = new boolean[HomeGrid.COLS][2];
        List<Tile> later = new ArrayList<>();
        for (Tile t : shown) {
            int[] p = cells.get(t.key);
            if (p != null && take(busy, t, p[0], p[1] == 1)) continue;
            later.add(t);
        }
        for (Tile t : later) {
            boolean ok = false;
            for (int c = 0; c < HomeGrid.COLS && !ok; c++) ok = take(busy, t, c, false) || (t.half && take(busy, t, c, true));
            if (!ok) shown.remove(t);
        }
    }

    private static boolean take(boolean[][] busy, Tile t, int col, boolean bottom) {
        if (col < 0 || col + t.cols > HomeGrid.COLS) return false;
        bottom &= t.half;
        for (int c = col; c < col + t.cols; c++)
            if (busy[c][bottom ? 1 : 0] || (!t.half && busy[c][1])) return false;
        for (int c = col; c < col + t.cols; c++) {
            busy[c][bottom ? 1 : 0] = true;
            if (!t.half) busy[c][1] = true;
        }
        t.col = col;
        t.bottom = bottom;
        return true;
    }

    /**
     * Tasti visibili della barra da sinistra: {chiave, app al suo posto o ""}. {@code cam360} false = il tasto 360 non c'è
     * (NewHomeView.buildBar non lo crea): non si conta, altrimenti un ordine salvato senza «360» lo metterebbe in fondo.
     */
    static List<List<String>> bar(Layout l, boolean cam360) {
        Map<String, String> apps = new LinkedHashMap<>();
        for (String e : l.barApps.split(";")) {
            int i = e.indexOf('=');
            if (i > 0) apps.put(e.substring(0, i), e.substring(i + 1));
        }
        List<String> all = new ArrayList<>(Arrays.asList(BAR));
        if (!cam360) all.remove("360");
        for (String k : new String[]{"app1", "app2"}) if (apps.containsKey(k)) all.add(k);
        List<String> hidden = Arrays.asList(l.barHidden.split(","));
        List<List<String>> out = new ArrayList<>();
        for (String k : ordered(all.toArray(new String[0]), l.barOrder)) {
            boolean fixed = k.equals("home") || k.equals("veicolo");
            if (!fixed && hidden.contains(k)) continue;
            String app = fixed ? null : apps.get(k);
            out.add(Arrays.asList(k, app == null ? "" : app));
        }
        return out;
    }

    /** prima le chiavi dell'ordine salvato, poi le altre */
    private static List<String> ordered(String[] all, String order) {
        List<String> known = Arrays.asList(all), out = new ArrayList<>();
        for (String k : order.split(",")) if (known.contains(k) && !out.contains(k)) out.add(k);
        for (String k : all) if (!out.contains(k)) out.add(k);
        return out;
    }
}

package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.drawable.ColorDrawable;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import com.mg4.launcher.L;
import com.mg4.launcher.R;
import com.mg4.launcher.svc.MediaClient;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Versione privata: colonna destra del lettore USB, al posto dell'elenco delle stazioni.
 *
 * Schede Cartelle / Brani / Artisti / Album. L'elenco dei brani arriva dal MediaStore (come lo legge il servizio musica
 * dell'auto); le cartelle si ricavano dai percorsi dei file. Toccando un brano parte quel brano e poi il resto
 * dell'elenco mostrato (startPlayMusic). Il brano in riproduzione e' evidenziato; all'apertura si va nella sua cartella.
 *
 * 1.0.1.9: l'elenco e' una ListView con righe riciclate (prima si costruivano tutte le righe in una volta: con migliaia
 * di brani in "Tutti i brani" la home si bloccava per secondi a ogni cambio brano); se la chiavetta cambia (il brano in
 * riproduzione non e' nell'elenco) la libreria si rilegge da sola.
 */
final class UsbPanel extends LinearLayout {
    private static final int TAB_FOLDERS = 0, TAB_TRACKS = 1, TAB_ARTISTS = 2, TAB_ALBUMS = 3;
    private static final int ACCENT = 0xFF4FB3FF;

    private final Theme t;
    private final MediaClient media;
    private final TextView[] tabs = new TextView[4];
    private final ListView list;
    private final Adapter adapter = new Adapter();
    private final TextView crumb, count, empty;
    private final FrameLayout back;

    private List<MediaClient.Track> library;
    private boolean loading;
    private long loadedAt;
    private String root = "";
    private int tab = TAB_FOLDERS;
    private String folder = "";            // cartella aperta (scheda Cartelle)
    private String group = null;           // artista o album aperto (schede Artisti/Album)
    private String playingPath = "";
    private long userTouchedAt;            // dopo un tocco dell'utente non si salta da soli alla cartella in riproduzione

    /** Una riga dell'elenco (cartella, brano o gruppo). */
    private static final class Item {
        int icon, iconColor;
        String title, sub, right, num;
        boolean on;
        Runnable click;
    }

    private final List<Item> items = new ArrayList<>();

    UsbPanel(Context c, Theme t, MediaClient media) {
        super(c);
        this.t = t;
        this.media = media;
        setOrientation(VERTICAL);
        setBackground(Ui.round(t.overlay, dp(20)));
        setPadding(dp(8), dp(10), dp(8), dp(8));

        LinearLayout tabRow = Ui.row(c);
        tabRow.setBackground(NewHomeView.chipBg(t.chip, dp(12)));   // home Nuova: segue giorno/notte
        tabRow.setPadding(dp(4), dp(4), dp(4), dp(4));
        String[] names = {L.it() ? "Cartelle" : "Folders", L.it() ? "Brani" : "Tracks", L.it() ? "Artisti" : "Artists", "Album"};
        for (int i = 0; i < 4; i++) {
            final int k = i;
            TextView tv = Ui.oneLine(Ui.text(c, names[i], 19, t.sub, Ui.MEDIUM));
            tv.setGravity(Gravity.CENTER);
            tv.setClickable(true);
            tv.setOnClickListener(v -> {
                userTouchedAt = SystemClock.uptimeMillis();
                tab = k;
                group = null;
                render(true);
            });
            tabRow.addView(tv, Ui.lpWeight(0, dp(52), 1));
            tabs[i] = tv;
        }
        addView(tabRow, new LayoutParams(-1, -2));

        LinearLayout head = Ui.row(c);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(4), dp(10), dp(8), dp(6));
        back = new FrameLayout(c);
        back.setBackground(NewHomeView.pressChip(c, t.chip, 18, t));
        back.addView(Ui.icon(c, R.drawable.ic_chev_left, t.text, 28), new FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER));
        back.setClickable(true);
        back.setContentDescription(L.it() ? "Indietro" : "Back");
        back.setOnClickListener(v -> goUp());
        head.addView(back, Ui.margins(new LayoutParams(dp(48), dp(48)), 0, 0, dp(12), 0));
        crumb = Ui.oneLine(Ui.text(c, "", 20, t.text, Ui.MEDIUM));
        crumb.setEllipsize(android.text.TextUtils.TruncateAt.START);
        head.addView(crumb, Ui.lpWeight(0, -2, 1));
        count = Ui.oneLine(Ui.text(c, "", 17, t.sub, Ui.REGULAR));
        head.addView(count, Ui.margins(new LayoutParams(-2, -2), dp(10), 0, 0, 0));
        addView(head, new LayoutParams(-1, -2));

        list = new ListView(c);
        list.setAdapter(adapter);
        list.setDivider(null);
        list.setDividerHeight(dp(4));
        list.setSelector(new ColorDrawable(0));
        list.setCacheColorHint(0);
        list.setVerticalScrollBarEnabled(false);
        list.setOverScrollMode(OVER_SCROLL_NEVER);
        list.setOnTouchListener((v, ev) -> {
            userTouchedAt = SystemClock.uptimeMillis();   // anche solo scorrere conta come "sto guardando io"
            return false;
        });
        addView(list, Ui.lpWeight(-1, 0, 1));
        empty = Ui.text(c, "", 16, t.sub, Ui.REGULAR);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(dp(18), 0, dp(18), 0);
        addView(empty, Ui.lpWeight(-1, 0, 1));
        render(false);
    }

    private int dp(float v) {
        return Ui.dp(getContext(), v);
    }

    /** Stato del media: carica l'elenco la prima volta, evidenzia il brano, va nella sua cartella. */
    void onState(MediaClient.State m) {
        long now = SystemClock.uptimeMillis();
        String p = m.usbPath == null ? "" : m.usbPath;
        boolean haveList = library != null && !library.isEmpty();
        if (!loading) {
            if (library == null || (!haveList && now - loadedAt > 10_000)) load();
            else if (haveList && !p.isEmpty() && !hasPath(p) && now - loadedAt > 10_000) load();   // chiavetta cambiata
        }
        if (!p.equals(playingPath)) {
            playingPath = p;
            boolean idle = now - userTouchedAt > 20_000;
            if (haveList && idle && tab == TAB_FOLDERS) {
                String f = folderOf(p);
                if (!f.isEmpty() && under(f, root)) folder = f;
            }
            render(idle);
        }
    }

    /** Apre una scheda da fuori (schermata Musica nuova: 0 Cartelle, 1 Tutti i brani, 2 Artisti, 3 Album). */
    void setTab(int k) {
        if (k < 0 || k > 3) return;
        tab = k;
        group = null;
        render(true);
    }

    private boolean hasPath(String p) {
        if (library == null) return false;
        for (MediaClient.Track tr : library) if (tr.path.equals(p)) return true;
        return false;
    }

    /** f e' root stessa o una sua sottocartella (non basta startsWith: "/Musica" non sta sotto "/Music"). */
    private static boolean under(String f, String root) {
        return root != null && !root.isEmpty() && (f.equals(root) || f.startsWith(root + "/"));
    }

    private void load() {
        loading = true;
        media.loadUsbLibrary(tracks -> {
            loading = false;
            loadedAt = SystemClock.uptimeMillis();
            library = tracks;
            root = commonRoot(tracks);
            String f = folderOf(playingPath);
            folder = !f.isEmpty() && under(f, root) ? f : root;
            if (!under(folder, root)) folder = root;
            render(true);
        });
    }

    private static String folderOf(String path) {
        int i = path == null ? -1 : path.lastIndexOf('/');
        return i > 0 ? path.substring(0, i) : "";
    }

    /** Cartella comune piu' profonda (es. /storage/1234-ABCD): da li' parte la scheda Cartelle. */
    private static String commonRoot(List<MediaClient.Track> tracks) {
        String r = null;
        for (MediaClient.Track tr : tracks) {
            String f = tr.folder();
            if (r == null) { r = f; continue; }
            while (!r.isEmpty() && !(f.equals(r) || f.startsWith(r + "/"))) r = folderOf(r);
        }
        return r == null ? "" : r;
    }

    /**
     * Un passo indietro dentro il pannello: cartella superiore (fino alla radice della chiavetta) oppure chiusura
     * dell'artista / album aperto. False se non c'e' piu' niente da chiudere (la schermata Musica torna agli Album).
     */
    boolean back() {
        if (library == null || library.isEmpty()) return false;
        if (tab == TAB_FOLDERS ? folder.equals(root) || folder.length() <= root.length() : group == null) return false;
        goUp();
        return true;
    }

    private void goUp() {
        userTouchedAt = SystemClock.uptimeMillis();
        if (tab == TAB_FOLDERS) {
            if (!folder.equals(root) && folder.length() > root.length()) {
                // si risale di una cartella e si mostra quella da cui si esce (non il brano in riproduzione)
                final String child = folder.substring(folder.lastIndexOf('/') + 1);
                folder = folderOf(folder);
                render(false);
                for (int i = 0; i < items.size(); i++) {
                    if (items.get(i).icon == R.drawable.ic_folder && child.equals(items.get(i).title)) {
                        final int pos = i;
                        list.post(() -> list.setSelectionFromTop(pos, dp(60)));
                        break;
                    }
                }
                return;
            }
        } else group = null;
        render(true);
    }

    // ---- costruzione dell'elenco ------------------------------------------------------------------

    private void render(boolean scrollToCurrent) {
        for (int i = 0; i < 4; i++) {
            boolean on = i == tab;
            // tema vetro (schermata Musica nuova): pannello traslucido, il testo sulla scheda bianca usa onAccent
            tabs[i].setTextColor(on ? (t.panel >>> 24 == 0xFF ? t.panel : t.onAccent) : t.sub);
            tabs[i].setBackground(on ? NewHomeView.chipBg(t.text, dp(9)) : null);
        }
        items.clear();
        if (library == null || library.isEmpty()) {
            back.setVisibility(GONE);
            crumb.setText(L.it() ? "Chiavetta USB" : "USB drive");
            count.setText("");
            empty.setText(loading || library == null ? (L.it() ? "Lettura della chiavetta…" : "Reading the USB drive…")
                    : (L.it() ? "Nessun brano trovato" : "No tracks found"));
            empty.setVisibility(VISIBLE);
            list.setVisibility(GONE);
            adapter.notifyDataSetChanged();
            return;
        }
        empty.setVisibility(GONE);
        list.setVisibility(VISIBLE);
        int current;
        switch (tab) {
            case TAB_FOLDERS: current = buildFolder(); break;
            case TAB_TRACKS: current = buildTracks(sorted(library), L.it() ? "Tutti i brani" : "All tracks", false); break;
            default: current = buildGroups(); break;
        }
        adapter.notifyDataSetChanged();
        if (scrollToCurrent && current >= 0) {
            final int pos = current;
            list.post(() -> list.setSelectionFromTop(pos, dp(60)));
        }
    }

    private Item item(int icon, int iconColor, String title, String sub, String right, boolean on, Runnable click) {
        Item it = new Item();
        it.icon = icon;
        it.iconColor = iconColor;
        it.title = title;
        it.sub = sub;
        it.right = right;
        it.on = on;
        it.click = click;
        return it;
    }

    private String tracksLabel(int n) {
        return n + (L.it() ? (n == 1 ? " brano" : " brani") : (n == 1 ? " track" : " tracks"));
    }

    private int buildFolder() {
        boolean atRoot = folder.equals(root);
        back.setVisibility(atRoot ? GONE : VISIBLE);
        String rel = folder.length() > root.length() ? folder.substring(root.length() + 1) : "";
        crumb.setText("USB" + (rel.isEmpty() ? "" : "  ›  " + rel.replace("/", "  ›  ")));
        // sottocartelle (con quanti brani contengono) e brani di questa cartella
        Map<String, Integer> subs = new LinkedHashMap<>();
        TreeSet<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        List<MediaClient.Track> here = new ArrayList<>();
        String pre = folder + "/";
        for (MediaClient.Track tr : library) {
            String f = tr.folder();
            if (f.equals(folder)) here.add(tr);
            else if (f.startsWith(pre)) {
                String child = f.substring(pre.length());
                int slash = child.indexOf('/');
                String name = slash < 0 ? child : child.substring(0, slash);
                names.add(name);
                Integer n = subs.get(name);
                subs.put(name, n == null ? 1 : n + 1);
            }
        }
        Collections.sort(here, (a, b) -> a.path.compareToIgnoreCase(b.path));
        count.setText(L.it() ? (names.size() + here.size()) + " voci" : (names.size() + here.size()) + " items");
        for (String name : names) {
            int n = subs.get(name);
            items.add(item(R.drawable.ic_folder, 0xFFE8B04A, name, tracksLabel(n), "›", false, () -> {
                userTouchedAt = SystemClock.uptimeMillis();
                folder = pre + name;
                render(false);
                list.post(() -> list.setSelection(0));
            }));
        }
        int current = -1;
        for (int i = 0; i < here.size(); i++) {
            if (here.get(i).path.equals(playingPath)) current = items.size();
            items.add(trackItem(here, i, true));
        }
        return current;
    }

    private int buildTracks(List<MediaClient.Track> tracks, String title, boolean grouped) {
        back.setVisibility(grouped ? VISIBLE : GONE);
        crumb.setText(title);
        count.setText(tracksLabel(tracks.size()));
        int current = -1;
        for (int i = 0; i < tracks.size(); i++) {
            if (tracks.get(i).path.equals(playingPath)) current = items.size();
            items.add(trackItem(tracks, i, false));
        }
        return current;
    }

    private int buildGroups() {
        boolean artists = tab == TAB_ARTISTS;
        Map<String, List<MediaClient.Track>> groups = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (MediaClient.Track tr : library) {
            String k = artists ? tr.artist : tr.album;
            if (k == null || k.trim().isEmpty()) k = L.it() ? (artists ? "Artista sconosciuto" : "Album sconosciuto") : (artists ? "Unknown artist" : "Unknown album");
            List<MediaClient.Track> l = groups.get(k);
            if (l == null) groups.put(k, l = new ArrayList<>());
            l.add(tr);
        }
        if (group != null && groups.containsKey(group)) return buildTracks(sorted(groups.get(group)), group, true);
        group = null;
        back.setVisibility(GONE);
        crumb.setText(artists ? (L.it() ? "Artisti" : "Artists") : "Album");
        count.setText(String.valueOf(groups.size()));
        int current = -1;
        for (Map.Entry<String, List<MediaClient.Track>> e : groups.entrySet()) {
            int n = e.getValue().size();
            boolean playing = false;
            for (MediaClient.Track tr : e.getValue()) if (tr.path.equals(playingPath)) playing = true;
            if (playing) current = items.size();
            items.add(item(artists ? R.drawable.ic_user : R.drawable.ic_music, playing ? ACCENT : t.sub, e.getKey(),
                    tracksLabel(n), "›", playing, () -> {
                        userTouchedAt = SystemClock.uptimeMillis();
                        group = e.getKey();
                        render(true);
                    }));
        }
        return current;
    }

    private static List<MediaClient.Track> sorted(List<MediaClient.Track> in) {
        List<MediaClient.Track> l = new ArrayList<>(in);
        Collections.sort(l, (a, b) -> a.title().compareToIgnoreCase(b.title()));
        return l;
    }

    private Item trackItem(List<MediaClient.Track> tracks, int i, boolean numbered) {
        MediaClient.Track tr = tracks.get(i);
        boolean on = tr.path.equals(playingPath);
        String sub = tr.artist.isEmpty() ? tr.album : tr.artist;
        Item it = item(on ? R.drawable.ic_wave : 0, ACCENT, tr.title(), sub, time(tr.duration), on, () -> {
            userTouchedAt = SystemClock.uptimeMillis();
            media.playUsb(tracks, i);
        });
        if (!on && numbered) it.num = String.format(L.locale(), "%02d", i + 1);
        return it;
    }

    // ---- righe riciclate ------------------------------------------------------------------------

    private static final class Holder {
        LinearLayout row;
        ImageView icon;
        TextView num, title, sub, right;
        Item item;
    }

    private final class Adapter extends BaseAdapter {
        @Override
        public int getCount() {
            return items.size();
        }

        @Override
        public Object getItem(int position) {
            return items.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public boolean hasStableIds() {
            return false;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            Holder h;
            if (convertView == null) {
                h = newRow();
                convertView = h.row;
                convertView.setTag(h);
            } else {
                h = (Holder) convertView.getTag();
            }
            bind(h, items.get(position));
            return convertView;
        }
    }

    /** Riga: icona (o numero), titolo + sottotitolo, testo a destra (durata o freccia). */
    private Holder newRow() {
        Context c = getContext();
        Holder h = new Holder();
        LinearLayout r = Ui.row(c);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(12), dp(13), dp(14), dp(13));
        r.setClickable(true);
        r.setOnClickListener(v -> {
            Item it = h.item;
            if (it != null && it.click != null) it.click.run();
        });
        FrameLayout lead = new FrameLayout(c);
        h.icon = Ui.icon(c, R.drawable.ic_music, t.sub, 28);
        lead.addView(h.icon, new FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER));
        h.num = Ui.text(c, "", 18, t.sub, Ui.REGULAR);
        h.num.setGravity(Gravity.CENTER);
        lead.addView(h.num, new FrameLayout.LayoutParams(-1, -1));
        r.addView(lead, new LayoutParams(dp(38), dp(38)));
        LinearLayout mid = Ui.column(c);
        h.title = Ui.oneLine(Ui.text(c, "", 23, t.text, Ui.REGULAR));
        mid.addView(h.title, new LayoutParams(-1, -2));
        h.sub = Ui.oneLine(Ui.text(c, "", 17, t.sub, Ui.REGULAR));
        mid.addView(h.sub, Ui.margins(new LayoutParams(-1, -2), 0, dp(2), 0, 0));
        r.addView(mid, Ui.margins(Ui.lpWeight(0, -2, 1), dp(12), 0, dp(10), 0));
        h.right = Ui.text(c, "", 19, t.sub, Ui.REGULAR);
        r.addView(h.right);
        r.setLayoutParams(new android.widget.AbsListView.LayoutParams(-1, -2));
        h.row = r;
        return h;
    }

    private void bind(Holder h, Item it) {
        h.item = it;
        h.row.setBackground(it.on ? NewHomeView.chipBg(t.chip, dp(12)) : Ui.pressable(getContext(), 0x00000000, 12, t));
        if (it.icon != 0) {
            h.icon.setImageResource(it.icon);
            h.icon.setColorFilter(it.iconColor, android.graphics.PorterDuff.Mode.SRC_IN);
            h.icon.setVisibility(VISIBLE);
        } else {
            h.icon.setVisibility(GONE);
        }
        h.num.setText(it.num == null ? "" : it.num);
        h.title.setText(it.title);
        h.title.setTextColor(it.on ? ACCENT : t.text);
        boolean hasSub = it.sub != null && !it.sub.isEmpty();
        h.sub.setText(hasSub ? it.sub : "");
        h.sub.setVisibility(hasSub ? VISIBLE : GONE);
        h.right.setText(it.right == null ? "" : it.right);
        h.right.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, "›".equals(it.right) ? 30 : 19);
    }

    static String time(long ms) {
        if (ms <= 0) return "";
        long s = ms / 1000;
        return s >= 3600 ? String.format(L.locale(), "%d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60)
                : String.format(L.locale(), "%d:%02d", s / 60, s % 60);
    }
}

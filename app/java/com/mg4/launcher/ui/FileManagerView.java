package com.mg4.launcher.ui;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.StatFs;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.VideoView;

import com.mg4.launcher.L;
import com.mg4.launcher.R;
import com.mg4.launcher.svc.AppInstall;
import com.mg4.launcher.svc.Diag;
import com.mg4.launcher.svc.DocsFile;
import com.mg4.launcher.svc.FileOps;
import com.mg4.launcher.svc.MediaClient;
import com.mg4.launcher.svc.VehicleClient;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * File manager (22/12/2026, chat N, disegno approvato dall'utente): a sinistra «File interni» e «Chiavetta USB», a destra
 * l'elenco; con una selezione, in alto Copia / Sposta / Rinomina / Elimina. Sulla chiavetta: Espelli e Formatta.
 * Foto, musica e video si aprono qui (il video solo ad auto in P, come in Video USB); un APK si può installare.
 */
final class FileManagerView extends LinearLayout {
    private static final int WHITE = 0xFFFFFFFF, SUB = 0xD9FFFFFF, BLUE = 0xFF4FB3FF, PRIMARY = 0xFF2F7BE0,
            RED = 0xFFB3394A, YELLOW = 0xFFF0B94A;
    private static final int BROWSE = 0, COPY = 1, MOVE = 2;

    /** una riga: il file e quello che si è già letto di lui (fuori dal thread principale) */
    private static final class Row {
        File file;
        boolean dir;
        String info, date;
    }

    private final Theme t, glass;
    private final MediaClient media;
    private final LinearLayout head, side;
    private final ListView list;
    private final TextView empty;
    private final Rows rows = new Rows();
    private final ExecutorService reader = Executors.newSingleThreadExecutor();

    private File folder = FileOps.internalRoot();
    private FileOps.Usb usb;
    private boolean onUsb;
    private int mode = BROWSE;
    private final List<File> carried = new ArrayList<>();
    private final Set<File> selected = new LinkedHashSet<>();
    private List<Row> items = new ArrayList<>();
    private int loadSeq;

    private View progress;
    private ProgressBar bar;
    private TextView progressTitle, progressName, progressBytes;
    private BroadcastReceiver disks;

    private FrameLayout viewer;
    private MediaPlayer player;
    private VideoView video;
    private AudioFocusRequest focus;
    private SeekBar seek;
    private TextView timeText, blocker;
    private ImageView playIcon;
    private boolean videoWanted;
    /** la musica è pronta: prima, start e seekTo di MediaPlayer danno IllegalStateException */
    private boolean playerReady;

    FileManagerView(Context c, Theme theme, MediaClient media) {
        super(c);
        this.t = theme;
        this.glass = Theme.glass(theme);
        this.media = media;
        setOrientation(VERTICAL);

        head = Ui.row(c);
        head.setGravity(Gravity.CENTER_VERTICAL);
        addView(head, new LayoutParams(-1, dp(64)));

        LinearLayout body = Ui.row(c);
        body.setGravity(Gravity.TOP);
        side = Ui.column(c);
        body.addView(side, new LayoutParams(dp(320), -1));
        FrameLayout panel = new FrameLayout(c);
        panel.setBackground(NewHomeView.glass(c, 24));
        panel.setPadding(dp(12), dp(8), dp(12), dp(8));
        list = new ListView(c);
        list.setDivider(null);
        list.setDividerHeight(dp(4));
        list.setSelector(new android.graphics.drawable.ColorDrawable(0));
        list.setVerticalScrollBarEnabled(false);
        list.setAdapter(rows);
        panel.addView(list, new FrameLayout.LayoutParams(-1, -1));
        empty = Ui.text(c, "", 22, SUB, Ui.REGULAR);
        empty.setGravity(Gravity.CENTER);
        panel.addView(empty, new FrameLayout.LayoutParams(-1, -1));
        body.addView(panel, Ui.margins(Ui.lpWeight(0, -1, 1), dp(16), 0, 0, 0));
        addView(body, Ui.margins(Ui.lpWeight(-1, 0, 1), 0, dp(16), 0, 0));
    }

    private int dp(float v) {
        return Ui.dp(getContext(), v);
    }

    private static String tr(String it, String en) {
        return L.it() ? it : en;
    }

    private FrameLayout screenRoot() {
        // dall'attività e non dalla vista: un avviso può arrivare quando la schermata è già chiusa
        return (FrameLayout) ((android.app.Activity) getContext()).findViewById(android.R.id.content);
    }

    private void toast(String s) {
        Confirm.toast(screenRoot(), glass, s);
    }

    // ---- vita della schermata -------------------------------------------------------------------------------------

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        DocsFile.ensurePermission(getContext().getApplicationContext(), "file.permesso");
        disks = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                refresh();
            }
        };
        IntentFilter f = new IntentFilter(Intent.ACTION_MEDIA_MOUNTED);
        f.addAction(Intent.ACTION_MEDIA_UNMOUNTED);
        f.addAction(Intent.ACTION_MEDIA_EJECT);
        f.addAction(Intent.ACTION_MEDIA_REMOVED);
        f.addAction(Intent.ACTION_MEDIA_BAD_REMOVAL);
        f.addDataScheme("file");
        getContext().registerReceiver(disks, f);
        refresh();
        post(() -> {
            if (!isAttachedToWindow()) return;
            FileOps.watch(this::jobDone);
            if (FileOps.busy()) showProgress();
        });
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        // la copia in corso continua (FileOps): qui si toglie solo quello che appartiene alla schermata
        FileOps.watch(null);
        if (disks != null) {
            getContext().unregisterReceiver(disks);
            disks = null;
        }
        removeCallbacks(tick);
        removeCallbacks(mediaTick);
        hideProgress();
        closeViewer();
        loadSeq++;
        reader.shutdown();
    }

    /** Tasto Indietro: chiude quello che c'è sopra, poi risale di una cartella. false = chiudere la schermata. */
    boolean back() {
        if (viewer != null) {
            closeViewer();
            return true;
        }
        if (!selected.isEmpty()) {
            selected.clear();
            render();
            return true;
        }
        if (!folder.equals(root())) {
            open(folder.getParentFile());
            return true;
        }
        if (mode != BROWSE) {
            cancelCarry();
            return true;
        }
        return false;
    }

    private File root() {
        return onUsb && usb != null ? usb.root : FileOps.internalRoot();
    }

    /** Dischi cambiati o lavoro finito: si rilegge tutto. */
    private void refresh() {
        usb = FileOps.usb(getContext());
        if (onUsb && (usb == null || !folder.getPath().startsWith(usb.root.getPath()))) {
            onUsb = false;
            folder = FileOps.internalRoot();
            selected.clear();
        }
        if (!folder.isDirectory()) folder = root();
        load(false);
    }

    private void open(File f) {
        folder = f;
        selected.clear();
        load(true);
    }

    private void load(boolean top) {
        if (reader.isShutdown()) return;   // schermata chiusa mentre un popup era ancora aperto
        final File dir = folder;
        final int seq = ++loadSeq;
        final Locale loc = L.locale();
        final boolean it = L.it();
        if (top) {
            items = new ArrayList<>();
            empty.setText(it ? "Lettura…" : "Reading…");
        }
        render();
        reader.execute(() -> {
            File[] all = dir.listFiles();
            List<Row> out = new ArrayList<>();
            if (all != null) {
                SimpleDateFormat day = new SimpleDateFormat("dd/MM/yyyy", loc);
                for (File f : all) {
                    if (f.getName().startsWith(".")) continue;
                    Row r = new Row();
                    r.file = f;
                    r.dir = f.isDirectory();
                    r.date = day.format(new Date(f.lastModified()));
                    if (r.dir) {
                        String[] inside = f.list();
                        int n = inside == null ? 0 : inside.length;
                        r.info = String.format(loc, "%,d ", n) + (it ? (n == 1 ? "elemento" : "elementi") : (n == 1 ? "item" : "items"));
                    } else r.info = size(f.length(), loc);
                    out.add(r);
                }
                Collections.sort(out, (a, b) -> a.dir != b.dir ? (a.dir ? -1 : 1) : a.file.getName().compareToIgnoreCase(b.file.getName()));
            }
            final boolean unreadable = all == null;
            post(() -> {
                if (seq != loadSeq) return;
                items = out;
                Set<File> still = new LinkedHashSet<>();
                for (Row r : out) if (selected.contains(r.file)) still.add(r.file);
                selected.clear();
                selected.addAll(still);
                empty.setText(unreadable ? tr("Cartella non leggibile", "This folder cannot be read")
                        : out.isEmpty() ? tr("Cartella vuota", "Empty folder") : "");
                render();
                if (top) list.setSelection(0);
            });
        });
    }

    private static String size(long b, Locale loc) {
        if (b < 1024) return b + " B";
        if (b < 1024 * 1024) return (b / 1024) + " KB";
        if (b < 1024L * 1024 * 1024) return String.format(loc, "%,.1f MB", b / 1048576.0);
        return String.format(loc, "%,.1f GB", b / 1073741824.0);
    }

    // ---- disegno ----------------------------------------------------------------------------------------------------

    private void render() {
        drawHead();
        drawSide();
        rows.notifyDataSetChanged();
        empty.setVisibility(items.isEmpty() ? VISIBLE : GONE);
    }

    private TextView pill(String label, int fill, Runnable click) {
        TextView b = Ui.oneLine(Ui.text(getContext(), label, 22, WHITE, Ui.MEDIUM));
        b.setGravity(Gravity.CENTER);
        b.setBackground(Ui.pressable(getContext(), fill, 32, glass));
        b.setClickable(true);
        b.setOnClickListener(v -> click.run());
        return b;
    }

    private View square(int icon, Runnable click) {
        FrameLayout b = new FrameLayout(getContext());
        b.setBackground(Ui.pressable(getContext(), 0x1FFFFFFF, 18, glass));
        b.addView(Ui.icon(getContext(), icon, WHITE, 30), new FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER));
        b.setClickable(true);
        b.setOnClickListener(v -> click.run());
        return b;
    }

    private String where() {
        File r = root();
        String rel = folder.getPath().length() > r.getPath().length() ? folder.getPath().substring(r.getPath().length() + 1) : "";
        String base = onUsb ? tr("Chiavetta USB", "USB drive") : tr("File interni", "Internal files");
        return rel.isEmpty() ? base : base + "  ›  " + rel.replace("/", "  ›  ");
    }

    private void drawHead() {
        head.removeAllViews();
        boolean picking = mode == BROWSE && !selected.isEmpty();
        head.addView(square(picking ? R.drawable.ic_close : R.drawable.ic_chev_left, () -> {
            if (picking) {
                selected.clear();
                render();
            } else if (!back()) {
                View p = (View) getParent();
                while (p != null && !(p instanceof NewHomeView)) p = (View) p.getParent();
                if (p != null) ((NewHomeView) p).closeScreen();
            }
        }), new LayoutParams(dp(64), dp(64)));
        String title;
        if (mode != BROWSE) {
            int n = carried.size();
            title = (mode == COPY ? tr("Copia ", "Copy ") : tr("Sposta ", "Move ")) + n + " " + tr("file", n == 1 ? "item" : "items");
        } else if (picking) {
            title = selected.size() + " " + tr(selected.size() == 1 ? "selezionato" : "selezionati", "selected");
        } else title = tr("File", "Files");
        TextView tt = Ui.oneLine(Ui.text(getContext(), title, mode == BROWSE && !picking ? 32 : 24, WHITE, Ui.MEDIUM));
        head.addView(tt, Ui.margins(new LayoutParams(dp(240), -2), dp(20), 0, dp(12), 0));
        TextView path = Ui.oneLine(Ui.text(getContext(), (mode == BROWSE ? "" : tr("Scegli la cartella:  ", "Choose a folder:  ")) + where(), 23, SUB, Ui.REGULAR));
        path.setEllipsize(android.text.TextUtils.TruncateAt.START);
        head.addView(path, Ui.lpWeight(0, -2, 1));
        if (mode != BROWSE) {
            head.addView(pill(tr("Annulla", "Cancel"), 0x2EFFFFFF, this::cancelCarry), Ui.margins(new LayoutParams(dp(200), dp(64)), dp(12), 0, 0, 0));
            head.addView(pill(mode == COPY ? tr("Copia qui", "Copy here") : tr("Sposta qui", "Move here"), PRIMARY, this::paste),
                    Ui.margins(new LayoutParams(dp(264), dp(64)), dp(12), 0, 0, 0));
        } else if (picking) {
            head.addView(pill(tr("Copia", "Copy"), 0x2EFFFFFF, () -> carry(COPY)), Ui.margins(new LayoutParams(dp(180), dp(64)), dp(12), 0, 0, 0));
            head.addView(pill(tr("Sposta", "Move"), 0x2EFFFFFF, () -> carry(MOVE)), Ui.margins(new LayoutParams(dp(180), dp(64)), dp(12), 0, 0, 0));
            TextView ren = pill(tr("Rinomina", "Rename"), 0x2EFFFFFF, this::rename);
            if (selected.size() != 1) {
                ren.setAlpha(0.4f);
                ren.setEnabled(false);
            }
            head.addView(ren, Ui.margins(new LayoutParams(dp(200), dp(64)), dp(12), 0, 0, 0));
            head.addView(pill(tr("Elimina", "Delete"), RED, this::askDelete), Ui.margins(new LayoutParams(dp(204), dp(64)), dp(12), 0, 0, 0));
        }
    }

    private void drawSide() {
        side.removeAllViews();
        side.addView(card(false), new LayoutParams(-1, dp(126)));
        side.addView(card(true), Ui.margins(new LayoutParams(-1, dp(usb == null ? 126 : 208)), 0, dp(14), 0, 0));
    }

    private View card(boolean isUsb) {
        Context c = getContext();
        LinearLayout k = Ui.column(c);
        k.setPadding(dp(20), dp(20), dp(20), dp(16));
        boolean on = onUsb == isUsb;
        k.setBackground(on ? Ui.round(0x42FFFFFF, dp(20)) : NewHomeView.glass(c, 20));
        LinearLayout title = Ui.row(c);
        title.setGravity(Gravity.CENTER_VERTICAL);
        title.addView(Ui.icon(c, isUsb ? R.drawable.ic_usb : R.drawable.ic_smartphone, WHITE, 32), new LayoutParams(dp(32), dp(32)));
        title.addView(Ui.oneLine(Ui.text(c, isUsb ? tr("Chiavetta USB", "USB drive") : tr("File interni", "Internal files"), 24, WHITE, Ui.MEDIUM)),
                Ui.margins(new LayoutParams(-2, -2), dp(12), 0, 0, 0));
        k.addView(title);
        File r = isUsb ? (usb == null ? null : usb.root) : FileOps.internalRoot();
        String text = tr("Non inserita", "Not inserted");
        int used = 0;
        if (r != null) {
            try {
                StatFs s = new StatFs(r.getPath());
                long free = s.getAvailableBytes(), total = s.getTotalBytes();
                text = tr(size(free, L.locale()) + " liberi di " + size(total, L.locale()),
                        size(free, L.locale()) + " free of " + size(total, L.locale()));
                if (total > 0) used = (int) ((total - free) * 1000 / total);
            } catch (IllegalArgumentException e) {
                Diag.put("file.spazio", e.toString());
                text = "";
            }
        }
        k.addView(Ui.oneLine(Ui.text(c, text, 18, SUB, Ui.REGULAR)), Ui.margins(new LayoutParams(-1, -2), 0, dp(14), 0, 0));
        ProgressBar line = bar(used);
        k.addView(line, Ui.margins(new LayoutParams(-1, dp(6)), 0, dp(10), 0, 0));
        if (isUsb && usb != null) {
            LinearLayout actions = Ui.row(c);
            actions.addView(pill(tr("Espelli", "Eject"), 0x2EFFFFFF, this::eject), Ui.lpWeight(0, dp(64), 1));
            actions.addView(pill(tr("Formatta", "Format"), RED, this::askFormat), Ui.margins(Ui.lpWeight(0, dp(64), 1), dp(8), 0, 0, 0));
            k.addView(actions, Ui.margins(new LayoutParams(-1, dp(64)), 0, dp(16), 0, 0));
        }
        if (r != null) {
            k.setClickable(true);
            k.setOnClickListener(v -> {
                onUsb = isUsb;
                open(r);
            });
        }
        return k;
    }

    private ProgressBar bar(int perMille) {
        ProgressBar p = new ProgressBar(getContext(), null, android.R.attr.progressBarStyleHorizontal);
        p.setMax(1000);
        p.setProgress(perMille);
        p.setProgressTintList(android.content.res.ColorStateList.valueOf(BLUE));
        p.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0x55FFFFFF));
        return p;
    }

    private static boolean ends(String name, String... ext) {
        String n = name.toLowerCase(Locale.ROOT);
        for (String e : ext) if (n.endsWith(e)) return true;
        return false;
    }

    private static boolean isPhoto(String n) {
        return ends(n, ".jpg", ".jpeg", ".png", ".webp", ".gif", ".bmp", ".heic");
    }

    private static boolean isMusic(String n) {
        return ends(n, ".mp3", ".flac", ".m4a", ".aac", ".wav", ".ogg", ".wma", ".opus");
    }

    private static boolean isVideo(String n) {
        return ends(n, ".mp4", ".m4v", ".mov", ".mkv", ".webm", ".avi", ".3gp", ".ts", ".mpg", ".mpeg", ".wmv", ".flv");
    }

    private static final class Holder {
        FrameLayout box;
        ImageView check, icon, arrow;
        TextView name, info, date;
        Row row;
    }

    private final class Rows extends BaseAdapter {
        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int p) { return items.get(p); }
        @Override public long getItemId(int p) { return p; }

        @Override
        public View getView(int pos, View old, ViewGroup parent) {
            Holder h = old == null ? newRow() : (Holder) old.getTag();
            View v = old == null ? (View) h.name.getParent() : old;
            v.setTag(h);
            Row r = items.get(pos);
            h.row = r;
            boolean on = selected.contains(r.file);
            h.box.setVisibility(mode == BROWSE ? VISIBLE : GONE);
            h.check.setImageAlpha(on ? 255 : 0);   // il riquadro vuoto si vede sempre, la spunta solo se scelto
            android.graphics.drawable.GradientDrawable square = Ui.round(on ? WHITE : 0, dp(10));
            square.setStroke(dp(2), 0xB3FFFFFF);
            h.check.setBackground(square);
            v.setBackground(on ? Ui.round(0x474FB3FF, dp(14)) : Ui.pressable(getContext(), 0, 14, glass));
            String n = r.file.getName();
            int icon = r.dir ? R.drawable.ic_folder : isMusic(n) ? R.drawable.ic_music : isVideo(n) ? R.drawable.ic_video
                    : isPhoto(n) ? R.drawable.ic_fullscreen : ends(n, ".apk") ? R.drawable.ic_app : R.drawable.ic_book;
            h.icon.setImageResource(icon);
            h.icon.setColorFilter(r.dir ? YELLOW : isMusic(n) ? 0xFFFF7E9D : isVideo(n) ? 0xFFC39BFF
                    : isPhoto(n) || ends(n, ".apk") ? 0xFF7FD6A8 : 0xFFC8D0DC, android.graphics.PorterDuff.Mode.SRC_IN);
            h.name.setText(n);
            h.info.setText(r.info);
            h.date.setText(r.date);
            h.arrow.setVisibility(r.dir ? VISIBLE : INVISIBLE);
            return v;
        }
    }

    private Holder newRow() {
        Context c = getContext();
        final Holder h = new Holder();
        LinearLayout v = Ui.row(c);
        v.setGravity(Gravity.CENTER_VERTICAL);
        v.setPadding(dp(4), 0, dp(14), 0);
        v.setLayoutParams(new android.widget.AbsListView.LayoutParams(-1, dp(72)));
        v.setClickable(true);
        v.setOnClickListener(x -> tap(h.row));
        // casella: il tocco vale su tutto il riquadro di 68 px, non solo sul quadratino
        h.box = new FrameLayout(c);
        h.check = Ui.icon(c, R.drawable.ic_check, 0xFF0B1A3A, 26);
        h.check.setPadding(dp(5), dp(5), dp(5), dp(5));
        h.box.addView(h.check, new FrameLayout.LayoutParams(dp(36), dp(36), Gravity.CENTER));
        h.box.setClickable(true);
        h.box.setOnClickListener(x -> {
            if (!selected.remove(h.row.file)) selected.add(h.row.file);
            render();
        });
        v.addView(h.box, new LayoutParams(dp(68), dp(72)));
        h.icon = Ui.icon(c, R.drawable.ic_folder, WHITE, 32);
        v.addView(h.icon, Ui.margins(new LayoutParams(dp(32), dp(32)), dp(12), 0, dp(20), 0));
        h.name = Ui.oneLine(Ui.text(c, "", 24, WHITE, Ui.REGULAR));
        h.name.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        v.addView(h.name, Ui.lpWeight(0, -2, 1));
        h.info = Ui.oneLine(Ui.text(c, "", 19, SUB, Ui.REGULAR));
        h.info.setGravity(Gravity.END);
        v.addView(h.info, Ui.margins(new LayoutParams(dp(230), -2), dp(16), 0, 0, 0));
        h.date = Ui.oneLine(Ui.text(c, "", 19, SUB, Ui.REGULAR));
        h.date.setGravity(Gravity.END);
        v.addView(h.date, new LayoutParams(dp(170), -2));
        h.arrow = Ui.icon(c, R.drawable.ic_chev_right, 0xB3FFFFFF, 28);
        v.addView(h.arrow, Ui.margins(new LayoutParams(dp(28), dp(28)), dp(12), 0, 0, 0));
        return h;
    }

    private void tap(Row r) {
        if (r.dir) {
            open(r.file);
            return;
        }
        if (mode != BROWSE) return;
        String n = r.file.getName();
        if (isPhoto(n)) showPhoto(r.file);
        else if (isMusic(n)) showMusic(r.file);
        else if (isVideo(n)) showVideo(r.file);
        else if (ends(n, ".apk")) askInstall(r.file);
        else toast(tr("Questo tipo di file non si apre", "This file type cannot be opened"));
    }

    // ---- operazioni ---------------------------------------------------------------------------------------------

    private void carry(int how) {
        mode = how;
        carried.clear();
        carried.addAll(selected);
        selected.clear();
        render();
    }

    private void cancelCarry() {
        mode = BROWSE;
        carried.clear();
        render();
    }

    private void paste() {
        if (FileOps.busy()) return;
        final File dest = folder;
        final boolean move = mode == MOVE;
        String clash = FileOps.clash(carried, dest);
        if (clash == null) {
            start(dest, move, false);
            return;
        }
        Confirm.pick(screenRoot(), glass, tr("Esiste già un file con questo nome", "A file with this name already exists"), clash,
                new String[]{tr("Sostituisci", "Replace"), tr("Tieni entrambi", "Keep both")}, -1, tr("Annulla", "Cancel"),
                i -> start(dest, move, i == 0));
    }

    private void start(File dest, boolean move, boolean replace) {
        FileOps.transfer(getContext(), carried, dest, move, replace);
        cancelCarry();
        showProgress();
    }

    private void rename() {
        if (selected.size() != 1) return;
        final File f = selected.iterator().next();
        Confirm.input(screenRoot(), glass, tr("Rinomina", "Rename"), f.getName(), f.getName(), "",
                tr("Annulla", "Cancel"), tr("Salva", "Save"), true, name -> {
                    String n = name.trim();
                    if (n.isEmpty() || n.equals(f.getName())) return;
                    File to = new File(f.getParentFile(), n);
                    // cambiare solo maiuscole e minuscole: sulla chiavetta (FAT) il «nuovo» nome risulta già esistente
                    if (n.contains("/") || n.startsWith(".") || (to.exists() && !n.equalsIgnoreCase(f.getName()))) {
                        toast(tr("Nome non valido o già usato", "Name not valid or already used"));
                    } else if (!f.renameTo(to)) {
                        Diag.error("file.rinomina", "rifiutata in " + f.getParent());
                        toast(tr("L'auto non permette di rinominare qui", "The car does not allow renaming here"));
                    } else {
                        FileOps.scan(getContext(), f);
                        FileOps.scan(getContext(), to);
                        selected.clear();
                        load(false);
                    }
                });
    }

    private void askDelete() {
        if (FileOps.busy() || selected.isEmpty()) return;
        final List<File> gone = new ArrayList<>(selected);
        int n = gone.size();
        StringBuilder names = new StringBuilder();
        for (int i = 0; i < Math.min(n, 3); i++) {
            String x = gone.get(i).getName();
            names.append(x.length() > 60 ? x.substring(0, 60) + "…" : x).append('\n');
        }
        if (n > 3) names.append(tr("e altri " + (n - 3), "and " + (n - 3) + " more")).append('\n');
        names.append(tr("Non si possono recuperare.", "They cannot be recovered."));
        Confirm.show(screenRoot(), glass, tr("Eliminare " + n + (n == 1 ? " elemento?" : " elementi?"),
                "Delete " + n + (n == 1 ? " item?" : " items?")), names.toString(), tr("Annulla", "Cancel"), tr("Elimina", "Delete"), () -> {
            selected.clear();
            FileOps.delete(getContext(), gone);
            render();
            showProgress();
        });
    }

    private void eject() {
        if (usb == null || FileOps.busy()) return;
        closeViewer();
        selected.clear();
        if (onUsb) {
            onUsb = false;
            mode = BROWSE;
            carried.clear();
            open(FileOps.internalRoot());
        }
        FileOps.eject(getContext(), usb.uuid, error -> {
            toast(error == null ? tr("Ora puoi togliere la chiavetta", "You can now remove the USB drive")
                    : tr("L'auto non ha permesso l'espulsione", "The car did not allow ejecting"));
            if (isAttachedToWindow()) refresh();
        });
    }

    private void askFormat() {
        if (usb == null || FileOps.busy()) return;
        final String uuid = usb.uuid;
        Confirm.show(screenRoot(), glass, tr("Formattare la chiavetta?", "Format the USB drive?"),
                tr("Tutto quello che c'è sulla chiavetta viene cancellato.\nNon si può recuperare.",
                        "Everything on the drive will be erased.\nIt cannot be recovered."),
                tr("Annulla", "Cancel"), tr("Formatta", "Format"), () -> {
                    closeViewer();
                    selected.clear();
                    onUsb = false;
                    mode = BROWSE;
                    carried.clear();
                    open(FileOps.internalRoot());
                    toast(tr("Formattazione in corso…", "Formatting…"));
                    FileOps.format(getContext(), uuid, error -> {
                        toast(error == null ? tr("Chiavetta formattata", "USB drive formatted")
                                : tr("Formattazione non riuscita", "Formatting failed"));
                        if (isAttachedToWindow()) refresh();
                    });
                });
    }

    private void askInstall(File apk) {
        PackageInfo pi = getContext().getPackageManager().getPackageArchiveInfo(apk.getAbsolutePath(), 0);
        if (pi == null) {
            toast(tr("Il file non è un'app valida", "This file is not a valid app"));
            return;
        }
        Confirm.show(screenRoot(), glass, tr("Installare questa app?", "Install this app?"),
                pi.packageName + "\n" + tr("Versione ", "Version ") + pi.versionName, tr("Annulla", "Cancel"), tr("Installa", "Install"), () -> {
                    toast(tr("Installazione in corso…", "Installing…"));
                    AppInstall.runFile(getContext(), apk, pi.packageName, (ok, why) -> {
                        toast(ok ? tr("App installata", "App installed") : tr("Non installata: ", "Not installed: ") + why);
                    });
                });
    }

    // ---- avanzamento ------------------------------------------------------------------------------------------------

    private void showProgress() {
        FileOps.Job j = FileOps.job();
        if (j == null || j.finished || progress != null || !isAttachedToWindow()) return;
        Context c = getContext();
        LinearLayout body = Ui.column(c);
        progressTitle = Ui.text(c, "", 22, WHITE, Ui.MEDIUM);
        body.addView(progressTitle);
        progressName = Ui.oneLine(Ui.text(c, "", 20, SUB, Ui.REGULAR));
        progressName.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        body.addView(progressName, Ui.margins(new LayoutParams(-1, -2), 0, dp(12), 0, 0));
        bar = bar(0);
        body.addView(bar, Ui.margins(new LayoutParams(-1, dp(12)), 0, dp(16), 0, 0));
        progressBytes = Ui.text(c, "", 19, SUB, Ui.REGULAR);
        body.addView(progressBytes, Ui.margins(new LayoutParams(-1, -2), 0, dp(10), 0, 0));
        progress = Confirm.panel(screenRoot(), glass, j.delete ? tr("Eliminazione in corso", "Deleting")
                : j.move ? tr("Spostamento in corso", "Moving") : tr("Copia in corso", "Copying"),
                body, tr("Interrompi", "Stop"), () -> {
                    j.cancel = true;
                    progress = null;
                });
        tick.run();
    }

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            FileOps.Job j = FileOps.job();
            if (j == null || progress == null) return;
            progressName.setText(j.name);
            progressTitle.setText(j.delete || j.count == 0 ? "" : tr("File " + j.index + " di " + j.count, "File " + j.index + " of " + j.count));
            progressBytes.setText(j.total > 0 ? size(j.done, L.locale()) + tr(" di ", " of ") + size(j.total, L.locale()) : "");
            bar.setProgress(j.total > 0 ? (int) (j.done * 1000 / j.total) : 0);
            postDelayed(this, 300);
        }
    };

    private void hideProgress() {
        removeCallbacks(tick);
        if (progress != null && progress.getParent() != null) ((ViewGroup) progress.getParent()).removeView(progress);
        progress = null;
    }

    private void jobDone(FileOps.Job j) {
        hideProgress();
        if (j.result == FileOps.NO_SPACE) toast(tr("Non c'è abbastanza spazio", "Not enough space"));
        else if (j.result == FileOps.INTO_ITSELF) toast(tr("Una cartella non va dentro se stessa", "A folder cannot go inside itself"));
        else if (j.result == FileOps.CANCELLED) toast(tr("Interrotto", "Stopped"));
        else if (j.result == FileOps.FAILED) toast(tr("Non riuscito: l'auto non lo ha permesso o il disco non risponde",
                "Failed: the car did not allow it or the drive does not respond"));
        else toast(j.delete ? tr("Eliminato", "Deleted") : j.move ? tr("Spostato", "Moved") : tr("Copiato", "Copied"));
        refresh();
    }

    // ---- foto, musica, video ------------------------------------------------------------------------------------

    private FrameLayout newViewer(int color) {
        closeViewer();
        viewer = new FrameLayout(getContext());
        viewer.setBackgroundColor(color);
        viewer.setClickable(true);
        return viewer;
    }

    /** X in alto a sinistra e nome del file, sopra foto, musica e video. */
    private void addClose(File f) {
        viewer.addView(square(R.drawable.ic_close, this::closeViewer), Ui.margins(new FrameLayout.LayoutParams(dp(64), dp(64)), dp(24), dp(20), 0, 0));
        TextView name = Ui.oneLine(Ui.text(getContext(), f.getName(), 22, WHITE, Ui.REGULAR));
        name.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        viewer.addView(name, Ui.margins(new FrameLayout.LayoutParams(dp(360), -2), dp(108), dp(38), 0, 0));
    }

    private void showPhoto(File f) {
        FrameLayout v = newViewer(Color.BLACK);
        ImageView img = new ImageView(getContext());
        img.setScaleType(ImageView.ScaleType.FIT_CENTER);
        v.addView(img, new FrameLayout.LayoutParams(-1, -1));
        addClose(f);
        screenRoot().addView(v, new FrameLayout.LayoutParams(-1, -1));
        reader.execute(() -> {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getPath(), o);
            o.inSampleSize = 1;
            while (o.outWidth / o.inSampleSize > 2560 || o.outHeight / o.inSampleSize > 1440) o.inSampleSize *= 2;
            o.inJustDecodeBounds = false;
            Bitmap b = BitmapFactory.decodeFile(f.getPath(), o);
            post(() -> {
                if (viewer != v) return;
                if (b == null) toast(tr("Foto non leggibile", "This photo cannot be read"));
                else img.setImageBitmap(b);
            });
        });
    }

    /** L'audio passa a noi e le fonti dell'auto vanno in pausa, come per i video della chiavetta. */
    private void takeAudio() {
        media.pauseForVideo("file");
        AudioManager am = (AudioManager) getContext().getSystemService(Context.AUDIO_SERVICE);
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
                .setOnAudioFocusChangeListener(change -> {
                    if (change < 0) pauseMedia();
                }).build();
        am.requestAudioFocus(focus);
    }

    private void showMusic(File f) {
        Context c = getContext();
        // la musica resta dentro la schermata: la barra in basso si può usare
        FrameLayout v = newViewer(0xFF0D1630);
        LinearLayout col = Ui.column(c);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.addView(Ui.icon(c, R.drawable.ic_music, 0xFFFF7E9D, 120), new LayoutParams(dp(120), dp(120)));
        TextView name = Ui.oneLine(Ui.text(c, f.getName(), 32, WHITE, Ui.MEDIUM));
        name.setGravity(Gravity.CENTER);
        col.addView(name, Ui.margins(new LayoutParams(dp(1200), -2), 0, dp(24), 0, 0));
        col.addView(seekRow(), Ui.margins(new LayoutParams(dp(1000), dp(56)), 0, dp(20), 0, 0));
        col.addView(playButton(), Ui.margins(new LayoutParams(dp(88), dp(88)), 0, dp(16), 0, 0));
        v.addView(col, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
        v.addView(square(R.drawable.ic_close, this::closeViewer), new FrameLayout.LayoutParams(dp(64), dp(64)));
        FrameLayout host = (FrameLayout) getParent();
        host.addView(v, new FrameLayout.LayoutParams(-1, -1));
        takeAudio();
        player = new MediaPlayer();
        try {
            player.setDataSource(f.getPath());
            player.setOnPreparedListener(p -> {
                playerReady = true;
                seek.setMax(p.getDuration());
                p.start();
                mediaTick.run();
            });
            player.setOnErrorListener((p, what, extra) -> {
                Diag.put("file.musica", "errore " + what + "/" + extra);
                toast(tr("Questo file non si riproduce", "This file cannot be played"));
                closeViewer();
                return true;
            });
            player.prepareAsync();
        } catch (Exception e) {
            Diag.error("file.musica", e.toString());
            toast(tr("Questo file non si riproduce", "This file cannot be played"));
            closeViewer();
        }
    }

    private void showVideo(File f) {
        Context c = getContext();
        FrameLayout v = newViewer(Color.BLACK);
        video = new VideoView(c);
        v.addView(video, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        blocker = Ui.text(c, tr("Il video si vede solo con l'auto in P.", "Video plays only with the car in P."), 26, WHITE, Ui.MEDIUM);
        blocker.setGravity(Gravity.CENTER);
        blocker.setBackgroundColor(Color.BLACK);
        blocker.setVisibility(GONE);
        v.addView(blocker, new FrameLayout.LayoutParams(-1, -1));
        addClose(f);
        LinearLayout controls = Ui.row(c);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        controls.addView(playButton(), new LayoutParams(dp(88), dp(88)));
        controls.addView(seekRow(), Ui.margins(Ui.lpWeight(0, dp(56), 1), dp(24), 0, 0, 0));
        v.addView(controls, Ui.margins(new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM), dp(32), 0, dp(32), dp(24)));
        screenRoot().addView(v, new FrameLayout.LayoutParams(-1, -1));
        takeAudio();
        videoWanted = true;
        video.setOnPreparedListener(p -> {
            seek.setMax(p.getDuration());
            if (videoWanted && VehicleClient.parked()) video.start();
        });
        video.setOnCompletionListener(p -> videoWanted = false);   // finito: resta fermo, si rivede col tasto play
        video.setOnErrorListener((p, what, extra) -> {
            Diag.put("file.video", "errore " + what + "/" + extra);
            toast(tr("Questo formato non si riproduce", "This format cannot be played"));
            closeViewer();
            return true;
        });
        video.setVideoPath(f.getPath());
        mediaTick.run();
    }

    private View seekRow() {
        Context c = getContext();
        LinearLayout r = Ui.row(c);
        r.setGravity(Gravity.CENTER_VERTICAL);
        seek = new SeekBar(c);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean user) {
                if (!user) return;
                if (player != null && playerReady) player.seekTo(p);
                if (video != null) video.seekTo(p);
            }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });
        r.addView(seek, Ui.lpWeight(0, dp(56), 1));
        timeText = Ui.text(c, "", 20, SUB, Ui.REGULAR);
        timeText.setGravity(Gravity.END);
        r.addView(timeText, new LayoutParams(dp(200), -2));
        return r;
    }

    private View playButton() {
        FrameLayout b = new FrameLayout(getContext());
        b.setBackground(Ui.round(WHITE, dp(44)));
        playIcon = Ui.icon(getContext(), R.drawable.ic_pause, 0xFF0B1A3A, 44);
        b.addView(playIcon, new FrameLayout.LayoutParams(dp(44), dp(44), Gravity.CENTER));
        b.setClickable(true);
        b.setOnClickListener(x -> {
            if (player != null) {
                if (!playerReady) return;   // parte da sola appena è pronta
                if (player.isPlaying()) player.pause();
                else player.start();
            } else if (video != null) {
                videoWanted = !video.isPlaying();
                if (!videoWanted) video.pause();
                else if (VehicleClient.parked()) video.start();
            }
        });
        return b;
    }

    private void pauseMedia() {
        videoWanted = false;
        if (player != null && player.isPlaying()) player.pause();
        if (video != null && video.isPlaying()) video.pause();
    }

    /** Tempo, barra e icona; per il video anche il controllo della P. */
    private final Runnable mediaTick = new Runnable() {
        @Override
        public void run() {
            if (viewer == null || (player == null && video == null)) return;
            boolean playing;
            int pos, len;
            if (player != null) {
                playing = player.isPlaying();
                pos = player.getCurrentPosition();
                len = seek.getMax();
            } else {
                boolean parked = VehicleClient.parked();
                blocker.setVisibility(parked ? GONE : VISIBLE);
                if (!parked && video.isPlaying()) video.pause();
                else if (parked && videoWanted && !video.isPlaying()) video.start();
                playing = video.isPlaying();
                pos = video.getCurrentPosition();
                len = seek.getMax();
            }
            seek.setProgress(pos);
            timeText.setText(UsbPanel.time(Math.max(1, pos)) + " / " + UsbPanel.time(len));
            playIcon.setImageResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);
            playIcon.setColorFilter(0xFF0B1A3A, android.graphics.PorterDuff.Mode.SRC_IN);
            postDelayed(this, 500);
        }
    };

    private void closeViewer() {
        removeCallbacks(mediaTick);
        if (player != null) {
            player.release();
            player = null;
            playerReady = false;
        }
        if (video != null) {
            video.setOnPreparedListener(null);
            video.stopPlayback();
            video = null;
        }
        videoWanted = false;
        if (focus != null) {
            ((AudioManager) getContext().getSystemService(Context.AUDIO_SERVICE)).abandonAudioFocusRequest(focus);
            focus = null;
        }
        if (viewer != null) {
            if (viewer.getParent() != null) ((ViewGroup) viewer.getParent()).removeView(viewer);
            viewer = null;
        }
    }
}

package com.mg4.launcher;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.VideoView;

import com.mg4.launcher.svc.Demo;
import com.mg4.launcher.svc.Diag;
import com.mg4.launcher.svc.MediaClient;
import com.mg4.launcher.svc.VehicleClient;
import com.mg4.launcher.ui.Ui;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeMap;

/**
 * Video della chiavetta USB (20/11/2026, al posto dell'app Video USB di MG). A sinistra le cartelle e i video della
 * chiavetta, a destra il video; un tocco sul video lo mette a tutto schermo. Come YouTube, il video si vede e si sente
 * solo ad auto parcheggiata ({@link VehicleClient#parked()}): in marcia va in pausa sotto un avviso e riparte in P.
 * All'avvio di un video le fonti dell'auto vanno in pausa ({@link MediaClient#pauseForVideo}). Ogni video riparte da
 * dove era rimasto. I formati sono quelli dei decodificatori dell'unità (MediaTek): se uno non si apre, lo si dice.
 * Log {@code videoUsb.*}.
 */
public final class VideoUsbActivity extends Activity {
    /** estensioni cercate sulla chiavetta (quando il MediaStore non le ha) */
    private static final String[] EXT = {".mp4", ".m4v", ".mov", ".mkv", ".webm", ".avi", ".3gp", ".ts", ".m2ts", ".mts",
            ".mpg", ".mpeg", ".vob", ".wmv", ".asf", ".flv", ".rmvb", ".rm", ".divx", ".xvid"};
    private static final int BG = 0xFF05080D, SOFT = 0xFFB9CDEB, WHITE = 0xFFFFFFFF, DIM = 0x80FFFFFF, ACCENT = 0xFF6EDCFF;
    private static final int IMMERSIVE = View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE;

    private final Handler main = new Handler(Looper.getMainLooper());
    private SharedPreferences positions;
    private boolean it;

    private FrameLayout root, stage;
    private LinearLayout side, controls;
    private ListView list;
    private final Rows rows = new Rows();
    private TextView crumb, empty, nowTitle, timeTv, playBtn, blocker, hint;
    private SeekBar seek;
    private VideoView video;

    private List<String> files = new ArrayList<>();
    private String base = "", folder = "";
    private String current;
    private boolean full, blocked, resumeOnPark, userSeeking, prepared;

    private final Runnable guard = new Runnable() {
        @Override public void run() {
            applyPark(VehicleClient.parked());
            updateTime();
            main.postDelayed(this, 500);
        }
    };

    private int dp(float v) { return Ui.dp(this, v); }

    private String tr(String i, String e) { return it ? i : e; }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        it = L.it();
        positions = getSharedPreferences("video_usb", MODE_PRIVATE);
        getWindow().getDecorView().setSystemUiVisibility(IMMERSIVE);

        root = new FrameLayout(this);
        root.setBackgroundColor(BG);
        root.setOnApplyWindowInsetsListener((v, in) -> in.consumeSystemWindowInsets());
        LinearLayout cols = new LinearLayout(this);
        root.addView(cols, new FrameLayout.LayoutParams(-1, -1));

        // ---- elenco a sinistra
        side = new LinearLayout(this);
        side.setOrientation(LinearLayout.VERTICAL);
        side.setPadding(dp(24), dp(20), dp(12), dp(16));
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = button("‹", 34);
        back.setOnClickListener(v -> onBackPressed());
        head.addView(back, new LinearLayout.LayoutParams(dp(60), dp(60)));
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        TextView title = Ui.text(this, tr("VIDEO USB", "USB VIDEO"), 17, SOFT, Ui.MEDIUM);
        title.setLetterSpacing(0.2f);
        titles.addView(title);
        crumb = Ui.oneLine(Ui.text(this, "", 18, DIM, Ui.REGULAR));
        titles.addView(crumb);
        head.addView(titles, Ui.margins(Ui.lpWeight(0, -2, 1), dp(14), 0, 0, 0));
        side.addView(head, new LinearLayout.LayoutParams(-1, -2));
        FrameLayout lf = new FrameLayout(this);
        list = new ListView(this);
        list.setDivider(null);
        list.setSelector(new android.graphics.drawable.ColorDrawable(0));
        list.setAdapter(rows);
        list.setOnItemClickListener((p, v, pos, id) -> rows.tap(pos));
        lf.addView(list, new FrameLayout.LayoutParams(-1, -1));
        empty = Ui.text(this, tr("Cerco i video sulla chiavetta…", "Looking for videos on the USB stick…"), 20, DIM, Ui.REGULAR);
        empty.setGravity(Gravity.CENTER);
        lf.addView(empty, new FrameLayout.LayoutParams(-1, -1));
        side.addView(lf, Ui.margins(Ui.lpWeight(-1, 0, 1), 0, dp(12), 0, 0));
        cols.addView(side, new LinearLayout.LayoutParams(dp(620), -1));

        // ---- video a destra
        stage = new FrameLayout(this);
        stage.setBackgroundColor(Color.BLACK);
        video = new VideoView(this);
        stage.addView(video, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        hint = Ui.text(this, tr("Scegli un video a sinistra", "Pick a video on the left"), 22, DIM, Ui.REGULAR);
        hint.setGravity(Gravity.CENTER);
        stage.addView(hint, new FrameLayout.LayoutParams(-1, -1));
        controls = controls();
        stage.addView(controls, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        blocker = Ui.text(this, tr("Il video si vede solo con l'auto in P.\nRiparte da solo quando parcheggi.",
                "Video plays only with the car in P.\nIt resumes when you park."), 26, WHITE, Ui.MEDIUM);
        blocker.setGravity(Gravity.CENTER);
        blocker.setBackgroundColor(0xF2000000);
        blocker.setVisibility(View.GONE);
        blocker.setClickable(true);
        stage.addView(blocker, new FrameLayout.LayoutParams(-1, -1));
        stage.setOnClickListener(v -> { if (current != null && !blocked) setFull(!full); });
        cols.addView(stage, Ui.lpWeight(0, -1, 1));

        video.setOnPreparedListener(mp -> {
            prepared = true;
            int at = positions.getInt(current, 0);
            if (at > 5000 && at < mp.getDuration() - 10_000) video.seekTo(at);
            if (!blocked) video.start();
            updatePlay();
            Diag.put("videoUsb.apre", new File(current).getName() + " · " + mp.getVideoWidth() + "×" + mp.getVideoHeight()
                    + " · " + mp.getDuration() / 1000 + " s");
        });
        video.setOnCompletionListener(mp -> {
            positions.edit().remove(current).apply();
            playNext();
        });
        video.setOnErrorListener((mp, what, extra) -> {
            Diag.put("videoUsb.errore", (current == null ? "?" : new File(current).getName()) + " · " + what + "/" + extra);
            prepared = false;
            hint.setText(tr("Questo video non si apre: formato non supportato dall'unità",
                    "This video does not open: format not supported by the unit"));
            hint.setVisibility(View.VISIBLE);
            updatePlay();
            return true;   // niente finestra di errore di Android
        });

        setContentView(root);
        load();
    }

    // ---- comandi sotto il video

    private LinearLayout controls() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(24), dp(10), dp(24), dp(16));
        c.setBackground(new android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP,
                new int[]{0xE6000000, 0x00000000}));
        c.setClickable(true);
        nowTitle = Ui.oneLine(Ui.text(this, "", 20, WHITE, Ui.MEDIUM));
        c.addView(nowTitle);
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        TextView rew = button("−10", 20);
        rew.setOnClickListener(v -> jump(-10_000));
        r.addView(rew, new LinearLayout.LayoutParams(dp(76), dp(56)));
        playBtn = button("▶", 26);
        playBtn.setOnClickListener(v -> togglePlay());
        r.addView(playBtn, Ui.margins(new LinearLayout.LayoutParams(dp(76), dp(56)), dp(10), 0, dp(10), 0));
        TextView fwd = button("+10", 20);
        fwd.setOnClickListener(v -> jump(10_000));
        r.addView(fwd, new LinearLayout.LayoutParams(dp(76), dp(56)));
        seek = new SeekBar(this);
        seek.setMax(1000);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean user) {
                if (user && prepared) video.seekTo((int) ((long) video.getDuration() * p / 1000));
            }
            @Override public void onStartTrackingTouch(SeekBar s) { userSeeking = true; }
            @Override public void onStopTrackingTouch(SeekBar s) { userSeeking = false; }
        });
        r.addView(seek, Ui.margins(Ui.lpWeight(0, dp(56), 1), dp(16), 0, dp(16), 0));
        timeTv = Ui.text(this, "", 18, SOFT, Ui.MEDIUM);
        r.addView(timeTv);
        TextView fullBtn = button("⛶", 24);
        fullBtn.setOnClickListener(v -> setFull(!full));
        r.addView(fullBtn, Ui.margins(new LinearLayout.LayoutParams(dp(64), dp(56)), dp(16), 0, 0, 0));
        c.addView(r, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(8), 0, 0));
        c.setVisibility(View.GONE);
        return c;
    }

    private TextView button(String s, float sp) {
        TextView b = Ui.text(this, s, sp, WHITE, Ui.MEDIUM);
        b.setGravity(Gravity.CENTER);
        b.setBackground(Ui.round(0x2EFFFFFF, dp(28)));
        return b;
    }

    private void togglePlay() {
        if (!prepared || blocked) return;
        if (video.isPlaying()) {
            video.pause();
            savePosition();
        } else video.start();
        updatePlay();
    }

    private void jump(int ms) {
        if (!prepared) return;
        video.seekTo(Math.max(0, Math.min(video.getDuration() - 1000, video.getCurrentPosition() + ms)));
    }

    private void updatePlay() {
        playBtn.setText(prepared && video.isPlaying() ? "❚❚" : "▶");
    }

    private void updateTime() {
        if (!prepared) {
            timeTv.setText("");
            return;
        }
        int pos = video.getCurrentPosition(), dur = video.getDuration();
        timeTv.setText(clock(pos) + " / " + clock(dur));
        if (!userSeeking && dur > 0) seek.setProgress((int) ((long) pos * 1000 / dur));
        updatePlay();
        if (video.isPlaying() && pos / 1000 % 10 == 0) savePosition();
    }

    private static String clock(int ms) {
        int s = Math.max(0, ms / 1000);
        return s >= 3600 ? String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
                : String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60);
    }

    private void savePosition() {
        if (current != null && prepared) positions.edit().putInt(current, video.getCurrentPosition()).apply();
    }

    private void setFull(boolean on) {
        full = on;
        side.setVisibility(on ? View.GONE : View.VISIBLE);
        getWindow().getDecorView().setSystemUiVisibility(IMMERSIVE);
    }

    // ---- sicurezza: solo in P

    private void applyPark(boolean parked) {
        if (!parked && !blocked) {
            blocked = true;
            resumeOnPark = prepared && video.isPlaying();
            if (prepared) {
                video.pause();
                savePosition();
            }
            blocker.setVisibility(View.VISIBLE);
            blocker.bringToFront();
            Diag.put("videoUsb.guida", "in pausa (auto non in P)");
        } else if (parked && blocked) {
            blocked = false;
            blocker.setVisibility(View.GONE);
            if (resumeOnPark && prepared) video.start();
            resumeOnPark = false;
            Diag.put("videoUsb.guida", "auto in P: video disponibile");
        } else if (blocked && prepared && video.isPlaying()) {
            video.pause();
        }
        updatePlay();
    }

    // ---- elenco dei video

    private void load() {
        Context app = getApplicationContext();
        boolean demo = Demo.wanted(app);
        new Thread(() -> {
            List<String> found = find(app, demo);
            main.post(() -> {
                if (isFinishing()) return;
                files = found;
                base = commonFolder(found);
                folder = base;
                rows.rebuild();
                empty.setText(tr("Nessun video sulla chiavetta USB", "No videos on the USB stick"));
                Diag.put("videoUsb.elenco", found.size() + " video" + (found.isEmpty() ? "" : " in " + base));
            });
        }, "mg4-video-usb").start();
    }

    /** ordine per nome senza badare alle maiuscole; a parità («Film» e «film») decide il nome esatto, così restano due */
    private static final Comparator<String> NAME_ORDER = (a, b) -> {
        int r = String.CASE_INSENSITIVE_ORDER.compare(a, b);
        return r != 0 ? r : a.compareTo(b);
    };

    /** percorsi in ordine di cartella e poi di nome: i video della stessa cartella restano vicini (serve a playNext) */
    private static final Comparator<String> PATH_ORDER = (a, b) -> {
        int r = NAME_ORDER.compare(parent(a), parent(b));
        return r != 0 ? r : NAME_ORDER.compare(a, b);
    };

    /**
     * video della chiavetta: il MediaStore più la lettura diretta delle memorie esterne (memoria interna solo in demo).
     * La lettura diretta si fa sempre: il MediaStore salta le cartelle con {@code .nomedia}, i formati che non conosce e
     * quelle non ancora scansionate (es. la cartella dei video di sorveglianza).
     */
    private static List<String> find(Context c, boolean demo) {
        Set<String> out = new LinkedHashSet<>();
        try (Cursor cur = c.getContentResolver().query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                new String[]{MediaStore.Video.Media.DATA}, null, null, null)) {
            while (cur != null && cur.moveToNext()) {
                String p = cur.getString(0);
                if (p != null && (demo || !internal(p)) && new File(p).isFile()) out.add(p);
            }
        } catch (Exception e) {
            Diag.put("videoUsb.mediastore", String.valueOf(e));
        }
        int fromStore = out.size();
        Set<String> walked = new LinkedHashSet<>();
        List<String> noVideo = new ArrayList<>();
        File[] vols = new File("/storage").listFiles();
        if (vols != null) for (File v : vols) {
            if (v.getName().equals("emulated") || v.getName().equals("self")) continue;
            walk(v, 0, walked, noVideo);
        }
        if (demo) walk(new File("/sdcard"), 0, walked, noVideo);
        Set<String> onlyDirect = new java.util.TreeSet<>(NAME_ORDER);
        for (String p : walked) if (out.add(p)) onlyDirect.add(parent(p));
        Diag.put("videoUsb.fonte", "mediastore " + fromStore + " · lettura diretta " + walked.size() + " · totale " + out.size()
                + (onlyDirect.isEmpty() ? "" : " · cartelle solo dalla lettura diretta: " + join(onlyDirect, 8)));
        if (!noVideo.isEmpty()) Diag.put("videoUsb.senzaVideo", join(noVideo, 8));
        List<String> l = new ArrayList<>(out);
        Collections.sort(l, PATH_ORDER);
        return l;
    }

    private static boolean internal(String p) {
        return p.startsWith("/storage/emulated/") || p.startsWith("/sdcard/") || p.startsWith("/data/");
    }

    /**
     * lettura diretta: fino a 6 livelli e 5000 video, salta i nomi che iniziano con il punto (cartelle di sistema e
     * {@code .nomedia}, che qui non conta). Le cartelle con file ma senza video finiscono in {@code noVideo} con le
     * estensioni trovate, per capire dai log se manca un formato.
     */
    private static void walk(File dir, int depth, Set<String> out, List<String> noVideo) {
        if (depth > 6 || out.size() > 5000) return;
        File[] fs = dir.listFiles();
        if (fs == null) return;
        int videos = 0, others = 0;
        TreeMap<String, Integer> ext = new TreeMap<>();
        for (File f : fs) {
            String n = f.getName();
            if (n.startsWith(".")) continue;
            if (f.isDirectory()) walk(f, depth + 1, out, noVideo);
            else if (isVideo(n)) {
                out.add(f.getAbsolutePath());
                videos++;
            } else {
                others++;
                int dot = n.lastIndexOf('.');
                String e = dot > 0 ? n.substring(dot).toLowerCase(Locale.ROOT) : "(senza)";
                ext.put(e, ext.containsKey(e) ? ext.get(e) + 1 : 1);
            }
        }
        if (videos == 0 && others > 0 && depth > 0 && noVideo.size() < 20) noVideo.add(dir.getName() + " " + ext);
    }

    private static String join(java.util.Collection<String> items, int max) {
        StringBuilder b = new StringBuilder();
        int i = 0;
        for (String s : items) {
            if (i++ == max) { b.append(" … (+").append(items.size() - max).append(')'); break; }
            if (b.length() > 0) b.append(" | ");
            b.append(s);
        }
        return b.toString();
    }

    private static boolean isVideo(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        for (String e : EXT) if (n.endsWith(e)) return true;
        return false;
    }

    private static String commonFolder(List<String> paths) {
        if (paths.isEmpty()) return "";
        String c = parent(paths.get(0));
        for (String p : paths) while (!c.isEmpty() && !p.startsWith(c + "/")) c = parent(c);
        return c;
    }

    private static String parent(String p) {
        int i = p.lastIndexOf('/');
        return i > 0 ? p.substring(0, i) : "";
    }

    private void play(String path) {
        savePosition();
        current = path;
        prepared = false;
        hint.setVisibility(View.GONE);
        controls.setVisibility(View.VISIBLE);
        nowTitle.setText(new File(path).getName());
        MediaClient m = MediaClient.current();
        if (m != null) m.pauseForVideo("Video USB");
        video.setVideoPath(path);
        rows.notifyDataSetChanged();
    }

    /** a fine video parte il successivo della stessa cartella */
    private void playNext() {
        String dir = parent(current);
        int i = files.indexOf(current);
        if (i >= 0 && i + 1 < files.size() && parent(files.get(i + 1)).equals(dir)) play(files.get(i + 1));
        else {
            prepared = false;
            updatePlay();
        }
    }

    /** righe: cartelle (con quanti video contengono) e poi i video della cartella aperta */
    private final class Rows extends BaseAdapter {
        private final List<String> items = new ArrayList<>();   // "d:" cartella, "f:" file
        private final List<Integer> counts = new ArrayList<>();

        void rebuild() {
            items.clear();
            counts.clear();
            TreeMap<String, Integer> dirs = new TreeMap<>(NAME_ORDER);
            List<String> here = new ArrayList<>();
            for (String p : files) {
                if (!p.startsWith(folder + "/")) continue;
                String rest = p.substring(folder.length() + 1);
                int s = rest.indexOf('/');
                if (s < 0) here.add(p);
                else {
                    String d = folder + "/" + rest.substring(0, s);
                    dirs.put(d, dirs.containsKey(d) ? dirs.get(d) + 1 : 1);
                }
            }
            for (String d : dirs.keySet()) {
                items.add("d:" + d);
                counts.add(dirs.get(d));
            }
            for (String f : here) {
                items.add("f:" + f);
                counts.add(0);
            }
            crumb.setText(folder.equals(base) ? (files.isEmpty() ? "" : files.size() + " video")
                    : folder.substring(base.length() + 1));
            empty.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
            notifyDataSetChanged();
            list.setSelection(0);
        }

        void tap(int pos) {
            String s = items.get(pos);
            if (s.startsWith("d:")) {
                folder = s.substring(2);
                rebuild();
            } else play(s.substring(2));
        }

        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int i) { return items.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override
        public View getView(int pos, View v, ViewGroup parent) {
            TextView t = v instanceof TextView ? (TextView) v : Ui.oneLine(Ui.text(VideoUsbActivity.this, "", 21, WHITE, Ui.REGULAR));
            String s = items.get(pos), path = s.substring(2);
            boolean dir = s.startsWith("d:");
            String name = new File(path).getName();
            int at = dir ? 0 : positions.getInt(path, 0);
            t.setText(dir ? name + "   (" + counts.get(pos) + ")   ›" : "▶  " + name + (at > 5000 ? "   · " + clock(at) : ""));
            t.setTextColor(path.equals(current) ? ACCENT : WHITE);
            t.setGravity(Gravity.CENTER_VERTICAL);
            t.setPadding(dp(18), 0, dp(12), 0);
            t.setMinHeight(dp(64));
            return t;
        }
    }

    @Override
    public void onBackPressed() {
        if (full) { setFull(false); return; }
        if (!folder.equals(base) && folder.startsWith(base)) {
            folder = parent(folder);
            rows.rebuild();
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onResume() {
        super.onResume();
        getWindow().getDecorView().setSystemUiVisibility(IMMERSIVE);
        applyPark(VehicleClient.parked());
        main.removeCallbacks(guard);
        main.postDelayed(guard, 500);
    }

    @Override
    protected void onPause() {
        main.removeCallbacks(guard);
        if (prepared) {
            savePosition();
            video.pause();   // niente audio fuori da questa schermata
        }
        updatePlay();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacks(guard);
        video.stopPlayback();
        super.onDestroy();
    }
}

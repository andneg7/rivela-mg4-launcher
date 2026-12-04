package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.mg4.launcher.L;
import com.mg4.launcher.svc.Diag;

import java.io.File;
import java.util.List;

/**
 * Editor di uno sfondo personale (24/11/2026, chat N, richiesta dell'utente; vedi {@link Walls}): pop-up di vetro sopra
 * le Impostazioni con tre pagine — nome e le due immagini (giorno e notte); scelta dell'immagine dalla chiavetta USB;
 * ritaglio a 1920×720 (si sposta e si ingrandisce la foto sotto un riquadro fisso). Le immagini ritagliate restano «in
 * preparazione» finché non si tocca «Usa questo sfondo»; chiudendo senza salvare si buttano.
 */
public final class WallEditor extends FrameLayout {
    private static final int WHITE = 0xFFFFFFFF, SOFT = 0xB3FFFFFF, DIM = 0x80FFFFFF, BLUE = 0xFF1F6BFF, RED = 0xFFE04545,
            GREEN = 0xFF3CC87A, WRONG = 0xFFE67878, CARD = 0xF21A1B22, CHIP = 0x24FFFFFF;

    private final boolean it = L.it();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final int id;
    private final boolean isNew;
    private final Runnable onDone;
    private final Theme theme;
    private final LinearLayout card;
    private EditText nameEt;
    private CropView crop;
    private volatile boolean closed;

    /** {@code id} dello sfondo da cambiare, o 0 per uno nuovo; {@code onDone} dopo il salvataggio o l'eliminazione */
    public static void open(FrameLayout root, Theme t, int id, Runnable onDone) {
        Context c = root.getContext();
        if (id == 0 && Walls.freeId(c) < 0) return;   // già 6: la scheda «Nuovo sfondo» non c'è
        Walls.dropDraft(c);
        root.addView(new WallEditor(c, t, id, onDone), new LayoutParams(-1, -1));
    }

    private WallEditor(Context c, Theme t, int id, Runnable onDone) {
        super(c);
        this.theme = t;
        this.isNew = id == 0;
        this.id = isNew ? Walls.freeId(c) : id;
        this.onDone = onDone;
        setBackgroundColor(0x99000000);
        setClickable(true);   // i tocchi non passano alle Impostazioni sotto
        card = Ui.column(c);
        card.setPadding(dp(40), dp(28), dp(40), dp(28));
        GradientDrawable bg = Ui.round(CARD, dp(36));
        bg.setStroke(dp(1), 0x33FFFFFF);
        card.setBackground(bg);
        card.setClickable(true);
        LayoutParams cl = new LayoutParams(dp(1320), -1, Gravity.CENTER);
        cl.topMargin = cl.bottomMargin = dp(40);
        addView(card, cl);
        showEditor();
    }

    private int dp(float v) {
        return Ui.dp(getContext(), v);
    }

    private TextView label(String s) {
        TextView t = Ui.oneLine(Ui.text(getContext(), s.toUpperCase(L.locale()), 16, SOFT, Ui.MEDIUM));
        t.setLetterSpacing(0.12f);
        return t;
    }

    private TextView button(String s, int color, View.OnClickListener l) {
        TextView b = Ui.oneLine(Ui.text(getContext(), s, 21, WHITE, Ui.MEDIUM));
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(32), 0, dp(32), 0);
        b.setBackground(Ui.round(color, dp(30)));
        b.setClickable(true);
        b.setOnClickListener(l);
        return b;
    }

    private void close() {
        closed = true;
        keyboard(false);
        if (crop != null) crop.release();
        if (getParent() instanceof android.view.ViewGroup) ((android.view.ViewGroup) getParent()).removeView(this);
    }

    @Override protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        closed = true;
        main.removeCallbacksAndMessages(null);
        if (crop != null) crop.release();
    }

    private void keyboard(boolean show) {
        InputMethodManager im = (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (im == null || nameEt == null) return;
        if (show) im.showSoftInput(nameEt, 0);
        else im.hideSoftInputFromWindow(nameEt.getWindowToken(), 0);
    }

    // ---- pagina 1: nome, giorno, notte

    private String draftName;

    private void showEditor() {
        Context c = getContext();
        if (crop != null) { crop.release(); crop = null; }
        card.removeAllViews();
        card.addView(label(it ? "Sfondo personalizzato" : "Custom wallpaper"));
        LinearLayout nameRow = Ui.row(c);
        nameEt = new EditText(c);
        nameEt.setSingleLine(true);
        nameEt.setTextSize(26);
        nameEt.setTextColor(WHITE);
        nameEt.setHintTextColor(DIM);
        nameEt.setHint(it ? "Nome dello sfondo" : "Wallpaper name");
        nameEt.setText(draftName != null ? draftName : isNew ? "" : Walls.name(c, id));
        nameEt.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        nameEt.setImeOptions(EditorInfo.IME_ACTION_DONE);
        nameEt.setOnEditorActionListener((v, a, e) -> { keyboard(false); return true; });
        nameEt.setBackground(Ui.round(0x1EFFFFFF, dp(30)));
        nameEt.setPadding(dp(26), 0, dp(26), 0);
        nameRow.addView(nameEt, new LinearLayout.LayoutParams(dp(720), dp(60)));
        TextView hint = Ui.oneLine(Ui.text(c, it ? "Tocca il nome per rinominarlo" : "Tap the name to rename it", 17, SOFT, Ui.REGULAR));
        nameRow.addView(hint, Ui.margins(Ui.lp(-2, -2), dp(28), 0, 0, 0));
        card.addView(nameRow, Ui.margins(Ui.lp(-1, -2), 0, dp(12), 0, 0));

        LinearLayout slots = Ui.row(c);
        slots.setGravity(Gravity.TOP);
        slots.addView(slot(false), Ui.lpWeight(0, -2, 1));
        slots.addView(slot(true), Ui.margins(Ui.lpWeight(0, -2, 1), dp(40), 0, 0, 0));
        card.addView(slots, Ui.margins(Ui.lp(-1, -2), 0, dp(24), 0, 0));
        card.addView(new View(c), Ui.lpWeight(-1, 0, 1));

        LinearLayout bar = Ui.row(c);
        if (!isNew) bar.addView(button(it ? "Elimina" : "Delete", RED, v -> askDelete()), new LinearLayout.LayoutParams(-2, dp(60)));
        bar.addView(new View(c), Ui.lpWeight(0, 1, 1));
        boolean day = has(false), night = has(true);
        if (!day || !night) {
            String miss = !day && !night ? (it ? "Mancano le due immagini" : "Both images are missing")
                    : !day ? (it ? "Manca l'immagine del giorno" : "The day image is missing")
                    : (it ? "Manca l'immagine della notte" : "The night image is missing");
            bar.addView(Ui.oneLine(Ui.text(c, miss, 18, SOFT, Ui.REGULAR)), Ui.margins(Ui.lp(-2, -2), 0, 0, dp(24), 0));
        }
        bar.addView(button(it ? "Annulla" : "Cancel", CHIP, v -> { Walls.dropDraft(getContext()); close(); }),
                new LinearLayout.LayoutParams(-2, dp(60)));
        TextView use = button(it ? "Usa questo sfondo" : "Use this wallpaper", day && night ? BLUE : 0x33FFFFFF, v -> save());
        use.setEnabled(day && night);
        use.setTextColor(day && night ? WHITE : DIM);
        bar.addView(use, Ui.margins(new LinearLayout.LayoutParams(-2, dp(60)), dp(14), 0, 0, 0));
        card.addView(bar, Ui.lp(-1, -2));
    }

    /** immagine c'è: quella appena ritagliata o quella salvata */
    private boolean has(boolean night) {
        return Walls.file(getContext(), 0, night).isFile() || !isNew && Walls.file(getContext(), id, night).isFile();
    }

    private File current(boolean night) {
        File d = Walls.file(getContext(), 0, night);
        return d.isFile() ? d : Walls.file(getContext(), id, night);
    }

    private LinearLayout slot(boolean night) {
        Context c = getContext();
        LinearLayout col = Ui.column(c);
        col.addView(label(night ? (it ? "Notte" : "Night") : (it ? "Giorno" : "Day")));
        FrameLayout box = new FrameLayout(c);
        box.setClipToOutline(true);
        box.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View v, android.graphics.Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(18));
            }
        });
        boolean has = has(night);
        if (has) {
            ImageView iv = new ImageView(c);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            Bitmap b = Walls.thumb(current(night), 2);
            if (b != null) iv.setImageBitmap(b);
            box.addView(iv, new LayoutParams(-1, -1));
        } else {
            GradientDrawable g = Ui.round(0x0FFFFFFF, dp(18));
            g.setStroke(dp(2), 0x8CFFFFFF, dp(10), dp(8));
            box.setBackground(g);
            TextView t = Ui.oneLine(Ui.text(c, "+  " + (it ? "Scegli dalla chiavetta" : "Choose from USB stick"), 22, WHITE, Ui.MEDIUM));
            box.addView(t, new LayoutParams(-2, -2, Gravity.CENTER));
        }
        box.setClickable(true);
        box.setOnClickListener(v -> showPicker(night));
        col.addView(box, Ui.margins(new LinearLayout.LayoutParams(-1, dp(225)), 0, dp(10), 0, 0));
        LinearLayout info = Ui.row(c);
        View dot = new View(c);
        dot.setBackground(Ui.round(has ? GREEN : DIM, dp(7)));
        info.addView(dot, new LinearLayout.LayoutParams(dp(14), dp(14)));
        info.addView(Ui.oneLine(Ui.text(c, has ? "1920 × 720 · " + (it ? "pronta" : "ready")
                : (it ? "Risoluzione: 1920 × 720 (quella dello schermo); le altre si ritagliano"
                : "Size: 1920 × 720 (the screen's); others are cropped"), 17, has ? WHITE : SOFT, Ui.REGULAR)),
                Ui.margins(Ui.lpWeight(0, -2, 1), dp(10), 0, dp(10), 0));
        if (has) info.addView(button((it ? "Cambia" : "Change") + "  ›", CHIP, v -> showPicker(night)), new LinearLayout.LayoutParams(-2, dp(46)));
        col.addView(info, Ui.margins(Ui.lp(-1, dp(50)), 0, dp(10), 0, 0));
        return col;
    }

    private void askDelete() {
        keyboard(false);
        Confirm.show(this, theme, it ? "Eliminare «" + Walls.name(getContext(), id) + "»?" : "Delete «" + Walls.name(getContext(), id) + "»?",
                it ? "Se è lo sfondo in uso si torna a Tramonto. Le immagini sulla chiavetta restano." : "If it is in use, Tramonto comes back. The images on the USB stick stay.",
                it ? "Annulla" : "Cancel", it ? "Elimina" : "Delete", () -> {
                    Walls.delete(getContext(), id);
                    Walls.dropDraft(getContext());
                    close();
                    if (onDone != null) onDone.run();
                });
    }

    private void save() {
        Context c = getContext();
        keyboard(false);
        if (!Walls.save(c, id, nameEt.getText().toString())) return;
        new Prefs(c).setWallpaper(Walls.BASE + id);   // si usa subito
        close();
        if (onDone != null) onDone.run();
    }

    // ---- pagina 2: immagini sulla chiavetta

    private void showPicker(boolean night) {
        Context c = getContext();
        draftName = nameEt != null ? nameEt.getText().toString() : draftName;
        keyboard(false);
        card.removeAllViews();
        card.addView(label((night ? (it ? "Notte" : "Night") : (it ? "Giorno" : "Day")) + " · " + (it ? "scegli dalla chiavetta" : "choose from USB stick")));
        card.addView(Ui.oneLine(Ui.text(c, (it ? "Chiavetta USB" : "USB stick") + " › sfondi", 24, WHITE, Ui.MEDIUM)),
                Ui.margins(Ui.lp(-2, -2), 0, dp(6), 0, 0));
        card.addView(Ui.text(c, it ? "JPG o PNG. Le immagini 1920 × 720 sono già giuste; le altre si ritagliano nel passo dopo"
                : "JPG or PNG. 1920 × 720 images are ready; the others are cropped in the next step", 17, SOFT, Ui.REGULAR),
                Ui.margins(Ui.lp(-2, -2), 0, dp(4), 0, 0));
        ScrollView sc = new ScrollView(c);
        sc.setOverScrollMode(OVER_SCROLL_NEVER);
        LinearLayout grid = Ui.column(c);
        sc.addView(grid, new ScrollView.LayoutParams(-1, -2));
        card.addView(sc, Ui.margins(Ui.lpWeight(-1, 0, 1), 0, dp(16), 0, dp(12)));
        TextView wait = Ui.text(c, it ? "Cerco le immagini…" : "Looking for images…", 20, SOFT, Ui.REGULAR);
        grid.addView(wait);
        LinearLayout bar = Ui.row(c);
        bar.addView(new View(c), Ui.lpWeight(0, 1, 1));
        bar.addView(button(it ? "Cerca di nuovo" : "Search again", CHIP, v -> showPicker(night)), new LinearLayout.LayoutParams(-2, dp(60)));
        bar.addView(button(it ? "Indietro" : "Back", CHIP, v -> showEditor()), Ui.margins(new LinearLayout.LayoutParams(-2, dp(60)), dp(14), 0, 0, 0));
        card.addView(bar, Ui.lp(-1, -2));
        new Thread(() -> {
            List<File> fs = Walls.usbImages();
            main.post(() -> {
                if (closed || !grid.isAttachedToWindow()) return;
                grid.removeView(wait);
                if (fs.isEmpty()) {
                    grid.addView(Ui.text(c, it ? "Nessuna immagine. Metti le foto nella cartella «sfondi» della chiavetta e collegala all'auto."
                            : "No images. Put the pictures in the \u201csfondi\u201d folder of the USB stick and plug it into the car.", 20, SOFT, Ui.REGULAR));
                    return;
                }
                LinearLayout line = null;
                for (int i = 0; i < fs.size(); i++) {
                    if (i % 3 == 0) {
                        line = Ui.row(c);
                        line.setGravity(Gravity.TOP);
                        grid.addView(line, Ui.margins(Ui.lp(-1, -2), 0, i == 0 ? 0 : dp(18), 0, 0));
                    }
                    line.addView(tile(fs.get(i), night), Ui.margins(new LinearLayout.LayoutParams(dp(392), -2), i % 3 == 0 ? 0 : dp(22), 0, 0, 0));
                }
            });
        }, "mg4-sfondi-usb").start();
    }

    private View tile(File f, boolean night) {
        Context c = getContext();
        LinearLayout t = Ui.column(c);
        ImageView iv = new ImageView(c);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        iv.setBackground(Ui.round(0x14FFFFFF, dp(16)));
        iv.setClipToOutline(true);
        t.addView(iv, new LinearLayout.LayoutParams(-1, dp(147)));
        LinearLayout info = Ui.row(c);
        info.addView(Ui.oneLine(Ui.text(c, f.getName(), 18, WHITE, Ui.MEDIUM)), Ui.lpWeight(0, -2, 1));
        TextView sz = Ui.oneLine(Ui.text(c, "", 16, SOFT, Ui.REGULAR));
        info.addView(sz, Ui.margins(Ui.lp(-2, -2), dp(8), 0, 0, 0));
        t.addView(info, Ui.margins(Ui.lp(-1, -2), 0, dp(8), 0, 0));
        t.setClickable(true);
        t.setOnClickListener(v -> showCrop(f, night));
        new Thread(() -> {
            int[] s = Walls.size(f);
            int sample = 1;
            while (s[0] / (sample * 2) >= 400) sample *= 2;
            Bitmap b = s[0] > 0 ? Walls.thumb(f, sample) : null;
            boolean exact = s[0] == Walls.W && s[1] == Walls.H;
            main.post(() -> {
                if (closed) return;
                if (b != null) iv.setImageBitmap(b);
                sz.setText(s[0] <= 0 ? (it ? "non si legge" : "unreadable")
                        : s[0] + " × " + s[1] + " · " + (exact ? (it ? "giusta" : "ready") : (it ? "da ritagliare" : "to crop")));
                sz.setTextColor(s[0] <= 0 ? WRONG : exact ? GREEN : SOFT);
                if (s[0] <= 0) t.setEnabled(false);
            });
        }, "mg4-sfondi-miniatura").start();
        return t;
    }

    // ---- pagina 3: ritaglio

    private void showCrop(File f, boolean night) {
        Context c = getContext();
        card.removeAllViews();
        card.addView(label((night ? (it ? "Notte" : "Night") : (it ? "Giorno" : "Day")) + " · " + (it ? "ritaglia" : "crop") + " · " + f.getName()));
        card.addView(Ui.text(c, it ? "Sposta la foto col dito e ingrandiscila con due dita: si salva quello che sta nel riquadro, a 1920 × 720"
                : "Move the picture with a finger and zoom with two: what is inside the frame is saved, at 1920 × 720", 17, SOFT, Ui.REGULAR),
                Ui.margins(Ui.lp(-2, -2), 0, dp(6), 0, 0));
        crop = new CropView(c);
        card.addView(crop, Ui.margins(Ui.lpWeight(-1, 0, 1), 0, dp(14), 0, dp(14)));
        LinearLayout bar = Ui.row(c);
        bar.addView(button("‹  " + (it ? "Altre immagini" : "Other images"), CHIP, v -> showPicker(night)), new LinearLayout.LayoutParams(-2, dp(60)));
        bar.addView(button(it ? "Adatta" : "Fit", CHIP, v -> crop.fit()), Ui.margins(new LinearLayout.LayoutParams(-2, dp(60)), dp(14), 0, 0, 0));
        bar.addView(new View(c), Ui.lpWeight(0, 1, 1));
        TextView ok = button(it ? "Ritaglia e usa" : "Crop and use", BLUE, null);
        ok.setOnClickListener(v -> {
            Rect r = crop.region();
            if (r == null) return;
            ok.setEnabled(false);
            ok.setText(it ? "Ritaglio…" : "Cropping…");
            File out = Walls.file(getContext(), 0, night);
            new Thread(() -> {
                boolean done = Walls.crop(f, r, out);
                main.post(() -> {
                    if (closed) return;
                    if (done) showEditor();
                    else {
                        ok.setEnabled(true);
                        ok.setText(it ? "Non riuscito: riprova" : "Failed: try again");
                    }
                });
            }, "mg4-sfondi-ritaglio").start();
        });
        bar.addView(ok, new LinearLayout.LayoutParams(-2, dp(60)));
        card.addView(bar, Ui.lp(-1, -2));
        crop.load(f);
    }

    /**
     * La foto sotto un riquadro fisso 8:3 (1920×720): si sposta col dito e si ingrandisce con due dita, senza mai
     * lasciare vuoto il riquadro. Mostra una copia ridotta (lato lungo fino a 2048); il ritaglio vero si fa
     * sull'originale ({@link Walls#crop}).
     */
    private final class CropView extends View {
        private Bitmap bm;
        private int sample = 1, srcW, srcH;
        private float s, tx, ty;   // scala e posizione della foto nella vista
        private final RectF frame = new RectF();
        private final Paint pic = new Paint(Paint.FILTER_BITMAP_FLAG), shade = new Paint(), line = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path outside = new Path();
        private final ScaleGestureDetector pinch;
        private float lastX, lastY;

        CropView(Context c) {
            super(c);
            shade.setColor(0xB3000000);
            line.setColor(WHITE);
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeWidth(dp(2));
            pinch = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override public boolean onScale(ScaleGestureDetector d) {
                    zoomAt(s * d.getScaleFactor(), d.getFocusX(), d.getFocusY());
                    return true;
                }
            });
        }

        void load(File f) {
            new Thread(() -> {
                int[] sz = Walls.size(f);
                int smp = 1;
                while (Math.max(sz[0], sz[1]) / smp > 2048) smp *= 2;
                Bitmap b = sz[0] > 0 ? Walls.thumb(f, smp) : null;
                final int fs = smp;
                main.post(() -> {
                    if (closed || !isAttachedToWindow()) { if (b != null) b.recycle(); return; }
                    if (b == null) { Diag.error("sfondi.ritaglio", "non si apre: " + f.getName()); return; }
                    bm = b;
                    sample = fs;
                    srcW = sz[0];
                    srcH = sz[1];
                    fit();
                });
            }, "mg4-sfondi-apri").start();
        }

        void release() {
            if (bm != null) { bm.recycle(); bm = null; }
        }

        private float minScale() {
            return Math.max(frame.width() / bm.getWidth(), frame.height() / bm.getHeight());
        }

        /** foto intera nel riquadro (la più piccola che lo copre), al centro */
        void fit() {
            if (bm == null || frame.isEmpty()) return;
            s = minScale();
            tx = frame.centerX() - bm.getWidth() * s / 2f;
            ty = frame.centerY() - bm.getHeight() * s / 2f;
            invalidate();
        }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            float fw = w - dp(8), fh = fw * Walls.H / Walls.W;
            if (fh > h - dp(8)) { fh = h - dp(8); fw = fh * Walls.W / Walls.H; }
            frame.set((w - fw) / 2f, (h - fh) / 2f, (w + fw) / 2f, (h + fh) / 2f);
            outside.reset();
            outside.setFillType(Path.FillType.EVEN_ODD);
            outside.addRect(0, 0, w, h, Path.Direction.CW);
            outside.addRect(frame, Path.Direction.CW);
            fit();
        }

        private void zoomAt(float z, float fx, float fy) {
            if (bm == null) return;
            z = Math.max(minScale(), Math.min(minScale() * 6f, z));
            tx = fx - (fx - tx) * z / s;
            ty = fy - (fy - ty) * z / s;
            s = z;
            clamp();
            invalidate();
        }

        /** la foto copre sempre tutto il riquadro */
        private void clamp() {
            float w = bm.getWidth() * s, h = bm.getHeight() * s;
            tx = Math.min(frame.left, Math.max(frame.right - w, tx));
            ty = Math.min(frame.top, Math.max(frame.bottom - h, ty));
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (bm == null) return true;
            pinch.onTouchEvent(e);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    lastX = e.getX();
                    lastY = e.getY();
                    getParent().requestDisallowInterceptTouchEvent(true);
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (!pinch.isInProgress() && e.getPointerCount() == 1) {
                        tx += e.getX() - lastX;
                        ty += e.getY() - lastY;
                        clamp();
                        invalidate();
                    }
                    lastX = e.getX();
                    lastY = e.getY();
                    break;
                case MotionEvent.ACTION_POINTER_UP:
                    int keep = e.getActionIndex() == 0 ? 1 : 0;   // il dito che resta: niente salto
                    lastX = e.getX(keep);
                    lastY = e.getY(keep);
                    break;
                default:
                    break;
            }
            return true;
        }

        /** riquadro in pixel dell'immagine originale */
        Rect region() {
            if (bm == null) return null;
            float k = sample / s;
            int l = Math.round((frame.left - tx) * k), t = Math.round((frame.top - ty) * k);
            int w = Math.round(frame.width() * k), h = Math.round(w * (float) Walls.H / Walls.W);
            Rect r = new Rect(l, t, l + w, t + h);
            if (r.right > srcW) r.offset(srcW - r.right, 0);
            if (r.bottom > srcH) r.offset(0, srcH - r.bottom);
            if (r.left < 0) r.offset(-r.left, 0);
            if (r.top < 0) r.offset(0, -r.top);
            return r;
        }

        @Override protected void onDraw(Canvas cv) {
            if (bm == null) return;
            cv.save();
            cv.translate(tx, ty);
            cv.scale(s, s);
            cv.drawBitmap(bm, 0, 0, pic);
            cv.restore();
            cv.drawPath(outside, shade);
            cv.drawRect(frame, line);
        }
    }
}

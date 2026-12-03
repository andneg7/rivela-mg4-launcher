package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.mg4.launcher.L;
import com.mg4.launcher.R;
import com.mg4.launcher.svc.CarSound;
import com.mg4.launcher.svc.Diag;
import com.mg4.launcher.svc.KeySound;

/**
 * Pagina Impostazioni › Audio (chat D, 24/11/2026, grafica approvata dall'utente sul mock-up): tre schede che stanno
 * tutte in uno schermo, senza scorrere.
 * <ul>
 *   <li>Equalizzatore: preset, grafico a 5 bande, bassi/medi/alti in verticale, loudness;</li>
 *   <li>Arkamys® 3D: foto vera dell'MG4 dall'alto con la zona del suono, le scelte, subwoofer virtuale e silenzio dietro;</li>
 *   <li>Bilanciamento: punto da trascinare sull'abitacolo, posizione scritta, «Al centro», volume e velocità.</li>
 * </ul>
 * Vetro, testi e interruttori arrivano da {@link SettingsView} ({@link Kit}), così seguono giorno e notte come il resto.
 */
public final class AudioPage extends LinearLayout {

    /** Elementi grafici della pagina delle impostazioni. */
    public interface Kit {
        Drawable card();
        Drawable chip(boolean on);
        TextView text(String s, float size, boolean sub, Typeface tf);
        View toggle(boolean on, java.util.function.Consumer<Boolean> l);
        TextView button(String s, View.OnClickListener l);
        ImageView icon(int res, int sizeDp);
    }

    public static final int TAB_EQ = 0, TAB_3D = 1, TAB_FIELD = 2, TAB_VOL = 3;
    /** scheda aperta (resta quando la pagina si ridisegna con i valori nuovi) */
    public static int tab = TAB_EQ;

    /** l'auto usa 0..14 con 7 al centro: a schermo si mostra da -7 a +7 */
    private static final int RANGE = CarSound.CENTER;

    private final Kit k;
    private final CarSound.State st;
    private final boolean rhd, it = L.it();
    private final Runnable done;

    public static String[] tabNames() {
        return L.it() ? new String[]{"Equalizzatore", "Arkamys® 3D", "Bilanciamento", "Volumi"}
                : new String[]{"Equalizer", "Arkamys® 3D", "Balance", "Volumes"};
    }

    public AudioPage(Context c, Kit kit, CarSound.State state, boolean rhd, Runnable refresh) {
        super(c);
        k = kit;
        st = state;
        this.rhd = rhd;
        done = refresh;
        setOrientation(HORIZONTAL);
        switch (tab) {
            case TAB_3D: build3d(c); break;
            case TAB_FIELD: buildField(c); break;
            case TAB_VOL: buildVolumes(c); break;
            default: buildEq(c); break;
        }
    }

    private int dp(float v) { return Ui.dp(getContext(), v); }

    /**
     * Curve dei preset come le usa l'app impostazioni MG (systemsettings R67, SoundConst / SoundViewModel), valori
     * dell'auto 0..14 per 80 Hz, 500 Hz, 1 kHz, 5 kHz, 16 kHz. Spento e Auto sono piatte e non si regolano; Utente
     * sono le bande salvate nell'auto.
     */
    private static final int[][] PRESET = {
            {7, 7, 7, 7, 7},      // Spento
            {7, 7, 7, 7, 7},      // Auto (regolazione automatica)
            {9, 9, 7, 10, 11},    // Classica
            {11, 5, 11, 9, 7},    // Pop
            {3, 9, 9, 9, 3},      // Voce
            {7, 7, 11, 11, 7},    // Jazz
            {13, 7, 9, 7, 13},    // Rock
    };

    /** valore dell'auto (0..14) → valore a schermo (-7..+7); NONE resta NONE */
    private static int show(int raw) {
        return raw == CarSound.NONE ? CarSound.NONE : Math.max(-RANGE, Math.min(RANGE, raw - CarSound.CENTER));
    }

    /** valore a schermo → valore dell'auto */
    private static int raw(int shown) { return shown + CarSound.CENTER; }

    private LinearLayout card(boolean vertical) {
        LinearLayout l = vertical ? Ui.column(getContext()) : Ui.row(getContext());
        l.setBackground(k.card());
        l.setPadding(dp(22), dp(18), dp(22), dp(18));
        return l;
    }

    private TextView label(String s) {
        TextView tv = k.text(s.toUpperCase(L.locale()), 15, true, Ui.MEDIUM);
        tv.setLetterSpacing(1.4f / 15f);
        return tv;
    }

    /** riga di testo (titolo + spiegazione) con un comando a destra */
    private LinearLayout titled(String title, String sub, View right) {
        LinearLayout r = card(false);
        r.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout tx = Ui.column(getContext());
        tx.addView(k.text(title, 23, false, Ui.MEDIUM));
        if (!sub.isEmpty()) {
            TextView s = k.text(sub, 16, true, Ui.REGULAR);
            s.setLineSpacing(0, 1.12f);
            tx.addView(s, Ui.margins(new LayoutParams(-2, -2), 0, dp(4), 0, 0));
        }
        r.addView(tx, Ui.margins(Ui.lpWeight(0, -2, 1), 0, 0, dp(16), 0));
        if (right != null) r.addView(right);
        return r;
    }

    // ------------------------------------------------------------------ Equalizzatore

    private void buildEq(Context c) {
        // sinistra: preset e grafico
        LinearLayout left = card(true);
        LinearLayout head = Ui.row(c);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(label("Preset"), Ui.lpWeight(0, -2, 1));
        String[] eq = it ? new String[]{"Spento", "Auto", "Classica", "Pop", "Voce", "Jazz", "Rock", "Utente"}
                : new String[]{"Off", "Auto", "Classic", "Pop", "Vocal", "Jazz", "Rock", "User"};
        for (int i = 0; i < eq.length; i++) {
            final int idx = i;
            boolean on = i == st.eq;
            TextView b = on ? Ui.text(c, eq[i], 19, 0xFFFFFFFF, Ui.MEDIUM) : k.text(eq[i], 19, false, Ui.MEDIUM);
            b.setGravity(Gravity.CENTER);
            b.setSingleLine(true);
            b.setPadding(dp(15), 0, dp(15), 0);
            b.setBackground(k.chip(on));
            b.setClickable(true);
            b.setOnClickListener(v -> { if (!on) CarSound.setEq(idx, done); });
            head.addView(b, Ui.margins(new LayoutParams(-2, dp(54)), dp(6), 0, 0, 0));
        }
        left.addView(head);
        // come l'app MG: si vede la curva del preset scelto; toccando una banda si passa a «Utente» partendo da quella
        boolean user = st.eq == CarSound.EQ_USER;
        int[] curve = user ? st.bands : st.eq >= 0 && st.eq < PRESET.length ? PRESET[st.eq] : null;
        boolean flat = st.eq == CarSound.EQ_OFF || st.eq == CarSound.EQ_SMART;
        if (curve != null) {
            int[] shown = new int[curve.length];
            for (int i = 0; i < shown.length; i++) shown[i] = show(curve[i]);
            AudioGraphs.EqGraph g = new AudioGraphs.EqGraph(c, shown, RANGE, !flat, v -> {
                int[] w = new int[v.length];
                for (int i = 0; i < w.length; i++) w[i] = raw(v[i]);
                CarSound.setUserCurve(w, !user, done);
            });
            g.setEnabled(!flat);
            left.addView(g, Ui.lpWeight(-1, 0, 1));
            String hint;
            if (st.eq == CarSound.EQ_OFF) hint = it ? "Equalizzatore spento: suono piatto" : "Equalizer off: flat sound";
            else if (st.eq == CarSound.EQ_SMART) hint = it ? "Auto: l'auto regola le bande da sola" : "Auto: the car adjusts the bands by itself";
            else if (user) hint = it ? "Trascina i pallini su o giù per regolare ogni banda" : "Drag the dots up or down to adjust each band";
            else hint = it ? "Curva del preset: trascina un pallino per partire da qui con la tua curva («Utente»)"
                    : "Preset curve: drag a dot to start your own curve from here (\u201cUser\u201d)";
            boolean flatUser = true;
            if (user) for (int v : st.bands) flatUser &= v == CarSound.CENTER;
            left.addView(labelWithReset(hint, user && !flatUser, v -> CarSound.setUserCurve(
                    new int[]{CarSound.CENTER, CarSound.CENTER, CarSound.CENTER, CarSound.CENTER, CarSound.CENTER}, false, done), false));
        } else {
            TextView no = k.text(it ? "Bande non lette dall'auto" : "Bands not read from the car", 18, true, Ui.REGULAR);
            no.setGravity(Gravity.CENTER);
            left.addView(no, Ui.lpWeight(-1, 0, 1));
        }
        addView(left, Ui.lpWeight(0, -1, 1));

        // destra: toni e loudness
        LinearLayout right = Ui.column(c);
        LinearLayout tones = card(true);
        final int B0 = st.bass, M0 = st.mid, T0 = st.treble;
        boolean flatTones = B0 == CarSound.CENTER && M0 == CarSound.CENTER && T0 == CarSound.CENTER;
        tones.addView(labelWithReset(it ? "Toni" : "Tones", !flatTones && B0 != CarSound.NONE,
                v -> CarSound.setTones(CarSound.CENTER, CarSound.CENTER, CarSound.CENTER, done)));
        LinearLayout sl = Ui.row(c);
        final int B = st.bass, M = st.mid, T = st.treble;
        boolean ok = B != CarSound.NONE && M != CarSound.NONE && T != CarSound.NONE;
        sl.addView(new AudioGraphs.VSlider(c, it ? "Bassi" : "Bass", show(B), RANGE, ok, v -> CarSound.setTones(raw(v), M, T, done)), Ui.lpWeight(0, -1, 1));
        sl.addView(new AudioGraphs.VSlider(c, it ? "Medi" : "Mid", show(M), RANGE, ok, v -> CarSound.setTones(B, raw(v), T, done)), Ui.lpWeight(0, -1, 1));
        sl.addView(new AudioGraphs.VSlider(c, it ? "Alti" : "Treble", show(T), RANGE, ok, v -> CarSound.setTones(B, M, raw(v), done)), Ui.lpWeight(0, -1, 1));
        tones.addView(sl, Ui.lpWeight(-1, 0, 1));
        right.addView(tones, Ui.lpWeight(-1, 0, 1));
        if (st.loudness >= 0) {
            right.addView(titled("Loudness", it ? "Più pieno a volume basso" : "Fuller at low volume",
                    k.toggle(st.loudness == 1, on -> CarSound.setLoudness(on, done))),
                    Ui.margins(new LayoutParams(-1, -2), 0, dp(14), 0, 0));
        }
        addView(right, Ui.margins(new LayoutParams(dp(340), -1), dp(14), 0, 0, 0));
    }

    // ------------------------------------------------------------------ Arkamys 3D

    private void build3d(Context c) {
        FrameLayout photo = new FrameLayout(c);
        photo.setBackground(k.card());
        int mode = st.effect3d == CarSound.NONE ? 0 : st.effect3d;
        photo.addView(new AudioGraphs.CarPhoto(c, mode, rhd, 1f), new FrameLayout.LayoutParams(-1, -1));
        addView(photo, new LayoutParams(dp(430), -1));

        LinearLayout mid = Ui.column(c);
        mid.addView(label("Arkamys® 3D Sound"), Ui.margins(new LayoutParams(-2, -2), dp(4), 0, 0, dp(8)));
        int[] icons = {R.drawable.ic_audio_3d_off, R.drawable.ic_audio_3d_all, R.drawable.ic_audio_3d_driver};
        String[][] t = it ? new String[][]{
                {"Spento", "Suono così com'è registrato, senza elaborazione"},
                {"Tutti", "Suono ampio e avvolgente per tutto l'abitacolo"},
                {"Guidatore", "Voce e strumenti centrati davanti a te, come in un concerto"}}
                : new String[][]{
                {"Off", "Sound as recorded, with no processing"},
                {"All", "Wide, enveloping sound for the whole cabin"},
                {"Driver", "Voice and instruments centred in front of you, like at a concert"}};
        for (int i = 0; i < t.length; i++) {
            final int idx = i;
            mid.addView(option(icons[i], t[i][0], t[i][1], st.effect3d == i, v -> { if (st.effect3d != idx) CarSound.set3d(idx, done); }),
                    Ui.margins(new LayoutParams(-1, -2), 0, 0, 0, dp(10)));
        }
        // spiegazione come nell'app impostazioni MG (testo arkamys_3d_effect_desc), detta con parole nostre
        String note = it ? "SAIC ha creato con Arkamys® effetti audio su misura per l'abitacolo: l'elaborazione surround digitale si adatta all'interno dell'auto per dare il miglior effetto 3D. Arkamys® è un marchio registrato di ARKAMYS."
                : "SAIC worked with Arkamys® on audio effects made for the cabin: digital surround processing adapts to the inside of the car for the best 3D effect. Arkamys® is a registered trademark of ARKAMYS.";
        if (st.effect3d == 3 || st.effect3d == 4) {
            note = (it ? "Ora è attivo «" + (st.effect3d == 3 ? "Davanti" : "Dietro") + "», una scelta che l'MG4 non mostra. "
                    : "Now active: “" + (st.effect3d == 3 ? "Front" : "Rear") + "”, a choice the MG4 doesn't show. ") + note;
        }
        TextView n = k.text(note, 15, true, Ui.REGULAR);
        n.setLineSpacing(0, 1.15f);
        mid.addView(n, Ui.margins(new LayoutParams(-1, -2), dp(4), dp(2), 0, 0));
        addView(mid, Ui.margins(Ui.lpWeight(0, -1, 1), dp(14), 0, 0, 0));

        LinearLayout right = Ui.column(c);
        right.addView(titled(it ? "Subwoofer virtuale" : "Virtual subwoofer",
                it ? "Bassi profondi senza un subwoofer vero" : "Deep bass without a real subwoofer",
                st.subwoofer >= 0 ? k.toggle(st.subwoofer == 1, on -> CarSound.setSubwoofer(on, done)) : unread()), Ui.lpWeight(-1, 0, 1));
        right.addView(titled(it ? "Silenzio dietro" : "Rear seat silent mode",
                it ? "Spegne gli altoparlanti posteriori" : "Turns off the rear speakers",
                st.rearQuiet >= 0 ? k.toggle(st.rearQuiet == 1, on -> CarSound.setRearQuiet(on, done)) : unread()),
                Ui.margins(Ui.lpWeight(-1, 0, 1), 0, dp(14), 0, 0));
        addView(right, Ui.margins(new LayoutParams(dp(330), -1), dp(14), 0, 0, 0));
    }

    private View unread() {
        return k.text("–", 24, true, Ui.MEDIUM);
    }

    /** scelta grande: icona in un riquadro, titolo e frase, pallino a destra */
    private LinearLayout option(int icon, String title, String sub, boolean on, View.OnClickListener l) {
        Context c = getContext();
        LinearLayout r = Ui.row(c);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(18), dp(14), dp(20), dp(14));
        r.setBackground(k.chip(on));
        r.setClickable(true);
        r.setOnClickListener(l);
        FrameLayout box = new FrameLayout(c);
        box.setBackground(on ? Ui.round(0x33FFFFFF, dp(18)) : k.card());
        box.addView(k.icon(icon, 28), new FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER));
        r.addView(box, Ui.lp(dp(54), dp(54)));
        LinearLayout tx = Ui.column(c);
        tx.addView(on ? Ui.text(c, title, 23, 0xFFFFFFFF, Ui.MEDIUM) : k.text(title, 23, false, Ui.MEDIUM));
        TextView s = on ? Ui.text(c, sub, 16, 0xE6FFFFFF, Ui.REGULAR) : k.text(sub, 16, true, Ui.REGULAR);
        tx.addView(s, Ui.margins(new LayoutParams(-2, -2), 0, dp(3), 0, 0));
        r.addView(tx, Ui.margins(Ui.lpWeight(0, -2, 1), dp(18), 0, dp(12), 0));
        View dot = new View(c);
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        g.setStroke(dp(on ? 8 : 2.5f), on ? 0xFFFFFFFF : 0x99FFFFFF);
        dot.setBackground(g);
        r.addView(dot, Ui.lp(dp(26), dp(26)));
        return r;
    }

    // ------------------------------------------------------------------ Bilanciamento

    private void buildField(Context c) {
        LinearLayout left = card(true);
        left.setGravity(Gravity.CENTER_HORIZONTAL);
        left.addView(label(it ? "Bilanciamento" : "Balance"), new LayoutParams(-1, -2));
        left.addView(k.text(it ? "DAVANTI" : "FRONT", 17, true, Ui.MEDIUM), centred());
        boolean ok = st.balance != CarSound.NONE && st.fader != CarSound.NONE;
        // a schermo: destra positiva, davanti positivo; l'auto: balance 0 = sinistra, fader 0 = tutto davanti
        int bal = ok ? show(st.balance) : 0, fad = ok ? -show(st.fader) : 0;
        AudioGraphs.CarPhoto mid = new AudioGraphs.CarPhoto(c, 0, rhd, 1.75f)
                .sides(it ? "SINISTRA" : "LEFT", it ? "DESTRA" : "RIGHT");
        if (ok) mid.pad(bal, fad, RANGE, (b, f) -> CarSound.setField(raw(b), raw(-f), done));
        left.addView(mid, Ui.lpWeight(-1, 0, 1));
        left.addView(k.text(it ? "DIETRO" : "REAR", 17, true, Ui.MEDIUM), centred());
        left.addView(k.text(ok ? (it ? "Trascina il punto dove vuoi il suono" : "Drag the dot where you want the sound")
                : (it ? "Bilanciamento non letto dall'auto" : "Balance not read from the car"), 16, true, Ui.REGULAR),
                Ui.margins(centred(), 0, dp(2), 0, 0));
        addView(left, new LayoutParams(dp(560), -1));

        LinearLayout right = Ui.column(c);
        LinearLayout pos = card(true);
        pos.setGravity(Gravity.CENTER_VERTICAL);
        pos.addView(label(it ? "Posizione" : "Position"));
        LinearLayout vals = Ui.row(c);
        vals.setGravity(Gravity.CENTER_VERTICAL);
        vals.addView(value(it ? "Sinistra / destra" : "Left / right", ok ? side(bal, it ? "a sinistra" : "left", it ? "a destra" : "right") : "–"));
        vals.addView(value(it ? "Davanti / dietro" : "Front / rear", ok ? side(-fad, it ? "davanti" : "front", it ? "dietro" : "rear") : "–"),
                Ui.margins(new LayoutParams(-2, -2), dp(56), 0, 0, 0));
        vals.addView(new View(c), Ui.lpWeight(0, 1, 1));
        TextView centre = k.button(it ? "Al centro" : "Centre", v -> CarSound.setField(CarSound.CENTER, CarSound.CENTER, done));
        centre.setEnabled(ok && (bal != 0 || fad != 0));
        centre.setAlpha(centre.isEnabled() ? 1f : 0.45f);
        vals.addView(centre);
        pos.addView(vals, Ui.margins(new LayoutParams(-1, -2), 0, dp(8), 0, 0));
        right.addView(pos, Ui.lpWeight(-1, 0, 1));

        LinearLayout svc = card(true);
        svc.setGravity(Gravity.CENTER_VERTICAL);
        svc.addView(label(it ? "Volume e velocità" : "Speed volume"));
        svc.addView(k.text(it ? "Il volume sale da solo quando vai più veloce, per coprire il rumore della strada"
                : "Volume rises by itself as you go faster, to cover road noise", 16, true, Ui.REGULAR),
                Ui.margins(new LayoutParams(-2, -2), 0, dp(4), 0, dp(14)));
        LinearLayout lv = Ui.row(c);
        String[] names = it ? new String[]{"Spento", "Basso", "Medio", "Alto"} : new String[]{"Off", "Low", "Medium", "High"};
        for (int i = 0; i < names.length; i++) {
            final int idx = i;
            boolean on = i == st.speedVol;
            LinearLayout b = Ui.column(c);
            b.setGravity(Gravity.CENTER_HORIZONTAL);
            b.setPadding(0, dp(14), 0, dp(12));
            b.setBackground(k.chip(on));
            b.setClickable(true);
            b.setOnClickListener(v -> { if (!on) CarSound.setSpeedVol(idx, done); });
            b.addView(new AudioGraphs.Bars(c, i), Ui.lp(dp(40), dp(26)));
            b.addView(on ? Ui.text(c, names[i], 19, 0xFFFFFFFF, Ui.MEDIUM) : k.text(names[i], 19, false, Ui.MEDIUM),
                    Ui.margins(new LayoutParams(-2, -2), 0, dp(6), 0, 0));
            lv.addView(b, Ui.margins(Ui.lpWeight(0, -2, 1), i == 0 ? 0 : dp(8), 0, 0, 0));
        }
        svc.addView(lv, new LayoutParams(-1, -2));
        right.addView(svc, Ui.margins(Ui.lpWeight(-1, 0, 1), 0, dp(14), 0, 0));
        addView(right, Ui.margins(Ui.lpWeight(0, -1, 1), dp(14), 0, 0, 0));
    }

    private LinearLayout labelWithReset(String text, boolean enabled, View.OnClickListener reset) {
        return labelWithReset(text, enabled, reset, true);
    }

    /** etichetta (o frase) con «Azzera» a destra; il tasto c'è solo se c'è qualcosa da azzerare */
    private LinearLayout labelWithReset(String text, boolean enabled, View.OnClickListener reset, boolean isLabel) {
        LinearLayout r = Ui.row(getContext());
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.addView(isLabel ? label(text) : k.text(text, 16, true, Ui.REGULAR), Ui.lpWeight(0, -2, 1));
        if (enabled) {
            TextView b = k.button(it ? "Azzera" : "Reset", reset);
            b.setTextSize(18);
            r.addView(b, Ui.lp(-2, dp(48)));
        } else {
            r.setMinimumHeight(dp(48));
        }
        return r;
    }

    private static LayoutParams centred() {
        LayoutParams lp = new LayoutParams(-2, -2);
        lp.gravity = Gravity.CENTER_HORIZONTAL;
        return lp;
    }

    // ------------------------------------------------------------------ Volumi e suoni (voci dell'app MG)

    private void buildVolumes(Context c) {
        LinearLayout left = card(true);
        left.addView(label(it ? "Volumi" : "Volumes"));
        volumeRow(left, it ? "Multimedia" : "Media", it ? "Musica, radio e video" : "Music, radio and video",
                st.volMedia, 0, CarSound.MEDIA_MAX, v -> CarSound.setVolume(CarSound.VOL_MEDIA, v, done));
        volumeRow(left, it ? "Telefono" : "Phone", it ? "Voce delle chiamate" : "Call audio",
                st.volPhone, 0, CarSound.MEDIA_MAX, v -> CarSound.setVolume(CarSound.VOL_PHONE, v, done));
        volumeRow(left, it ? "Voce" : "Voice", it ? "Navigatore e assistente vocale" : "Navigation and voice assistant",
                st.volVoice, 0, CarSound.VOICE_MAX, v -> CarSound.setVolume(CarSound.VOL_VOICE, v, done));
        volumeRow(left, it ? "Segnali dell'auto" : "Vehicle alerts", it ? "Avvisi acustici del veicolo" : "Vehicle warning sounds",
                st.volInfo, CarSound.INFO_MIN, CarSound.VOICE_MAX, v -> CarSound.setInfoVolume(v, done));
        addView(left, Ui.lpWeight(0, -1, 1));

        LinearLayout right = Ui.column(c);
        // chat D 26/11: nella stessa pillola anche il suono dei tasti del launcher (riquadro a comparsa)
        right.addView(keySoundCard(c), Ui.lpWeight(-1, 0, 1));
        right.addView(titled(it ? "Abbassa con la voce" : "Lower during voice", it ? "La musica si abbassa quando parla il navigatore"
                        : "Music gets quieter while navigation speaks",
                st.duck >= 0 ? k.toggle(st.duck == 1, on -> CarSound.setDuck(on, done)) : unread()),
                Ui.margins(Ui.lpWeight(-1, 0, 1), 0, dp(14), 0, 0));
        right.addView(titled(it ? "Suoneria in auto" : "Ringtone in the car", it ? "Squillo dalle casse per le chiamate in arrivo"
                        : "Rings through the speakers for incoming calls",
                st.ring >= 0 ? k.toggle(st.ring == 1, on -> CarSound.setRing(on, done)) : unread()),
                Ui.margins(Ui.lpWeight(-1, 0, 1), 0, dp(14), 0, 0));
        addView(right, Ui.margins(new LayoutParams(dp(440), -1), dp(14), 0, 0, 0));
    }

    /** riga del volume: nome e spiegazione a sinistra (260 dp), cursore col valore a destra */
    private void volumeRow(LinearLayout parent, String title, String sub, int value, int min, int max, AudioGraphs.OnValue l) {
        Context c = getContext();
        LinearLayout r = Ui.row(c);
        r.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout tx = Ui.column(c);
        tx.addView(k.text(title, 23, false, Ui.MEDIUM));
        tx.addView(k.text(sub, 16, true, Ui.REGULAR), Ui.margins(new LayoutParams(-2, -2), 0, dp(3), 0, 0));
        r.addView(tx, new LayoutParams(dp(260), -2));
        r.addView(new AudioGraphs.HSlider(c, value, min, max, value != CarSound.NONE, l), Ui.lpWeight(0, dp(62), 1));
        parent.addView(r, Ui.lpWeight(-1, 0, 1));
    }

    private LinearLayout value(String title, String v) {
        LinearLayout col = Ui.column(getContext());
        col.addView(k.text(title, 16, true, Ui.REGULAR));
        col.addView(k.text(v, 32, false, Ui.MEDIUM), Ui.margins(new LayoutParams(-2, -2), 0, dp(6), 0, 0));
        return col;
    }

    /** «2 a sinistra», «al centro», «3 a destra» (negativo = primo lato) */
    // ------------------------------------------------------------------ Suoni dei tasti (chat D, 26/11/2026)

    /**
     * riquadro a comparsa con la scelta del suono, disegnato sopra la finestra del launcher (non una PopupWindow:
     * una finestra a parte faceva uscire la barra di sistema MG a sinistra, l'utente 26/11); si chiude quando la
     * pagina si chiude o si ridisegna
     */
    private FrameLayout keyPopup;
    private TextView keyChip;

    /**
     * Pillola «Suoni dei tasti» di Volumi: interruttore del clic di fabbrica dell'auto (come prima) e, sotto la frase,
     * un piccolo tasto con il suono del launcher ({@link KeySound}) che apre un riquadro a comparsa con la scelta.
     */
    private LinearLayout keySoundCard(Context c) {
        LinearLayout r = card(false);
        r.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout tx = Ui.column(c);
        tx.addView(k.text(it ? "Suoni dei tasti" : "Key sounds", 23, false, Ui.MEDIUM));
        TextView sub = k.text(it ? "Un clic quando tocchi lo schermo" : "A click when you touch the screen", 16, true, Ui.REGULAR);
        sub.setSingleLine(true);
        tx.addView(sub, Ui.margins(new LayoutParams(-2, -2), 0, dp(4), 0, 0));
        keyChip = k.text("", 17, false, Ui.MEDIUM);
        keyChip.setGravity(Gravity.CENTER_VERTICAL);
        keyChip.setSingleLine(true);
        keyChip.setPadding(dp(14), 0, dp(14), 0);
        keyChip.setBackground(k.chip(false));
        keyChip.setClickable(true);
        keyChip.setOnClickListener(v -> showKeyPopup(v));
        updateKeyChip();
        tx.addView(keyChip, Ui.margins(new LayoutParams(-2, dp(44)), 0, dp(8), 0, 0));
        r.addView(tx, Ui.margins(Ui.lpWeight(0, -2, 1), 0, 0, dp(16), 0));
        if (st.beep >= 0) KeySound.setEnabled(c, st.beep == 1);   // stato letto dall'auto
        boolean on = KeySound.enabled(c);
        keyChip.setEnabled(on);   // interruttore spento: niente suono, nemmeno quello del launcher
        keyChip.setAlpha(on ? 1f : 0.4f);
        r.addView(st.beep >= 0 ? k.toggle(st.beep == 1, v -> {
            KeySound.setEnabled(c, v);
            CarSound.setBeep(v, done);
        }) : unread());
        return r;
    }

    private void updateKeyChip() {
        if (keyChip == null) return;
        String name = KeySound.names(it)[KeySound.choice(getContext())];
        keyChip.setText("Launcher: " + name + "  \u25BE");
    }

    /** riquadro a comparsa a sinistra della pillola, allineato in alto: 4 scelte, volume e una riga di aiuto */
    private void showKeyPopup(View anchor) {
        if (keyPopup != null) {
            closeKeyPopup();
            return;
        }
        Context c = getContext();
        View rootView = getRootView().findViewById(android.R.id.content);
        if (!(rootView instanceof FrameLayout)) {
            Diag.put("tasti.errore", "riquadro: contenitore della finestra non trovato");
            return;
        }
        FrameLayout host = (FrameLayout) rootView;
        LinearLayout box = Ui.column(c);
        box.setPadding(dp(16), dp(14), dp(16), dp(14));
        box.setBackground(Ui.round(0xF21A2230, dp(24)));
        box.setElevation(dp(12));
        box.setClickable(true);   // i tocchi sul riquadro non lo chiudono
        box.setTag(KeySound.TAG_SELF);
        int w = dp(POPUP_W);
        fillKeyPopup(box);
        // velo trasparente su tutto lo schermo: un tocco fuori dal riquadro lo chiude
        keyPopup = new FrameLayout(c);
        keyPopup.setClickable(true);
        keyPopup.setSoundEffectsEnabled(false);
        keyPopup.setTag(KeySound.TAG_SELF);
        keyPopup.setOnClickListener(v -> closeKeyPopup());
        int[] card = new int[2], origin = new int[2];
        ((View) anchor.getParent().getParent()).getLocationInWindow(card);   // la pillola
        host.getLocationInWindow(origin);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w, -2, Gravity.TOP | Gravity.START);
        lp.leftMargin = card[0] - origin[0] - w - dp(14);
        lp.topMargin = card[1] - origin[1];
        keyPopup.addView(box, lp);
        host.addView(keyPopup, new FrameLayout.LayoutParams(-1, -1));
        Diag.put("tasti.menu", "aperto");
    }

    private void closeKeyPopup() {
        if (keyPopup == null) return;
        if (keyPopup.getParent() instanceof ViewGroup) ((ViewGroup) keyPopup.getParent()).removeView(keyPopup);
        keyPopup = null;
    }

    private static final int POPUP_W = 460;

    private void fillKeyPopup(LinearLayout box) {
        Context c = getContext();
        box.removeAllViews();
        int sel = KeySound.choice(c), lvl = KeySound.level(c);
        String[] names = KeySound.names(it), subs = KeySound.descriptions(it);
        for (int i = 0; i < names.length; i++) {
            final int v = i;
            boolean on = v == sel;
            LinearLayout row = Ui.row(c);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(14), 0, dp(14), 0);
            row.setBackground(on ? Ui.round(0xFF2F6FEB, dp(16)) : null);
            row.setTag(KeySound.TAG_SELF);   // la riga fa sentire il suo suono, non quello scelto prima
            row.setClickable(true);
            row.setSoundEffectsEnabled(false);   // il riquadro è una finestra a parte: niente clic di sistema in più
            row.setOnClickListener(x -> {
                if (v != KeySound.choice(c)) KeySound.setChoice(c, v);
                KeySound.play(c, v);   // ascolto di prova
                updateKeyChip();
                fillKeyPopup(box);
            });
            View dot = new View(c);
            android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
            g.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            g.setStroke(dp(on ? 7 : 2.5f), on ? 0xFFFFFFFF : 0x99FFFFFF);
            dot.setBackground(g);
            row.addView(dot, Ui.lp(dp(22), dp(22)));
            LinearLayout tx = Ui.column(c);
            TextView t = Ui.text(c, names[i], 20, 0xFFFFFFFF, Ui.MEDIUM);
            t.setSingleLine(true);
            tx.addView(t);
            TextView d = Ui.text(c, subs[i], 15, on ? 0xE6FFFFFF : 0xFFAAB3C2, Ui.REGULAR);
            d.setSingleLine(true);
            tx.addView(d);
            row.addView(tx, Ui.margins(Ui.lpWeight(0, -2, 1), dp(14), 0, 0, 0));
            box.addView(row, Ui.margins(new LayoutParams(-1, dp(64)), 0, i == 0 ? 0 : dp(4), 0, 0));
        }
        // volume dei suoni nostri (non vale per «Nessun suono» e «Originale»)
        boolean ours = sel >= 2;
        LinearLayout vol = Ui.row(c);
        vol.setGravity(Gravity.CENTER_VERTICAL);
        vol.addView(Ui.text(c, "Volume", 17, 0xFFAAB3C2, Ui.MEDIUM), Ui.lpWeight(0, -2, 1));
        String[] lv = it ? new String[]{"Basso", "Medio", "Alto"} : new String[]{"Low", "Medium", "High"};
        for (int i = 0; i < lv.length; i++) {
            final int idx = i;
            boolean on = i == lvl;
            TextView b = Ui.text(c, lv[i], 17, 0xFFFFFFFF, Ui.MEDIUM);
            b.setGravity(Gravity.CENTER);
            b.setSingleLine(true);
            b.setPadding(dp(14), 0, dp(14), 0);
            b.setBackground(Ui.round(on ? 0xFF2F6FEB : 0x26FFFFFF, dp(14)));
            b.setTag(KeySound.TAG_SELF);   // suona da solo: si sente il volume nuovo
            b.setClickable(true);
            b.setSoundEffectsEnabled(false);
            b.setEnabled(ours);
            b.setAlpha(ours ? 1f : 0.4f);
            b.setOnClickListener(x -> {
                KeySound.setLevel(c, idx);
                KeySound.play(c, KeySound.choice(c));
                fillKeyPopup(box);
            });
            vol.addView(b, Ui.margins(new LayoutParams(-2, dp(44)), dp(6), 0, 0, 0));
        }
        box.addView(vol, Ui.margins(new LayoutParams(-1, -2), dp(14), dp(12), 0, 0));
        TextView hint = Ui.text(c, it ? "Vale solo nel launcher, non nelle schermate MG."
                : "Launcher only, not on the MG screens.", 15, 0xFFAAB3C2, Ui.REGULAR);
        box.addView(hint, Ui.margins(new LayoutParams(-1, -2), dp(14), dp(10), 0, 0));
    }

    @Override
    protected void onDetachedFromWindow() {
        // pulizia: il riquadro non resta sopra un'altra pagina; si toglie dopo, non mentre Android stacca le viste
        if (keyPopup != null && keyPopup.getParent() instanceof ViewGroup) {
            ViewGroup parent = (ViewGroup) keyPopup.getParent();
            View gone = keyPopup;
            gone.setVisibility(GONE);
            parent.post(() -> parent.removeView(gone));
        }
        keyPopup = null;
        super.onDetachedFromWindow();
    }

    private String side(int v, String neg, String pos) {
        if (v == 0) return it ? "al centro" : "centre";
        return Math.abs(v) + " " + (v < 0 ? neg : pos);
    }
}

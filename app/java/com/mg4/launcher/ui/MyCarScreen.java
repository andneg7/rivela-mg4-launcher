package com.mg4.launcher.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.mg4.launcher.svc.CarTurnPack;
import com.mg4.launcher.svc.EnergyMonitor;
import com.mg4.launcher.svc.Tagliando;
import com.mg4.launcher.svc.TyreLog;
import com.mg4.launcher.svc.VehicleClient;

import java.io.File;
import java.util.Locale;

/**
 * 1.0.1.147: scheda «La tua MG4». Al centro l'auto (dal 18/11/2026 le 8 viste della home, CarViewsView: tocco = vista
 * dopo; prima l'auto che si girava col dito, CarTurnView); a sinistra batteria, autonomia,
 * km totali e temperatura esterna; a destra (dal 19/11/2026) le 4 gomme insieme attorno alla sagoma dell'auto vista
 * dall'alto (TyresTopView); il clima impostato è stato tolto il 20/11/2026 (non serve, utente). I cartellini sulle ruote (ChipLayer) servivano con l'auto
 * girevole e restano spenti. Solo dati che l'auto dà davvero: niente porte né temperatura interna (non arrivano allo schermo).
 * Caratteri: Rajdhani (SIL OFL 1.1, assets/fonts). Senza il pacchetto delle immagini (CarTurnPack) l'auto è
 * l'immagine fissa di sempre e il pacchetto si scarica in sottofondo.
 */
public final class MyCarScreen extends FrameLayout {
    private static final int SOFT = 0xFFB9CDEB, ACCENT = 0xFF6EDCFF, WHITE = 0xFFFFFFFF;
    private static Typeface medium, semi;

    private final Prefs prefs;
    private final FrameLayout carBox;
    /** 19/12/2026: la scheda è a schermo intero; i contenuti di prima stanno qui, nella stessa area di prima (1872 × 535, sotto la riga di stato) */
    private final FrameLayout body;
    // 19/12 (l'utente): ingresso dei testi dai lati (colonna sinistra da sinistra, destra da destra, striscia dati in dissolvenza)
    private View vLeft, vRight, vStrip, vMk;
    private final java.util.ArrayList<View> extraLeft = new java.util.ArrayList<>();
    private final TextView[] specVal = new TextView[6];
    private CarTurnView turn;          // non più usata dal 18/11/2026 (resta per la colonna di destra: null = tutte le gomme)
    private CarViewsView views;
    private Runnable carLongPress;   // 20/12/2026: pressione lunga sull'auto = selezioni dell'auto (la imposta la home)
    private Car3DView still;
    private final TextView[] left = new TextView[3];
    /** 22/11/2026 (utente, proposta A): salute della batteria (SOH dal dongle OBD) accanto alla carica (SOC). */
    private TextView sohTv;
    private final TyresTopView tyres;
    private final TextView hint, status;
    private final ChipLayer chips;
    private VehicleClient.State last;
    // 20/11/2026 (chat A): riquadro «TAGLIANDO» sotto le gomme, tocco = pannello TagliandoView
    private final Tagliando tagliando;
    private final TextView serviceTv, serviceDue;
    private TagliandoView servicePanel;
    private ManualView manualPanel;
    // 26/11/2026 (chat B): registro del cambio gomme, tocco sulle gomme = pannello TyreLogView
    private final TyreLog tyreLog;
    private TyreLogView tyrePanel;
    private String packKey;

    static Typeface medium(Context c) {
        if (medium == null) {
            try { medium = Typeface.createFromAsset(c.getAssets(), "fonts/Rajdhani-Medium.ttf"); } catch (Exception e) { medium = Ui.MEDIUM; }
        }
        return medium;
    }

    static Typeface semi(Context c) {
        if (semi == null) {
            try { semi = Typeface.createFromAsset(c.getAssets(), "fonts/Rajdhani-SemiBold.ttf"); } catch (Exception e) { semi = Ui.MEDIUM; }
        }
        return semi;
    }

    private static String tr(String it, String en) {
        return com.mg4.launcher.L.it() ? it : en;
    }

    /** Pressione lunga sull'auto (solo con le 72 viste); vale anche dopo un cambio di colore. */
    public void setCarLongPress(Runnable r) {
        carLongPress = r;
        if (views != null) views.setStudioLongPress(r);
    }

    public MyCarScreen(Context c, Prefs prefs) {
        super(c);
        this.prefs = prefs;
        // 19/12/2026 (l'utente): schermo intero, sfondo studio; l'auto occupa tutto lo schermo e si disegna a modo suo
        // (CarViewsView.setStudio); i contenuti di prima stanno in «body», alla stessa posizione di prima
        setBackground(new StudioBg());
        carBox = new FrameLayout(c);
        addView(carBox, new LayoutParams(-1, -1));
        body = new FrameLayout(c);
        body.setClipChildren(false);     // i testi entrano da fuori del riquadro
        setClipChildren(false);
        LayoutParams bl = new LayoutParams(-1, -1);
        bl.setMargins(dp(24), dp(66), dp(24), dp(119));
        addView(body, bl);

        chips = new ChipLayer(c);
        body.addView(chips, new LayoutParams(-1, -1));

        String[] lk = {tr("BATTERIA", "BATTERY"), tr("AUTONOMIA", "RANGE"), tr("TOTALE", "ODOMETER")};   // 11/12/2026 (l'utente): tolta la temperatura esterna
        LinearLayout leftCol = column(c, lk, left, false);
        body.addView(leftCol, colParams(Gravity.START));
        vLeft = leftCol;
        // 19/11/2026: colonna di destra = le 4 gomme attorno alla sagoma dall'alto (20/11: tolto il clima, richiesta dell'utente)
        LinearLayout rc = new LinearLayout(c);
        rc.setOrientation(LinearLayout.VERTICAL);
        rc.setGravity(Gravity.END);
        tyres = new TyresTopView(c);
        rc.addView(tyres, new LinearLayout.LayoutParams(dp(420), dp(370)));   // 300 + 70 per il pulsante «GOMME ›» sopra il muso
        tyreLog = new TyreLog(c);
        tyres.setOnClickListener(v -> openTyreLog());
        showTyreLog();
        tagliando = new Tagliando(c);
        LinearLayout sc = new LinearLayout(c);
        sc.setOrientation(LinearLayout.VERTICAL);
        sc.setGravity(Gravity.START);
        sc.setPadding(0, 0, dp(4), 0);   // senza spazio sopra e sotto: sta nei ~96 px di ESTERNA
        TextView sk = Ui.text(c, tr("TAGLIANDO  ›", "SERVICE  ›"), 15, SOFT, semi(c));
        sk.setLetterSpacing(0.2f);
        sc.addView(sk, new LinearLayout.LayoutParams(-2, -2));
        serviceTv = Ui.text(c, "", 34, WHITE, medium(c));
        sc.addView(serviceTv, new LinearLayout.LayoutParams(-2, -2));
        serviceDue = Ui.text(c, "", 16, SOFT, medium(c));
        sc.addView(serviceDue, new LinearLayout.LayoutParams(-2, -2));
        sc.setOnClickListener(v -> openService());
        // 11/12/2026 (l'utente): il tagliando passa nella colonna di sinistra, dove c'era la temperatura esterna
        LinearLayout.LayoutParams scl = new LinearLayout.LayoutParams(-2, -2);
        scl.topMargin = dp(6);
        leftCol.addView(sc, scl);
        showService();
        LayoutParams rl = new LayoutParams(-2, -1, Gravity.END | Gravity.TOP);
        rl.setMargins(0, dp(10), dp(20), dp(40));   // 80 → 10: la vista cresce di 70 in alto, il fondo resta dov'era
        body.addView(rc, rl);
        vRight = rc;

        // 23/11/2026 (chat B, richiesta dell'utente): manuale di uso e manutenzione, tocco = pannello ManualView. In basso a
        // sinistra, sotto i valori (a destra gomme e tagliando occupano già tutta l'altezza)
        // 24/11/2026 (chat N, richiesta dell'utente «enfatizza di più la scritta manuale»): pulsante di vetro con il libro,
        // scritta più grande e chiara al posto della sola etichetta piccola
        LinearLayout mk = Ui.row(c);
        mk.setGravity(Gravity.CENTER_VERTICAL);
        mk.setPadding(dp(20), 0, dp(24), 0);
        mk.setBackground(Ui.round(0x336EDCFF, dp(28)));
        mk.addView(Ui.icon(c, com.mg4.launcher.R.drawable.ic_book, 0xFF6EDCFF, 28), new LinearLayout.LayoutParams(dp(28), dp(28)));
        TextView mkt = Ui.oneLine(Ui.text(c, tr("MANUALE  ›", "MANUAL  ›"), 19, WHITE, semi(c)));
        mkt.setLetterSpacing(0.16f);
        mk.addView(mkt, Ui.margins(Ui.lp(-2, -2), dp(12), 0, 0, 0));
        mk.setClickable(true);
        mk.setOnClickListener(v -> openManual());
        LayoutParams mkl = new LayoutParams(-2, dp(56), Gravity.BOTTOM | Gravity.START);
        // 19/12 (l'utente): il tasto Manuale toccava il testo del Tagliando; ora sta in basso accanto alla X (x 130, y 631–687),
        // fuori da «body», così sotto la fascia dei contenuti
        mkl.leftMargin = dp(164);
        mkl.bottomMargin = dp(33);
        addView(mk, mkl);
        vMk = mk;

        // 11/12/2026 (l'utente): badge «MG4» (sfondo trasparente) in basso a destra (280×62, +100%), nell'angolo ora libero
        android.widget.ImageView badge = new android.widget.ImageView(c);
        badge.setImageResource(com.mg4.launcher.R.drawable.mg4_badge);
        badge.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        LayoutParams bgl = new LayoutParams(dp(280), dp(62), Gravity.BOTTOM | Gravity.END);
        bgl.setMargins(0, 0, dp(32), dp(16));
        body.addView(badge, bgl);

        hint = Ui.text(c, tr("‹   TRASCINA PER GIRARE L'AUTO   ›", "‹   DRAG TO TURN THE CAR   ›"), 15, 0x99FFFFFF, semi(c));
        hint.setLetterSpacing(0.14f);
        LayoutParams hl = new LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        hl.bottomMargin = dp(26);
        body.addView(hint, hl);

        status = Ui.text(c, "", 14, 0x99FFFFFF, semi(c));
        status.setLetterSpacing(0.08f);
        LayoutParams sl = new LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        sl.bottomMargin = dp(26);
        body.addView(status, sl);

        buildSpecs(c);
        applyCarLook();
    }

    // ---- striscia dei dati tecnici in basso (19/12/2026, l'utente: «un po' come su GT7»)

    /**
     * Sei voci con l'etichetta piccola sopra e il valore in grande: colore, potenza, coppia, trazione, peso, batteria.
     * Larghezze delle voci (compresi 20 px di spazio): 340 / 250 / 160 / 180 / 160 / 140; a 1920×720 la striscia sta
     * tra x 300 e x 1510 e y 616–690. Caso peggiore (inglese, «XPOWER Hunter Green» a 24 sp): resta spazio.
     */
    private void buildSpecs(Context c) {
        String[] lab = {tr("COLORE", "COLOUR"), tr("POTENZA", "POWER"), tr("COPPIA", "TORQUE"), tr("TRAZIONE", "DRIVE"),
                tr("PESO", "WEIGHT"), tr("BATTERIA", "BATTERY")};
        int[] w = {340, 250, 160, 180, 160, 140};
        int total = 0;
        for (int x : w) total += x;
        LinearLayout strip = new LinearLayout(c);
        strip.setOrientation(LinearLayout.VERTICAL);
        View line = new View(c);
        line.setBackgroundColor(0x6678808C);
        strip.addView(line, new LinearLayout.LayoutParams(dp(total - 20), 1));
        LinearLayout row = Ui.row(c);
        for (int i = 0; i < lab.length; i++) {
            LinearLayout col = new LinearLayout(c);
            col.setOrientation(LinearLayout.VERTICAL);
            TextView k = Ui.oneLine(Ui.text(c, lab[i], 15, SOFT, semi(c)));
            k.setLetterSpacing(0.15f);
            col.addView(k, new LinearLayout.LayoutParams(-2, -2));
            specVal[i] = Ui.oneLine(Ui.text(c, "", 24, WHITE, semi(c)));
            col.addView(specVal[i], new LinearLayout.LayoutParams(-2, -2));
            row.addView(col, new LinearLayout.LayoutParams(dp(w[i]), -2));
        }
        strip.addView(row, Ui.margins(new LinearLayout.LayoutParams(-2, -2), 0, dp(10), 0, 0));
        LayoutParams sl = new LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START);
        sl.setMargins(dp(424), 0, 0, dp(30));
        addView(strip, sl);
        vStrip = strip;
    }

    /**
     * Dati dell'auto scelta: Luxury 64 kWh (150 kW, 250 Nm, posteriore, 1.672 kg) oppure XPOWER (320 kW, 600 Nm,
     * integrale, 1.810 kg); batteria 64 kWh per tutte. Dati dichiarati dal costruttore: il peso cambia secondo il
     * mercato, da controllare sul libretto. L'XPOWER è l'allestimento con i cerchi X-Power (o l'Hunter Green).
     */
    private void showSpecs() {
        if (specVal[0] == null) return;
        int ci = prefs.carColorIndex();
        boolean xp = com.mg4.launcher.svc.CarRims.styleFor(getContext(), ci) == com.mg4.launcher.svc.CarRims.XPOWER;
        specVal[0].setText(Prefs.CAR_COLORS[ci]);
        specVal[1].setText(xp ? tr("320 kW · 435 CV", "320 kW · 435 hp") : tr("150 kW · 204 CV", "150 kW · 204 hp"));
        specVal[2].setText(xp ? "600 Nm" : "250 Nm");
        specVal[3].setText(xp ? tr("Integrale", "All-wheel") : tr("Posteriore", "Rear-wheel"));
        specVal[4].setText(xp ? tr("1.810 kg", "1,810 kg") : tr("1.672 kg", "1,672 kg"));
        specVal[5].setText("64 kWh");
    }

    private int dp(float v) { return Ui.dp(getContext(), v); }

    private LayoutParams colParams(int g) {
        LayoutParams l = new LayoutParams(dp(300), -1, g | Gravity.TOP);
        l.setMargins(dp(40), dp(96), dp(40), dp(40));
        return l;
    }

    private LinearLayout column(Context c, String[] keys, TextView[] vals, boolean end) {
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(end ? Gravity.END : Gravity.START);
        for (int i = 0; i < keys.length; i++) {
            TextView k = Ui.text(c, keys[i], 15, SOFT, semi(c));
            k.setLetterSpacing(0.2f);
            k.setTag("k" + i);
            col.addView(k, new LinearLayout.LayoutParams(-2, -2));
            TextView v = Ui.text(c, "—", 56, WHITE, medium(c));
            LinearLayout.LayoutParams vl = new LinearLayout.LayoutParams(-2, -2);
            // 1.0.1.151: righe più strette, la quarta (ESTERNA) era tagliata in basso. Rajdhani a 56 sp ha ~16 px vuoti
            // sopra le cifre e ~19 sotto: si recuperano con i margini (passo da ~112 a ~92 px, spazi visibili quasi uguali)
            vl.topMargin = -dp(4);
            vl.bottomMargin = dp(6);
            if (i == 0 && !end) {
                // 22/11/2026 (proposta A): SOC grande e SOH accanto più piccolo, ognuno con la sua etichetta piccola.
                // Le etichette aggiungono ~16 dp: si tolgono dagli spazi tra le righe (sotto, bottomMargin delle altre)
                LinearLayout row = new LinearLayout(c);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.BOTTOM);
                LinearLayout a = new LinearLayout(c);
                a.setOrientation(LinearLayout.VERTICAL);
                a.addView(tag(c, "SOC"), new LinearLayout.LayoutParams(-2, -2));
                LinearLayout.LayoutParams va = new LinearLayout.LayoutParams(-2, -2);
                va.topMargin = -dp(8);
                a.addView(v, va);
                row.addView(a, new LinearLayout.LayoutParams(-2, -2));
                LinearLayout h = new LinearLayout(c);
                h.setOrientation(LinearLayout.VERTICAL);
                h.addView(tag(c, "SOH"), new LinearLayout.LayoutParams(-2, -2));
                sohTv = Ui.text(c, "—", 34, WHITE, medium(c));
                LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-2, -2);
                sl.topMargin = -dp(4);
                sl.bottomMargin = dp(9);   // stessa linea di base del numero grande
                h.addView(sohTv, sl);
                LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(-2, -2);
                hl.leftMargin = dp(28);
                row.addView(h, hl);
                LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-2, -2);
                rl.topMargin = -dp(2);
                rl.bottomMargin = dp(2);
                col.addView(row, rl);
                vals[i] = v;
                continue;
            }
            if (!end) vl.bottomMargin = dp(2);
            col.addView(v, vl);
            vals[i] = v;
        }
        return col;
    }

    /** Etichetta piccola sopra SOC e SOH. */
    private static TextView tag(Context c, String t) {
        TextView k = Ui.text(c, t, 13, SOFT, semi(c));
        k.setLetterSpacing(0.15f);
        return k;
    }

    /** Numero grande e unità piccola accanto (in azzurro chiaro). */
    private static CharSequence num(String n, String unit) {
        SpannableStringBuilder b = new SpannableStringBuilder(n);
        if (unit != null && !unit.isEmpty()) {
            int s = b.length();
            b.append(' ').append(unit);
            b.setSpan(new RelativeSizeSpan(0.42f), s, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            b.setSpan(new ForegroundColorSpan(SOFT), s, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return b;
    }

    // ---- auto: girevole se c'è il pacchetto, altrimenti l'immagine fissa (e il pacchetto si scarica)

    public void applyCarLook() {
        com.mg4.launcher.svc.CarRims.init(getContext());
        int ci = prefs.carColorIndex();
        showSpecs();
        boolean roof = prefs.blackRoof();
        String key = CarTurnPack.key(ci, roof);
        if (key.equals(packKey) && (views != null || still != null)) {
            if (still != null) still.setLook(Prefs.CAR_COLOR_VALUES[ci], roof);
            return;
        }
        packKey = key;
        carBox.removeAllViews();
        turn = null;
        views = null;
        still = null;
        boolean fresh = CarTurnPack.ready(getContext(), key);
        // pacchetto di una versione vecchia: si usa intanto e si scarica quello nuovo in sottofondo
        if (!fresh && CarTurnPack.present(getContext(), key) && !CarTurnPack.busy(key)) {
            CarTurnPack.fetch(getContext(), prefs.updateRepo(), prefs.githubToken(), key, (ok, err) -> {
                if (ok && key.equals(packKey)) { packKey = null; applyCarLook(); }
            });
        }
        // 18/11/2026 (richiesta dell'utente): niente più auto girevole, le stesse 8 viste della home (tocco = vista dopo)
        File pd = CarTurnPack.dir(getContext(), key);
        if ((fresh || CarTurnPack.present(getContext(), key)) && CarViewsView.hasViews(pd)) {
            CarViewsView v = new CarViewsView(getContext(), pd, null);
            if (v.isReady()) {
                views = v;
                v.setStudioLongPress(carLongPress);
                v.setStudio(true);   // 19/12/2026: giro lento automatico e trascinamento col dito (solo pacchetto 72 viste)
                carBox.addView(v, new LayoutParams(-1, -1));
                status.setText("");
                hint.setVisibility(GONE);
                chips.show(false);
                return;
            }
        }
        Car3DView s = new Car3DView(getContext(), 1);
        s.setLook(Prefs.CAR_COLOR_VALUES[ci], roof);
        still = s;
        // 22/12/2026: l'immagine di riserva non va a tutto schermo come le 72 viste, copriva le pressioni delle gomme:
        // sta tra le due colonne (x 480–1440) e sopra la scritta di stato (y 66–536)
        LayoutParams stl = new LayoutParams(-1, -1);
        stl.setMargins(dp(480), dp(66), dp(480), dp(184));
        carBox.addView(s, stl);
        hint.setVisibility(GONE);
        chips.show(false);
        if (CarTurnPack.busy(key)) status.setText(tr("SCARICO LE VISTE DELL'AUTO…", "DOWNLOADING THE CAR VIEWS…"));
        else {
            status.setText(tr("SCARICO LE VISTE DELL'AUTO…", "DOWNLOADING THE CAR VIEWS…"));
            CarTurnPack.fetch(getContext(), prefs.updateRepo(), prefs.githubToken(), key, (ok, err) -> {
                if (!key.equals(packKey)) return;
                if (ok) {
                    packKey = null;          // ricarica con le 8 viste
                    applyCarLook();
                } else status.setText(tr("VISTE NON DISPONIBILI PER QUESTO COLORE", "VIEWS NOT AVAILABLE FOR THIS COLOUR"));
            });
        }
    }

    // ---- tagliando (chat A, 20/11/2026)

    private void showService() {
        int lv = tagliando.level();
        Same.text(serviceTv, tagliando.shortText());
        serviceTv.setTextColor(lv == Tagliando.LEVEL_DUE ? TagliandoView.DUE : lv == Tagliando.LEVEL_NEAR ? TagliandoView.NEAR : WHITE);
        Same.text(serviceDue, tagliando.dueText());
    }

    private void openService() {
        if (servicePanel != null) return;
        servicePanel = new TagliandoView(getContext(), tagliando, () -> {
            removeView(servicePanel);
            servicePanel = null;
            showTitle(true);
            showService();
        });
        addPanel(servicePanel);
        showTitle(false);
    }

    // ---- registro del cambio gomme (chat B, 26/11/2026)

    private void showTyreLog() {
        tyres.setReminder(tyreReminderSoon());
        java.util.List<TyreLog.Entry> list = tyreLog.history();
        if (list.isEmpty()) {
            tyres.setLog("", "");
            return;
        }
        int km = TyreLog.kmDriven(list, 0);
        tyres.setLog(TyreLogView.typeName(list.get(0).type), km >= 0 ? Tagliando.km(km) : "");
    }

    /** 27/11 (l'utente): il prossimo promemoria delle gomme se manca poco (14 giorni) o è arrivato: «Oggi», «Domani», «15/10» */
    private String tyreReminderSoon() {
        long now = System.currentTimeMillis();
        for (com.mg4.launcher.svc.Reminders.Entry e : com.mg4.launcher.svc.Reminders.get(getContext()).all()) {
            if (!com.mg4.launcher.svc.Reminders.KIND_TYRES.equals(e.kind)) continue;
            long at = e.showAt();   // elenco in ordine: il primo delle gomme è il prossimo
            if (at - now > 14L * 24 * 60 * 60 * 1000) return "";
            int today = Tagliando.today();
            int day = e.date;
            if (at <= now || day <= today) return com.mg4.launcher.L.s(com.mg4.launcher.R.string.tyre_today);
            if (day == com.mg4.launcher.svc.Reminders.plusDays(today, 1)) return com.mg4.launcher.L.s(com.mg4.launcher.R.string.rem_tomorrow);
            return String.format(java.util.Locale.ROOT, "%02d/%02d", day % 100, day / 100 % 100);
        }
        return "";
    }

    private void openTyreLog() {
        if (tyrePanel != null) return;
        tyrePanel = new TyreLogView(getContext(), tyreLog, () -> {
            removeView(tyrePanel);
            tyrePanel = null;
            showTitle(true);
            showTyreLog();
        });
        addPanel(tyrePanel);
        showTitle(false);
    }

    // ---- manuale (chat B, 23/11/2026)

    private void openManual() {
        if (manualPanel != null) return;
        manualPanel = new ManualView(getContext(), prefs, () -> {
            removeView(manualPanel);
            manualPanel = null;
            showTitle(true);
        });
        addPanel(manualPanel);
        showTitle(false);
    }

    /**
     * 23/12/2026: il velo scuro del pannello copre tutto lo schermo (prima solo «body»: si vedeva un rettangolo coi bordi
     * netti). Il pannello resta dov'era: il margine interno è uguale ai margini di «body».
     */
    private void addPanel(FrameLayout p) {
        LayoutParams b = (LayoutParams) body.getLayoutParams();
        p.setPadding(b.leftMargin, b.topMargin, b.rightMargin, b.bottomMargin);
        addView(p, new LayoutParams(-1, -1));
    }

    // ---- dati

    /** Altri elementi della colonna di sinistra che entrano con essa (titolo e X, messi da fuori). */
    void addLeftEntry(View v) { extraLeft.add(v); }

    /** 23/12 (l'utente): il titolo «La tua MG4» è messo da fuori, sopra ai pannelli: con un pannello aperto si nasconde. */
    private void showTitle(boolean on) {
        for (View v : extraLeft) if (v instanceof TextView) v.setVisibility(on ? VISIBLE : INVISIBLE);
    }

    // ---- ingresso dai lati (19/12/2026, l'utente): 0,75 s, rallenta alla fine; la destra parte 0,12 s dopo; la striscia dati sale in dissolvenza

    private static final long ENTRY_MS = 750;

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        post(this::playEntry);
    }

    @Override
    protected void onDetachedFromWindow() {
        stopEntry();
        super.onDetachedFromWindow();
    }

    private void slideIn(View v, float fromDp, long delay) {
        if (v == null) return;
        v.animate().cancel();
        v.setTranslationX(dp((int) fromDp));
        v.setAlpha(0f);
        v.animate().translationX(0f).alpha(1f).setStartDelay(delay).setDuration(ENTRY_MS)
                .setInterpolator(new android.view.animation.DecelerateInterpolator(2f)).start();
    }

    private void playEntry() {
        slideIn(vLeft, -430, 0);
        slideIn(vMk, -430, 0);
        for (View v : extraLeft) slideIn(v, -430, 0);
        slideIn(vRight, 470, 120);
        if (vStrip != null) {
            vStrip.animate().cancel();
            vStrip.setAlpha(0f);
            vStrip.animate().alpha(1f).setStartDelay(350).setDuration(600).start();
        }
    }

    /** Ferma le animazioni e rimette tutto al suo posto (alla chiusura della scheda). */
    private void stopEntry() {
        View[] all = {vLeft, vMk, vRight, vStrip};
        for (View v : all) if (v != null) { v.animate().cancel(); v.setTranslationX(0f); v.setAlpha(1f); }
        for (View v : extraLeft) { v.animate().cancel(); v.setTranslationX(0f); v.setAlpha(1f); }
    }

    public void onVehicle(VehicleClient.State s) {
        if (s == null) return;
        last = s;
        boolean mi = Units.miles(prefs, s.distUnit);
        Same.text(left[0], s.soc >= 0 && s.soc <= 100 ? num(String.valueOf(Math.round(s.soc)), "%") : "—");
        left[0].setTextColor(ACCENT);
        if (sohTv != null) {
            // SOH: ultimo valore letto dal dongle OBD (salvato), «—» se non c'è mai stato
            com.mg4.launcher.svc.Obd.Battery ob = com.mg4.launcher.svc.Obd.lastBattery(getContext());
            double soh = ob == null ? Double.NaN : ob.soh;
            Same.text(sohTv, !Double.isNaN(soh) && soh > 50 && soh <= 110 ? num(String.format(com.mg4.launcher.L.locale(), "%.1f", soh), "%") : "—");
        }
        Same.text(left[1], s.rangeKm >= 0 ? num(String.valueOf(Units.range(s.rangeKm, mi)), mi ? "mi" : "km") : "—");
        int odo = EnergyMonitor.odometerKm();
        Same.text(left[2], odo > 0 ? num(String.format(Locale.ITALY, "%,d", mi ? Math.round(odo * Units.KM_TO_MI) : odo), mi ? "mi" : "km") : "—");
        // gomme: tutte e 4 insieme attorno alla sagoma dall'alto
        tyres.set(s.tireBar, s.tireTemp);
        showTyreLog();
        showService();
        chips.invalidate();
    }

    /** ordine di tireBar: anteriore sinistra, anteriore destra, posteriore sinistra, posteriore destra */
    private static String tyreName(int i) {
        String[] it = {"Gomma ant. sx", "Gomma ant. dx", "Gomma post. sx", "Gomma post. dx"};
        String[] en = {"Front left tyre", "Front right tyre", "Rear left tyre", "Rear right tyre"};
        return tr(it[i], en[i]);
    }

    // ---- cartellini sulle ruote

    private final class ChipLayer extends View {
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG),
                stroke = new Paint(Paint.ANTI_ALIAS_FLAG), dot = new Paint(Paint.ANTI_ALIAS_FLAG),
                lab = new Paint(Paint.ANTI_ALIAS_FLAG), val = new Paint(Paint.ANTI_ALIAS_FLAG), unit = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float alpha;
        private ValueAnimator anim;

        ChipLayer(Context c) {
            super(c);
            line.setColor(0xAAFFFFFF);
            line.setStrokeWidth(dp(1.5f));
            fill.setColor(0xB9081428);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(dp(1));
            stroke.setColor(0x5A6EDCFF);
            dot.setColor(ACCENT);
            lab.setTypeface(semi(c));
            lab.setTextSize(dp(14));
            lab.setColor(SOFT);
            lab.setLetterSpacing(0.15f);
            val.setTypeface(medium(c));
            val.setTextSize(dp(32));
            val.setColor(WHITE);
            unit.setTypeface(medium(c));
            unit.setTextSize(dp(18));
            unit.setColor(SOFT);
        }

        void show(boolean on) {
            float to = on ? 1f : 0f;
            if (anim != null) anim.cancel();
            anim = ValueAnimator.ofFloat(alpha, to);
            anim.setDuration(on ? 450 : 150);
            anim.addUpdateListener(a -> { alpha = (float) a.getAnimatedValue(); invalidate(); });
            anim.start();
        }

        private int frame;        // ultima vista su cui l'auto si è fermata (i cartellini restano dove erano mentre svaniscono)

        private int slot(int[] side) { return (side[1] < 0 ? 0 : 2) + (side[0] < 0 ? 0 : 1); }

        @Override
        protected void onDraw(Canvas c) {
            if (alpha <= 0.01f || turn == null || last == null) return;
            int a = Math.round(alpha * 255);
            int f = turn.restFrame();
            if (f >= 0) frame = f;
            int side = turn.sideInView(frame);
            if (side == 0) return;
            // le due ruote del lato che si vede: quella più a sinistra nello schermo ha il cartellino a sinistra, l'altra a destra
            int n = turn.wheelCount(), k = 0;
            int[] idx = new int[2];
            float[][] pts = new float[2][];
            for (int i = 0; i < n && k < 2; i++) {
                int[] sd = turn.wheelSide(i);
                if (sd == null || Integer.signum(sd[0]) != side) continue;
                float[] p = turn.wheelInView(frame, i);
                if (p == null) continue;
                idx[k] = i;
                pts[k++] = p;
            }
            for (int q = 0; q < k; q++) {
                int i = idx[q];
                int[] sd = turn.wheelSide(i);
                float px = pts[q][0] + carBox.getLeft(), py = pts[q][1] + carBox.getTop();
                int slot = slot(sd);
                boolean leftChip = k < 2 || pts[q][0] <= pts[1 - q][0];
                float w = dp(200), h = dp(70);
                float bx = leftChip ? px - dp(250) - w / 2 : px + dp(110), by = leftChip ? py + dp(36) : py + dp(56);
                bx = Math.max(dp(8), Math.min(getWidth() - w - dp(8), bx));
                by = Math.min(getHeight() - h - dp(60), by);
                // linea dal mozzo al cartellino, punto con anello
                line.setAlpha(Math.round(a * 0.67f));
                c.drawLine(px, py, leftChip ? bx + w : bx, by + h / 2, line);
                dot.setAlpha(a);
                dot.setStyle(Paint.Style.FILL);
                c.drawCircle(px, py, dp(7), dot);
                dot.setStyle(Paint.Style.STROKE);
                dot.setStrokeWidth(dp(2));
                dot.setAlpha(Math.round(a * 0.45f));
                c.drawCircle(px, py, dp(13), dot);
                RectF r = new RectF(bx, by, bx + w, by + h);
                fill.setAlpha(Math.round(a * 0.73f));
                c.drawRoundRect(r, dp(14), dp(14), fill);
                stroke.setAlpha(Math.round(a * 0.35f));
                c.drawRoundRect(r, dp(14), dp(14), stroke);
                dot.setStyle(Paint.Style.FILL);
                dot.setAlpha(a);
                c.drawRect(bx + dp(1), by + dp(12), bx + dp(4), by + h - dp(12), dot);
                lab.setAlpha(a);
                c.drawText(tyreName(slot).toUpperCase(Locale.ROOT), bx + dp(16), by + dp(22), lab);
                float b = last.tireBar[slot];
                String v = Float.isNaN(b) || b <= 0 ? "—" : String.format(Locale.ITALY, "%.1f", b);
                val.setAlpha(a);
                c.drawText(v, bx + dp(16), by + dp(56), val);
                if (!v.equals("—")) {
                    unit.setAlpha(a);
                    c.drawText("bar", bx + dp(16) + val.measureText(v) + dp(6), by + dp(56), unit);
                }
            }
        }
    }
}

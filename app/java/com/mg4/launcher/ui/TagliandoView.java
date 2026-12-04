package com.mg4.launcher.ui;

import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.text.InputType;
import android.view.Gravity;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.mg4.launcher.svc.Diag;
import com.mg4.launcher.svc.EnergyMonitor;
import com.mg4.launcher.svc.PhoneBook;
import com.mg4.launcher.svc.Reminders;
import com.mg4.launcher.svc.Tagliando;

/**
 * Pannello «Tagliando» della scheda «La tua MG4» (20/11/2026). A sinistra l'ultimo tagliando (mese e km con − / +,
 * «Fatto oggi») e l'intervallo del libretto (km e mesi); a destra l'officina (nome, telefono, indirizzo) con
 * «Chiama» (vivavoce del telefono collegato) e «Portami lì» (navigatore). In alto quanto manca. Si salva a ogni tocco;
 * i testi dell'officina alla chiusura. I valori dell'auto: solo i km totali.
 * 21/11/2026 (chat B, richiesta dell'utente): intervallo fisso 24.000 km o 1 anno (niente più scelte), testi nella
 * lingua del launcher, «Storico» con i tagliandi fatti (si aggiungono con «Tagliando fatto oggi» e quando si cambia
 * l'ultimo tagliando; si possono togliere).
 * Passo 2 (21/11/2026 17:31): data esatta e km esatti scritti a mano, «Oggi» li riempie con la data di oggi e i km
 * dell'auto, «Salva tagliando» lo mette nello storico (che sta in un file fuori dall'app, vedi Tagliando.FILE).
 * 27/11/2026 (chat B, l'utente): pulsante «Promemoria» accanto a «Storico», promemoria a data e ora con avviso
 * ({@link ReminderEditor}, lo stesso del Cambio gomme).
 */
final class TagliandoView extends FrameLayout {
    private static final int SOFT = 0xFFB9CDEB, WHITE = 0xFFFFFFFF, DIM = 0x80FFFFFF;
    private static final int ON = 0xFF6EDCFF, ON_TEXT = 0xFF06223A, CHIP = 0x24FFFFFF;
    private static final int SCRIM = 0xFF03070E, PANEL = 0xFF0E1A2C, PANEL_LINE = 0x40FFFFFF, CLOSE_BG = 0x33FFFFFF;
    static final int NEAR = 0xFFFFA726, DUE = 0xFFFF5252;

    private final Tagliando data;
    private final Runnable onClose;
    private final boolean it = com.mg4.launcher.L.it();
    private final TextView summary, lastTv;
    private final LinearLayout cols, historyBox, historyList;
    private final TextView historyBtn, remBtn;
    /** 27/11 (chat B, l'utente 22:15): promemoria a data e ora, al posto delle due colonne finché è aperto */
    private final ReminderEditor reminders;
    private final EditText name, phone, address, dateIn, kmIn, costIn;
    /** 27/11 (l'utente): più officine; posizione di quella nei campi (= numero di officine: nuova, non ancora salvata) */
    private int shopIdx;
    private final LinearLayout shopChips;
    private final TextView shopDel, historyLabel;
    private TextView shopName, shopNew;
    private boolean shopDelArmed;
    private final TextView warnKmTv, warnDaysTv;

    TagliandoView(Context c, Tagliando data, Runnable onClose) {
        super(c);
        this.data = data;
        this.onClose = onClose;
        // 26/11 (chat B): velo pieno, così sotto non si leggono l'auto, i valori e la X della scheda
        setBackgroundColor(SCRIM);
        setClickable(true);   // i tocchi non passano alla scheda sotto
        setOnClickListener(v -> close());

        LinearLayout panel = Ui.column(c);
        // sfondo pieno e scuro (il vetro della scheda era troppo trasparente sull'auto)
        GradientDrawable pb = new GradientDrawable();
        pb.setCornerRadius(dp(30));
        pb.setColor(PANEL);
        pb.setStroke(Math.max(1, dp(1)), PANEL_LINE);
        panel.setBackground(pb);
        panel.setPadding(dp(36), dp(20), dp(36), dp(20));
        panel.setClickable(true);
        LayoutParams pl = new LayoutParams(-1, -1);
        pl.setMargins(dp(60), dp(16), dp(60), dp(16));
        addView(panel, pl);

        // ---- titolo, riepilogo, chiudi
        LinearLayout head = Ui.row(c);
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titles = Ui.column(c);
        TextView title = Ui.text(c, it ? "TAGLIANDO" : "SERVICE", 17, SOFT, MyCarScreen.semi(c));
        title.setLetterSpacing(0.2f);
        titles.addView(title);
        summary = Ui.text(c, "", 22, WHITE, Ui.MEDIUM);
        titles.addView(summary, Ui.margins(Ui.lp(-2, -2), 0, dp(4), 0, 0));
        head.addView(titles, Ui.lpWeight(0, -2, 1));
        historyBtn = button(c, it ? "Storico" : "History", false);
        historyBtn.setOnClickListener(v -> toggleHistory());
        head.addView(historyBtn, Ui.margins(new LinearLayout.LayoutParams(-2, dp(60)), 0, 0, dp(14), 0));
        remBtn = button(c, ReminderEditor.buttonText(c, Reminders.KIND_SERVICE), false);
        remBtn.setOnClickListener(v -> toggleReminders());
        head.addView(remBtn, Ui.margins(new LinearLayout.LayoutParams(-2, dp(60)), 0, 0, dp(14), 0));
        // chiudi: X disegnata (il «✕» scritto non ci stava nel tasto e restava un cerchio vuoto)
        FrameLayout x = new FrameLayout(c);
        x.setBackground(Ui.round(CLOSE_BG, dp(30)));
        x.setClickable(true);
        x.setOnClickListener(v -> close());
        x.addView(Ui.icon(c, com.mg4.launcher.R.drawable.ic_close, WHITE, 32), new FrameLayout.LayoutParams(dp(32), dp(32), Gravity.CENTER));
        head.addView(x, new LinearLayout.LayoutParams(dp(60), dp(60)));
        panel.addView(head, Ui.lp(-1, -2));

        cols = Ui.row(c);
        panel.addView(cols, Ui.margins(Ui.lpWeight(-1, 0, 1), 0, dp(12), 0, 0));
        // storico: prende il posto delle due colonne finché è aperto
        historyBox = Ui.column(c);
        historyBox.setVisibility(GONE);
        panel.addView(historyBox, Ui.margins(Ui.lpWeight(-1, 0, 1), 0, dp(12), 0, 0));
        historyLabel = label(c, "");
        historyBox.addView(historyLabel);
        android.widget.ScrollView hs = new android.widget.ScrollView(c);
        historyList = Ui.column(c);
        hs.addView(historyList, new android.widget.ScrollView.LayoutParams(-1, -2));
        historyBox.addView(hs, Ui.margins(Ui.lpWeight(-1, 0, 1), 0, dp(8), 0, 0));
        reminders = new ReminderEditor(c, Reminders.KIND_SERVICE, servicePresets(),
                // con i promemoria aperti il pulsante resta «Indietro»; il numero si aggiorna alla chiusura
                this::reminderCountChanged);
        reminders.setVisibility(GONE);
        panel.addView(reminders, Ui.margins(Ui.lpWeight(-1, 0, 1), 0, dp(12), 0, 0));

        // ---- colonna sinistra: ultimo tagliando e intervallo
        LinearLayout left = Ui.column(c);
        cols.addView(left, Ui.lpWeight(0, -1, 1));
        left.addView(label(c, it ? "ULTIMO TAGLIANDO" : "LAST SERVICE"));
        lastTv = Ui.text(c, "", 24, WHITE, MyCarScreen.medium(c));
        left.addView(lastTv, Ui.margins(Ui.lp(-2, -2), 0, dp(4), 0, 0));
        // nuovo tagliando: data e km esatti, poi «Salva tagliando»
        left.addView(label(c, it ? "NUOVO TAGLIANDO" : "NEW SERVICE"), Ui.margins(Ui.lp(-2, -2), 0, dp(14), 0, 0));
        LinearLayout inRow = Ui.row(c);
        dateIn = field(c, it ? "gg/mm/aaaa" : "dd/mm/yyyy", InputType.TYPE_CLASS_DATETIME | InputType.TYPE_DATETIME_VARIATION_DATE);
        inRow.addView(dateIn, new LinearLayout.LayoutParams(dp(230), dp(58)));
        kmIn = field(c, it ? "km" : "km", InputType.TYPE_CLASS_NUMBER);
        inRow.addView(kmIn, Ui.margins(new LinearLayout.LayoutParams(dp(190), dp(58)), dp(12), 0, 0, 0));
        // 27/11 (l'utente): costo del tagliando, facoltativo
        costIn = field(c, it ? "€ costo" : "€ cost", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        inRow.addView(costIn, Ui.margins(new LinearLayout.LayoutParams(dp(180), dp(58)), dp(12), 0, 0, 0));
        left.addView(inRow, Ui.margins(Ui.lp(-2, -2), 0, dp(8), 0, 0));
        LinearLayout btnRow = Ui.row(c);
        TextView today = button(c, it ? "Oggi" : "Today", false);
        today.setOnClickListener(v -> {
            dateIn.setText(Tagliando.dateShort(Tagliando.today()));
            int odo = EnergyMonitor.odometerKm();
            if (odo > 0) kmIn.setText(String.valueOf(odo));
        });
        btnRow.addView(today, new LinearLayout.LayoutParams(-2, dp(54)));
        TextView save = button(c, it ? "Salva tagliando" : "Save service", true);
        save.setOnClickListener(v -> saveService());
        btnRow.addView(save, Ui.margins(new LinearLayout.LayoutParams(-2, dp(54)), dp(12), 0, 0, 0));
        left.addView(btnRow, Ui.margins(Ui.lp(-2, -2), 0, dp(10), 0, 0));
        // intervallo fisso della MG4 (libretto): 24.000 km o 1 anno
        left.addView(label(c, it ? "INTERVALLO" : "INTERVAL"), Ui.margins(Ui.lp(-2, -2), 0, dp(14), 0, 0));
        // 27/11 (chat B): «vale il primo che arriva» sulla stessa riga, così sotto c'è posto per la chiave inglese
        LinearLayout everyRow = Ui.row(c);
        everyRow.setGravity(Gravity.BOTTOM);
        TextView every = Ui.text(c, (it ? "Ogni " : "Every ") + Tagliando.km(Tagliando.EVERY_KM) + (it ? " o 1 anno" : " or 1 year"),
                24, WHITE, MyCarScreen.medium(c));
        everyRow.addView(every);
        everyRow.addView(Ui.text(c, it ? "· vale il primo che arriva" : "· whichever comes first", 17, DIM, Ui.REGULAR),
                Ui.margins(Ui.lp(-2, -2), dp(10), 0, 0, dp(2)));
        left.addView(everyRow, Ui.margins(Ui.lp(-2, -2), 0, dp(6), 0, 0));
        // 27/11 (chat B, l'utente): chiave inglese sulla scheda Auto della home quando mancano meno di questi km o giorni
        left.addView(label(c, it ? "CHIAVE INGLESE IN HOME" : "WRENCH ON THE HOME SCREEN"), Ui.margins(Ui.lp(-2, -2), 0, dp(14), 0, 0));
        LinearLayout warnRow = Ui.row(c);
        warnRow.setGravity(Gravity.CENTER_VERTICAL);
        warnKmTv = stepper(c, warnRow, () -> stepWarn(true, -1), () -> stepWarn(true, 1));
        warnRow.addView(Ui.text(c, it ? "o" : "or", 21, DIM, Ui.REGULAR), Ui.margins(Ui.lp(-2, -2), dp(16), 0, dp(16), 0));
        warnDaysTv = stepper(c, warnRow, () -> stepWarn(false, -1), () -> stepWarn(false, 1));
        left.addView(warnRow, Ui.margins(Ui.lp(-2, -2), 0, dp(8), 0, 0));
        showWarn();

        // ---- colonna destra: officina
        LinearLayout right = Ui.column(c);
        cols.addView(right, Ui.margins(Ui.lpWeight(0, -1, 1), dp(40), 0, 0, 0));
        right.addView(label(c, it ? "LE TUE OFFICINE" : "YOUR WORKSHOPS"));
        // 27/11 (l'utente): più officine: ‹ nome (1/3) › per passare dall'una all'altra, «+ Nuova» per aggiungerne una
        // (niente fila che scorre: con tante officine i pulsanti sarebbero tagliati sul bordo)
        shopChips = Ui.row(c);
        shopChips.setGravity(Gravity.CENTER_VERTICAL);
        TextView prev = button(c, "‹", false);
        prev.setPadding(0, 0, 0, 0);
        prev.setOnClickListener(v -> moveShop(-1));
        shopChips.addView(prev, new LinearLayout.LayoutParams(dp(54), dp(54)));
        shopName = button(c, "", true);
        shopName.setPadding(dp(18), 0, dp(18), 0);
        shopChips.addView(shopName, Ui.margins(Ui.lpWeight(0, dp(54), 1), dp(8), 0, dp(8), 0));
        TextView next = button(c, "›", false);
        next.setPadding(0, 0, 0, 0);
        next.setOnClickListener(v -> moveShop(1));
        shopChips.addView(next, new LinearLayout.LayoutParams(dp(54), dp(54)));
        shopNew = button(c, it ? "+ Nuova" : "+ New", false);
        shopNew.setOnClickListener(v -> {
            saveWorkshop();
            shopIdx = data.shops().size();
            showShop();
            focusName();
        });
        shopChips.addView(shopNew, Ui.margins(new LinearLayout.LayoutParams(-2, dp(54)), dp(12), 0, 0, 0));
        right.addView(shopChips, Ui.margins(new LinearLayout.LayoutParams(-1, dp(54)), 0, dp(10), 0, 0));
        name = field(c, it ? "Nome dell'officina" : "Workshop name", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        right.addView(name, fieldLp());
        phone = field(c, it ? "Telefono" : "Phone", InputType.TYPE_CLASS_PHONE);
        right.addView(phone, fieldLp());
        address = field(c, it ? "Indirizzo (via, città)" : "Address (street, town)",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_POSTAL_ADDRESS | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        right.addView(address, fieldLp());
        LinearLayout acts = Ui.row(c);
        TextView call = button(c, it ? "Chiama" : "Call", true);
        call.setOnClickListener(v -> call());
        acts.addView(call, new LinearLayout.LayoutParams(-2, dp(56)));
        TextView go = button(c, it ? "Portami lì" : "Take me there", true);
        go.setOnClickListener(v -> navigate());
        acts.addView(go, Ui.margins(new LinearLayout.LayoutParams(-2, dp(56)), dp(14), 0, 0, 0));
        shopDel = button(c, it ? "Togli" : "Remove", false);
        shopDel.setOnClickListener(v -> removeShop());
        acts.addView(shopDel, Ui.margins(new LinearLayout.LayoutParams(-2, dp(56)), dp(14), 0, 0, 0));
        right.addView(acts, Ui.margins(Ui.lp(-2, -2), 0, dp(16), 0, 0));

        shopIdx = data.selectedShop();
        showShop();
        refresh();
    }

    private int dp(float v) { return Ui.dp(getContext(), v); }

    /** − valore +: aggiunge i tre pezzi alla riga e dà la scritta del valore */
    private TextView stepper(Context c, LinearLayout row, Runnable minus, Runnable plus) {
        TextView m = button(c, "−", false);
        m.setPadding(0, 0, 0, 0);
        m.setOnClickListener(v -> minus.run());
        row.addView(m, new LinearLayout.LayoutParams(dp(54), dp(54)));
        TextView val = Ui.text(c, "", 21, WHITE, Ui.MEDIUM);
        val.setGravity(Gravity.CENTER);
        val.setSingleLine(true);
        row.addView(val, Ui.margins(new LinearLayout.LayoutParams(dp(140), dp(54)), dp(6), 0, dp(6), 0));
        TextView p = button(c, "+", false);
        p.setPadding(0, 0, 0, 0);
        p.setOnClickListener(v -> plus.run());
        row.addView(p, new LinearLayout.LayoutParams(dp(54), dp(54)));
        return val;
    }

    /** passo successivo o precedente della soglia in km o in giorni (fermo agli estremi) */
    private void stepWarn(boolean km, int dir) {
        int[] steps = km ? Tagliando.WARN_KM_STEPS : Tagliando.WARN_DAYS_STEPS;
        int cur = km ? data.warnKm() : data.warnDays();
        int i = 0;
        while (i < steps.length - 1 && steps[i] < cur) i++;
        i = Math.max(0, Math.min(steps.length - 1, i + dir));
        if (km) data.setWarn(steps[i], data.warnDays());
        else data.setWarn(data.warnKm(), steps[i]);
        showWarn();
    }

    private void showWarn() {
        warnKmTv.setText(Tagliando.km(data.warnKm()));
        int d = data.warnDays();
        warnDaysTv.setText(d + (it ? " giorni" : " days"));
    }

    private LinearLayout.LayoutParams fieldLp() {
        return Ui.margins(new LinearLayout.LayoutParams(-1, dp(60)), 0, dp(10), 0, 0);
    }

    private static TextView label(Context c, String s) {
        TextView t = Ui.text(c, s, 15, SOFT, MyCarScreen.semi(c));
        t.setLetterSpacing(0.2f);
        return t;
    }

    private TextView button(Context c, String s, boolean accent) {
        TextView b = Ui.text(c, s, 21, accent ? ON_TEXT : WHITE, Ui.MEDIUM);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(24), 0, dp(24), 0);
        b.setBackground(Ui.round(accent ? ON : CHIP, dp(28)));
        return b;
    }

    private EditText field(Context c, String hint, int type) {
        EditText e = new EditText(c);
        e.setSingleLine(true);
        e.setInputType(type);
        e.setTextColor(WHITE);
        e.setHintTextColor(DIM);
        e.setTextSize(21);
        e.setHint(hint);
        e.setPadding(dp(22), 0, dp(22), 0);
        e.setBackground(Ui.round(CHIP, dp(16)));
        e.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_FULLSCREEN);
        e.setOnEditorActionListener((v, action, ev) -> {
            saveWorkshop();
            hideKeyboard();
            return true;
        });
        return e;
    }

    /** legge data e km scritti a mano e salva il tagliando nello storico */
    private void saveService() {
        int date = parseDate(dateIn.getText().toString());
        if (!Tagliando.validDate(date)) {
            toast(it ? "Data non valida: scrivila come gg/mm/aaaa (non nel futuro)" : "Invalid date: write it as dd/mm/yyyy (not in the future)");
            return;
        }
        int k;
        try {
            k = Integer.parseInt(kmIn.getText().toString().replace(".", "").replace(",", "").replace(" ", "").trim());
        } catch (NumberFormatException e) {
            k = -1;
        }
        int odo = EnergyMonitor.odometerKm();
        if (k < 0 || k > 1_000_000 || odo > 0 && k > odo + 50) {
            toast(it ? "Km non validi" + (odo > 0 ? " (l'auto ne ha " + Tagliando.km(odo) + ")" : "")
                    : "Invalid km" + (odo > 0 ? " (the car has " + Tagliando.km(odo) + ")" : ""));
            return;
        }
        String costText = costIn.getText().toString().trim();
        int cost = Tagliando.parseCost(costText);
        if (!costText.isEmpty() && cost < 0) {
            toast(it ? "Costo non valido: scrivilo come 180 o 180,50" : "Invalid cost: write it as 180 or 180.50");
            return;
        }
        saveWorkshop();
        data.add(date, k, data.workshop(), cost);
        hideKeyboard();
        dateIn.setText("");
        kmIn.setText("");
        costIn.setText("");
        toast(it ? "Tagliando salvato nello storico" : "Service saved to the history");
        refresh();
        if (historyBox.getVisibility() == VISIBLE) fillHistory();
    }

    /** «21/11/2025», «21-11-2025», «21.11.25» → 20251121; -1 se non si capisce */
    static int parseDate(String s) {
        String[] p = s.trim().split("[/.\\-\\s]+");
        if (p.length != 3) return -1;
        try {
            int d = Integer.parseInt(p[0]), m = Integer.parseInt(p[1]), y = Integer.parseInt(p[2]);
            if (y < 100) y += 2000;
            return y * 10000 + m * 100 + d;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private void refresh() {
        lastTv.setText(data.configured() ? Tagliando.dateText(data.lastDate()) + " · " + Tagliando.km(data.lastKm())
                : (it ? "nessuno salvato" : "none saved"));
        summary.setText(data.summary());
        int lv = data.level();
        summary.setTextColor(lv == Tagliando.LEVEL_DUE ? DUE : lv == Tagliando.LEVEL_NEAR ? NEAR : WHITE);
    }

    // ---- storico

    /** scelte rapide: un mese prima della scadenza e alla scadenza (se si conoscono e non sono passate), tra un mese */
    private java.util.List<ReminderEditor.Preset> servicePresets() {
        java.util.List<ReminderEditor.Preset> out = new java.util.ArrayList<>();
        int today = Tagliando.today();
        String text = com.mg4.launcher.L.s(com.mg4.launcher.R.string.rem_text_service);
        if (data.configured()) {
            int due = data.dueDate();
            int before = Reminders.plusMonths(due, -1);
            if (Reminders.validDate(before) && before >= today)
                out.add(new ReminderEditor.Preset(com.mg4.launcher.L.s(com.mg4.launcher.R.string.rem_month_before), before, text, false));
            if (Reminders.validDate(due) && due >= today)
                out.add(new ReminderEditor.Preset(com.mg4.launcher.L.s(com.mg4.launcher.R.string.rem_at_due), due, text, false));
        }
        out.add(new ReminderEditor.Preset(com.mg4.launcher.L.s(com.mg4.launcher.R.string.rem_in_month), Reminders.plusMonths(today, 1), text, false));
        return out;
    }

    private void reminderCountChanged() {
        if (reminders.getVisibility() != VISIBLE) remBtn.setText(ReminderEditor.buttonText(getContext(), Reminders.KIND_SERVICE));
    }

    /** apre o chiude i promemoria (al posto delle colonne; lo storico si chiude) */
    private void toggleReminders() {
        boolean show = reminders.getVisibility() != VISIBLE;
        saveWorkshop();
        hideKeyboard();
        if (historyBox.getVisibility() == VISIBLE) toggleHistory();
        reminders.setVisibility(show ? VISIBLE : GONE);
        cols.setVisibility(show ? GONE : VISIBLE);
        remBtn.setText(show ? com.mg4.launcher.L.s(com.mg4.launcher.R.string.btn_back)
                : ReminderEditor.buttonText(getContext(), Reminders.KIND_SERVICE));
    }

    private void toggleHistory() {
        boolean show = historyBox.getVisibility() != VISIBLE;
        if (show) {
            saveWorkshop();
            hideKeyboard();
            fillHistory();
            if (reminders.getVisibility() == VISIBLE) toggleReminders();
        }
        historyBox.setVisibility(show ? VISIBLE : GONE);
        cols.setVisibility(show ? GONE : VISIBLE);
        historyBtn.setText(show ? (it ? "Indietro" : "Back") : (it ? "Storico" : "History"));
    }

    private void fillHistory() {
        Context c = getContext();
        historyList.removeAllViews();
        java.util.List<Tagliando.Entry> list = data.history();
        int[] tot = data.totalCost();
        historyLabel.setText((it ? "STORICO DELLA MANUTENZIONE" : "SERVICE HISTORY")
                + (tot[1] > 0 ? (it ? "  ·  SPESI " : "  ·  SPENT ") + Tagliando.euro(tot[0]) : ""));
        if (list.isEmpty()) {
            historyList.addView(Ui.text(c, it ? "Nessun tagliando salvato. Scrivi data e km e premi «Salva tagliando»."
                    : "No service saved yet. Enter date and km and press «Save service».", 20, DIM, Ui.REGULAR),
                    Ui.margins(Ui.lp(-1, -2), 0, dp(10), 0, 0));
            return;
        }
        for (Tagliando.Entry e : list) {
            LinearLayout r = Ui.row(c);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(dp(22), 0, dp(10), 0);
            r.setBackground(Ui.round(CHIP, dp(18)));
            TextView when = Ui.text(c, Tagliando.dateText(e.date), 22, WHITE, MyCarScreen.medium(c));
            r.addView(when, new LinearLayout.LayoutParams(dp(260), -2));
            r.addView(Ui.text(c, Tagliando.km(e.km), 22, WHITE, MyCarScreen.medium(c)), new LinearLayout.LayoutParams(dp(200), -2));
            // 27/11 (l'utente): costo («—» se non scritto)
            r.addView(Ui.oneLine(Ui.text(c, e.costCents >= 0 ? Tagliando.euro(e.costCents) : "—", 22, e.costCents >= 0 ? WHITE : DIM,
                    MyCarScreen.medium(c))), new LinearLayout.LayoutParams(dp(180), -2));
            r.addView(Ui.oneLine(Ui.text(c, e.workshop.isEmpty() ? "—" : e.workshop, 19, SOFT, Ui.REGULAR)), Ui.lpWeight(0, -2, 1));
            TextView del = button(c, it ? "Togli" : "Remove", false);
            final int d = e.date;
            del.setOnClickListener(v -> {
                data.remove(d);
                fillHistory();
                refresh();
            });
            r.addView(del, new LinearLayout.LayoutParams(-2, dp(46)));
            historyList.addView(r, Ui.margins(new LinearLayout.LayoutParams(-1, dp(62)), 0, dp(8), 0, 0));
        }
    }

    private void saveWorkshop() {
        int before = data.shops().size();
        data.setShop(shopIdx, name.getText().toString(), phone.getText().toString(), address.getText().toString());
        int after = data.shops().size();
        if (after != before) {
            // officina nuova salvata (o svuotata e quindi tolta): diventa quella scelta
            shopIdx = Math.max(0, Math.min(shopIdx, after - 1));
            data.selectShop(shopIdx);
        }
        fillShopChips();   // anche il nome cambiato si vede subito sul pulsante
    }

    /** campi e pulsanti dell'officina in posizione shopIdx */
    private void showShop() {
        java.util.List<Tagliando.Shop> l = data.shops();
        Tagliando.Shop sh = shopIdx < l.size() ? l.get(shopIdx) : null;
        name.setText(sh == null ? "" : sh.name);
        phone.setText(sh == null ? "" : sh.phone);
        address.setText(sh == null ? "" : sh.address);
        shopDelArmed = false;
        shopDel.setText(it ? "Togli" : "Remove");
        shopDel.setBackground(Ui.round(CHIP, dp(28)));
        shopDel.setTextColor(WHITE);
        shopDel.setVisibility(sh == null ? GONE : VISIBLE);
        fillShopChips();
    }

    /** ‹ nome (2/3) ›: l'officina nei campi; «Nuova officina» mentre se ne scrive una nuova */
    private void fillShopChips() {
        java.util.List<Tagliando.Shop> l = data.shops();
        String t;
        if (shopIdx >= l.size()) t = it ? "Nuova officina" : "New workshop";
        else {
            String n = l.get(shopIdx).name.isEmpty() ? (it ? "Officina " : "Workshop ") + (shopIdx + 1) : l.get(shopIdx).name;
            t = l.size() > 1 ? n + "  (" + (shopIdx + 1) + "/" + l.size() + ")" : n;
        }
        shopName.setText(t);
        shopName.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        shopNew.setVisibility(shopIdx >= l.size() ? GONE : VISIBLE);
    }

    private void focusName() {
        name.requestFocus();
    }

    /** officina prima o dopo (in giro); la nuova non ancora scritta si lascia */
    private void moveShop(int dir) {
        saveWorkshop();
        int n = data.shops().size();
        if (n == 0) return;
        shopIdx = shopIdx >= n ? (dir > 0 ? 0 : n - 1) : (shopIdx + dir + n) % n;
        data.selectShop(shopIdx);
        hideKeyboard();
        showShop();
    }

    /** «Togli» due volte: toglie l'officina scelta */
    private void removeShop() {
        if (!shopDelArmed) {
            shopDelArmed = true;
            shopDel.setText(it ? "Sicuro?" : "Sure?");
            shopDel.setBackground(Ui.round(ON, dp(28)));
            shopDel.setTextColor(ON_TEXT);
            return;
        }
        data.removeShop(shopIdx);
        shopIdx = data.selectedShop();
        hideKeyboard();
        showShop();
    }

    private void call() {
        saveWorkshop();
        String n = data.phone();
        if (n.isEmpty()) {
            toast(it ? "Scrivi prima il telefono dell'officina" : "Enter the workshop phone first");
            return;
        }
        String why = PhoneBook.call(getContext(), n);
        Diag.put("tagliando.chiama", why == null ? "partita" : why);
        if (why != null) toast((it ? "Chiamata non partita: " : "Call not started: ") + why);
    }

    private void navigate() {
        saveWorkshop();
        String a = data.address();
        if (a.isEmpty()) {
            toast(it ? "Scrivi prima l'indirizzo dell'officina" : "Enter the workshop address first");
            return;
        }
        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(a))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            if (i.resolveActivity(getContext().getPackageManager()) == null) throw new IllegalStateException("nessun navigatore");
            getContext().startActivity(i);
            Diag.put("tagliando.naviga", "aperto");
        } catch (Exception e) {
            Diag.put("tagliando.naviga", "non aperto: " + e);
            toast(it ? "Nessun navigatore accetta l'indirizzo" : "No navigator accepts the address");
        }
    }

    private void toast(String s) {
        Toast.makeText(getContext(), s, Toast.LENGTH_LONG).show();
    }

    private void hideKeyboard() {
        InputMethodManager im = (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (im != null) im.hideSoftInputFromWindow(getWindowToken(), 0);
        clearFocus();
    }

    void close() {
        saveWorkshop();
        hideKeyboard();
        if (onClose != null) onClose.run();
    }
}

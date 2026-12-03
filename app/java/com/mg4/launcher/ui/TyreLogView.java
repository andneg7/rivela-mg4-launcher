package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.mg4.launcher.L;
import com.mg4.launcher.R;
import com.mg4.launcher.svc.EnergyMonitor;
import com.mg4.launcher.svc.Reminders;
import com.mg4.launcher.svc.Tagliando;
import com.mg4.launcher.svc.TyreLog;

import java.util.ArrayList;
import java.util.List;

/**
 * Pannello «Cambio gomme» della scheda «La tua MG4» (26/11/2026, chat B, richiesta dell'utente): si apre toccando le
 * gomme. In alto il treno montato e i km che ha fatto. A sinistra il nuovo cambio: data e km (già scritti con oggi e i
 * km dell'auto, si cambiano a mano), tipo (estive, invernali, 4 stagioni), marca e modello, note, «Salva cambio». A
 * destra lo storico dei cambi con i km fatti da ogni treno; un cambio si toglie con due tocchi («Togli», «Sicuro?»).
 * Stessi colori e misure del pannello Tagliando.
 * 27/11/2026 (chat B, l'utente): pulsante «Promemoria» in alto, promemoria a data e ora con avviso ({@link ReminderEditor}).
 */
final class TyreLogView extends FrameLayout {
    private static final int SOFT = 0xFFB9CDEB, WHITE = 0xFFFFFFFF, DIM = 0x80FFFFFF;
    private static final int ON = 0xFF6EDCFF, ON_TEXT = 0xFF06223A, CHIP = 0x24FFFFFF;
    private static final int SCRIM = 0xFF03070E, PANEL = 0xFF0E1A2C, PANEL_LINE = 0x40FFFFFF, CLOSE_BG = 0x33FFFFFF;
    private static final int[] TYPE_TEXT = {R.string.tyre_summer, R.string.tyre_winter, R.string.tyre_all_season};

    private final TyreLog data;
    private final Runnable onClose;
    private final TextView summary;
    private final EditText dateIn, kmIn, brandIn, notesIn;
    private final TextView[] typeBtn = new TextView[3];
    private final LinearLayout historyList, cols;
    /** 27/11 (chat B): promemoria a data e ora, al posto delle due colonne finché è aperto */
    private final ReminderEditor reminders;
    private final TextView remBtn;
    private int type = -1;
    /** cambio (data) su cui si è toccato «Togli» una volta: il secondo tocco lo toglie */
    private int armedDate = -1;

    static String typeName(int t) {
        return t >= 0 && t < TYPE_TEXT.length ? L.s(TYPE_TEXT[t]) : "—";
    }

    TyreLogView(Context c, TyreLog data, Runnable onClose) {
        super(c);
        this.data = data;
        this.onClose = onClose;
        // 26/11 (chat B): velo pieno, così sotto non si leggono più l'auto, le pressioni e la X della scheda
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

        // ---- titolo, treno montato, chiudi
        LinearLayout head = Ui.row(c);
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titles = Ui.column(c);
        TextView title = Ui.text(c, L.s(R.string.tyre_title), 17, SOFT, MyCarScreen.semi(c));
        title.setLetterSpacing(0.2f);
        titles.addView(title);
        summary = Ui.oneLine(Ui.text(c, "", 22, WHITE, Ui.MEDIUM));
        titles.addView(summary, Ui.margins(Ui.lp(-1, -2), 0, dp(4), 0, 0));
        head.addView(titles, Ui.lpWeight(0, -2, 1));
        remBtn = button(c, ReminderEditor.buttonText(c, Reminders.KIND_TYRES), false);
        remBtn.setOnClickListener(v -> toggleReminders());
        head.addView(remBtn, Ui.margins(new LinearLayout.LayoutParams(-2, dp(60)), dp(14), 0, 0, 0));
        // chiudi: X disegnata (il «✕» scritto non ci stava nel tasto e restava un cerchio vuoto)
        FrameLayout x = new FrameLayout(c);
        x.setBackground(Ui.round(CLOSE_BG, dp(30)));
        x.setClickable(true);
        x.setOnClickListener(v -> close());
        ImageView xi = new ImageView(c);
        xi.setImageResource(R.drawable.ic_close);
        xi.setColorFilter(WHITE);
        x.addView(xi, new FrameLayout.LayoutParams(dp(32), dp(32), Gravity.CENTER));
        head.addView(x, Ui.margins(new LinearLayout.LayoutParams(dp(60), dp(60)), dp(14), 0, 0, 0));
        panel.addView(head, Ui.lp(-1, -2));

        cols = Ui.row(c);
        panel.addView(cols, Ui.margins(Ui.lpWeight(-1, 0, 1), 0, dp(12), 0, 0));
        // promemoria: scelte rapide per le invernali (15 ottobre) e le estive (15 aprile), ogni anno
        List<ReminderEditor.Preset> presets = new ArrayList<>();
        presets.add(new ReminderEditor.Preset(typeName(TyreLog.WINTER) + " · 15/10", Reminders.nextOccurrence(10, 15),
                L.s(R.string.rem_text_winter), true));
        presets.add(new ReminderEditor.Preset(typeName(TyreLog.SUMMER) + " · 15/04", Reminders.nextOccurrence(4, 15),
                L.s(R.string.rem_text_summer), true));
        reminders = new ReminderEditor(c, Reminders.KIND_TYRES, presets,
                // con i promemoria aperti il pulsante resta «Indietro»; il numero si aggiorna alla chiusura
                this::reminderCountChanged);
        reminders.setVisibility(GONE);
        panel.addView(reminders, Ui.margins(Ui.lpWeight(-1, 0, 1), 0, dp(12), 0, 0));

        // ---- colonna sinistra: nuovo cambio
        LinearLayout left = Ui.column(c);
        cols.addView(left, new LinearLayout.LayoutParams(dp(760), -1));
        left.addView(label(c, L.s(R.string.tyre_new)));
        LinearLayout inRow = Ui.row(c);
        dateIn = field(c, L.s(R.string.tyre_date_hint), InputType.TYPE_CLASS_DATETIME | InputType.TYPE_DATETIME_VARIATION_DATE, 12);
        inRow.addView(dateIn, new LinearLayout.LayoutParams(dp(230), dp(58)));
        kmIn = field(c, "km", InputType.TYPE_CLASS_NUMBER, 7);
        inRow.addView(kmIn, Ui.margins(new LinearLayout.LayoutParams(dp(190), dp(58)), dp(12), 0, 0, 0));
        TextView today = button(c, L.s(R.string.tyre_today), false);
        today.setOnClickListener(v -> fillToday());
        inRow.addView(today, Ui.margins(new LinearLayout.LayoutParams(-2, dp(58)), dp(12), 0, 0, 0));
        left.addView(inRow, Ui.margins(Ui.lp(-2, -2), 0, dp(8), 0, 0));
        LinearLayout typeRow = Ui.row(c);
        for (int i = 0; i < 3; i++) {
            final int t = i;
            typeBtn[i] = button(c, typeName(i), false);
            typeBtn[i].setOnClickListener(v -> selectType(t));
            typeRow.addView(typeBtn[i], Ui.margins(new LinearLayout.LayoutParams(-2, dp(54)), i == 0 ? 0 : dp(12), 0, 0, 0));
        }
        left.addView(typeRow, Ui.margins(Ui.lp(-2, -2), 0, dp(12), 0, 0));
        brandIn = field(c, L.s(R.string.tyre_brand_hint), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS, 40);
        left.addView(brandIn, Ui.margins(new LinearLayout.LayoutParams(-1, dp(58)), 0, dp(12), 0, 0));
        notesIn = field(c, L.s(R.string.tyre_notes_hint), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, 80);
        left.addView(notesIn, Ui.margins(new LinearLayout.LayoutParams(-1, dp(58)), 0, dp(12), 0, 0));
        TextView save = button(c, L.s(R.string.tyre_save), true);
        save.setOnClickListener(v -> saveChange());
        left.addView(save, Ui.margins(new LinearLayout.LayoutParams(-2, dp(54)), 0, dp(12), 0, 0));

        // ---- colonna destra: storico dei cambi
        LinearLayout right = Ui.column(c);
        cols.addView(right, Ui.margins(Ui.lpWeight(0, -1, 1), dp(40), 0, 0, 0));
        right.addView(label(c, L.s(R.string.tyre_history)));
        ScrollView hs = new ScrollView(c);
        historyList = Ui.column(c);
        hs.addView(historyList, new ScrollView.LayoutParams(-1, -2));
        right.addView(hs, Ui.margins(Ui.lpWeight(-1, 0, 1), 0, dp(8), 0, 0));

        // proposta: oggi, km dell'auto e il tipo opposto a quello montato (estive ↔ invernali)
        fillToday();
        TyreLog.Entry cur = data.current();
        if (cur != null) selectType(cur.type == TyreLog.SUMMER ? TyreLog.WINTER : cur.type == TyreLog.WINTER ? TyreLog.SUMMER : cur.type);
        else selectType(-1);
        refresh();
    }

    private int dp(float v) { return Ui.dp(getContext(), v); }

    private static TextView label(Context c, String s) {
        TextView t = Ui.text(c, s, 15, SOFT, MyCarScreen.semi(c));
        t.setLetterSpacing(0.2f);
        return t;
    }

    private TextView button(Context c, String s, boolean accent) {
        TextView b = Ui.oneLine(Ui.text(c, s, 21, accent ? ON_TEXT : WHITE, Ui.MEDIUM));
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(24), 0, dp(24), 0);
        b.setBackground(Ui.round(accent ? ON : CHIP, dp(28)));
        return b;
    }

    private EditText field(Context c, String hint, int inputType, int maxLen) {
        EditText e = new EditText(c);
        e.setSingleLine(true);
        e.setInputType(inputType);
        e.setFilters(new InputFilter[]{new InputFilter.LengthFilter(maxLen)});
        e.setTextColor(WHITE);
        e.setHintTextColor(DIM);
        e.setTextSize(21);
        e.setHint(hint);
        e.setPadding(dp(22), 0, dp(22), 0);
        e.setBackground(Ui.round(CHIP, dp(16)));
        e.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_FULLSCREEN);
        e.setOnEditorActionListener((v, action, ev) -> {
            hideKeyboard();
            return true;
        });
        return e;
    }

    private void reminderCountChanged() {
        if (reminders.getVisibility() != VISIBLE) remBtn.setText(ReminderEditor.buttonText(getContext(), Reminders.KIND_TYRES));
    }

    /** apre o chiude i promemoria (al posto del registro) */
    private void toggleReminders() {
        boolean show = reminders.getVisibility() != VISIBLE;
        hideKeyboard();
        reminders.setVisibility(show ? VISIBLE : GONE);
        cols.setVisibility(show ? GONE : VISIBLE);
        remBtn.setText(show ? L.s(R.string.btn_back) : ReminderEditor.buttonText(getContext(), Reminders.KIND_TYRES));
    }

    private void fillToday() {
        dateIn.setText(Tagliando.dateShort(Tagliando.today()));
        int odo = EnergyMonitor.odometerKm();
        kmIn.setText(odo > 0 ? String.valueOf(odo) : "");
    }

    private void selectType(int t) {
        type = t;
        for (int i = 0; i < 3; i++) {
            boolean on = i == t;
            typeBtn[i].setBackground(Ui.round(on ? ON : CHIP, dp(28)));
            typeBtn[i].setTextColor(on ? ON_TEXT : WHITE);
        }
    }

    /** legge i campi e salva il cambio nel registro */
    private void saveChange() {
        int date = TagliandoView.parseDate(dateIn.getText().toString());
        if (!Tagliando.validDate(date)) {
            toast(L.s(R.string.tyre_bad_date));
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
            toast(odo > 0 ? L.f(R.string.tyre_bad_km_car, Tagliando.km(odo)) : L.s(R.string.tyre_bad_km));
            return;
        }
        if (type < 0) {
            toast(L.s(R.string.tyre_no_type));
            return;
        }
        if (!data.kmInOrder(date, k)) {
            toast(L.s(R.string.tyre_km_order));
            return;
        }
        data.add(date, k, type, brandIn.getText().toString(), notesIn.getText().toString());
        hideKeyboard();
        brandIn.setText("");
        notesIn.setText("");
        toast(L.s(R.string.tyre_saved));
        refresh();
    }

    private void refresh() {
        List<TyreLog.Entry> list = data.history();
        if (list.isEmpty()) summary.setText(L.s(R.string.tyre_summary_none));
        else {
            TyreLog.Entry e = list.get(0);
            String set = e.brand.isEmpty() ? typeName(e.type) : typeName(e.type) + " " + e.brand;
            int km = TyreLog.kmDriven(list, 0);
            summary.setText(km >= 0 ? L.f(R.string.tyre_summary, set, Tagliando.dateText(e.date), Tagliando.km(km))
                    : L.f(R.string.tyre_summary_nokm, set, Tagliando.dateText(e.date)));
        }
        fillHistory(list);
    }

    private void fillHistory(List<TyreLog.Entry> list) {
        Context c = getContext();
        historyList.removeAllViews();
        if (list.isEmpty()) {
            historyList.addView(Ui.text(c, L.s(R.string.tyre_empty), 20, DIM, Ui.REGULAR), Ui.margins(Ui.lp(-1, -2), 0, dp(10), 0, 0));
            return;
        }
        for (int i = 0; i < list.size(); i++) {
            TyreLog.Entry e = list.get(i);
            LinearLayout r = Ui.row(c);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(dp(22), 0, dp(10), 0);
            r.setBackground(Ui.round(CHIP, dp(18)));
            // data e tipo, sotto marca, km del cambio e note
            LinearLayout txt = Ui.column(c);
            txt.addView(Ui.oneLine(Ui.text(c, Tagliando.dateText(e.date) + " · " + typeName(e.type), 21, WHITE, MyCarScreen.medium(c))));
            StringBuilder sub = new StringBuilder();
            if (!e.brand.isEmpty()) sub.append(e.brand).append(" · ");
            sub.append(L.f(R.string.tyre_at_km, Tagliando.km(e.km)));
            if (!e.notes.isEmpty()) sub.append(" · ").append(e.notes);
            txt.addView(Ui.oneLine(Ui.text(c, sub.toString(), 17, SOFT, Ui.REGULAR)));
            r.addView(txt, Ui.lpWeight(0, -2, 1));
            // km fatti da questo treno (quello montato: fino a oggi)
            LinearLayout kmBox = Ui.column(c);
            kmBox.setGravity(Gravity.END);
            int km = TyreLog.kmDriven(list, i);
            kmBox.addView(Ui.oneLine(Ui.text(c, km >= 0 ? Tagliando.km(km) : "—", 22, WHITE, MyCarScreen.medium(c))));
            if (i == 0) kmBox.addView(Ui.oneLine(Ui.text(c, L.s(R.string.tyre_in_use), 15, ON, MyCarScreen.semi(c))));
            r.addView(kmBox, Ui.margins(Ui.lp(-2, -2), dp(12), 0, dp(14), 0));
            final int d = e.date;
            boolean armed = d == armedDate;
            TextView del = button(c, L.s(armed ? R.string.tyre_confirm : R.string.tyre_remove), armed);
            del.setOnClickListener(v -> {
                if (armedDate == d) {
                    armedDate = -1;
                    data.remove(d);
                } else armedDate = d;
                refresh();
            });
            r.addView(del, new LinearLayout.LayoutParams(-2, dp(46)));
            historyList.addView(r, Ui.margins(new LinearLayout.LayoutParams(-1, dp(68)), 0, i == 0 ? 0 : dp(8), 0, 0));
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
        hideKeyboard();
        if (onClose != null) onClose.run();
    }
}

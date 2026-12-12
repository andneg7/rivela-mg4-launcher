package com.mg4.launcher.ui;

import android.content.Context;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.mg4.launcher.L;
import com.mg4.launcher.R;
import com.mg4.launcher.svc.EnergyMonitor;
import com.mg4.launcher.svc.KmReminder;
import com.mg4.launcher.svc.Reminders;
import com.mg4.launcher.svc.Tagliando;

import java.util.ArrayList;
import java.util.List;

/**
 * Promemoria a data e ora dentro un pannello della scheda «La tua MG4» (27/11/2026, chat B): usato da «Cambio gomme»
 * ({@link TyreLogView}) e da «Tagliando» ({@link TagliandoView}), ognuno con il suo tipo ({@link Reminders#KIND_TYRES},
 * {@link Reminders#KIND_SERVICE}). A sinistra il nuovo promemoria: data, ora, «Ogni anno», scelte rapide che riempiono
 * data e testo, testo facoltativo, «Salva promemoria». A destra quelli salvati, con quanto manca e «Togli» (due tocchi).
 * All'ora scelta l'avviso lo mostra {@link ReminderPopup}. Stessi colori e misure dei pannelli gomme e tagliando.
 */
final class ReminderEditor extends LinearLayout {
    private static final int SOFT = 0xFFB9CDEB, WHITE = 0xFFFFFFFF, DIM = 0x80FFFFFF;
    private static final int ON = 0xFF6EDCFF, ON_TEXT = 0xFF06223A, CHIP = 0x24FFFFFF;
    private static final int DEFAULT_MINUTE = 9 * 60;   // le 9:00
    private static final long DAY_MS = 24 * 60 * 60 * 1000L;

    /** scelta rapida: riempie data, testo e «Ogni anno» */
    static final class Preset {
        final String label, text;
        final int date;
        final boolean yearly;

        Preset(String label, int date, String text, boolean yearly) {
            this.label = label;
            this.date = date;
            this.text = text;
            this.yearly = yearly;
        }
    }

    private final String kind;
    private final Reminders data;
    private final EditText dateIn, timeIn, textIn;
    private final TextView yearlyBtn;
    private final LinearLayout list;
    private final Runnable onChange;
    private boolean yearly;
    // 11/12 (l'utente): promemoria a km (inversione gomme), solo nel pannello Cambio gomme
    private EditText kmEvery, kmFrom;
    private TextView kmStatus, kmDone, kmOff;
    /** promemoria su cui si è toccato «Togli» una volta: il secondo tocco lo toglie */
    private long armedId = -1;

    /** {@code onChange}: dopo ogni salvataggio o rimozione (es. per il numero sul pulsante «Promemoria») */
    ReminderEditor(Context c, String kind, List<Preset> presets, Runnable onChange) {
        super(c);
        this.kind = kind;
        this.onChange = onChange;
        data = Reminders.get(c);
        setOrientation(HORIZONTAL);

        // ---- sinistra: nuovo promemoria
        LinearLayout left = Ui.column(c);
        addView(left, new LayoutParams(dp(760), -1));
        left.addView(label(c, L.s(R.string.rem_new)));
        LinearLayout inRow = Ui.row(c);
        dateIn = field(c, L.s(R.string.tyre_date_hint), InputType.TYPE_CLASS_DATETIME | InputType.TYPE_DATETIME_VARIATION_DATE, 12);
        inRow.addView(dateIn, new LayoutParams(dp(230), dp(58)));
        timeIn = field(c, L.s(R.string.rem_time_hint), InputType.TYPE_CLASS_DATETIME | InputType.TYPE_DATETIME_VARIATION_TIME, 5);
        inRow.addView(timeIn, Ui.margins(new LayoutParams(dp(150), dp(58)), dp(12), 0, 0, 0));
        yearlyBtn = button(c, L.s(R.string.rem_yearly), false);
        yearlyBtn.setOnClickListener(v -> setYearly(!yearly));
        inRow.addView(yearlyBtn, Ui.margins(new LayoutParams(-2, dp(58)), dp(12), 0, 0, 0));
        left.addView(inRow, Ui.margins(Ui.lp(-2, -2), 0, dp(8), 0, 0));
        textIn = field(c, L.s(R.string.rem_text_hint), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, 80);
        LinearLayout presetRow = Ui.row(c);
        for (Preset p : presets) {
            TextView b = button(c, p.label, false);
            b.setOnClickListener(v -> {
                dateIn.setText(Tagliando.dateShort(p.date));
                timeIn.setText(Reminders.timeText(DEFAULT_MINUTE));
                textIn.setText(p.text);
                setYearly(p.yearly);
            });
            presetRow.addView(b, Ui.margins(new LayoutParams(-2, dp(54)), presetRow.getChildCount() == 0 ? 0 : dp(12), 0, 0, 0));
        }
        left.addView(presetRow, Ui.margins(Ui.lp(-2, -2), 0, dp(12), 0, 0));
        left.addView(textIn, Ui.margins(new LayoutParams(-1, dp(58)), 0, dp(12), 0, 0));
        TextView save = button(c, L.s(R.string.rem_save), true);
        save.setOnClickListener(v -> save());
        left.addView(save, Ui.margins(new LayoutParams(-2, dp(54)), 0, dp(12), 0, 0));
        left.addView(Ui.text(c, L.s(R.string.rem_explain), 17, DIM, Ui.REGULAR), Ui.margins(Ui.lp(-1, -2), 0, dp(10), 0, 0));

        // ---- destra: promemoria salvati
        LinearLayout right = Ui.column(c);
        addView(right, Ui.margins(Ui.lpWeight(0, -1, 1), dp(40), 0, 0, 0));
        right.addView(label(c, L.s(R.string.rem_list)));
        ScrollView sv = new ScrollView(c);
        list = Ui.column(c);
        sv.addView(list, new ScrollView.LayoutParams(-1, -2));
        right.addView(sv, Ui.margins(Ui.lpWeight(-1, 0, 1), 0, dp(8), 0, 0));

        if (Reminders.KIND_TYRES.equals(kind)) buildKm(c, right);
        reset();
        fill();
    }

    /** blocco «Promemoria km» sotto l'elenco: ogni N km da un certo km, stato, «Fatto» e «Togli» */
    private void buildKm(Context c, LinearLayout right) {
        right.addView(label(c, L.s(R.string.rem_km_title)), Ui.margins(Ui.lp(-2, -2), 0, dp(10), 0, 0));
        LinearLayout row = Ui.row(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        kmEvery = field(c, L.s(R.string.rem_km_every_hint), InputType.TYPE_CLASS_NUMBER, 6);
        row.addView(kmEvery, new LayoutParams(dp(190), dp(54)));
        kmFrom = field(c, L.s(R.string.rem_km_from_hint), InputType.TYPE_CLASS_NUMBER, 7);
        row.addView(kmFrom, Ui.margins(new LayoutParams(dp(230), dp(54)), dp(12), 0, 0, 0));
        TextView save = button(c, L.s(R.string.rem_km_save), true);
        save.setOnClickListener(v -> saveKm());
        row.addView(save, Ui.margins(new LayoutParams(-2, dp(54)), dp(12), 0, 0, 0));
        right.addView(row, Ui.margins(Ui.lp(-2, -2), 0, dp(8), 0, 0));
        LinearLayout st = Ui.row(c);
        st.setGravity(Gravity.CENTER_VERTICAL);
        kmStatus = Ui.oneLine(Ui.text(c, "", 19, SOFT, Ui.REGULAR));
        st.addView(kmStatus, Ui.lpWeight(0, -2, 1));
        kmDone = button(c, L.s(R.string.rem_km_done), true);
        kmDone.setOnClickListener(v -> {
            KmReminder.get(getContext()).done(EnergyMonitor.odometerKm());
            toast(L.s(R.string.rem_km_done_toast));
            fillKm();
        });
        st.addView(kmDone, Ui.margins(new LayoutParams(-2, dp(46)), dp(12), 0, 0, 0));
        kmOff = button(c, L.s(R.string.tyre_remove), false);
        kmOff.setOnClickListener(v -> {
            KmReminder.get(getContext()).clear();
            fillKm();
        });
        st.addView(kmOff, Ui.margins(new LayoutParams(-2, dp(46)), dp(12), 0, 0, 0));
        right.addView(st, Ui.margins(Ui.lp(-1, -2), 0, dp(8), 0, 0));
        fillKm();
    }

    private void saveKm() {
        int every = parseKm(kmEvery.getText().toString());
        if (every < 500) {
            toast(L.s(R.string.rem_km_bad_every));
            return;
        }
        int odo = EnergyMonitor.odometerKm();
        int from = parseKm(kmFrom.getText().toString());
        if (from < 0) from = odo;   // vuoto: si parte dai km di oggi
        if (from <= 0) {
            toast(L.s(R.string.rem_km_bad_from));
            return;
        }
        KmReminder.get(getContext()).set(every, from);
        hideKeyboard();
        toast(L.s(R.string.rem_saved));
        fillKm();
    }

    /** «10000», «10.000», «10 000» → km; -1 se vuoto o non si capisce */
    private static int parseKm(String s) {
        String d = s.replaceAll("[^0-9]", "");
        if (d.isEmpty() || d.length() > 7) return -1;
        return Integer.parseInt(d);
    }

    /** aggiorna i campi e la riga di stato: «Prossima a 52.300 km · mancano 8.400 km» */
    private void fillKm() {
        KmReminder k = KmReminder.get(getContext());
        int odo = EnergyMonitor.odometerKm();
        boolean on = k.active();
        kmEvery.setText(String.valueOf(on ? k.interval() : KmReminder.DEFAULT_INTERVAL));
        kmFrom.setText(on ? String.valueOf(k.base()) : odo > 0 ? String.valueOf(odo) : "");
        kmDone.setVisibility(on ? VISIBLE : GONE);
        kmOff.setVisibility(on ? VISIBLE : GONE);
        if (!on) {
            kmStatus.setText(L.s(R.string.rem_km_off));
            return;
        }
        int left = k.remaining(odo);
        String s = L.f(R.string.rem_km_next, Tagliando.km(k.dueKm()));
        if (left != Integer.MIN_VALUE) s += " · " + (left <= 0 ? L.s(R.string.rem_km_over) : L.f(R.string.rem_km_left, Tagliando.km(left)));
        kmStatus.setText(s);
    }

    /** promemoria di questo tipo, il prossimo per primo */
    static List<Reminders.Entry> of(Context c, String kind) {
        List<Reminders.Entry> out = new ArrayList<>();
        for (Reminders.Entry e : Reminders.get(c).all()) if (e.kind.equals(kind)) out.add(e);
        return out;
    }

    /** testo del pulsante che apre i promemoria: «Promemoria» o «Promemoria (2)» */
    static String buttonText(Context c, String kind) {
        int n = of(c, kind).size();
        return n > 0 ? L.s(R.string.rem_button) + " (" + n + ")" : L.s(R.string.rem_button);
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

    private void setYearly(boolean on) {
        yearly = on;
        yearlyBtn.setBackground(Ui.round(on ? ON : CHIP, dp(28)));
        yearlyBtn.setTextColor(on ? ON_TEXT : WHITE);
    }

    /** campi vuoti: oggi alle 9:00, una volta sola */
    private void reset() {
        dateIn.setText(Tagliando.dateShort(Tagliando.today()));
        timeIn.setText(Reminders.timeText(DEFAULT_MINUTE));
        textIn.setText("");
        setYearly(false);
    }

    /** «9», «9:30», «09.30», «930» → minuto del giorno; -1 se non si capisce */
    static int parseTime(String s) {
        String t = s.trim();
        if (t.isEmpty()) return -1;
        try {
            int h, m;
            String[] p = t.split("[:.,\\s]+");
            if (p.length == 2) {
                h = Integer.parseInt(p[0]);
                m = Integer.parseInt(p[1]);
            } else if (p.length == 1 && t.length() <= 2) {
                h = Integer.parseInt(t);
                m = 0;
            } else if (p.length == 1 && t.length() <= 4) {
                h = Integer.parseInt(t.substring(0, t.length() - 2));
                m = Integer.parseInt(t.substring(t.length() - 2));
            } else return -1;
            return h >= 0 && h < 24 && m >= 0 && m < 60 ? h * 60 + m : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private void save() {
        int date = TagliandoView.parseDate(dateIn.getText().toString());
        if (!Reminders.validDate(date)) {
            toast(L.s(R.string.rem_bad_date));
            return;
        }
        int minute = parseTime(timeIn.getText().toString());
        if (minute < 0) {
            toast(L.s(R.string.rem_bad_time));
            return;
        }
        if (Reminders.at(date, minute) <= System.currentTimeMillis()) {
            toast(L.s(R.string.rem_past));
            return;
        }
        if (!data.add(date, minute, yearly, kind, textIn.getText().toString())) {
            toast(L.s(R.string.rem_duplicate));
            return;
        }
        hideKeyboard();
        reset();
        toast(L.s(R.string.rem_saved));
        fill();
        if (onChange != null) onChange.run();
    }

    private void fill() {
        Context c = getContext();
        list.removeAllViews();
        List<Reminders.Entry> items = of(c, kind);
        if (items.isEmpty()) {
            list.addView(Ui.text(c, L.s(R.string.rem_empty), 20, DIM, Ui.REGULAR), Ui.margins(Ui.lp(-1, -2), 0, dp(10), 0, 0));
            return;
        }
        long now = System.currentTimeMillis();
        for (int i = 0; i < items.size(); i++) {
            Reminders.Entry e = items.get(i);
            LinearLayout r = Ui.row(c);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(dp(22), 0, dp(10), 0);
            r.setBackground(Ui.round(CHIP, dp(18)));
            // data e ora (e «ogni anno»), sotto il testo
            LinearLayout txt = Ui.column(c);
            String when = Tagliando.dateText(e.date) + " · " + e.timeText();
            if (e.yearly) when += " · " + L.s(R.string.rem_yearly).toLowerCase();
            txt.addView(Ui.oneLine(Ui.text(c, when, 21, WHITE, MyCarScreen.medium(c))));
            txt.addView(Ui.oneLine(Ui.text(c, e.text.isEmpty() ? defaultText(kind) : e.text, 17, SOFT, Ui.REGULAR)));
            r.addView(txt, Ui.lpWeight(0, -2, 1));
            // quanto manca (o «adesso», o «rinviato»)
            TextView left = Ui.oneLine(Ui.text(c, leftText(e, now), 19, e.showAt() <= now ? ON : WHITE, MyCarScreen.medium(c)));
            r.addView(left, Ui.margins(Ui.lp(-2, -2), dp(12), 0, dp(14), 0));
            final long id = e.id;
            boolean armed = id == armedId;
            TextView del = button(c, L.s(armed ? R.string.tyre_confirm : R.string.tyre_remove), armed);
            del.setOnClickListener(v -> {
                if (armedId == id) {
                    armedId = -1;
                    data.remove(id);
                    if (onChange != null) onChange.run();
                } else armedId = id;
                fill();
            });
            r.addView(del, new LayoutParams(-2, dp(46)));
            list.addView(r, Ui.margins(new LayoutParams(-1, dp(68)), 0, i == 0 ? 0 : dp(8), 0, 0));
        }
    }

    /** «tra 17 giorni», «domani», «oggi», «adesso», «rinviato» */
    private static String leftText(Reminders.Entry e, long now) {
        long at = e.showAt();
        if (at <= now) return L.s(R.string.rem_now);
        if (e.snoozeUntil > e.dueAt()) return L.s(R.string.rem_snoozed);
        long days = (Reminders.tomorrowStart(at - DAY_MS) - Reminders.tomorrowStart(now - DAY_MS) + DAY_MS / 2) / DAY_MS;
        if (days <= 0) return L.s(R.string.rem_today);
        if (days == 1) return L.s(R.string.rem_tomorrow_short);
        return L.f(R.string.rem_in_days, (int) days);
    }

    /** testo quando non se ne scrive uno */
    static String defaultText(String kind) {
        return L.s(Reminders.KIND_SERVICE.equals(kind) ? R.string.rem_default_service : R.string.rem_default_tyres);
    }

    private void toast(String s) {
        Toast.makeText(getContext(), s, Toast.LENGTH_LONG).show();
    }

    void hideKeyboard() {
        InputMethodManager im = (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (im != null) im.hideSoftInputFromWindow(getWindowToken(), 0);
        clearFocus();
    }
}

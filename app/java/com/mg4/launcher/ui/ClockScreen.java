package com.mg4.launcher.ui;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.Resources;
import android.content.res.XmlResourceParser;
import android.icu.text.TimeZoneNames;
import android.icu.util.ULocale;
import android.provider.Settings;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.format.DateFormat;
import android.text.style.RelativeSizeSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.mg4.launcher.svc.Diag;
import com.mg4.launcher.svc.MgClock;

import org.xmlpull.v1.XmlPullParser;

import java.text.Collator;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.TimeZone;

/**
 * «Ora e data» (21/12/2026, l'utente): si apre toccando l'orologio della home, al posto delle schede (la barra resta).
 * Ora automatica, formato 24 ore, ora, data e fuso, come le impostazioni MG, tramite {@link MgClock}. Con l'ora
 * automatica ora, data e fuso restano in grigio (li dà l'auto).
 */
final class ClockScreen extends LinearLayout {
    private static final int BLUE = 0xFF2F7BFF, GREEN = 0xFF34C77B, ORANGE = 0xFFFFAA3C;
    /** i tocchi di seguito si mandano all'auto una volta sola, dopo questa pausa */
    private static final long SEND_AFTER_MS = 800;
    /** tempo dato all'auto per applicare l'ora prima di rileggere quella di sistema (il quadro risponde dopo ~1 s) */
    private static final long SETTLE_MS = 2500;
    private static final String MG_SETTINGS = "com.saicmotor.hmi.systemsettings";
    /** se l'elenco delle impostazioni MG non si legge */
    private static final String[] ZONES_FALLBACK = {"Europe/Amsterdam", "Europe/Andorra", "Europe/Athens",
            "Europe/Belgrade", "Europe/Berlin", "Europe/Brussels", "Europe/Bucharest", "Europe/Budapest",
            "Europe/Copenhagen", "Europe/Dublin", "Europe/Helsinki", "Europe/Kiev", "Europe/Lisbon", "Europe/London",
            "Europe/Luxembourg", "Europe/Madrid", "Europe/Malta", "Europe/Moscow", "Europe/Oslo", "Europe/Paris",
            "Europe/Prague", "Europe/Riga", "Europe/Rome", "Europe/Sofia", "Europe/Stockholm", "Europe/Tallinn",
            "Europe/Tirane", "Europe/Vienna", "Europe/Vilnius", "Europe/Warsaw", "Europe/Zurich"};

    private static final int HOUR = 0, MINUTE = 1, DAY = 2, MONTH = 3, YEAR = 4;

    private final Theme t;
    private final MgClock mg;

    private final TextView bigTime, longDate, zoneLine, source, lockNote, zoneButton;
    private final TextView[] values = new TextView[5];
    private final View[] arrows = new View[10];
    private final View[] dimmed = new View[3];
    private Toggle autoToggle, hourToggle;
    private final LinearLayout editor, zonePanel;
    private GridView zoneGrid;
    private ArrayList<Zone> zones;
    private TimeZoneNames zoneNames;

    /** ora che si sta componendo con le frecce (null = quella di sistema) */
    private Calendar draft;
    private boolean unsent;
    private boolean receiving;

    private final Runnable send = this::sendDraft;
    private final Runnable settle = () -> {
        draft = null;
        refresh();
    };
    private final BroadcastReceiver timeChanged = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            refresh();
        }
    };

    ClockScreen(Context c, Theme t, Runnable close) {
        super(c);
        this.t = t;
        mg = new MgClock(c, this::refresh);
        setOrientation(VERTICAL);
        setPadding(0, 0, 0, dp(16));

        // --- testata: indietro, titolo, avviso dell'ora automatica ---
        LinearLayout head = Ui.row(c);
        head.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout back = Ui.iconButton(c, t, com.mg4.launcher.R.drawable.ic_chev_left, t.text, t.chip, Math.round(60 / Ui.K),
                Math.round(32 / Ui.K), 18 / Ui.K, tr("Indietro", "Back"), v -> close.run());
        head.addView(back);
        head.addView(Ui.text(c, tr("Ora e data", "Time and date"), 34, t.text, Ui.MEDIUM),
                Ui.margins(new LayoutParams(-2, -2), dp(24), 0, 0, 0));
        head.addView(new View(c), Ui.lpWeight(0, 1, 1));
        lockNote = Ui.text(c, tr("Con l'ora automatica non si cambiano", "Not editable while time is automatic"),
                26, t.sub, Ui.REGULAR);
        head.addView(lockNote);
        addView(head, new LayoutParams(-1, dp(60)));

        LinearLayout body = Ui.row(c);
        addView(body, Ui.margins(new LayoutParams(-1, 0, 1), 0, dp(12), 0, 0));

        // --- riquadro sinistro: orologio grande ---
        LinearLayout left = Ui.column(c);
        left.setGravity(Gravity.CENTER);
        left.setBackground(Ui.panelBg(t, dp(28)));
        bigTime = Ui.text(c, "", 160, t.text, Ui.LIGHT);
        left.addView(bigTime, new LayoutParams(-2, -2));
        longDate = Ui.text(c, "", 36, t.text, Ui.REGULAR);
        left.addView(longDate, Ui.margins(new LayoutParams(-2, -2), 0, dp(20), 0, 0));
        zoneLine = Ui.text(c, "", 28, t.sub, Ui.REGULAR);
        left.addView(zoneLine, Ui.margins(new LayoutParams(-2, -2), 0, dp(14), 0, 0));
        source = Ui.text(c, "", 26, t.text, Ui.MEDIUM);
        source.setGravity(Gravity.CENTER);
        source.setBackground(Ui.round(t.chip, dp(28)));
        source.setPadding(dp(24), 0, dp(24), 0);
        source.setCompoundDrawablePadding(dp(12));
        left.addView(source, Ui.margins(new LayoutParams(-2, dp(56)), 0, dp(32), 0, 0));
        body.addView(left, new LayoutParams(dp(640), -1));

        // --- riquadro destro ---
        LinearLayout right = Ui.column(c);
        right.setBackground(Ui.panelBg(t, dp(28)));
        right.setPadding(dp(24), dp(12), dp(24), dp(12));
        body.addView(right, Ui.margins(Ui.lpWeight(0, -1, 1), dp(24), 0, 0, 0));

        LinearLayout toggles = Ui.row(c);
        autoToggle = new Toggle(c, tr("Ora automatica", "Automatic time"), () -> {
            if (!mg.ready()) return;
            boolean on = !automatic();
            flush();
            mg.setAutomatic(on);
            autoToggle.set(on);
            applyLock(on);
            later();
        });
        toggles.addView(autoToggle, Ui.lpWeight(0, -1, 1));
        hourToggle = new Toggle(c, tr("Formato 24 ore", "24-hour format"), () -> {
            if (!mg.ready()) return;
            boolean on = !DateFormat.is24HourFormat(getContext());
            mg.set24Hour(on);
            hourToggle.set(on);
            later();
        });
        toggles.addView(hourToggle, Ui.margins(Ui.lpWeight(0, -1, 1), dp(24), 0, 0, 0));
        right.addView(toggles, new LayoutParams(-1, dp(68)));

        FrameLayout lower = new FrameLayout(c);
        right.addView(lower, Ui.margins(new LayoutParams(-1, 0, 1), 0, dp(8), 0, 0));
        editor = Ui.column(c);
        lower.addView(editor, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout labels = Ui.row(c);
        TextView timeLabel = Ui.text(c, tr("Ora", "Time"), 26, t.sub, Ui.REGULAR);
        labels.addView(timeLabel, new LayoutParams(dp(452), -2));
        labels.addView(Ui.text(c, tr("Data", "Date"), 26, t.sub, Ui.REGULAR));
        editor.addView(labels, new LayoutParams(-1, dp(36)));

        LinearLayout steppers = Ui.row(c);
        steppers.addView(stepper(c, HOUR), new LayoutParams(dp(170), -2));
        TextView colon = Ui.text(c, ":", 56, t.text, Ui.REGULAR);
        colon.setGravity(Gravity.CENTER);
        steppers.addView(colon, new LayoutParams(dp(32), dp(196)));
        steppers.addView(stepper(c, MINUTE), new LayoutParams(dp(170), -2));
        steppers.addView(stepper(c, DAY), Ui.margins(new LayoutParams(dp(170), -2), dp(80), 0, 0, 0));
        steppers.addView(stepper(c, MONTH), Ui.margins(new LayoutParams(dp(250), -2), dp(16), 0, 0, 0));
        steppers.addView(stepper(c, YEAR), Ui.margins(new LayoutParams(dp(200), -2), dp(16), 0, 0, 0));
        editor.addView(steppers, Ui.margins(new LayoutParams(-1, -2), 0, dp(4), 0, 0));

        zoneButton = Ui.text(c, "", 32, t.text, Ui.MEDIUM);
        Ui.oneLine(zoneButton);
        zoneButton.setGravity(Gravity.CENTER_VERTICAL);
        zoneButton.setPadding(dp(28), 0, dp(28), 0);
        zoneButton.setBackground(Ui.pressable(c, t.chip, 24, t));
        zoneButton.setClickable(true);
        zoneButton.setOnClickListener(v -> {
            if (mg.ready() && !automatic()) showZones(true);
        });
        editor.addView(zoneButton, Ui.margins(new LayoutParams(-1, dp(80)), 0, dp(14), 0, 0));
        dimmed[0] = labels;
        dimmed[1] = steppers;
        dimmed[2] = zoneButton;

        zonePanel = Ui.column(c);
        zonePanel.setVisibility(GONE);
        lower.addView(zonePanel, new FrameLayout.LayoutParams(-1, -1));
        refresh();
    }

    // ------------------------------------------------------------------ frecce

    private LinearLayout stepper(Context c, int field) {
        LinearLayout col = Ui.column(c);
        col.addView(arrow(c, field, +1), new LayoutParams(-1, dp(64)));
        TextView value = Ui.text(c, "", 48, t.text, Ui.MEDIUM);
        value.setGravity(Gravity.CENTER);
        Ui.oneLine(value);
        values[field] = value;
        col.addView(value, new LayoutParams(-1, dp(68)));
        col.addView(arrow(c, field, -1), new LayoutParams(-1, dp(64)));
        return col;
    }

    private View arrow(Context c, int field, int step) {
        FrameLayout b = new FrameLayout(c);
        b.setBackground(Ui.pressable(c, t.chip, 20, t));
        View icon = Ui.icon(c, com.mg4.launcher.R.drawable.ic_chev_right, t.text, 40);
        icon.setRotation(step > 0 ? -90 : 90);
        b.addView(icon, new FrameLayout.LayoutParams(dp(40), dp(40), Gravity.CENTER));
        b.setClickable(true);
        b.setContentDescription((step > 0 ? "+ " : "− ") + field);
        b.setOnClickListener(v -> step(field, step));
        arrows[field * 2 + (step > 0 ? 0 : 1)] = b;
        return b;
    }

    private void step(int field, int step) {
        if (!mg.ready() || automatic()) return;
        removeCallbacks(settle);
        if (draft == null) {
            draft = Calendar.getInstance();
            draft.set(Calendar.SECOND, 0);
        }
        switch (field) {
            case HOUR: draft.roll(Calendar.HOUR_OF_DAY, step); break;
            case MINUTE: draft.roll(Calendar.MINUTE, step); break;
            case DAY: draft.roll(Calendar.DAY_OF_MONTH, step); break;
            case MONTH: draft.roll(Calendar.MONTH, step); break;
            default:
                int year = draft.get(Calendar.YEAR) + step;
                if (year < 2026 || year > 2099) return;
                draft.add(Calendar.YEAR, step);
                break;
        }
        unsent = true;
        removeCallbacks(send);
        postDelayed(send, SEND_AFTER_MS);
        refresh();
    }

    private void sendDraft() {
        if (draft == null || !unsent) return;
        unsent = false;
        mg.setTime(draft.getTimeInMillis());
        later();
    }

    /** manda subito l'ora ancora in attesa (chiusura della schermata, ora automatica) */
    private void flush() {
        removeCallbacks(send);
        sendDraft();
        removeCallbacks(settle);
        draft = null;
    }

    private void later() {
        removeCallbacks(settle);
        postDelayed(settle, SETTLE_MS);
    }

    // ------------------------------------------------------------------ fuso orario

    private static final class Zone {
        final String id, name;

        Zone(String id, String name) {
            this.id = id;
            this.name = name;
        }
    }

    private String cityName(String id) {
        if (zoneNames == null) zoneNames = TimeZoneNames.getInstance(ULocale.forLocale(com.mg4.launcher.L.locale()));
        String n = zoneNames.getExemplarLocationName(id);
        return n != null ? n : id.substring(id.lastIndexOf('/') + 1).replace('_', ' ');
    }

    private static String offset(TimeZone z, long at) {
        int min = z.getOffset(at) / 60000;
        return String.format(java.util.Locale.ROOT, "GMT%c%02d:%02d", min < 0 ? '-' : '+', Math.abs(min) / 60,
                Math.abs(min) % 60);
    }

    /** gli stessi fusi dell'app Impostazioni MG (res/xml/timezone_config), ordinati per città */
    private ArrayList<Zone> loadZones() {
        LinkedHashSet<String> ids = new LinkedHashSet<>();
        XmlResourceParser p = null;
        try {
            Resources r = getContext().getPackageManager().getResourcesForApplication(MG_SETTINGS);
            p = r.getXml(r.getIdentifier("timezone_config", "xml", MG_SETTINGS));
            for (int e = p.next(); e != XmlPullParser.END_DOCUMENT; e = p.next()) {
                if (e != XmlPullParser.START_TAG) continue;
                String id = p.getAttributeValue(null, "id");
                if (id != null) ids.add(id);
            }
        } catch (Exception e) {
            Diag.put("ora.fusi", "elenco MG non letto: " + e);
        } finally {
            if (p != null) p.close();
        }
        if (ids.isEmpty()) Collections.addAll(ids, ZONES_FALLBACK);
        ArrayList<Zone> list = new ArrayList<>(ids.size());
        for (String id : ids) list.add(new Zone(id, cityName(id)));
        final Collator order = Collator.getInstance(com.mg4.launcher.L.locale());
        list.sort((a, b) -> order.compare(a.name, b.name));
        return list;
    }

    private void showZones(boolean on) {
        if (on && zoneGrid == null) buildZones();
        zonePanel.setVisibility(on ? VISIBLE : GONE);
        editor.setVisibility(on ? GONE : VISIBLE);
        if (!on) return;
        String cur = TimeZone.getDefault().getID();
        ((BaseAdapter) zoneGrid.getAdapter()).notifyDataSetChanged();
        for (int i = 0; i < zones.size(); i++) {
            if (zones.get(i).id.equals(cur)) {
                final int at = i;
                zoneGrid.post(() -> zoneGrid.setSelection(at));
                break;
            }
        }
    }

    private void buildZones() {
        Context c = getContext();
        zones = loadZones();
        LinearLayout head = Ui.row(c);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(Ui.text(c, tr("Scegli il fuso orario  ·  scorri per gli altri", "Choose time zone  ·  swipe for more"),
                28, t.text, Ui.MEDIUM), Ui.lpWeight(0, -2, 1));
        TextView close = Ui.text(c, tr("Chiudi", "Close"), 26, t.text, Ui.MEDIUM);
        close.setGravity(Gravity.CENTER);
        close.setBackground(Ui.pressable(c, t.chip, 24, t));
        close.setClickable(true);
        close.setOnClickListener(v -> showZones(false));
        head.addView(close, new LayoutParams(dp(160), dp(56)));
        zonePanel.addView(head, new LayoutParams(-1, dp(56)));

        zoneGrid = new GridView(c);
        zoneGrid.setNumColumns(2);
        zoneGrid.setHorizontalSpacing(dp(24));
        zoneGrid.setVerticalSpacing(dp(12));
        zoneGrid.setSelector(android.R.color.transparent);
        zoneGrid.setAdapter(new BaseAdapter() {
            @Override
            public int getCount() {
                return zones.size();
            }

            @Override
            public Object getItem(int i) {
                return zones.get(i);
            }

            @Override
            public long getItemId(int i) {
                return i;
            }

            @Override
            public View getView(int i, View old, ViewGroup parent) {
                LinearLayout row = (LinearLayout) old;
                if (row == null) {
                    row = Ui.row(getContext());
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(dp(28), 0, dp(28), 0);
                    row.setLayoutParams(new AbsListView.LayoutParams(-1, dp(84)));
                    TextView name = Ui.text(getContext(), "", 30, t.text, Ui.MEDIUM);
                    Ui.oneLine(name);
                    row.addView(name, Ui.lpWeight(0, -2, 1));
                    row.addView(Ui.text(getContext(), "", 26, t.sub, Ui.REGULAR),
                            Ui.margins(new LayoutParams(-2, -2), dp(16), 0, 0, 0));
                }
                Zone z = zones.get(i);
                boolean sel = z.id.equals(TimeZone.getDefault().getID());
                TextView name = (TextView) row.getChildAt(0), off = (TextView) row.getChildAt(1);
                name.setText(z.name);
                off.setText(offset(TimeZone.getTimeZone(z.id), System.currentTimeMillis()));
                name.setTextColor(sel ? 0xFF3C286E : t.text);
                off.setTextColor(sel ? 0xFF3C286E : t.sub);
                row.setBackground(Ui.round(sel ? 0xFFFFFFFF : t.chip, dp(24)));
                return row;
            }
        });
        zoneGrid.setOnItemClickListener((parent, view, i, id) -> {
            flush();
            mg.setTimeZone(zones.get(i).id);
            showZones(false);
            later();
        });
        zonePanel.addView(zoneGrid, Ui.margins(new LayoutParams(-1, 0, 1), 0, dp(10), 0, 0));
    }

    // ------------------------------------------------------------------ stato

    private boolean automatic() {
        return Settings.Global.getInt(getContext().getContentResolver(), Settings.Global.AUTO_TIME, 0) > 0;
    }

    private void refresh() {
        Context c = getContext();
        boolean h24 = DateFormat.is24HourFormat(c);
        boolean auto = automatic();
        java.util.Locale loc = com.mg4.launcher.L.locale();
        Date now = draft != null ? draft.getTime() : new Date();

        String time = new SimpleDateFormat(h24 ? "HH:mm" : "h:mm", loc).format(now);
        if (h24) bigTime.setText(time);
        else {
            SpannableString s = new SpannableString(time + " " + new SimpleDateFormat("a", java.util.Locale.UK).format(now));
            s.setSpan(new RelativeSizeSpan(0.3f), time.length(), s.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            bigTime.setText(s);
        }
        longDate.setText(capital(new SimpleDateFormat("EEEE d MMMM yyyy", loc).format(now)));
        TimeZone zone = TimeZone.getDefault();
        String z = cityName(zone.getID()) + "  ·  " + offset(zone, now.getTime());
        zoneLine.setText(z);
        zoneButton.setText(tr("Fuso orario:  ", "Time zone:  ") + z + "   ›");

        values[HOUR].setText(new SimpleDateFormat(h24 ? "HH" : "h a", h24 ? loc : java.util.Locale.UK).format(now));
        values[MINUTE].setText(new SimpleDateFormat("mm", loc).format(now));
        values[DAY].setText(new SimpleDateFormat("d", loc).format(now));
        values[MONTH].setText(capital(new SimpleDateFormat("LLLL", loc).format(now)));
        values[YEAR].setText(new SimpleDateFormat("yyyy", loc).format(now));

        autoToggle.set(auto);
        hourToggle.set(h24);
        applyLock(auto);
        boolean ready = mg.ready();
        source.setText(!ready ? tr("Impostazioni dell'auto non disponibili", "Car settings not available")
                : auto ? tr("Presa dall'auto e dal GPS", "Taken from the car and GPS")
                : tr("Impostata a mano", "Set by hand"));
        android.graphics.drawable.GradientDrawable dot = Ui.round(ready && auto ? GREEN : ORANGE, dp(8));
        dot.setSize(dp(16), dp(16));
        dot.setBounds(0, 0, dp(16), dp(16));
        source.setCompoundDrawables(dot, null, null, null);
    }

    /** con l'ora automatica (o senza il servizio dell'auto) ora, data e fuso sono in grigio */
    private void applyLock(boolean auto) {
        boolean locked = auto || !mg.ready();
        lockNote.setVisibility(auto ? VISIBLE : GONE);
        for (View v : dimmed) v.setAlpha(locked ? 0.35f : 1f);
        for (View v : arrows) if (v != null) v.setEnabled(!locked);
        zoneButton.setEnabled(!locked);
        if (locked && zonePanel.getVisibility() == VISIBLE) showZones(false);
    }

    private static String capital(String s) {
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private static String tr(String it, String en) {
        return com.mg4.launcher.L.it() ? it : en;
    }

    private int dp(float v) {
        return Ui.dp(getContext(), v);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        IntentFilter f = new IntentFilter(Intent.ACTION_TIME_TICK);
        f.addAction(Intent.ACTION_TIME_CHANGED);
        f.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        getContext().registerReceiver(timeChanged, f);
        receiving = true;
        mg.bind();
        refresh();
    }

    @Override
    protected void onDetachedFromWindow() {
        flush();
        mg.unbind();
        if (receiving) {
            receiving = false;
            getContext().unregisterReceiver(timeChanged);
        }
        super.onDetachedFromWindow();
    }

    /** riga con nome e interruttore */
    private final class Toggle extends FrameLayout {
        private final View track, knob;
        private Boolean on;

        Toggle(Context c, String label, Runnable click) {
            super(c);
            setBackground(Ui.pressable(c, t.chip, 24, t));
            setClickable(true);
            setOnClickListener(v -> click.run());
            setContentDescription(label);
            TextView tv = Ui.text(c, label, 30, t.text, Ui.REGULAR);
            FrameLayout.LayoutParams l = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_VERTICAL | Gravity.START);
            l.leftMargin = dp(28);
            addView(tv, l);
            FrameLayout sw = new FrameLayout(c);
            track = new View(c);
            sw.addView(track, new FrameLayout.LayoutParams(-1, -1));
            knob = new View(c);
            knob.setBackground(Ui.round(0xFFFFFFFF, dp(19)));
            sw.addView(knob, Ui.margins(new FrameLayout.LayoutParams(dp(38), dp(38), Gravity.CENTER_VERTICAL), dp(5), 0, 0, 0));
            FrameLayout.LayoutParams r = new FrameLayout.LayoutParams(dp(96), dp(48), Gravity.CENTER_VERTICAL | Gravity.END);
            r.rightMargin = dp(28);
            addView(sw, r);
        }

        void set(boolean value) {
            if (on != null && on == value) return;
            on = value;
            track.setBackground(Ui.round(value ? BLUE : 0x47FFFFFF, dp(24)));
            knob.setTranslationX(value ? dp(48) : 0);
        }
    }
}

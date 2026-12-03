package com.mg4.launcher.ui;

import android.content.Context;
import android.database.ContentObserver;
import android.os.Handler;
import android.os.Looper;
import android.provider.CallLog;
import android.provider.ContactsContract;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import com.mg4.launcher.L;
import com.mg4.launcher.R;
import com.mg4.launcher.svc.PhoneBook;
import com.mg4.launcher.svc.PhoneCalls;

import java.util.ArrayList;
import java.util.List;

/**
 * Telefono (al posto delle schede, la barra resta): Recenti, Rubrica, Tastiera. Dati dal telefono collegato in
 * Bluetooth ({@link PhoneBook}); la chiamata parte dal vivavoce e la schermata della chiamata in corso è quella dell'auto.
 */
final class PhoneScreen extends LinearLayout {
    private static final int WHITE = 0xFFFFFFFF, SUB = 0xD9FFFFFF, DIM = 0x99FFFFFF, CHIP_ON = 0xFF1F6BFF;
    private static final int GREEN = 0xFF2FBF71, RED = 0xFFFF5A5F, IN_BLUE = 0xFF8EC5FF;
    static final int TAB_RECENT = 0, TAB_CONTACTS = 1, TAB_KEYPAD = 2, TAB_FAV = 3;   // TAB_FAV è mostrata per prima
    private static final int STAR = 0xFFFFD34D;

    private final Theme t;
    private final TextView[] tabTv = new TextView[4];
    private final TextView subTv, numTv, matchTv;
    private final View recentBody, contactsBody, keypadBody, favBody;
    private final LinearLayout favGrid;
    private final TextView favEmpty;
    private final Adapter recentAd = new Adapter(true), contactAd = new Adapter(false);
    private final TextView recentEmpty, contactEmpty;
    private final EditText search;
    private final StringBuilder number = new StringBuilder();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private List<PhoneBook.Entry> contacts = new ArrayList<>();
    private int tab;
    private boolean loading;

    // scheda della chiamata in corso (sopra le schede): nome, stato con contatore, rispondi / rifiuta / riaggancia
    private final LinearLayout callCard;
    private final TextView callName, callState;
    private final View btnAnswer, btnReject, btnHang, btnPad;
    private final TextView dtmfTv;
    private final LinearLayout dtmfPad;
    private final StringBuilder dtmf = new StringBuilder();
    private boolean padOpen;
    private List<PhoneCalls.Call> calls = new ArrayList<>();
    private final Runnable clock = new Runnable() {
        @Override public void run() {
            showCalls();
            if (!calls.isEmpty() && isAttachedToWindow()) ui.postDelayed(this, 1000);
        }
    };
    /** finché la pagina è aperta si controlla ogni 2 s se c'è una chiamata (anche se l'avviso Bluetooth non arriva) */
    private final Runnable poll = new Runnable() {
        @Override public void run() {
            PhoneCalls.refresh();
            if (isAttachedToWindow()) ui.postDelayed(this, 2000);
        }
    };
    private final PhoneCalls.Listener callListener = l -> {
        calls = l;
        showCalls();
        ui.removeCallbacks(clock);
        if (!l.isEmpty()) ui.postDelayed(clock, 1000);
    };

    private final ContentObserver observer = new ContentObserver(ui) {
        @Override public void onChange(boolean self) { reload(); }
    };

    PhoneScreen(Context c, Theme t) {
        super(c);
        this.t = t;
        setOrientation(VERTICAL);
        boolean it = L.it();
        PhoneBook.ensurePermissions(c);

        // ---------------- riga in alto: schede, titolo, sincronizza
        LinearLayout top = Ui.row(c);
        top.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout seg = Ui.row(c);
        seg.setPadding(dp(6), dp(6), dp(6), dp(6));
        seg.setBackground(NewHomeView.glass(c, 30));
        // chat D 18/11: scheda Preferiti per prima (indice TAB_FAV = 3, le altre restano 0-2)
        String[] names = {it ? "Recenti" : "Recents", it ? "Rubrica" : "Contacts", it ? "Tastiera" : "Keypad", it ? "Preferiti" : "Favorites"};
        int[] icons = {R.drawable.ic_history, R.drawable.ic_user, R.drawable.ic_dialpad, 0};
        for (int i : new int[]{TAB_FAV, TAB_RECENT, TAB_CONTACTS, TAB_KEYPAD}) {
            final int k = i;
            LinearLayout tb = Ui.row(c);
            tb.setGravity(Gravity.CENTER);
            tb.setPadding(dp(26), 0, dp(28), 0);
            tb.setClickable(true);
            tb.setOnClickListener(v -> setTab(k));
            if (icons[i] != 0) tb.addView(Ui.icon(c, icons[i], WHITE, 26), new LayoutParams(dp(26), dp(26)));
            else {
                TextView st = Ui.text(c, "★", 26, STAR, Ui.REGULAR);
                st.setGravity(Gravity.CENTER);
                st.setIncludeFontPadding(false);
                tb.addView(st, new LayoutParams(dp(26), dp(30)));
            }
            TextView tv = Ui.text(c, names[i], 25, WHITE, Ui.MEDIUM);
            tb.addView(tv, Ui.margins(new LayoutParams(-2, -2), dp(12), 0, 0, 0));
            tabTv[i] = tv;
            tb.setTag(tv);
            seg.addView(tb, new LayoutParams(-2, dp(72)));
        }
        top.addView(seg);
        LinearLayout title = Ui.column(c);
        title.addView(Ui.text(c, it ? "Telefono" : "Phone", 34, WHITE, Ui.MEDIUM));
        subTv = Ui.oneLine(Ui.text(c, "", 19, SUB, Ui.REGULAR));
        title.addView(subTv);
        top.addView(title, Ui.margins(Ui.lpWeight(0, -2, 1), dp(28), 0, dp(16), 0));
        FrameLayout sync = roundBtn(c, R.drawable.ic_refresh, 0x38FFFFFF, v -> {
            PhoneBook.sync(getContext());
            subTv.setText(it ? "Richiesta inviata al telefono: rubrica e chiamate arrivano in qualche secondo"
                    : "Request sent to the phone: contacts and calls arrive in a few seconds");
        });
        sync.setContentDescription(it ? "Aggiorna rubrica e chiamate" : "Refresh contacts and calls");
        top.addView(sync, new LayoutParams(dp(72), dp(72)));
        addView(top, Ui.margins(new LayoutParams(-1, -2), 0, 0, 0, dp(16)));

        FrameLayout body = new FrameLayout(c);
        addView(body, new LayoutParams(-1, 0, 1f));

        // ---------------- Preferiti (scelti nel launcher: il telefono non li manda via Bluetooth)
        LinearLayout fb = Ui.column(c);
        fb.setBackground(NewHomeView.glass(c, 30));
        fb.setPadding(dp(30), dp(24), dp(30), dp(18));
        android.widget.ScrollView fsv = new android.widget.ScrollView(c);
        fsv.setVerticalScrollBarEnabled(false);
        fsv.setOverScrollMode(OVER_SCROLL_NEVER);
        favGrid = Ui.column(c);
        fsv.addView(favGrid, new FrameLayout.LayoutParams(-1, -2));
        FrameLayout fwrap = new FrameLayout(c);
        fwrap.addView(fsv, new FrameLayout.LayoutParams(-1, -1));
        favEmpty = emptyText(c);
        favEmpty.setText(it ? "Nessun preferito. Aggiungili dalla Rubrica toccando la stella ☆ accanto al nome."
                : "No favorites yet. Add them from Contacts by tapping the star ☆ next to the name.");
        fwrap.addView(favEmpty, new FrameLayout.LayoutParams(-1, -1));
        fb.addView(fwrap, new LayoutParams(-1, 0, 1f));
        TextView fhint = Ui.oneLine(Ui.text(c, it ? "Tocca un preferito per chiamarlo · tienilo premuto per toglierlo · si aggiungono dalla Rubrica con la stella ☆"
                : "Tap a favorite to call · press and hold to remove it · add them from Contacts with the star ☆", 21, DIM, Ui.REGULAR));
        fb.addView(fhint, Ui.margins(new LayoutParams(-1, -2), 0, dp(10), 0, 0));
        favBody = fb;
        body.addView(fb, new FrameLayout.LayoutParams(-1, -1));

        // ---------------- Recenti
        FrameLayout rb = panel(c);
        ListView rl = list(c, recentAd);
        rb.addView(rl, new FrameLayout.LayoutParams(-1, -1));
        recentEmpty = emptyText(c);
        rb.addView(recentEmpty, new FrameLayout.LayoutParams(-1, -1));
        recentBody = rb;
        body.addView(rb, new FrameLayout.LayoutParams(-1, -1));

        // ---------------- Rubrica: ricerca in alto, elenco sotto
        LinearLayout cb = Ui.column(c);
        cb.setBackground(NewHomeView.glass(c, 30));
        cb.setPadding(dp(24), dp(18), dp(24), dp(10));
        LinearLayout sr = Ui.row(c);
        sr.setGravity(Gravity.CENTER_VERTICAL);
        sr.setPadding(dp(20), 0, dp(20), 0);
        sr.setBackground(Ui.round(0x24FFFFFF, dp(26)));
        sr.addView(Ui.icon(c, R.drawable.ic_search, SUB, 26), new LayoutParams(dp(26), dp(26)));
        search = new EditText(c);
        search.setBackground(null);
        search.setSingleLine(true);
        search.setTextColor(WHITE);
        search.setHintTextColor(DIM);
        search.setTextSize(22);
        search.setHint(it ? "Cerca un nome o un numero" : "Search a name or number");
        // chat D 18/11: con Invio/Cerca la tastiera sparisce (prima restava sopra l'elenco senza modo di chiuderla)
        search.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
                | android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI | android.view.inputmethod.EditorInfo.IME_FLAG_NO_FULLSCREEN);
        // anche il tasto ↵ della tastiera (alcune tastiere mandano Invio invece dell'azione «Cerca»)
        search.setOnKeyListener((v, code, ev) -> {
            if (code != android.view.KeyEvent.KEYCODE_ENTER && code != android.view.KeyEvent.KEYCODE_NUMPAD_ENTER
                    && code != android.view.KeyEvent.KEYCODE_SEARCH) return false;
            if (ev.getAction() == android.view.KeyEvent.ACTION_UP) hideKeyboard();
            return true;
        });
        search.setOnEditorActionListener((v, action, ev) -> {
            if (ev != null && ev.getAction() != android.view.KeyEvent.ACTION_DOWN) return true;
            hideKeyboard();
            return true;
        });
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int n) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int n) { }
            @Override public void afterTextChanged(Editable e) { filter(); }
        });
        sr.addView(search, Ui.margins(Ui.lpWeight(0, -2, 1), dp(12), 0, 0, 0));
        cb.addView(sr, new LayoutParams(-1, dp(60)));
        FrameLayout cl = new FrameLayout(c);
        cl.addView(list(c, contactAd), new FrameLayout.LayoutParams(-1, -1));
        contactEmpty = emptyText(c);
        cl.addView(contactEmpty, new FrameLayout.LayoutParams(-1, -1));
        cb.addView(cl, Ui.margins(new LayoutParams(-1, 0, 1f), 0, dp(10), 0, 0));
        contactsBody = cb;
        body.addView(cb, new FrameLayout.LayoutParams(-1, -1));

        // ---------------- Tastiera: numero e chiamata a sinistra, tasti a destra
        LinearLayout kb = Ui.row(c);
        LinearLayout left = Ui.column(c);
        left.setBackground(NewHomeView.glass(c, 30));
        left.setGravity(Gravity.CENTER);
        left.setPadding(dp(30), dp(24), dp(30), dp(24));
        LinearLayout nr = Ui.row(c);
        nr.setGravity(Gravity.CENTER_VERTICAL);
        numTv = Ui.oneLine(Ui.text(c, "", 52, WHITE, Ui.LIGHT));
        numTv.setGravity(Gravity.CENTER);
        nr.addView(numTv, Ui.lpWeight(0, -2, 1));
        FrameLayout del = roundBtn(c, R.drawable.ic_backspace, 0x2EFFFFFF, v -> {
            if (number.length() > 0) number.setLength(number.length() - 1);
            showNumber();
        });
        del.setOnLongClickListener(v -> { number.setLength(0); showNumber(); return true; });
        nr.addView(del, new LayoutParams(dp(72), dp(64)));
        left.addView(nr, new LayoutParams(-1, -2));
        matchTv = Ui.oneLine(Ui.text(c, "", 20, SUB, Ui.REGULAR));
        matchTv.setGravity(Gravity.CENTER);
        left.addView(matchTv, Ui.margins(new LayoutParams(-1, -2), 0, dp(8), 0, 0));
        FrameLayout call = roundBtn(c, R.drawable.ic_phone, GREEN, v -> dial(number.toString()));
        call.setContentDescription(it ? "Chiama" : "Call");
        left.addView(call, Ui.margins(new LayoutParams(dp(200), dp(84)), 0, dp(28), 0, 0));
        kb.addView(left, Ui.lpWeight(0, -1, 1f));
        LinearLayout keys = Ui.column(c);
        keys.setBackground(NewHomeView.glass(c, 30));
        keys.setPadding(dp(20), dp(16), dp(20), dp(16));
        buildKeys(c, keys, d -> { keyTone(d); if (number.length() < 24) number.append(d); showNumber(); }, true);
        kb.addView(keys, Ui.margins(Ui.lpWeight(0, -1, 1.15f), dp(20), 0, 0, 0));
        keypadBody = kb;
        body.addView(kb, new FrameLayout.LayoutParams(-1, -1));

        // ---------------- chiamata in corso: dati e pulsanti a sinistra, tastiera dei toni a destra (a richiesta)
        callCard = Ui.row(c);
        callCard.setClickable(true);   // copre le schede sotto
        LinearLayout info = Ui.column(c);
        info.setGravity(Gravity.CENTER);
        info.setBackground(NewHomeView.glass(c, 30));
        info.setPadding(dp(24), dp(16), dp(24), dp(16));
        callName = Ui.oneLine(Ui.text(c, "", 48, WHITE, Ui.MEDIUM));
        callName.setGravity(Gravity.CENTER);
        info.addView(callName, new LayoutParams(-1, -2));
        callState = Ui.oneLine(Ui.text(c, "", 24, SUB, Ui.REGULAR));
        callState.setGravity(Gravity.CENTER);
        info.addView(callState, Ui.margins(new LayoutParams(-1, -2), 0, dp(10), 0, 0));
        dtmfTv = Ui.oneLine(Ui.text(c, "", 34, WHITE, Ui.LIGHT));
        dtmfTv.setGravity(Gravity.CENTER);
        dtmfTv.setVisibility(GONE);
        info.addView(dtmfTv, Ui.margins(new LayoutParams(-1, -2), 0, dp(12), 0, 0));
        LinearLayout cbr = Ui.row(c);
        cbr.setGravity(Gravity.CENTER);
        btnReject = bigBtn(c, R.drawable.ic_phone, 135, RED, it ? "Rifiuta" : "Decline", v -> PhoneCalls.reject());
        btnAnswer = bigBtn(c, R.drawable.ic_phone, 0, GREEN, it ? "Rispondi" : "Answer", v -> PhoneCalls.answer());
        btnPad = bigBtn(c, R.drawable.ic_dialpad, 0, 0x38FFFFFF, it ? "Tastiera" : "Keypad", v -> setPad(!padOpen));
        btnHang = bigBtn(c, R.drawable.ic_phone, 135, RED, it ? "Riaggancia" : "Hang up", v -> PhoneCalls.hangup());
        cbr.addView(btnReject, new LayoutParams(dp(260), dp(100)));
        cbr.addView(btnAnswer, Ui.margins(new LayoutParams(dp(260), dp(100)), dp(40), 0, 0, 0));
        cbr.addView(btnPad, new LayoutParams(dp(250), dp(100)));
        cbr.addView(btnHang, Ui.margins(new LayoutParams(dp(300), dp(100)), dp(32), 0, 0, 0));
        info.addView(cbr, Ui.margins(new LayoutParams(-1, -2), 0, dp(36), 0, 0));
        callCard.addView(info, Ui.lpWeight(0, -1, 1f));
        dtmfPad = Ui.column(c);
        dtmfPad.setBackground(NewHomeView.glass(c, 30));
        dtmfPad.setPadding(dp(20), dp(16), dp(20), dp(16));
        buildKeys(c, dtmfPad, d -> {
            PhoneCalls.dtmf(d.charAt(0));
            if (dtmf.length() >= 20) dtmf.delete(0, dtmf.length() - 19);
            dtmf.append(d);
            dtmfTv.setText(dtmf);
            dtmfTv.setVisibility(VISIBLE);
        }, false);
        dtmfPad.setVisibility(GONE);
        callCard.addView(dtmfPad, Ui.margins(Ui.lpWeight(0, -1, 0.9f), dp(20), 0, 0, 0));
        callCard.setVisibility(GONE);
        body.addView(callCard, new FrameLayout.LayoutParams(-1, -1));

        showNumber();
        showFavorites();
        setTab(favorites().isEmpty() ? TAB_RECENT : TAB_FAV);
        reload();
    }

    interface KeyListener { void onKey(String d); }

    /** tasti 1-9, *, 0, # in una colonna; plus: tenendo premuto lo 0 si scrive «+» */
    private void buildKeys(Context c, LinearLayout keys, KeyListener l, boolean plus) {
        String[][] k = {{"1", "2", "3"}, {"4", "5", "6"}, {"7", "8", "9"}, {"*", "0", "#"}};
        String[][] sub = {{"", "ABC", "DEF"}, {"GHI", "JKL", "MNO"}, {"PQRS", "TUV", "WXYZ"}, {"", plus ? "+" : "", ""}};
        for (int r = 0; r < 4; r++) {
            LinearLayout row = Ui.row(c);
            for (int col = 0; col < 3; col++) {
                final String d = k[r][col];
                LinearLayout key = Ui.column(c);
                key.setGravity(Gravity.CENTER);
                key.setBackground(NewHomeView.pressChip(c, 0x24FFFFFF, 22, t));
                key.setClickable(true);
                key.setOnClickListener(v -> l.onKey(d));
                if (plus && d.equals("0")) key.setOnLongClickListener(v -> { l.onKey("+"); return true; });
                TextView kd = Ui.text(c, d, 38, WHITE, Ui.MEDIUM);
                kd.setGravity(Gravity.CENTER);
                key.addView(kd, new LayoutParams(-1, -2));
                if (!sub[r][col].isEmpty()) {
                    TextView ks = Ui.text(c, sub[r][col], 14, DIM, Ui.REGULAR);
                    ks.setGravity(Gravity.CENTER);
                    key.addView(ks, new LayoutParams(-1, -2));
                }
                row.addView(key, Ui.margins(Ui.lpWeight(0, -1, 1), dp(col == 0 ? 0 : 12), 0, 0, 0));
            }
            keys.addView(row, Ui.margins(new LayoutParams(-1, 0, 1f), 0, dp(r == 0 ? 0 : 10), 0, 0));
        }
    }

    /** pulsante grande con icona (ruotata: 135° = cornetta giù) e scritta */
    private View bigBtn(Context c, int icon, float rot, int color, String label, View.OnClickListener l) {
        LinearLayout b = Ui.row(c);
        b.setGravity(Gravity.CENTER);
        b.setBackground(NewHomeView.pressChip(c, color, 50, t));
        b.setClickable(true);
        b.setOnClickListener(l);
        ImageView iv = Ui.icon(c, icon, WHITE, 40);
        iv.setRotation(rot);
        b.addView(iv, new LayoutParams(dp(40), dp(40)));
        b.addView(Ui.text(c, label, 26, WHITE, Ui.MEDIUM), Ui.margins(new LayoutParams(-2, -2), dp(16), 0, 0, 0));
        return b;
    }

    /** mostra la chiamata in corso (la prima: in arrivo ha la precedenza) */
    private void showCalls() {
        boolean it = L.it();
        PhoneCalls.Call show = null;
        for (PhoneCalls.Call c : calls) if (c.incoming()) { show = c; break; }
        if (show == null && !calls.isEmpty()) show = calls.get(0);
        callCard.setVisibility(show == null ? GONE : VISIBLE);
        if (show == null && (padOpen || dtmf.length() > 0)) {   // chiamata finita: tastiera chiusa e toni cancellati
            dtmf.setLength(0);
            dtmfTv.setText("");
            dtmfTv.setVisibility(GONE);
            setPad(false);
        }
        // durante la chiamata le schede sotto non si vedono (la scheda della chiamata è di vetro)
        favBody.setVisibility(show == null && tab == TAB_FAV ? VISIBLE : GONE);
        recentBody.setVisibility(show == null && tab == TAB_RECENT ? VISIBLE : GONE);
        contactsBody.setVisibility(show == null && tab == TAB_CONTACTS ? VISIBLE : GONE);
        keypadBody.setVisibility(show == null && tab == TAB_KEYPAD ? VISIBLE : GONE);
        if (show == null) return;
        String name = show.number.isEmpty() ? (it ? "Numero privato" : "Private number") : show.number;
        String digits = show.number.replaceAll("[^0-9]", "");
        if (digits.length() >= 6) {
            for (PhoneBook.Entry e : contacts) {
                String ed = e.number.replaceAll("[^0-9]", "");
                if (ed.length() >= 6 && (ed.endsWith(digits.substring(Math.max(0, digits.length() - 9)))
                        || digits.endsWith(ed.substring(Math.max(0, ed.length() - 9))))) { name = e.name; break; }
            }
        }
        callName.setText(name);
        String st;
        switch (show.state) {
            case PhoneCalls.INCOMING: st = it ? "Chiamata in arrivo" : "Incoming call"; break;
            case PhoneCalls.WAITING: st = it ? "Seconda chiamata in arrivo" : "Call waiting"; break;
            case PhoneCalls.DIALING: st = it ? "Sto chiamando…" : "Calling…"; break;
            case PhoneCalls.ALERTING: st = it ? "Squilla…" : "Ringing…"; break;
            case PhoneCalls.HELD: st = it ? "In attesa" : "On hold"; break;
            default:
                long sec = show.activeSince > 0 ? (android.os.SystemClock.elapsedRealtime() - show.activeSince) / 1000 : 0;
                st = (it ? "In corso · " : "In call · ") + String.format(java.util.Locale.ROOT, "%d:%02d", sec / 60, sec % 60);
        }
        if (!name.equals(show.number) && !show.number.isEmpty()) st = st + " · " + show.number;
        callState.setText(st);
        boolean in = show.incoming();
        btnAnswer.setVisibility(in ? VISIBLE : GONE);
        btnReject.setVisibility(in ? VISIBLE : GONE);
        btnHang.setVisibility(in ? GONE : VISIBLE);
        btnPad.setVisibility(in ? GONE : VISIBLE);
        if (in && padOpen) setPad(false);
    }

    /** apre o chiude la tastiera dei toni (per i risponditori automatici: «premi 1…») */
    private void setPad(boolean open) {
        padOpen = open;
        dtmfPad.setVisibility(open ? VISIBLE : GONE);
        boolean it = L.it();
        View lbl = ((LinearLayout) btnPad).getChildAt(1);
        if (lbl instanceof TextView) ((TextView) lbl).setText(open ? (it ? "Chiudi" : "Close") : (it ? "Tastiera" : "Keypad"));
        btnPad.setBackground(NewHomeView.pressChip(getContext(), open ? CHIP_ON : 0x38FFFFFF, 50, t));
    }

    private int dp(float v) { return Ui.dp(getContext(), v); }

    private FrameLayout panel(Context c) {
        FrameLayout f = new FrameLayout(c);
        f.setBackground(NewHomeView.glass(c, 30));
        f.setPadding(dp(16), dp(10), dp(16), dp(10));
        return f;
    }

    private TextView emptyText(Context c) {
        TextView tv = Ui.text(c, "", 22, DIM, Ui.REGULAR);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(60), 0, dp(60), 0);
        return tv;
    }

    private ListView list(Context c, BaseAdapter ad) {
        ListView l = new ListView(c);
        // chat D 18/11: toccando o scorrendo l'elenco la tastiera si chiude
        l.setOnTouchListener((v, e) -> {
            if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) hideKeyboard();
            return false;
        });
        l.setDivider(null);
        l.setSelector(new android.graphics.drawable.ColorDrawable(0));
        l.setVerticalScrollBarEnabled(true);
        l.setAdapter(ad);
        return l;
    }

    private FrameLayout roundBtn(Context c, int icon, int color, View.OnClickListener l) {
        FrameLayout f = new FrameLayout(c);
        f.setBackground(NewHomeView.pressChip(c, color, 32, t));
        f.setClickable(true);
        f.setOnClickListener(l);
        f.addView(Ui.icon(c, icon, WHITE, 32), new FrameLayout.LayoutParams(dp(32), dp(32), Gravity.CENTER));
        return f;
    }

    // ---------------- preferiti: salvati nel launcher (nome, numero, tipo), uno per riga, nell'ordine di aggiunta

    private static final String FAV_PREFS = "telefono_preferiti", FAV_KEY = "elenco";

    private static String digits(String n) {
        String d = n == null ? "" : n.replaceAll("[^0-9]", "");
        return d.length() > 9 ? d.substring(d.length() - 9) : d;   // stesso numero con o senza +39
    }

    private List<String[]> favorites() {
        List<String[]> out = new ArrayList<>();
        String raw = getContext().getSharedPreferences(FAV_PREFS, Context.MODE_PRIVATE).getString(FAV_KEY, "");
        for (String line : raw.split("\n")) {
            String[] f = line.split("\t", -1);
            if (f.length >= 3 && !f[1].isEmpty()) out.add(f);
        }
        return out;
    }

    private void saveFavorites(List<String[]> l) {
        StringBuilder sb = new StringBuilder();
        for (String[] f : l) sb.append(sb.length() == 0 ? "" : "\n").append(clean(f[0])).append('\t').append(clean(f[1])).append('\t').append(clean(f[2]));
        getContext().getSharedPreferences(FAV_PREFS, Context.MODE_PRIVATE).edit().putString(FAV_KEY, sb.toString()).apply();
    }

    private static String clean(String s) {
        return s == null ? "" : s.replace('\t', ' ').replace('\n', ' ');
    }

    private boolean isFavorite(String number) {
        String d = digits(number);
        if (d.isEmpty()) return false;
        for (String[] f : favorites()) if (digits(f[1]).equals(d)) return true;
        return false;
    }

    private void toggleFavorite(PhoneBook.Entry e) {
        List<String[]> l = favorites();
        String d = digits(e.number);
        boolean removed = false;
        for (int i = l.size() - 1; i >= 0; i--) if (digits(l.get(i)[1]).equals(d)) { l.remove(i); removed = true; }
        if (!removed) l.add(new String[]{e.name, e.number, e.label});
        saveFavorites(l);
        boolean it = L.it();
        subTv.setText(removed ? (it ? "Tolto dai preferiti: " : "Removed from favorites: ") + e.name
                : (it ? "Aggiunto ai preferiti: " : "Added to favorites: ") + e.name);
        showFavorites();
    }

    /** Riquadri grandi, cinque per riga: tocco = chiama, pressione lunga = togli. */
    private void showFavorites() {
        Context c = getContext();
        boolean it = L.it();
        List<String[]> l = favorites();
        favGrid.removeAllViews();
        favEmpty.setVisibility(l.isEmpty() ? VISIBLE : GONE);
        LinearLayout row = null;
        for (int i = 0; i < l.size(); i++) {
            final String[] f = l.get(i);
            if (i % 5 == 0) {
                row = Ui.row(c);
                favGrid.addView(row, Ui.margins(new LayoutParams(-1, dp(300)), 0, i == 0 ? 0 : dp(24), 0, 0));
            }
            LinearLayout tile = Ui.column(c);
            tile.setGravity(Gravity.CENTER_HORIZONTAL);
            tile.setPadding(dp(16), dp(26), dp(16), dp(20));
            tile.setBackground(NewHomeView.pressChip(c, 0x1FFFFFFF, 26, t));
            tile.setClickable(true);
            tile.setOnClickListener(v -> dial(f[1]));
            tile.setOnLongClickListener(v -> {
                PhoneBook.Entry e = null;
                for (PhoneBook.Entry x : contacts) if (digits(x.number).equals(digits(f[1]))) { e = x; break; }
                List<String[]> all = favorites();
                for (int k = all.size() - 1; k >= 0; k--) if (digits(all.get(k)[1]).equals(digits(f[1]))) all.remove(k);
                saveFavorites(all);
                subTv.setText((it ? "Tolto dai preferiti: " : "Removed from favorites: ") + f[0]);
                showFavorites();
                contactAd.notifyDataSetChanged();
                return true;
            });
            String name = f[0].trim().isEmpty() ? f[1] : f[0].trim();
            TextView badge = Ui.text(c, name.substring(0, 1).toUpperCase(java.util.Locale.ROOT), 48, WHITE, Ui.MEDIUM);
            badge.setGravity(Gravity.CENTER);
            badge.setIncludeFontPadding(false);
            badge.setBackground(Ui.round(0xFF000000 | (0x3A4AB0 + (Math.abs(f[0].hashCode()) % 6) * 0x101828), dp(60)));
            tile.addView(badge, new LayoutParams(dp(120), dp(120)));
            TextView nm = Ui.oneLine(Ui.text(c, name, 28, WHITE, Ui.MEDIUM));
            nm.setGravity(Gravity.CENTER);
            tile.addView(nm, Ui.margins(new LayoutParams(-1, -2), 0, dp(16), 0, 0));
            TextView lb = Ui.oneLine(Ui.text(c, f[2].isEmpty() ? f[1] : f[2], 21, DIM, Ui.REGULAR));
            lb.setGravity(Gravity.CENTER);
            tile.addView(lb, Ui.margins(new LayoutParams(-1, -2), 0, dp(4), 0, 0));
            TextView call = Ui.text(c, it ? "Chiama" : "Call", 20, WHITE, Ui.MEDIUM);
            call.setGravity(Gravity.CENTER);
            call.setPadding(dp(26), 0, dp(26), 0);
            call.setBackground(Ui.round(GREEN, dp(20)));
            tile.addView(call, Ui.margins(new LayoutParams(-2, dp(40)), 0, dp(12), 0, 0));
            row.addView(tile, Ui.margins(Ui.lpWeight(0, -1, 1), i % 5 == 0 ? 0 : dp(24), 0, 0, 0));
        }
        if (row != null) for (int k = l.size() % 5; k > 0 && k < 5; k++) row.addView(new View(c), Ui.margins(Ui.lpWeight(0, -1, 1), dp(24), 0, 0, 0));
    }

    // ---------------- toni del tastierino (chat D 19/11): il «bip» classico di ogni cifra mentre si compone.
    // Il canale «toni dei tasti» di Android in auto non si sente (prova dell'utente 19/11 00:31, 1.0.2.16): il tono
    // esce dal canale del navigatore, come il bip di «Ciao MG», con la radio abbassata un attimo.

    private static final int RATE = 22050, TONE_MS = 150;
    private final Handler toneUi = new Handler(Looper.getMainLooper());
    private android.media.AudioFocusRequest toneFocus;
    private boolean toneLogged;
    private final Runnable toneRelease = () -> {
        try {
            android.media.AudioManager am = (android.media.AudioManager) getContext().getSystemService(Context.AUDIO_SERVICE);
            if (am != null && toneFocus != null) am.abandonAudioFocusRequest(toneFocus);
        } catch (Throwable ignored) {
        }
        toneFocus = null;
    };

    /** Frequenze DTMF (bassa, alta) del tasto, o null. */
    private static int[] dtmf(String d) {
        String keys = "123456789*0#";
        int i = keys.indexOf("+".equals(d) ? "0" : d);
        if (i < 0) return null;
        int[] low = {697, 770, 852, 941}, high = {1209, 1336, 1477};
        return new int[]{low[i / 3], high[i % 3]};
    }

    private void keyTone(String d) {
        int[] f = dtmf(d);
        if (f == null) return;
        try {
            android.media.AudioAttributes aa = new android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION).build();
            android.media.AudioManager am = (android.media.AudioManager) getContext().getSystemService(Context.AUDIO_SERVICE);
            if (toneFocus == null && am != null) {
                toneFocus = new android.media.AudioFocusRequest.Builder(android.media.AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                        .setAudioAttributes(aa).build();
                am.requestAudioFocus(toneFocus);
            }
            toneUi.removeCallbacks(toneRelease);
            toneUi.postDelayed(toneRelease, 1500);   // la radio torna al suo volume 1,5 s dopo l'ultimo tasto

            int n = RATE * TONE_MS / 1000, fade = RATE / 200;   // 5 ms di salita e discesa, senza «clic»
            short[] pcm = new short[n];
            for (int k = 0; k < n; k++) {
                double t = (double) k / RATE;
                double env = Math.min(1, Math.min(k, n - 1 - k) / (double) fade);
                pcm[k] = (short) (env * 0.45 * Short.MAX_VALUE * (Math.sin(2 * Math.PI * f[0] * t) + Math.sin(2 * Math.PI * f[1] * t)) / 2);
            }
            android.media.AudioTrack track = new android.media.AudioTrack.Builder()
                    .setAudioAttributes(aa)
                    .setAudioFormat(new android.media.AudioFormat.Builder().setSampleRate(RATE)
                            .setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(android.media.AudioFormat.CHANNEL_OUT_MONO).build())
                    .setTransferMode(android.media.AudioTrack.MODE_STATIC)
                    .setBufferSizeInBytes(n * 2).build();
            track.write(pcm, 0, n);
            track.play();
            toneUi.postDelayed(() -> {
                try {
                    track.release();
                } catch (Throwable ignored) {
                }
            }, TONE_MS + 300);
            if (!toneLogged) {
                toneLogged = true;
                com.mg4.launcher.svc.Diag.put("telefono.toni", "tono del tasto sul canale del navigatore (stato " + track.getPlayState() + ")");
            }
        } catch (Throwable e) {
            com.mg4.launcher.svc.Diag.put("telefono.toni", "errore: " + e);
        }
    }

    /** Chiude la tastiera del sistema e toglie il cursore dal campo di ricerca. */
    void hideKeyboard() {
        if (search == null) return;
        try {
            android.view.inputmethod.InputMethodManager im = (android.view.inputmethod.InputMethodManager)
                    getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
            // 19/11: prima il cursore va sulla schermata del Telefono. Con il solo clearFocus Android lo rimetteva
            // sul primo campo, cioè di nuovo la ricerca, e la tastiera si riapriva (foto dell'utente 18/11 23:58).
            setFocusableInTouchMode(true);
            requestFocus();
            if (im != null) {
                im.hideSoftInputFromWindow(search.getWindowToken(), 0);
                im.hideSoftInputFromWindow(getWindowToken(), 0);
            }
        } catch (Throwable ignored) {
        }
        if (search.hasFocus()) search.clearFocus();
    }

    void setTab(int k) {
        if (k != TAB_CONTACTS) hideKeyboard();
        tab = Math.max(0, Math.min(3, k));
        for (int i = 0; i < 4; i++) {
            View tb = (View) tabTv[i].getParent();
            boolean on = i == tab;
            tb.setBackground(on ? Ui.round(CHIP_ON, dp(32)) : null);
        }
        boolean inCall = callCard != null && callCard.getVisibility() == VISIBLE;
        favBody.setVisibility(!inCall && tab == TAB_FAV ? VISIBLE : GONE);
        recentBody.setVisibility(!inCall && tab == TAB_RECENT ? VISIBLE : GONE);
        contactsBody.setVisibility(!inCall && tab == TAB_CONTACTS ? VISIBLE : GONE);
        keypadBody.setVisibility(!inCall && tab == TAB_KEYPAD ? VISIBLE : GONE);
    }

    private void dial(String n) {
        if (n.trim().isEmpty()) return;
        String err = PhoneBook.call(getContext(), n);
        boolean it = L.it();
        if (err != null) subTv.setText((it ? "Chiamata non partita: " : "Call not started: ") + err);
        // la chiamata compare appena il telefono la segnala (rilettura anche se l'avviso tarda)
        PhoneCalls.refresh();
        ui.postDelayed(PhoneCalls::refresh, 1500);
    }

    private void showNumber() {
        numTv.setText(number.length() == 0 ? "" : number);
        String m = "";
        if (number.length() >= 3) {
            String q = number.toString();
            for (PhoneBook.Entry e : contacts) {
                if (e.number.replaceAll("[^0-9+]", "").endsWith(q) || e.number.replaceAll("[^0-9+]", "").contains(q)) { m = e.name; break; }
            }
        }
        matchTv.setText(m);
    }

    /** Ricarica dati in background (all'apertura e quando cambiano rubrica o registro). */
    void reload() {
        if (loading) return;
        loading = true;
        final Context app = getContext().getApplicationContext();
        new Thread(() -> {
            final List<PhoneBook.Entry> rec = PhoneBook.recents(app, 150);
            final List<PhoneBook.Entry> con = PhoneBook.contacts(app);
            final String phone = PhoneBook.connectedPhone();
            final boolean linked = PhoneBook.phoneConnected();
            ui.post(() -> {
                loading = false;
                boolean it = L.it();
                contacts = con;
                recentAd.set(rec);
                filter();
                subTv.setText(phone != null ? (it ? "Collegato: " : "Connected: ") + phone
                        : linked ? (it ? "Telefono collegato" : "Phone connected")
                        : (it ? "Nessun telefono collegato in Bluetooth" : "No phone connected over Bluetooth"));
                String none = linked || phone != null
                        ? (it ? "Ancora niente dal telefono. Tocca ⟳ in alto per chiedergli rubrica e chiamate, e accetta sul telefono se lo chiede."
                        : "Nothing from the phone yet. Tap ⟳ to ask it for contacts and calls, and accept on the phone if asked.")
                        : (it ? "Collega il telefono in Bluetooth per vedere chiamate e rubrica." : "Connect your phone over Bluetooth to see calls and contacts.");
                recentEmpty.setText(rec.isEmpty() ? none : "");
                contactEmpty.setText(con.isEmpty() ? none : "");
                showNumber();
            });
        }, "mg4-telefono").start();
    }

    private void filter() {
        String q = search == null ? "" : search.getText().toString().trim();
        if (q.isEmpty()) { contactAd.set(contacts); return; }
        String nq = q.replaceAll("[^0-9+]", "").length() >= 2 && q.matches("[0-9+ ]+") ? q.replaceAll("[^0-9+]", "")
                : java.text.Normalizer.normalize(q, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(java.util.Locale.ROOT);
        List<PhoneBook.Entry> out = new ArrayList<>();
        for (PhoneBook.Entry e : contacts) if (e.key.contains(nq)) out.add(e);
        contactAd.set(out);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        try {
            getContext().getContentResolver().registerContentObserver(CallLog.Calls.CONTENT_URI, true, observer);
            getContext().getContentResolver().registerContentObserver(ContactsContract.Contacts.CONTENT_URI, true, observer);
        } catch (Exception ignored) {
        }
        reload();
        PhoneCalls.addListener(callListener);
        ui.removeCallbacks(poll);
        ui.post(poll);
    }

    @Override protected void onDetachedFromWindow() {
        hideKeyboard();
        toneUi.removeCallbacks(toneRelease);
        toneRelease.run();
        PhoneCalls.removeListener(callListener);
        ui.removeCallbacks(clock);
        ui.removeCallbacks(poll);
        try { getContext().getContentResolver().unregisterContentObserver(observer); } catch (Exception ignored) { }
        super.onDetachedFromWindow();
    }

    // ---- righe dell'elenco: icona (tipo di chiamata o iniziale), nome, dettaglio, pulsante verde di chiamata
    private final class Adapter extends BaseAdapter {
        private final boolean recents;
        private List<PhoneBook.Entry> items = new ArrayList<>();

        Adapter(boolean recents) { this.recents = recents; }

        void set(List<PhoneBook.Entry> l) { items = l; notifyDataSetChanged(); }

        @Override public int getCount() { return items.size(); }

        @Override public Object getItem(int p) { return items.get(p); }

        @Override public long getItemId(int p) { return p; }

        @Override public View getView(int p, View conv, ViewGroup parent) {
            Context c = parent.getContext();
            Holder h;
            if (conv == null) {
                LinearLayout r = Ui.row(c);
                r.setGravity(Gravity.CENTER_VERTICAL);
                r.setPadding(dp(16), dp(8), dp(12), dp(8));
                r.setMinimumHeight(dp(88));
                h = new Holder();
                h.badge = new FrameLayout(c);
                h.icon = Ui.icon(c, R.drawable.ic_user, WHITE, 26);
                h.badge.addView(h.icon, new FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER));
                h.letter = Ui.text(c, "", 24, WHITE, Ui.MEDIUM);
                h.letter.setGravity(Gravity.CENTER);
                h.badge.addView(h.letter, new FrameLayout.LayoutParams(-1, -1));
                r.addView(h.badge, new LayoutParams(dp(58), dp(58)));
                LinearLayout tx = Ui.column(c);
                h.name = Ui.oneLine(Ui.text(c, "", 25, WHITE, Ui.MEDIUM));
                h.detail = Ui.oneLine(Ui.text(c, "", 17, SUB, Ui.REGULAR));
                tx.addView(h.name);
                tx.addView(h.detail, Ui.margins(new LayoutParams(-2, -2), 0, dp(3), 0, 0));
                r.addView(tx, Ui.margins(Ui.lpWeight(0, -2, 1), dp(18), 0, dp(12), 0));
                if (!recents) {
                    h.star = Ui.text(c, "☆", 34, SUB, Ui.REGULAR);
                    h.star.setGravity(Gravity.CENTER);
                    h.star.setIncludeFontPadding(false);
                    h.star.setBackground(NewHomeView.pressChip(c, 0x1EFFFFFF, 32, t));
                    h.star.setClickable(true);
                    r.addView(h.star, Ui.margins(new LayoutParams(dp(72), dp(64)), 0, 0, dp(12), 0));
                }
                h.call = roundBtn(c, R.drawable.ic_phone, GREEN, null);
                r.addView(h.call, new LayoutParams(dp(96), dp(64)));
                r.setTag(h);
                conv = r;
            } else h = (Holder) conv.getTag();
            final PhoneBook.Entry e = items.get(p);
            boolean it = L.it();
            h.name.setText(e.name);
            if (recents) {
                int ic = e.type == CallLog.Calls.OUTGOING_TYPE ? R.drawable.ic_call_out
                        : e.type == CallLog.Calls.MISSED_TYPE || e.type == CallLog.Calls.REJECTED_TYPE ? R.drawable.ic_call_missed : R.drawable.ic_call_in;
                int col = e.type == CallLog.Calls.OUTGOING_TYPE ? GREEN
                        : e.type == CallLog.Calls.MISSED_TYPE || e.type == CallLog.Calls.REJECTED_TYPE ? RED : IN_BLUE;
                h.icon.setImageResource(ic);
                h.icon.setColorFilter(col);
                h.icon.setVisibility(VISIBLE);
                h.letter.setText("");
                h.badge.setBackground(Ui.round(0x1FFFFFFF, dp(29)));
                String kind = e.type == CallLog.Calls.OUTGOING_TYPE ? (it ? "In uscita" : "Outgoing")
                        : e.type == CallLog.Calls.MISSED_TYPE ? (it ? "Persa" : "Missed")
                        : e.type == CallLog.Calls.REJECTED_TYPE ? (it ? "Rifiutata" : "Declined") : (it ? "In arrivo" : "Incoming");
                String ago = e.date > 0 ? DateUtils.getRelativeTimeSpanString(e.date, System.currentTimeMillis(),
                        DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString() : "";
                h.detail.setText(kind + (e.name.equals(e.number) ? "" : " · " + e.number) + (ago.isEmpty() ? "" : " · " + ago));
                h.name.setTextColor(e.type == CallLog.Calls.MISSED_TYPE ? 0xFFFF8A8E : WHITE);
            } else {
                h.icon.setVisibility(GONE);
                String in = e.name.trim().isEmpty() ? "#" : e.name.trim().substring(0, 1).toUpperCase(java.util.Locale.ROOT);
                h.letter.setText(in);
                h.badge.setBackground(Ui.round(0xFF000000 | (0x3A4AB0 + (Math.abs(e.name.hashCode()) % 6) * 0x101828), dp(29)));
                h.detail.setText(e.label + " · " + e.number);
                h.name.setTextColor(WHITE);
                boolean fav = isFavorite(e.number);
                h.star.setText(fav ? "★" : "☆");
                h.star.setTextColor(fav ? STAR : SUB);
                h.star.setContentDescription(fav ? (it ? "Togli dai preferiti" : "Remove from favorites") : (it ? "Aggiungi ai preferiti" : "Add to favorites"));
                h.star.setOnClickListener(v -> {
                    toggleFavorite(e);
                    notifyDataSetChanged();
                });
            }
            h.call.setOnClickListener(v -> dial(e.number));
            conv.setOnClickListener(v -> dial(e.number));
            return conv;
        }
    }

    private static final class Holder {
        FrameLayout badge, call;
        ImageView icon;
        TextView letter, name, detail, star;
    }
}

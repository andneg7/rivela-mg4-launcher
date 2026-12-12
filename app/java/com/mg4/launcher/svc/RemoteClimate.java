package com.mg4.launcher.svc;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 01/12/2026 (l'utente, «la climatizzazione remota deve essere separata dai consumi dell'auto»): clima acceso da remoto
 * (precondizionamento: auto spenta, accensione 0, clima 1). {@link EnergyMonitor} non mette questa energia nei consumi
 * e la passa qui, dove si conta a parte, una sessione per ogni accensione da remoto.
 * <p>La radio a volte si spegne prima della fine del precondizionamento (log 01/12, 12:27 e 18:00): la parte non vista
 * NON si stima dal calo della batteria (l'utente 01/12 22:47: la % non è attendibile, es. resta ferma al 70 % per molti
 * km dopo la ricarica). La sessione resta con i soli kWh misurati ed è segnata «in parte» (si mostra come «almeno»).
 * <p>Le sessioni stanno in {@link #FILE} (resta anche se il launcher viene disinstallato) e nelle preferenze.
 */
public final class RemoteClimate {
    public static final File FILE = new File(DocsFile.DIR, "clima-remoto.txt");

    /** Una accensione del clima da remoto. */
    public static final class Session {
        public long start, end;
        /** kWh tolti alla batteria, solo quelli misurati (V × I) */
        public double kwh;
        public float socStart = Float.NaN, socEnd = Float.NaN;
        /** temperatura esterna alla prima lettura valida (°C), NaN se l'auto non la dava (05/12/2026, tabella nei Consumi) */
        public float outTemp = Float.NaN;
        /** la radio non ha visto tutta la sessione */
        public boolean partial;
        /** sempre false dal 01/12 sera (niente più stime dalla %): resta per leggere le righe già salvate */
        public boolean estimated;

        public long minutes() { return Math.max(0L, (end - start) / 60_000L); }
    }

    /** sessioni tenute (le più vecchie si tolgono) */
    private static final int MAX_SESSIONS = 60;
    /** letture ferme più a lungo di così: la radio era spenta, la sessione non è vista tutta */
    private static final long GAP_MS = 30_000L;
    /** se la radio torna entro questo tempo, è la stessa sessione; oltre, il calo della batteria non è più solo del clima */
    private static final long CONTINUE_MS = 45 * 60_000L;
    /** salvataggio della sessione aperta: ogni 30 letture (circa 30 s), perché la radio si può spegnere in ogni momento */
    private static final int SAVE_EVERY = 30;
    /** orologio valido (dal 2026): con l'ora sbagliata dell'avvio a freddo non si apre e non si chiude niente */
    private static final long VALID_WALL = 1_767_225_600_000L;

    private static final List<Session> done = new ArrayList<>();
    private static Session open;
    private static long lastWall;
    private static int tick;
    private static Context app;
    private static SharedPreferences sp;
    private static boolean demo;

    private RemoteClimate() {}

    /** Da {@link EnergyMonitor#start}: carica le sessioni salvate (anche quella rimasta aperta quando la radio si è spenta). */
    static synchronized void init(Context c) {
        if (app != null) return;
        app = c.getApplicationContext();
        demo = Demo.wanted(app);
        sp = app.getSharedPreferences(demo ? "demo-clima-remoto" : "clima-remoto", Context.MODE_PRIVATE);
        String text = sp.getString("s", "");
        if (text.isEmpty() && !demo) {   // preferenze vuote (es. launcher reinstallato): si riparte dal file
            String f = DocsFile.read(app, FILE, "climaRemoto.file", "climaRemoto.permesso");
            if (f != null) text = f;
        }
        parse(text);
        lastWall = sp.getLong("last", 0L);
        open = decode(sp.getString("open", ""));
    }

    /**
     * Ogni lettura di {@link EnergyMonitor} (circa 1 s), sul suo thread.
     * @param remote auto spenta e clima acceso
     * @param kwh energia netta tolta alla batteria dall'ultima lettura (0 se non misurata)
     */
    static synchronized void sample(boolean remote, float soc, double kwh, float outsideTemp) {
        if (sp == null) return;
        long wall = System.currentTimeMillis();
        if (wall < VALID_WALL) return;
        float pct = soc > 0f && soc <= 100f ? soc : Float.NaN;
        if (remote) {
            if (open != null && wall - lastWall > CONTINUE_MS) close(lastWall, Float.NaN);
            if (open == null) {
                open = new Session();
                open.start = wall;
                open.socStart = pct;
                Diag.put("climaRemoto.inizio", "clima acceso da remoto alle " + hm(wall) + (Float.isNaN(pct) ? "" : " · batteria " + pct + " %"));
            } else if (wall - lastWall > GAP_MS) {
                open.partial = true;   // la radio si era spenta: una parte non è misurata
            }
            if (Float.isNaN(open.socStart)) open.socStart = pct;
            if (Float.isNaN(open.outTemp) && outsideTemp > -100f) open.outTemp = outsideTemp;   // -10000 = non letta
            if (kwh > 0) open.kwh += kwh;
            open.end = wall;
            lastWall = wall;
            if (++tick % SAVE_EVERY == 0) save(false);
        } else if (open != null) {
            // fine: auto avviata, clima spento o radio riaccesa dopo (la batteria letta adesso va solo nel log)
            boolean near = wall - lastWall <= CONTINUE_MS;
            close(open.partial && near ? wall : lastWall, near ? pct : Float.NaN);
        }
    }

    /** Chiude la sessione aperta. La batteria letta alla fine va solo nel log, non nel conto. */
    private static void close(long end, float socEnd) {
        Session s = open;
        open = null;
        s.end = Math.max(s.start, end);
        s.socEnd = socEnd;
        done.add(s);
        while (done.size() > MAX_SESSIONS) done.remove(0);
        Diag.put("climaRemoto.fine", hm(s.start) + " → " + hm(s.end) + " · " + s.minutes() + " min · "
                + String.format(Locale.US, "%.2f kWh (%.1f %%)", s.kwh, percent(s.kwh))
                + (s.partial ? " misurati in parte (radio spenta per un tratto)" : " misurati")
                + " · batteria " + s.socStart + " → " + s.socEnd);
        save(true);
    }

    /** Ultima sessione chiusa, o quella in corso; null se non ce ne sono. */
    public static synchronized Session last() {
        if (open != null) return copy(open);
        return done.isEmpty() ? null : copy(done.get(done.size() - 1));
    }

    /** Tutte le accensioni, dalla più recente (compresa quella in corso): copie, si possono leggere dal thread principale. */
    public static synchronized List<Session> all() {
        List<Session> out = new ArrayList<>(done.size() + 1);
        if (open != null) out.add(copy(open));
        for (int i = done.size() - 1; i >= 0; i--) out.add(copy(done.get(i)));
        return out;
    }

    /** cambia quando cambia l'elenco o la sessione in corso (per rifare la tabella solo se serve) */
    public static synchronized int version() { return done.size() * 100003 + (open == null ? 0 : 1 + (int) (open.end / 2000L % 50000L)); }

    /** true se il clima da remoto è acceso adesso */
    public static synchronized boolean running() { return open != null; }

    /** kWh del clima da remoto di oggi (sessioni iniziate oggi, compresa quella in corso) e quante sono: {kWh, numero} */
    public static synchronized double[] today() {
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        long from = cal.getTimeInMillis();
        double kwh = 0;
        int n = 0;
        for (Session s : done) if (s.start >= from) { kwh += s.kwh; n++; }
        if (open != null && open.start >= from) { kwh += open.kwh; n++; }
        return new double[]{kwh, n};
    }

    /** kWh come % della batteria (capacità utile × salute) */
    public static float percent(double kwh) {
        return (float) (kwh / ChargeHistory.capacityKwh() * 100.0);
    }

    // ---- salvataggio

    private static void save(boolean withFile) {
        StringBuilder b = new StringBuilder();
        for (Session s : done) b.append(encode(s)).append('\n');
        final String text = b.toString();
        sp.edit().putString("s", text).putString("open", open == null ? "" : encode(open)).putLong("last", lastWall).apply();
        if (withFile && !demo) {   // siamo sul thread dei consumi, non su quello principale
            DocsFile.write(app, FILE, "# inizio|fine|kWh|batteria inizio|batteria fine|in parte|stimato|temperatura esterna\n" + text,
                    "climaRemoto.file", "climaRemoto.permesso");
        }
    }

    private static void parse(String text) {
        done.clear();
        for (String line : text.split("\n")) {
            Session s = decode(line);
            if (s != null) done.add(s);
        }
        while (done.size() > MAX_SESSIONS) done.remove(0);
    }

    private static String encode(Session s) {
        return s.start + "|" + s.end + "|" + String.format(Locale.US, "%.4f", s.kwh) + "|" + s.socStart + "|" + s.socEnd
                + "|" + (s.partial ? 1 : 0) + "|" + (s.estimated ? 1 : 0) + "|" + s.outTemp;
    }

    private static Session decode(String line) {
        if (line == null || line.isEmpty() || line.startsWith("#")) return null;
        String[] p = line.split("\\|", -1);
        if (p.length < 7) return null;
        try {
            Session s = new Session();
            s.start = Long.parseLong(p[0]);
            s.end = Long.parseLong(p[1]);
            s.kwh = Double.parseDouble(p[2]);
            s.socStart = Float.parseFloat(p[3]);
            s.socEnd = Float.parseFloat(p[4]);
            s.partial = "1".equals(p[5]);
            s.estimated = "1".equals(p[6]);
            if (p.length > 7) s.outTemp = Float.parseFloat(p[7]);   // le righe vecchie non l'hanno
            return s;
        } catch (NumberFormatException e) {
            Diag.put("climaRemoto.rigaScartata", line + " · " + e);
            return null;
        }
    }

    private static Session copy(Session o) {
        Session s = new Session();
        s.start = o.start; s.end = o.end; s.kwh = o.kwh; s.socStart = o.socStart; s.socEnd = o.socEnd;
        s.partial = o.partial; s.estimated = o.estimated; s.outTemp = o.outTemp;
        return s;
    }

    private static String hm(long t) { return new SimpleDateFormat("HH:mm", Locale.ROOT).format(new Date(t)); }
}

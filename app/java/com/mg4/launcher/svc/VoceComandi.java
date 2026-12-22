package com.mg4.launcher.svc;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * Assistente vocale: lista chiusa delle frasi (grammatica per Vosk) e loro significato.
 * Solo Java puro, senza Android: si prova sul PC con tools/voce/prova.py.
 * Le frasi nascono da modelli: (a|b) = una delle due, [x] = facoltativo, NUM = gradi, VENT = livello ventola.
 * Il significato si ricava dalle parole chiave del testo riconosciuto, non dalla frase intera: così regge anche
 * quando il riconoscitore unisce due frasi o ne salta un pezzo.
 */
public final class VoceComandi {
    public static final int NESSUNO = 0, CLIMA_ON = 1, CLIMA_OFF = 2, AC_ON = 3, AC_OFF = 4, AUTO = 5, TEMP = 6, TEMP_SU = 7,
            TEMP_GIU = 8, VENT = 9, VENT_SU = 10, VENT_GIU = 11, SBRINA_ON = 12, SBRINA_OFF = 13, SEDILE = 14, VOLANTE_ON = 15,
            VOLANTE_OFF = 16, VOL_SU = 17, VOL_GIU = 18, MUTO = 19, AUDIO = 20, RISPONDI = 21, CHIUDI = 22, RIFIUTA = 23,
            CHIAMA = 24, RICHIAMA = 25, FINESTRINI = 26, ANNULLA = 27, AIUTO = 28;

    /** lato dei sedili */
    public static final int GUIDA = 0, PASSEGGERO = 1, ENTRAMBI = 2;
    /** valori speciali di {@link Cmd#n} per la ventola */
    public static final int MASSIMO = 100, MINIMO = -100;

    public static final int TEMP_MIN = 17, TEMP_MAX = 33, VENT_MAX = 11;

    /** Comando capito: tipo, numero (gradi, livello, passo), lato dei sedili, nome detto dopo «chiama». */
    public static final class Cmd {
        public final int tipo, n, lato;
        public final String nome;

        Cmd(int tipo, int n, int lato, String nome) {
            this.tipo = tipo;
            this.n = n;
            this.lato = lato;
            this.nome = nome;
        }

        @Override
        public String toString() {
            return tipo + ":" + n + ":" + lato + (nome == null ? "" : ":" + nome);
        }
    }

    private static final String[] UNITA = {"zero", "uno", "due", "tre", "quattro", "cinque", "sei", "sette", "otto", "nove", "dieci",
            "undici", "dodici", "tredici", "quattordici", "quindici", "sedici", "diciassette", "diciotto", "diciannove", "venti",
            "ventuno", "ventidue", "ventitré", "ventiquattro", "venticinque", "ventisei", "ventisette", "ventotto", "ventinove",
            "trenta", "trentuno", "trentadue", "trentatré"};
    private static final Map<String, Integer> NUMERI = new HashMap<>();

    static {
        for (int i = 0; i < UNITA.length; i++) NUMERI.put(UNITA[i], i);
    }

    private static final String ON = "(accendi|attiva|metti)", OFF = "(spegni|disattiva|togli)", SU = "(alza|aumenta)",
            GIU = "(abbassa|diminuisci)", LATO = "[guida|del guidatore|passeggero|del passeggero]";

    private static final String[] MODELLI = {
            // clima
            ON + " [il] (clima|climatizzatore)", OFF + " [il] (clima|climatizzatore)",
            ON + " (l'aria|aria) condizionata", OFF + " (l'aria|aria) condizionata",
            ON + " [il] condizionatore", OFF + " [il] condizionatore",
            "[metti] [il] clima [in] automatico",
            "[imposta|metti] [la] temperatura a NUM [gradi]", "[metti] NUM gradi",
            "(imposta|metti|porta|regola) [il] (clima|climatizzatore) a NUM [gradi]", "(clima|climatizzatore) a NUM [gradi]",
            "(imposta|metti|porta) la temperatura del clima a NUM [gradi]", "fa caldo", "fa freddo", "ho troppo caldo", "ho troppo freddo",
            SU + " [la] temperatura", GIU + " [la] temperatura", "ho caldo", "ho freddo",
            SU + " [la] ventola", GIU + " [la] ventola", "ventola (al massimo|al minimo)", "ventola a VENT", "più aria", "meno aria",
            "(sbrinare|sbrinamento) [il|del] parabrezza", ON + " [lo] sbrinamento", OFF + " [lo] sbrinamento",
            // sedili e volante riscaldati
            "(accendi|attiva|scalda) [il] sedile [riscaldato] " + LATO, OFF + " [il] sedile [riscaldato] " + LATO,
            "(accendi|attiva|scalda) [i] sedili", OFF + " [i] sedili",
            ON + " [il] riscaldamento [del] sedile " + LATO, OFF + " [il] riscaldamento [del] sedile " + LATO,
            "sedile " + LATO + " [a] livello (uno|due|tre)", "sedile " + LATO + " (al massimo|al minimo)",
            "(accendi|attiva|scalda) [il] volante [riscaldato]", OFF + " [il] volante [riscaldato]",
            ON + " [il] riscaldamento [del] volante", OFF + " [il] riscaldamento [del] volante",
            // volume
            SU + " [il] volume", GIU + " [il] volume", "più forte", "più piano", "muto", "silenzio", "togli il volume",
            "(riattiva|rimetti|attiva) (l'audio|audio|il volume)",
            // 22/12: senza queste «spegni radio» usciva come «spegni gradi»; vale come muto / riattiva l'audio
            "(spegni|disattiva|togli) [la] radio", "(accendi|attiva|riattiva) [la] radio",
            // telefono
            "rispondi [alla chiamata]", "riaggancia", "riattacca", "metti giù", "(chiudi|termina) [la] (chiamata|telefonata)",
            "rifiuta [la chiamata]", "richiama", "(richiama|chiama) ultimo numero",
            // finestrini
            "(apri|chiudi|abbassa|alza) (i finestrini|il finestrino|tutti i finestrini)",
            // varie
            "annulla", "niente", "lascia stare",
            // 23/11: guida dei comandi (si apre la pagina Impostazioni › Sistema › Comandi vocali)
            "aiuto", "cosa posso dire", "cosa sai fare", "(quali sono i|che) comandi [ci sono]",
    };

    /**
     * Parole «esca»: comuni in italiano e senza significato per i comandi. Con la lista chiusa Vosk trasforma i discorsi
     * qualsiasi in parole della lista; con le esche li trasforma in queste invece che in comandi («il clima togli»).
     */
    private static final String ESCHE = (
            "io tu lui lei noi voi loro mi ti ci vi si me te lo la li le gli ne un una il i del della dei delle al "
            + "alla ai alle dal dalla nel nella sul sulla con per tra fra di da in su ma e o anche ancora già sempre "
            + "mai poco tanto tutto tutti qualcosa che chi cosa come dove quando quanto perché se non no sì ok "
            + "va bene allora poi dopo prima adesso ora oggi ieri domani stasera stamattina sera mattina notte giorno "
            + "settimana mese anno ore minuti tempo volta casa lavoro strada città paese mare montagna lago scuola "
            + "ufficio negozio supermercato stazione aeroporto ospedale centro cinema ristorante pizza pranzo cena "
            + "colazione caffè birra vino acqua pane latte amico amici amica famiglia mamma papà figlio figlia "
            + "fratello sorella moglie marito bambini ragazzi gente persona signore signora essere sono è siamo siete "
            + "era stato avere ho hai ha abbiamo avete hanno fare faccio fai fa facciamo fatto andare vado vai "
            + "andiamo andato venire vengo vieni viene venuto dire dico dici dice detto vedere vedo vedi visto sapere "
            + "so sai sa pensare penso pensi credo volere voglio vuoi vuole potere posso puoi può dovere devo devi "
            + "deve parlare parla parlo mangiare mangio bere prendere prendo prendi lasciare guardare guarda sentire "
            + "sento senti aspetta aspettare arrivare arrivo arriva partire parto uscire esco entrare tornare torno "
            + "giocare lavorare dormire comprare pagare costa soldi euro bello bella brutto buono buona grande "
            + "piccolo nuovo vecchio lungo corto vero giusto facile difficile pronto stanco contento felice triste "
            + "partita squadra gol film libro musica canzone telefono messaggio macchina auto benzina traffico "
            + "semaforo destra sinistra dritto qui là lì vicino lontano sopra sotto dentro fuori insieme ciao grazie "
            + "prego scusa permesso piacere bravo davvero certo forse magari comunque quindi però invece proprio solo");

    private VoceComandi() {}

    /**
     * Tutte le frasi della grammatica. {@code nomi}: nomi dei contatti già in minuscolo e con le sole parole che il
     * modello conosce (per «chiama …»); può essere null.
     */
    public static List<String> frasi(List<String> nomi) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (String m : MODELLI) espandi(m.split(" "), 0, "", out);
        if (nomi != null) for (String n : nomi) {
            out.add("chiama " + n);
            out.add("telefona a " + n);
        }
        return new ArrayList<>(out);
    }

    /** La stessa lista nel formato che vuole Vosk: ["frase", …, "[unk]"]. */
    public static String grammatica(List<String> nomi) {
        StringBuilder sb = new StringBuilder(20000).append('[');
        for (String f : frasi(nomi)) sb.append('"').append(f).append("\",");
        for (String e : ESCHE.split(" ")) sb.append('"').append(e).append("\",");
        return sb.append("\"[unk]\"]").toString();
    }

    /** Parole usate dai modelli (senza i nomi): per controllare che il modello le conosca tutte. */
    public static List<String> parole() {
        LinkedHashSet<String> w = new LinkedHashSet<>();
        for (String f : frasi(null)) for (String p : f.split(" ")) w.add(p);
        return new ArrayList<>(w);
    }

    private static void espandi(String[] t, int i, String acc, LinkedHashSet<String> out) {
        if (i == t.length) {
            out.add(acc.trim());
            return;
        }
        String s = t[i];
        // un gruppo può contenere spazi: si ricompone fino alla parentesi chiusa
        char open = s.charAt(0);
        if (open == '(' || open == '[') {
            char close = open == '(' ? ')' : ']';
            StringBuilder g = new StringBuilder(s);
            int j = i;
            while (g.charAt(g.length() - 1) != close) g.append(' ').append(t[++j]);
            String[] alt = g.substring(1, g.length() - 1).split("\\|");
            if (open == '[') espandi(t, j + 1, acc, out);
            for (String a : alt) espandi(t, j + 1, acc + " " + a, out);
        } else if (s.equals("NUM")) {
            for (int n = TEMP_MIN; n <= TEMP_MAX; n++) espandi(t, i + 1, acc + " " + UNITA[n], out);
        } else if (s.equals("VENT")) {
            for (int n = 1; n <= VENT_MAX; n++) espandi(t, i + 1, acc + " " + UNITA[n], out);
        } else {
            espandi(t, i + 1, acc + " " + s, out);
        }
    }

    /** parole che da sole non bastano: con loro serve anche il verbo o il numero giusto */
    private static final String[] VERBI_ON = {"accendi", "attiva", "avvia", "metti", "scalda", "riscalda"};

    /**
     * Dal testo riconosciuto al comando. Mai null: se non si capisce, tipo NESSUNO.
     * Si guardano le parole chiave, non la frase intera («imposta il clima a ventuno gradi» e «climatizzatore a ventuno
     * gradi» vanno bene come «temperatura a ventuno»). Ogni comando chiede una coppia di parole che insieme non escono
     * per caso (temperatura + numero, sedile + lato, volume + su/giù…), perché Vosk, con la lista chiusa, trasforma
     * anche i discorsi qualsiasi in parole della lista («silo a manfredi toner…»).
     */
    public static Cmd capisci(String testo) {
        String s = testo == null ? "" : testo.replace("[unk]", " ").trim().replaceAll(" +", " ");
        if (s.isEmpty()) return cmd(NESSUNO);
        String[] w = s.split(" ");
        boolean off = ha(w, "spegni", "disattiva", "togli", "ferma"), on = ha(w, VERBI_ON),
                su = ha(w, "alza", "aumenta", "sali"), giu = ha(w, "abbassa", "diminuisci", "scendi"),
                piu = ha(w, "più"), meno = ha(w, "meno");
        int num = -1;
        for (String p : w) {
            Integer n = NUMERI.get(p);
            if (n != null) num = n;
        }
        // telefono e annulla
        if (ha(w, "annulla") || s.contains("lascia stare") || (w.length == 1 && w[0].equals("niente"))) return cmd(ANNULLA);
        // guida dei comandi: «aiuto», «cosa posso dire», «cosa sai fare», «quali sono i comandi»
        if (ha(w, "aiuto", "comandi") || s.contains("cosa posso dire") || s.contains("cosa sai fare")) return cmd(AIUTO);
        // rispondi / rifiuta: all'inizio della frase o con «chiamata» (in un discorso una parola simile esce per caso:
        // «la partita è finita» → «la partita rifiuta»)
        boolean chiamata = ha(w, "chiamata", "telefonata");
        if (w[0].equals("rispondi") || (chiamata && ha(w, "rispondi"))) return cmd(RISPONDI);
        if (w[0].equals("rifiuta") || (chiamata && ha(w, "rifiuta"))) return cmd(RIFIUTA);
        if (ha(w, "riaggancia", "riattacca", "termina") || s.contains("metti giù") || (ha(w, "chiudi") && ha(w, "chiamata", "telefonata")))
            return cmd(CHIUDI);
        if (ha(w, "richiama") || s.contains("ultimo numero")) return cmd(RICHIAMA);
        // 1.0.1.145: niente «telefono a …» («telefono» è anche tra le esche: «il telefono a mamma è scarico» chiamava)
        int k = indice(w, "chiama", "telefona");
        if (k >= 0) {
            int a = k + 1;
            if (a < w.length && w[a].equals("a")) a++;
            if (a < w.length) return new Cmd(CHIAMA, 0, 0, unisci(w, a));
        }
        // finestrini (prima di «alza» e «abbassa» di volume e temperatura)
        if (ha(w, "finestrini", "finestrino")) return new Cmd(FINESTRINI, ha(w, "apri", "abbassa") ? 1 : 0, 0, null);
        // volante e sedili riscaldati
        // «scalda» arriva a volte come «caldo»: con sedile o volante vale come accendi
        boolean scalda = on || ha(w, "riscaldato", "riscaldamento", "caldo");
        if (ha(w, "volante")) return off ? cmd(VOLANTE_OFF) : scalda ? cmd(VOLANTE_ON) : cmd(NESSUNO);
        if (ha(w, "sedile", "sedili")) {
            int lato = ha(w, "sedili", "entrambi") ? ENTRAMBI : ha(w, "passeggero") ? PASSEGGERO : GUIDA;
            if (off) return new Cmd(SEDILE, 0, lato, null);
            int liv = ha(w, "minimo") ? 1 : ha(w, "massimo") ? 3 : num >= 1 && num <= 3 ? num : scalda ? 3 : -1;
            return liv < 0 ? cmd(NESSUNO) : new Cmd(SEDILE, liv, lato, null);
        }
        // volume
        if (ha(w, "muto", "silenzio") || (off && ha(w, "volume", "audio", "l'audio", "musica", "radio"))) return cmd(MUTO);
        if ((ha(w, "riattiva", "rimetti") || on) && ha(w, "audio", "l'audio", "volume", "musica", "radio")) return cmd(AUDIO);
        if (ha(w, "volume", "musica", "radio")) return cmd(su || piu ? VOL_SU : giu || meno ? VOL_GIU : NESSUNO);
        if (piu && ha(w, "forte")) return cmd(VOL_SU);
        if (piu && ha(w, "piano")) return cmd(VOL_GIU);
        // clima
        boolean climaParola = ha(w, "temperatura", "gradi", "clima", "climatizzatore");
        if (num >= TEMP_MIN && num <= TEMP_MAX && climaParola) return new Cmd(TEMP, num, 0, null);
        if (ha(w, "caldo")) return new Cmd(TEMP_GIU, 2, 0, null);
        if (ha(w, "freddo")) return new Cmd(TEMP_SU, 2, 0, null);
        if (ha(w, "temperatura")) return su || piu ? new Cmd(TEMP_SU, 1, 0, null) : giu || meno ? new Cmd(TEMP_GIU, 1, 0, null) : cmd(NESSUNO);
        if (ha(w, "sbrinare", "sbrinamento", "sbrinatore", "parabrezza")) return cmd(off ? SBRINA_OFF : SBRINA_ON);
        if (ha(w, "condizionata", "condizionatore")) return off ? cmd(AC_OFF) : on ? cmd(AC_ON) : cmd(NESSUNO);
        if (ha(w, "ventola", "ventilazione") || (ha(w, "aria", "l'aria") && (piu || meno))) {
            if (ha(w, "massimo")) return new Cmd(VENT, MASSIMO, 0, null);
            if (ha(w, "minimo")) return new Cmd(VENT, MINIMO, 0, null);
            if (su || piu) return cmd(VENT_SU);
            if (giu || meno) return cmd(VENT_GIU);
            return num >= 1 && num <= VENT_MAX ? new Cmd(VENT, num, 0, null) : cmd(NESSUNO);
        }
        if (ha(w, "clima", "climatizzatore", "riscaldamento"))
            return ha(w, "automatico") ? cmd(AUTO) : off ? cmd(CLIMA_OFF) : on ? cmd(CLIMA_ON) : cmd(NESSUNO);
        return cmd(NESSUNO);
    }

    private static int indice(String[] w, String... parole) {
        for (int i = 0; i < w.length; i++) for (String q : parole) if (w[i].equals(q)) return i;
        return -1;
    }

    private static String unisci(String[] w, int da) {
        StringBuilder sb = new StringBuilder();
        for (int i = da; i < w.length; i++) sb.append(i > da ? " " : "").append(w[i]);
        return sb.toString();
    }

    private static Cmd cmd(int tipo) {
        return new Cmd(tipo, 0, 0, null);
    }

    private static boolean ha(String[] w, String... parole) {
        for (String p : w) for (String q : parole) if (p.equals(q)) return true;
        return false;
    }
}

package com.mg4.launcher.ui;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashSet;
import java.util.Set;

/** Impostazioni del launcher (preferenze «mg4launcher»). Le chiavi salvate non cambiano mai: sono già nelle auto. */
public final class Prefs {
    public static final String[] CAR_COLORS = {
            "Dover White", "Pebble Black", "Camden Grey", "Medal Silver",
            "XPOWER Hunter Green", "Brighton Blue", "Dynamic Red", "Fizzy Orange"};
    // 5: Brighton Blue (MG JAY, azzurro pastello puro senza metallizzato, #1597D4 scelto dall'utente sulla foto) al posto del Piccadilly Blue, che non esiste ed è eliminato
    // (richieste dell'utente 17/11/2026 00:21 e 00:27); gli altri indici non cambiano
    public static final int[] CAR_COLOR_VALUES = {
            0xFFF1F2F1, 0xFF202227, 0xFF5D6166, 0xFFDADDE1,
            0xFF587355, 0xFF1597D4, 0xFFD0060C, 0xFFFF7A00};
    // 0: Dover White #F1F2F1, bianco pastello lucido dalle foto dell'utente, al posto dell'Arctic White (21/11/2026 22:42)
    // 6: Dynamic Red #D0060C, rosso puro metallizzato e lucido dalle foto dell'utente (21/11/2026 22:28)
    // 3: Medal Silver #DADDE1 dalla foto dell'utente, al posto del Cosmic Silver (più scuro) (18/11/2026)
    // 4: XPOWER Hunter Green, verde satinato #587355 dalla foto dell'utente, al posto dell'Ealing Green (18/11/2026)
    // 7: Fizzy Orange (19/12/2026, l'utente: prima «Volcano Orange») pastello puro #FF7A00 dalla foto dell'utente (17/11/2026; prima #E1621F, più rosso)
    /** Cerchi: nomi e grandezza (immagini rim_* tolte il 26/11/2026, non usate) rispetto ai 17" della foto. */
    public static final int[] WHEEL_NAMES = {com.mg4.launcher.R.string.wheel_16, com.mg4.launcher.R.string.wheel_17,
            com.mg4.launcher.R.string.wheel_18_lux, com.mg4.launcher.R.string.wheel_18_xpower};
    /** grandezza dei cerchi rispetto a quelli della foto (16", 17", 18" Luxury, 18" X-Power) */
    public static final float[] WHEEL_SCALE = {0.95f, 1f, 1.06f, 1.06f};
    /** I cerchi della foto dell'auto (di serie): non si ridisegnano. */
    public static final int WHEEL_PHOTO = 1;
    /** valori salvati della scelta del tema */
    public static final String THEME_DAY = "giorno", THEME_NIGHT = "notte", THEME_AUTO = "auto";

    /** file delle preferenze del launcher */
    static final String FILE = "mg4launcher";   // anche WallRotation
    private final SharedPreferences sp;

    public Prefs(Context c) {
        sp = c.getSharedPreferences(FILE, Context.MODE_PRIVATE);
        com.mg4.launcher.svc.CarTurnPack.classic = !sp.getBoolean("carBlender", true);   // 20/12/2026: stile auto scelto
        // 1.0.1.124: la targa di partenza ora è vuota (gli APK dati ad altri non mostrano la nostra). Chi aveva già il
        // launcher configurato e non aveva mai scritto la targa si tiene quella che vedeva.
        if (!sp.contains("targaMigrata")) {
            SharedPreferences.Editor e = sp.edit().putBoolean("targaMigrata", true);
            // versione pubblica: nessuna targa di partenza
            e.apply();
        }
    }

    // --- lettura e scrittura (29/11/2026: un solo punto per ogni tipo; set* salva in sottofondo, store* subito) ---

    private boolean flag(String key, boolean def) { return sp.getBoolean(key, def); }

    private String text(String key, String def) { return sp.getString(key, def); }

    private int number(String key, int def) { return sp.getInt(key, def); }

    private long longNum(String key, long def) { return sp.getLong(key, def); }

    private float decimal(String key, float def) { return sp.getFloat(key, def); }

    private void setFlag(String key, boolean v) { sp.edit().putBoolean(key, v).apply(); }

    private void setText(String key, String v) { sp.edit().putString(key, v).apply(); }

    private void setNumber(String key, int v) { sp.edit().putInt(key, v).apply(); }

    private void storeFlag(String key, boolean v) { sp.edit().putBoolean(key, v).commit(); }

    private void storeNumber(String key, int v) { sp.edit().putInt(key, v).commit(); }

    /** valore salvato se è uno di quelli ammessi, altrimenti {@code def} */
    private String choice(String key, String def, String... allowed) {
        String v = sp.getString(key, def);
        for (String a : allowed) if (a.equals(v)) return v;
        return def;
    }

    /** 1.0.1.124: ordine dei tasti della barra e delle schede della home (chiavi separate da virgola; "" = di serie). */
    public String barOrder() { return text("barOrder", ""); }

    public void setBarOrder(String o) { setText("barOrder", o == null ? "" : o); }

    public String tileOrder() { return text("tileOrder", ""); }

    /** 1.0.1.125: ordine delle app nella pagina App, per gruppo ("rivela", "mg", "mie"): chiavi separate da "\n" */
    public String appOrder(String group) { return text("appOrder." + group, ""); }

    public void setAppOrder(String group, String o) { setText("appOrder." + group, o == null ? "" : o); }

    /** 1.0.1.124: app messe al posto dei tasti della barra: "chiave=pacchetto|etichetta;…" */
    public String barApps() { return text("barApps", ""); }

    public void setBarApps(String v) { setText("barApps", v == null ? "" : v); }

    /** 16/11 (Chat N): tasti della barra nascosti, chiavi separate da virgola (Home e Veicolo non si nascondono). */
    public String barHidden() { return text("barHidden", ""); }

    public void setBarHidden(String v) { setText("barHidden", v == null ? "" : v); }

    public void setTileOrder(String o) { setText("tileOrder", o == null ? "" : o); }
    /** 1.0.1.132: riquadri della home nascosti («batteria,meteo»…) */
    public String tileHidden() { return text("tileNascosti", ""); }
    public void setTileHidden(String h) { setText("tileNascosti", h == null ? "" : h); }
    /** 28/11: riquadri della home a mezza altezza («batteria,meteo»…) */
    public String tileHalf() { return text("tileMezzi", ""); }
    public void setTileHalf(String h) { setText("tileMezzi", h == null ? "" : h); }
    /** 28/11: colonne scelte a mano per i riquadri della home («auto:3»…) */
    public String tileCols() { return text("tileColonne", ""); }
    public void setTileCols(String c) { setText("tileColonne", c == null ? "" : c); }
    /** 29/11: cella di ogni riquadro della home («auto:2:0»: chiave, colonna 0–7, 1 = metà sotto; "" = come prima) */
    public String tilePos() { return text("tilePosizioni", ""); }
    public void setTilePos(String c) { setText("tilePosizioni", c == null ? "" : c); }

    /** 23/12/2026 (Chat N): layout salvati della home, elenco JSON (vedi HomeLayouts); "" = nessuno */
    public String homeLayouts() { return text("homeLayouts", ""); }
    public void setHomeLayouts(String v) { setText("homeLayouts", v == null ? "" : v); }

    /** 1.0.1.109: targa disegnata sull'auto (Impostazioni › Auto). */
    public String plate() {
        return text("targa", "");
    }

    public void setPlate(String p) {
        setText("targa", p == null ? "" : p.trim().toUpperCase(java.util.Locale.ROOT));
    }

    /** 22/12/2026: paese della targa sull'auto (codici di PlateArt), di serie Italia. */
    public String plateCountry() { return text("targaPaese", "IT"); }
    public void setPlateCountry(String c) { setText("targaPaese", c); }

    /** 27/11/2026: nome del tester (facoltativo, vuoto di serie), scritto in cima ai log inviati. Al massimo 30 caratteri. */
    public String testerName() {
        return text("testerNome", "");
    }

    public void setTesterName(String n) {
        String clean = n == null ? "" : n.replaceAll("[\\r\\n\\t]", " ").trim();
        if (clean.length() > 30) clean = clean.substring(0, 30).trim();
        setText("testerNome", clean);
    }

    public int carColorIndex() {
        return Math.max(0, Math.min(CAR_COLORS.length - 1, sp.getInt("carColor", 5)));
    }

    public void setCarColorIndex(int i) {
        setNumber("carColor", i);
    }

    /** 20/12/2026: auto rifatte con Blender (72 viste, di serie) o classiche (8 viste); vale per i colori che hanno entrambe. */
    public boolean carBlender() {
        return flag("carBlender", true);
    }

    public void setCarBlender(boolean b) {
        setFlag("carBlender", b);
        com.mg4.launcher.svc.CarTurnPack.classic = !b;
        com.mg4.launcher.svc.Diag.put("auto.stile", b ? "blender" : "classiche");
    }

    public boolean blackRoof() {
        return flag("blackRoof", true);
    }

    public void setBlackRoof(boolean b) {
        setFlag("blackRoof", b);
    }

    public String themeMode() {
        return text("theme", THEME_AUTO);
    }

    public void setThemeMode(String m) {
        setText("theme", m);
    }

    /** Schermo › "Passaggio graduale al tramonto": con il tema Automatico lo sfondo cambia piano in circa 30 minuti. */
    public boolean gradualSunset() {
        return flag("tramontoGraduale", true);
    }

    public void setGradualSunset(boolean b) {
        setFlag("tramontoGraduale", b);
    }

    /** Stato del passaggio graduale (vedi NightFade): da quale miscela, verso giorno/notte, quando è partito. */
    public float fadeFrom() {
        return decimal("tramontoDa", -1f);
    }

    public int fadeTo() {
        return number("tramontoVerso", -1);
    }

    /** ultima ora di sistema ritenuta valida (per capire se l'orologio si è riallineato dopo l'accensione) */
    public long lastWallMs() {
        return longNum("orologioValido", 0L);
    }

    public void setLastWallMs(long v) {
        sp.edit().putLong("orologioValido", v).apply();
    }

    public long fadeStart() {
        return longNum("tramontoInizio", 0L);
    }

    public void setFade(float from, int to, long start) {
        sp.edit().putFloat("tramontoDa", from).putInt("tramontoVerso", to).putLong("tramontoInizio", start).apply();
    }

    public void clearFade() {
        sp.edit().remove("tramontoDa").remove("tramontoVerso").remove("tramontoInizio").apply();
    }

    /** Auto › AUTO 3D IN HOME: l'auto 3D nella scheda Auto della home (spenta: icona semplice, niente modello in memoria). */
    public boolean car3dHome() {
        return flag("auto3dHome", true);
    }

    public void setCar3dHome(boolean b) {
        setFlag("auto3dHome", b);
    }

    /** Auto in home: ultima vista scelta col tocco (0..7), ritrovata a ogni accensione. */
    public int carView() {
        return Math.max(0, Math.min(7, number("autoVista", 0)));
    }

    public void setCarView(int v) {
        setNumber("autoVista", v);
    }

    // 07/12/2026 (l'utente): spia ( P ) e riscaldamento batteria sulla scheda Auto sempre attivi; le vecchie scelte "spiaP" e "risc" non contano più.

    /** Auto › AUTO 3D IN HOME: fari e frecce dell'auto 3D come sull'auto vera.
     *  26/11/2026: sempre attivi (interruttore tolto); la vecchia scelta "auto3dLuci" non conta più. */
    public boolean car3dLights() {
        return true;
    }

    public void setCar3dLights(boolean b) {
        setFlag("auto3dLuci", b);
    }

    /** Auto › AUTO 3D IN HOME: ruote che sterzano, vista dietro in retromarcia. */
    public boolean car3dFollow() {
        return flag("auto3dSterzo", true);
    }

    // --- app installate nascoste dalla griglia ---

    /** chiavi delle app nascoste (copia: Android non vuole che si cambi l'insieme che restituisce) */
    public Set<String> hiddenApps() {
        Set<String> saved = sp.getStringSet("hiddenApps", null);
        return saved == null ? new HashSet<>() : new HashSet<>(saved);
    }

    public void setAppHidden(String key, boolean hide) {
        Set<String> keys = hiddenApps();
        boolean changed = hide ? keys.add(key) : keys.remove(key);
        if (changed) sp.edit().putStringSet("hiddenApps", keys).apply();
    }

    // --- aggiornamenti da GitHub ---
    /** 1.0.1.142: scelto alla compilazione (build.sh: UPDATE_REPO); per un tester esterno il suo repository. */
    public static final String DEFAULT_REPO = com.mg4.launcher.svc.UpdConfig.REPO;
    private static final boolean TESTER = !"andneg7/rivela-mg4-launcher".equals(DEFAULT_REPO);
    /** Nomi precedenti del repository (rinominato): si passa da soli al nuovo. */
    public String updateRepo() {
        // versione privata: sempre il proprio repository (anche se l'auto ne aveva salvato un altro)
        if (!DEFAULT_REPO.equals(sp.getString("ghRepo", DEFAULT_REPO))) setText("ghRepo", DEFAULT_REPO);
        return DEFAULT_REPO;
    }

    /** Token GitHub di sola lettura: serve perché il repository è privato. */
    public String githubToken() {
        String t = TESTER ? "" : sp.getString("ghToken", "");   // tester: sempre e solo il token compilato (il suo)
        return t.isEmpty() ? com.mg4.launcher.svc.UpdConfig.token() : t;
    }

    // --- navigatore predefinito: "auto" (telefono se collegato, altrimenti MG), "mg", "phone" o nome pacchetto ---
    public static final String NAV_AUTO = "auto", NAV_MG = "mg", NAV_PHONE = "phone";

    public String navApp() {
        return text("navApp", NAV_AUTO);
    }

    public void setNavApp(String v) {
        setText("navApp", v);
    }

    // --- lingua: "auto" (lingua dell'auto) oppure "it" o "en" ---
    public String language() {
        return text("language", com.mg4.launcher.L.AUTO);
    }

    public void setLanguage(String code) {
        setText("language", code);
    }

    // --- visualizzazione ---
    public boolean socDecimals() {
        return flag("socDecimals", false);
    }

    /** 20/11/2026: Energia › Ricarica con la grafica «batteria nell'auto» invece dell'auto 3D con la colonnina. */
    public boolean energyBatteryCar() {
        return flag("energiaGrafica", false);
    }

    public void setEnergyBatteryCar(boolean b) {
        setFlag("energiaGrafica", b);
    }

    /** 0.9: percentuale della batteria in grande e autonomia accanto alla barra (km e % invertiti). */
    public boolean socBig() {
        return flag("socBig", false);
    }

    public boolean showTpms() {
        return flag("showTpms", false);
    }

    /**
     * 21/11/2026: barra del volume Rivela sopra quella MG (VolumeBar). Dal 24/11/2026 sempre attiva (richiesta
     * dell'utente): tolta l'opzione, la vecchia chiave «barraVolume» non si legge più.
     */
    public boolean volumeBar() {
        return true;
    }

    /** 21/11/2026: aggiornamenti cercati e scaricati anche con i dati dell'auto (di serie solo in Wi-Fi), vedi Updater */
    public boolean updatesOnMobile() {
        return flag(com.mg4.launcher.svc.Updater.K_MOBILE, false);
    }

    public void setUpdatesOnMobile(boolean on) {
        setFlag(com.mg4.launcher.svc.Updater.K_MOBILE, on);
    }

    /** Avviso (pallino sull'icona dell'auto) quando su GitHub c'è una versione nuova. */
    public boolean updatePopup() {
        return flag("updatePopup", true);
    }

    /** Dimensione dei comandi: 0 Normale, 1 Grande, 2 Molto grande. */
    public static final float[] UI_SCALES = {1f, 1.15f, 1.3f};

    public int uiScale() {
        // solo grafica nuova: dimensione fissa "Normale" (un valore grande salvato prima non conta più)
        return 0;
    }

    /**
     * Pagina App: icone «Molto grande» (+30 %, 8 colonne). Dal 24/11/2026 per tutti (richiesta dell'utente):
     * tolta la scelta «Normale» (9 colonne), la vecchia chiave «dimensioneAppNuova» non si legge più.
     */
    public int appsColumns() {
        return 8;
    }

    public float appsScaleFactor() {
        return 1.3f;
    }

    public float uiScaleFactor() {
        return UI_SCALES[uiScale()];
    }

    /**
     * Disposizione della home: 0 = classica, 1 = nuova (scheda auto 3D a destra). Ora sempre la nuova: la scelta
     * non è più nelle impostazioni (la classica resta solo come ripiego se la nuova non si costruisce).
     */
    public int homeLayout() {
        return 1;
    }

    /** Posizione di guida: "auto" (come l'auto), "left", "right". */
    public static final String DRIVE_AUTO = "auto", DRIVE_LEFT = "left", DRIVE_RIGHT = "right";

    public String driveSide() {
        return choice("posizioneGuida", DRIVE_AUTO, DRIVE_LEFT, DRIVE_RIGHT);
    }

    /** Temperatura interna sotto quella esterna (spenta di default: molte auto non la forniscono). */
    public boolean showInsideTemp() {
        return flag("showInsideTemp", false);
    }

    // --- novità 0.8.0 ---

    /** Unità della pressione pneumatici: "auto" (come il quadro), "bar", "kpa", "psi". */
    public static final String TYRE_AUTO = "auto", TYRE_BAR = "bar", TYRE_KPA = "kpa", TYRE_PSI = "psi";

    /** Impostazioni › Schermo › Sfondo: coppie giorno/notte con lo stesso motivo (0 = Tramonto, l'originale). */
    public static final String[] WALL_NAMES = {"Tramonto", "Aurora", "Oceano", "Lavanda", "Glow", "Seta", "Neon", "Monolite", "Carbon"};
    private static final String[] WALL_NAMES_EN = {"Sunset", "Aurora", "Ocean", "Lavender", "Glow", "Silk", "Neon", "Monolith", "Carbon"};

    /** nome dello sfondo di serie nella lingua del launcher */
    public static String wallName(int i) {
        return (com.mg4.launcher.L.it() ? WALL_NAMES : WALL_NAMES_EN)[i];
    }

    // 21/11/2026: immagini dell'utente; 24/11/2026: tolti Ambra, Eclissi, Smeraldo e Fibra (richiesta dell'utente),
    // chi li aveva scelti passa a Tramonto (vedi migrateWallpaper); 26/11/2026: tolti anche Pesca e Grafite (utente)
    public static final int[] WALL_DAY = {
            com.mg4.launcher.R.drawable.sfondo_tramonto, com.mg4.launcher.R.drawable.sfondo_aurora_giorno,
            com.mg4.launcher.R.drawable.sfondo_oceano_giorno, com.mg4.launcher.R.drawable.sfondo_lavanda_giorno,
            com.mg4.launcher.R.drawable.sfondo_glow_giorno, com.mg4.launcher.R.drawable.sfondo_seta_giorno,
            com.mg4.launcher.R.drawable.sfondo_neon_giorno, com.mg4.launcher.R.drawable.sfondo_monolite_giorno,
            com.mg4.launcher.R.drawable.sfondo_carbon_giorno};
    public static final int[] WALL_NIGHT = {
            com.mg4.launcher.R.drawable.sfondo_notte, com.mg4.launcher.R.drawable.sfondo_aurora_notte,
            com.mg4.launcher.R.drawable.sfondo_oceano_notte, com.mg4.launcher.R.drawable.sfondo_lavanda_notte,
            com.mg4.launcher.R.drawable.sfondo_glow_notte, com.mg4.launcher.R.drawable.sfondo_seta_notte,
            com.mg4.launcher.R.drawable.sfondo_neon_notte, com.mg4.launcher.R.drawable.sfondo_monolite_notte,
            com.mg4.launcher.R.drawable.sfondo_carbon_notte};

    /**
     * Leggibilità di giorno (22/11/2026, misurata sui punti più chiari di ogni sfondo, obiettivo contrasto 4,5:1 col testo bianco):
     * WALL_DAY_TOP = opacità (0-255) del velo scuro sfumato dietro la barra in alto (0 = nessun velo);
     * WALL_DAY_GLASS = opacità (0-255) del vetro dei riquadri di giorno (0x73 = quella di prima).
     * Stesso ordine di WALL_NAMES: Tramonto, Aurora, Oceano, Lavanda, Glow, Seta, Neon, Monolite, Carbon.
     */
    public static final int[] WALL_DAY_TOP = {0, 0, 0, 0, 0, 219, 0, 71, 0};
    public static final int[] WALL_DAY_GLASS = {0x7D, 0x7B, 0x85, 0x81, 0x73, 0x7F, 0x73, 0x73, 0x80};   // Carbon 0x80: 18/12/2026, testo grigio 70% ≥ 4,5:1

    /**
     * Una volta sola (24/11/2026): l'indice salvato era quello dell'elenco a 14 sfondi; tolti Ambra (4), Eclissi (8),
     * Smeraldo (10) e Fibra (12) gli altri scalano, e chi aveva uno dei quattro passa a Tramonto (0).
     * I personali (Walls.BASE + id) restano come sono.
     */
    private static final int[] OLD_WALL_TO_NEW = {0, 1, 2, 3, 0, 4, 5, 6, 0, 7, 0, 8, 0, 9};

    /**
     * Una volta sola (26/11/2026): dall'elenco a 10 sfondi tolti Pesca (3) e Grafite (4); gli altri scalano
     * e chi aveva uno dei due passa a Tramonto (0). I personali (Walls.BASE + id) restano come sono.
     */
    private static final int[] WALL10_TO_8 = {0, 1, 2, 0, 0, 3, 4, 5, 6, 7};

    private void migrateWallpaper() {
        if (sp.getBoolean("sfondoElenco8", false)) return;
        int v = sp.getInt("sfondo", 0);
        SharedPreferences.Editor e = sp.edit().putBoolean("sfondoElenco8", true);
        if (!sp.getBoolean("sfondoElenco10", false) && v >= 0 && v < OLD_WALL_TO_NEW.length) v = OLD_WALL_TO_NEW[v];
        if (v >= 0 && v < WALL10_TO_8.length) v = WALL10_TO_8[v];
        e.putBoolean("sfondoElenco10", true).putInt("sfondo", v);
        e.commit();
    }

    /** sfondo di serie scelto (0..7); con uno sfondo personale scelto dà 0 (vedi Walls, che li sa mostrare tutti) */
    public int wallpaper() {
        migrateWallpaper();
        int i = sp.getInt("sfondo", 0);
        return i < 0 || i >= WALL_DAY.length ? 0 : i;
    }

    /** sfondo scelto così com'è salvato: 0..7 di serie, Walls.BASE + id per i personali (24/11/2026) */
    public int wallpaperRaw() {
        migrateWallpaper();
        return number("sfondo", 0);
    }

    /**
     * Leggibilità di giorno misurata sull'immagine del giorno di uno sfondo personale (Walls.analyze, 24/11/2026):
     * {vetro, velo in alto} come WALL_DAY_GLASS / WALL_DAY_TOP; {-1, -1} se non ancora misurata.
     */
    public int[] customVeil(int id) {
        return new int[]{sp.getInt("sfondoVetro" + id, -1), sp.getInt("sfondoVelo" + id, -1)};
    }

    public void setCustomVeil(int id, int glass, int top) {
        sp.edit().putInt("sfondoVetro" + id, glass).putInt("sfondoVelo" + id, top).commit();
    }

    public void clearCustomVeil(int id) {
        sp.edit().remove("sfondoVetro" + id).remove("sfondoVelo" + id).commit();
    }

    public void setWallpaper(int i) {
        storeNumber("sfondo", i);
    }

    /** Impostazioni › Sistema › «Silenzio con il clima da remoto» (vedi RemoteQuiet). */
    public boolean remoteQuiet() {
        return flag("silenzioRemoto", true);
    }

    public void setRemoteQuiet(boolean b) {
        storeFlag("silenzioRemoto", b);
    }

    /**
     * Impostazioni › Sistema › «Ricircolo con l'AUTO» (VehicleClient.keepLoop): accendendo l'AUTO il ricircolo resta
     * quello scelto invece di passare ad «auto»; di serie sì (richiesta dell'utente, 23/11/2026).
     */
    public boolean keepLoopOnAuto() {
        return flag("ricircoloConAuto", true);
    }

    public void setKeepLoopOnAuto(boolean b) {
        storeFlag("ricircoloConAuto", b);
    }

    /** Impostazioni › Sistema › «Blocca i video in marcia» (VideoGuard); di serie sì. */
    public boolean videoBlock() {
        return flag("bloccoVideo", true);
    }

    public void setVideoBlock(boolean b) {
        storeFlag("bloccoVideo", b);
    }

    /** Impostazioni › Sistema › «Video solo con Wi-Fi» (VideoGuard); di serie sì. */
    public boolean videoWifiOnly() {
        return flag("videoSoloWifi", true);
    }

    public void setVideoWifiOnly(boolean b) {
        storeFlag("videoSoloWifi", b);
    }

    /** Impostazioni › Sistema › «App video a schermo intero» (VideoGuard); di serie sì. */
    public boolean videoFullscreen() {
        return flag("videoSchermoIntero", true);
    }

    public void setVideoFullscreen(boolean b) {
        storeFlag("videoSchermoIntero", b);
    }

    /** YouTube a schermo intero (senza la barra in alto); di serie sì. */
    public boolean youtubeFull() {
        return flag("youtubeSchermoIntero", true);
    }

    public void setYoutubeFull(boolean b) {
        setFlag("youtubeSchermoIntero", b);
    }

    /** Impostazioni › Sistema › «Wi-Fi prima del 4G» (vedi NetPriority). */
    public boolean wifiFirst() {
        return flag("wifiPrima", true);
    }

    public void setWifiFirst(boolean b) {
        storeFlag("wifiPrima", b);
    }

    /** Bluetooth e rete › Dati usati (26/11/2026): avviso oltre questi GB di 4G nel periodo scelto; 0 = nessun avviso. */
    public int dataWarnGb() {
        return number("datiSoglia4g", 0);
    }

    public void setDataWarnGb(int gb) {
        setNumber("datiSoglia4g", gb);
    }

    /** Dati usati: periodo mostrato, 0 = ultimi 30 giorni, 1 = questo mese. */
    public int dataPeriod() {
        return number("datiPeriodo", 0);
    }

    public void setDataPeriod(int p) {
        setNumber("datiPeriodo", p);
    }

    /** Rete › Ricerca Wi-Fi automatica (18/11/2026): per 60 minuti dopo l'accensione (pause crescenti) cerca e collega le reti salvate (WifiQuick.startAuto). */
    public boolean wifiAutoSearch() {
        return flag("wifiAutoRicerca", true);
    }

    public void setWifiAutoSearch(boolean b) {
        setFlag("wifiAutoRicerca", b);
    }

    /**
     * Tasto retronebbia sulla scheda dell'auto in home: dal 24/11/2026 sempre presente (richiesta dell'utente: l'auto
     * non ha il tasto fisico); tolto l'interruttore, la vecchia chiave «mostraRetronebbia» non si legge più.
     */
    public boolean showRearFog() {
        return true;
    }

    /** 18/12/2026 (l'utente): toccando la temperatura nella barra si apre il pannello rapido (di serie) o il clima di serie */
    public boolean climaQuickPanel() {
        return flag("climaPannelloRapido", true);
    }

    public void setClimaQuickPanel(boolean b) {
        setFlag("climaPannelloRapido", b);
    }

    /** 16/11: altitudine GPS (sul livello del mare) nella barra in alto della home; di serie spenta (decisione dell'utente 16/11). */
    public boolean showAltitude() {
        return flag("mostraAltitudine", false);
    }

    public void setShowAltitude(boolean b) {
        setFlag("mostraAltitudine", b);
    }

    /** 07/12/2026 (l'utente, Chat T): icona e banner «telefono in carica» sul caricatore wireless; di serie acceso. */
    public boolean showPhoneCharge() {
        return flag("telefonoInCarica", true);
    }

    public void setShowPhoneCharge(boolean b) {
        setFlag("telefonoInCarica", b);
    }

    /** Radio: "Resta sul DAB" (service following dell'auto spento: niente passaggio automatico all'FM). Acceso di default. */
    public boolean stayOnDab() {
        return flag("restaSulDab", true);
    }

    public void setStayOnDab(boolean b) {
        setFlag("restaSulDab", b);
    }

    // --- 1.0.0 ---

    /** Unità delle distanze: "auto" (come il quadro), "km", "mi". */
    public static final String DIST_AUTO = "auto", DIST_KM = "km", DIST_MI = "mi";

    public String distUnit() {
        return choice("unitaDistanza", DIST_AUTO, DIST_KM, DIST_MI);
    }

    public void setDistUnit(String v) {
        setText("unitaDistanza", v);
    }

    /** Tasto 360 della barra: "" predefinito, "orig", "mg4", "app:<pacchetto>", "nascosto". */
    public static final String CAM_ORIGINAL = "orig", CAM_MG4 = "mg4", CAM_APP = "app:", CAM_HIDDEN = "nascosto";

    public String cam360() {
        return text("tasto360", "");
    }

    public void setCam360(String v) {
        setText("tasto360", v == null ? "" : v);
    }

    /** Copia privata: pulsanti Telefono / Radio / Impostazioni della barra. "" predefinito, "app:<pacchetto>", "nascosto". */
    public String slot(String id) {
        return text("slotBarra_" + id, "");
    }

    /** Ultima versione per cui è stato mostrato il popup "Novità". */
    public String newsShownFor() {
        return text("novitaVersione", "");
    }

    public void setNewsShownFor(String v) {
        setText("novitaVersione", v);
    }
}

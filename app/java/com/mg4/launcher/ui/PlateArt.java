package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LightingColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;

import java.util.Locale;

/**
 * Targa disegnata sull'auto (22/12/2026, l'utente: caratteri della targa italiana come quelli veri, più le targhe dei paesi UE).
 * Tutto è disegnato qui, in millimetri veri (targa 520×110): caratteri compresi, tratto per tratto. Nessun font di terzi
 * (il launcher ha anche una versione pubblica) e nessuna dipendenza dal font della radio. Gli stemmi sono semplificati.
 * L'auto è elettrica: dove la targa delle elettriche è diversa (Austria, Bulgaria, Lettonia, Polonia, Romania, Slovacchia,
 * Ungheria) si usa quella.
 * Per portarlo su un altro launcher bastano questo file, Prefs.plate()/plateCountry() e la riga «Targa» delle Impostazioni.
 */
public final class PlateArt {
    private PlateArt() { }

    private static final int W = 520, H = 110;          // mm
    private static final int BLACK = 0xFF15161A, WHITE = 0xFFF6F6F3, YELLOW = 0xFFF7B90F, EV_GREEN = 0xFFCFE8C3,
            BLUE = 0xFF1450B4, STAR = 0xFFFFCC00;

    /** Aspetto di un paese. {@code shapes}: varianti dei caratteri (vedi {@link #glyph}). */
    private static final class Style {
        final String code, it, en, strip, sample;
        /** coppie: espressione del numero senza separatori, come va scritto («•» stemma, «-» trattino, « » spazio) */
        final String[] format;
        int bg = WHITE, ink = BLACK, rim = 0xFFB9BCC0;
        float stripW = 42, h = 76, letterW = 43, digitW = 42, stroke = 10, gap = 11, space = 30, emblem = 38;
        String shapes = "";

        Style(String code, String it, String en, String strip, String sample, String... format) {
            this.code = code;
            this.it = it;
            this.en = en;
            this.strip = strip;
            this.sample = sample;
            this.format = format;
        }

        Style ink(int c) { ink = c; return this; }
        Style bg(int c) { bg = c; return this; }
        Style rim(int c) { rim = c; return this; }
        Style shapes(String s) { shapes = s; return this; }
        /** altezza, larghezza lettere, larghezza cifre, tratto */
        Style size(float height, float letter, float digit, float line) {
            h = height; letterW = letter; digitW = digit; stroke = line;
            return this;
        }
        /** tra caratteri, tra gruppi, posto dello stemma */
        Style gaps(float g, float sp, float em) { gap = g; space = sp; emblem = em; return this; }
    }

    // Italia per prima (di serie), poi in ordine alfabetico italiano
    private static final Style[] ALL = {
            new Style("IT", "Italia", "Italy", "I", "AB123CD", "([A-Z]{2})(\\d{3}[A-Z]{2})", "$1•$2")
                    .size(77, 40, 40, 10).gaps(13.5f, 34, 39).shapes("3"),
            new Style("AT", "Austria", "Austria", "A", "W 12345 E", "([A-Z]{1,2})(\\d{1,5})([A-Z]{1,3})", "$1•$2 $3",
                    "([A-Z]{1,2}) ([A-Z]{2,5}\\d{1,3})", "$1•$2")
                    .ink(0xFF0E6B3A).size(67, 38, 36, 9).gaps(9, 22, 52).shapes("d"),
            new Style("BE", "Belgio", "Belgium", "B", "1ABC234", "(\\d)([A-Z]{3})(\\d{3})", "$1-$2-$3")
                    .ink(0xFF9B1B2C).rim(0xFF9B1B2C).size(75, 42, 40, 11).gaps(12, 40, 30),
            new Style("BG", "Bulgaria", "Bulgaria", "BG", "EA1234AB", "([A-Z]{1,2})(\\d{4})([A-Z]{2})", "$1 $2 $3")
                    .ink(0xFF0E6B3A).size(76, 41, 38, 10).gaps(9, 22, 30),
            new Style("HR", "Croazia", "Croatia", "HR", "ZG1234AB", "([A-Z]{2})(\\d{3,4})([A-Z]{1,2})", "$1•$2-$3")
                    .size(76, 42, 38, 8).gaps(9, 24, 52),
            new Style("CY", "Cipro", "Cyprus", "CY", "ABC123", "([A-Z]{3})(\\d{3})", "$1 $2")
                    .size(76, 45, 42, 10).gaps(11, 32, 30).shapes("cq"),
            new Style("DK", "Danimarca", "Denmark", "DK", "AB12345", "([A-Z]{2})(\\d{2})(\\d{3})", "$1 $2 $3")
                    .rim(0xFFC8202F).size(76, 45, 42, 10).gaps(9, 22, 30).shapes("d"),
            new Style("EE", "Estonia", "Estonia", "EST", "123ABC", "(\\d{2,3})([A-Z]{3})", "$1 $2")
                    .size(76, 44, 41, 9.5f).gaps(12, 46, 30),
            new Style("FI", "Finlandia", "Finland", "FIN", "ABC123", "([A-Z]{2,3})(\\d{1,3})", "$1-$2")
                    .size(76, 44, 42, 10).gaps(14, 30, 30).shapes("d"),
            new Style("FR", "Francia", "France", "F", "AB123CD", "([A-Z]{2})(\\d{3})([A-Z]{2})", "$1-$2-$3")
                    .size(75, 43, 41, 10).gaps(9, 28, 30).shapes("cq"),
            new Style("DE", "Germania", "Germany", "D", "B AB 123E",
                    "([A-ZÄÖÜ]{1,3}) ([A-Z]{1,2}) ?(\\d{1,4}[EH]?)", "$1•$2 $3",
                    "([A-ZÄÖÜ]{2,3})([A-Z]{2})(\\d{1,4}[EH]?)", "$1•$2 $3", "([A-ZÄÖÜ]{1,2})([A-Z])(\\d{1,4}[EH]?)", "$1•$2 $3")
                    .rim(BLACK).size(75, 46, 43, 11).gaps(9, 22, 58).shapes("df"),
            new Style("GR", "Grecia", "Greece", "GR", "ABE1234", "([A-Z]{3})(\\d{4})", "$1*$2")
                    .size(76, 43, 42, 11).gaps(9, 30, 38).shapes("d"),
            new Style("IE", "Irlanda", "Ireland", "IRL", "241D12345", "(\\d{2,3})([A-Z]{1,2})(\\d{1,6})", "$1-$2-$3")
                    .size(70, 38, 35, 10).gaps(8, 24, 30).shapes("c"),
            new Style("LV", "Lettonia", "Latvia", "LV", "AB1234", "([A-Z]{2})(\\d{1,4})", "$1-$2")
                    .ink(0xFF2F7FC1).size(76, 43, 41, 10).gaps(13, 30, 30).shapes("cd"),
            new Style("LT", "Lituania", "Lithuania", "LT", "ABC123", "([A-Z]{2,3})(\\d{3,5})", "•$1 $2")
                    .size(76, 44, 42, 10).gaps(13, 30, 54).shapes("d"),
            new Style("LU", "Lussemburgo", "Luxembourg", "L", "AB1234", "([A-Z]{2})(\\d{4})", "$1 $2", "(\\d{4,5})", "$1")
                    .bg(YELLOW).size(76, 42, 42, 10).gaps(10, 26, 30).shapes("cq"),
            new Style("MT", "Malta", "Malta", "M", "ABC123", "([A-Z]{3})(\\d{3})", "$1•$2")
                    .size(75, 46, 43, 10.5f).gaps(14, 30, 30).shapes("df"),
            new Style("NL", "Paesi Bassi", "Netherlands", "NL", "GBF38F",
                    "([A-Z]{2})([A-Z]{2})(\\d{2})", "$1-$2-$3", "(\\d{2})([A-Z]{2})([A-Z]{2})", "$1-$2-$3",
                    "([A-Z]+)(\\d+)([A-Z]+)", "$1-$2-$3", "(\\d+)([A-Z]+)(\\d+)", "$1-$2-$3")
                    .bg(YELLOW).size(77, 46, 45, 11).gaps(10, 32, 30),
            new Style("PL", "Polonia", "Poland", "PL", "WA12345", "([A-Z]{2,3})(\\d[0-9A-Z]{3,4})", "$1•$2",
                    "([A-Z]{2,3}) ([0-9A-Z]{4,5})", "$1•$2")
                    .bg(EV_GREEN).size(80, 47, 45, 8.5f).gaps(8, 26, 34),
            new Style("PT", "Portogallo", "Portugal", "P", "AB12CD", "([A-Z]{2})(\\d{2})([A-Z]{2})", "$1 $2 $3",
                    "(\\d{2})([A-Z]{2})(\\d{2})", "$1 $2 $3", "(\\d{2})(\\d{2})([A-Z]{2})", "$1 $2 $3", "([A-Z]{2})(\\d{2})(\\d{2})", "$1 $2 $3")
                    .rim(BLACK).size(77, 45, 43, 11).gaps(11, 34, 30).shapes("d"),
            new Style("CZ", "Repubblica Ceca", "Czechia", "CZ", "EL123AB", "(EL\\d)([0-9A-Z]{4})", "$1•$2",
                    "(\\d[A-Z][0-9A-Z])(\\d{4})", "$1•$2").size(76, 43, 40, 10).gaps(10, 26, 48).shapes("d"),
            new Style("RO", "Romania", "Romania", "RO", "B123ABC", "([A-Z]{1,2})(\\d{2,3})([A-Z]{3})", "$1 $2 $3")
                    .ink(0xFF0E6B3A).size(76, 45, 41, 10).gaps(9, 26, 30),
            new Style("SK", "Slovacchia", "Slovakia", "SK", "EL123AB", "([A-Z]{2})(\\d{3}[A-Z]{2})", "$1•$2",
                    "([A-Z]{2}) ?([0-9A-Z]{5})", "$1•$2").ink(0xFF0E6B3A).size(75, 45, 43, 9.5f).gaps(12, 26, 42).shapes("df"),
            new Style("SI", "Slovenia", "Slovenia", "SLO", "LJAB123", "([A-Z]{2})([A-Z]{2})(\\d{3})", "$1•$2-$3",
                    "([A-Z]{2})(\\d{3})([A-Z]{2})", "$1•$2-$3", "([A-Z]{2})(\\d{2})([0-9A-Z]{3})", "$1•$2-$3",
                    "([A-Z]{2})([0-9A-Z]{2})([0-9A-Z]{3})", "$1•$2-$3")
                    .rim(0xFF4DB748).size(76, 43, 40, 9.5f).gaps(9, 26, 58),
            new Style("ES", "Spagna", "Spain", "E", "1234BCD", "(\\d{4})([A-Z]{3})", "$1 $2")
                    .size(77, 45, 45, 10).gaps(11, 38, 30),
            new Style("SE", "Svezia", "Sweden", "S", "ABC12D", "([A-Z]{3})(\\d{2}[0-9A-Z])", "$1 $2")
                    .size(76, 43, 42, 9.5f).gaps(14, 32, 30).shapes("d"),
            new Style("HU", "Ungheria", "Hungary", "H", "AAAB123", "([A-Z]{2})([A-Z]{2})(\\d{3})", "$1•$2-$3", "([A-Z]{3})(\\d{3})", "$1-$2")
                    .bg(EV_GREEN).size(75, 44, 40, 10.5f).gaps(9, 26, 48).shapes("d"),
    };

    /** Contee irlandesi: il nome in irlandese sta sopra il numero. */
    private static final String[] IE_COUNTY = {"C", "CORCAIGH", "CE", "AN CLÁR", "CN", "AN CABHÁN", "CW", "CEATHARLACH",
            "D", "BAILE ÁTHA CLIATH", "DL", "DÚN NA NGALL", "G", "GAILLIMH", "KE", "CILL DARA", "KK", "CILL CHAINNIGH", "KY", "CIARRAÍ",
            "L", "LUIMNEACH", "LD", "AN LONGFORT", "LH", "LÚ", "LM", "LIATROIM", "LS", "LAOIS", "MH", "AN MHÍ", "MN", "MUINEACHÁN",
            "MO", "MAIGH EO", "OY", "UÍBH FHAILÍ", "RN", "ROS COMÁIN", "SO", "SLIGEACH", "T", "TIOBRAID ÁRANN", "W", "PORT LÁIRGE",
            "WH", "AN IARMHÍ", "WX", "LOCH GARMAN", "WW", "CILL MHANTÁIN"};

    // ------------------------------------------------------------------ paesi e numero

    public static int index(String code) {
        for (int i = 0; i < ALL.length; i++) if (ALL[i].code.equals(code)) return i;
        return 0;
    }

    public static String code(int i) { return ALL[i].code; }

    /** Esempio di numero del paese, come lo si può scrivere nelle Impostazioni. */
    public static String sample(int i) { return ALL[i].sample; }

    public static String[] names(boolean it) {
        String[] n = new String[ALL.length];
        for (int i = 0; i < n.length; i++) n[i] = it ? ALL[i].it : ALL[i].en;
        return n;
    }

    /** Numero ripulito: lettere e cifre, con al più uno spazio dove l'utente ha separato (serve a tedesche e austriache). */
    public static String clean(String s) {
        String t = s == null ? "" : s.toUpperCase(Locale.ROOT).replaceAll("[^A-ZÄÖÜ0-9]+", " ").trim();
        return t.length() > 12 ? t.substring(0, 12).trim() : t;
    }

    /** Numero con i segni del paese; se non è nel formato del paese resta com'è scritto. */
    static String format(String raw, int country) {
        String t = clean(raw), joined = t.replace(" ", "");
        String[] f = ALL[country].format;
        for (int i = 0; i + 1 < f.length; i += 2) if (t.matches(f[i])) return t.replaceFirst(f[i], f[i + 1]);
        for (int i = 0; i + 1 < f.length; i += 2) if (joined.matches(f[i])) return joined.replaceFirst(f[i], f[i + 1]);
        return t;
    }

    // ------------------------------------------------------------------ targa intera

    private static final Bitmap[] cache = new Bitmap[3];      // 1040, 520 e 260 px: si usa la più vicina, così i bordi restano puliti
    private static String cacheRaw = "";
    private static int cacheCountry = -1;

    /** Targa pronta, larga almeno {@code px} (al massimo 1040). Si ridisegna solo se cambiano numero o paese. */
    static synchronized Bitmap bitmap(String raw, int country, float px) {
        if (country != cacheCountry || !raw.equals(cacheRaw) || cache[0] == null) {      // niente oggetti nuovi se non cambia
            Bitmap b = Bitmap.createBitmap(W * 2, H * 2, Bitmap.Config.ARGB_8888);
            Canvas cv = new Canvas(b);
            cv.scale(2, 2);
            draw(cv, ALL[country], format(raw, country));
            cache[0] = b;
            cache[1] = Bitmap.createScaledBitmap(b, W, H, true);
            cache[2] = Bitmap.createScaledBitmap(cache[1], W / 2, H / 2, true);
            cacheRaw = raw;
            cacheCountry = country;
        }
        return px <= W / 2f ? cache[2] : px <= W ? cache[1] : cache[0];
    }

    private static void draw(Canvas cv, Style s, String text) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        RectF r = new RectF(0, 0, W, H);
        p.setColor(s.rim);
        cv.drawRoundRect(r, 7, 7, p);
        float rim = s.rim == BLACK || s.code.equals("BE") || s.code.equals("DK") || s.code.equals("SI") ? 2.6f : 1.2f;
        r.set(rim, rim, W - rim, H - rim);
        p.setColor(s.bg);
        cv.drawRoundRect(r, 5.5f, 5.5f, p);
        if (s.code.equals("AT")) {                               // righe rosso-bianco-rosso sopra e sotto
            p.setColor(0xFFC8202F);
            for (float y : new float[]{3.5f, 8.5f, H - 10.5f, H - 5.5f}) cv.drawRect(rim, y, W - rim, y + 2, p);
        } else if (s.code.equals("HR")) {                        // righe rossa e blu sopra e sotto
            p.setColor(0xFFC8202F);
            cv.drawRect(rim, 3.5f, W - rim, 5, p);
            cv.drawRect(rim, H - 5, W - rim, H - 3.5f, p);
            p.setColor(BLUE);
            cv.drawRect(rim, 7, W - rim, 8.5f, p);
            cv.drawRect(rim, H - 8.5f, W - rim, H - 7, p);
        }
        boolean at = s.code.equals("AT");
        strip(cv, p, s, at ? 14 : rim, at ? 12.5f : rim, at ? H - 12.5f : H - rim);
        float left = (at ? 14 : 0) + s.stripW, right = W - 6;
        if (s.code.equals("IT") || s.code.equals("FR")) {        // seconda fascia blu a destra
            right = W - s.stripW;
            p.setColor(BLUE);
            cv.save();
            cv.clipRect(right, 0, W, H);
            cv.drawRoundRect(r, 5.5f, 5.5f, p);
            cv.restore();
            if (s.code.equals("IT")) {                           // cerchio dell'anno
                p.setColor(STAR);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(2.2f);
                cv.drawCircle(W - s.stripW / 2 - 0.6f, 28, 15, p);
                p.setStyle(Paint.Style.FILL);
            }
        } else if (s.code.equals("IE")) {                        // striscia verde delle elettriche
            right = W - 16;
            p.setColor(0xFF2E9E4F);
            cv.drawRect(W - 14, rim, W - rim, H - rim, p);
        }
        if (text.isEmpty()) return;

        // numero al centro dello spazio bianco; se non ci sta si stringe solo in larghezza, come fanno le targhe vere
        float need = width(s, text), room = right - left - 14, k = need > room ? room / need : 1f;
        float y = (H - s.h) / 2f;
        String county = s.code.equals("IE") ? county(text) : null;
        if (county != null) {
            y = H - s.h - 9;
            float cw = 0;
            for (int i = 0; i < county.length(); i++) cw += county.charAt(i) == ' ' ? 6 : 9;
            float cx = (left + right - cw) / 2f;
            for (int i = 0; i < county.length(); i++) {
                char ch = county.charAt(i);
                if (ch != ' ') glyph(cv, p, ch, cx, 11, 7, 13, 2, "", s.ink);
                cx += ch == ' ' ? 6 : 9;
            }
        }
        cv.save();
        cv.translate(left + 7 + (room - need * k) / 2f, 0);
        cv.scale(k, 1);
        float x = 0;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            float w = advance(s, ch);
            if (mark(ch)) {
                if (ch == '-' || ch == '*') {
                    p.setColor(s.ink);
                    float dw = Math.min(w - 12, 15);
                    float dy = y + s.h * (ch == '*' ? 0.56f : 0.5f);
                    cv.drawRect(x + (w - dw) / 2f, dy - s.stroke / 2f, x + (w + dw) / 2f, dy + s.stroke / 2f, p);
                }
                if (ch == '*' || ch == '•') emblem(cv, p, s, x + w / 2f, ch == '*' ? y + 13 : H / 2f);
            } else {
                glyph(cv, p, ch, x, y, w, s.h, s.stroke, s.shapes, s.ink);
                if (i + 1 < text.length() && !mark(text.charAt(i + 1))) x += s.gap;
            }
            x += w;
        }
        cv.restore();
    }

    private static boolean mark(char c) { return c == ' ' || c == '-' || c == '•' || c == '*'; }

    private static float advance(Style s, char c) {
        if (c == ' ' || c == '-') return s.space;
        if (c == '•' || c == '*') return s.emblem;
        if (c == 'I' && s.shapes.indexOf('f') < 0) return s.stroke;
        if (c == 'I') return s.letterW * 0.68f;
        if (c == '1' && s.shapes.indexOf('f') < 0) return s.digitW * 0.62f;
        return c >= '0' && c <= '9' ? s.digitW : c == 'W' || c == 'M' ? s.letterW * 1.06f : s.letterW;
    }

    private static float width(Style s, String t) {
        float w = 0;
        for (int i = 0; i < t.length(); i++) {
            w += advance(s, t.charAt(i));
            if (i + 1 < t.length() && !mark(t.charAt(i)) && !mark(t.charAt(i + 1))) w += s.gap;
        }
        return w;
    }

    private static String county(String text) {
        int a = text.indexOf('-'), b = text.lastIndexOf('-');
        if (a < 0 || b <= a) return null;
        String c = text.substring(a + 1, b);
        for (int i = 0; i < IE_COUNTY.length; i += 2) if (IE_COUNTY[i].equals(c)) return IE_COUNTY[i + 1];
        return null;
    }

    /** Fascia blu a sinistra: dodici stelle e sigla del paese. */
    private static void strip(Canvas cv, Paint p, Style s, float x, float top, float bottom) {
        float w = s.stripW - (x > 10 ? 0 : x);
        p.setColor(BLUE);
        cv.save();
        cv.clipRect(x, top, x + w, bottom);
        cv.drawRoundRect(new RectF(x, top, x + w + 20, bottom), 5.5f, 5.5f, p);
        cv.restore();
        float cx = x + w / 2f, h = bottom - top, cy = top + h * 0.31f, ring = Math.min(13.5f, h * 0.15f);
        p.setColor(STAR);
        Path star = new Path();
        for (int i = 0; i < 12; i++) {
            double a = Math.PI * i / 6;
            star(star, cx + (float) Math.sin(a) * ring, cy - (float) Math.cos(a) * ring, 2.7f);
        }
        cv.drawPath(star, p);
        String n = s.strip;
        if (n.equals("I")) {                                     // la «I» italiana è alta quasi mezza targa
            p.setColor(0xFFFFFFFF);
            cv.drawRect(cx - 5, 60, cx + 5, 98, p);
            return;
        }
        int len = n.length();
        float gw = len == 1 ? 15 : len == 2 ? 13 : 9.6f, gap = len == 3 ? 2 : 3, total = 0;
        for (int i = 0; i < len; i++) total += (n.charAt(i) == 'I' ? 3.4f : gw) + (i > 0 ? gap : 0);
        float gx = cx - total / 2f, gh = 21, gy = top + h * 0.64f;
        for (int i = 0; i < len; i++) {
            float w1 = n.charAt(i) == 'I' ? 3.4f : gw;
            glyph(cv, p, n.charAt(i), gx, gy, w1, gh, 3.4f, "", 0xFFFFFFFF);
            gx += w1 + gap;
        }
    }

    private static void star(Path path, float x, float y, float r) {
        for (int k = 0; k < 10; k++) {
            double a = Math.PI * k / 5;
            float q = k % 2 == 0 ? r : r * 0.42f, px = x + (float) Math.sin(a) * q, py = y - (float) Math.cos(a) * q;
            if (k == 0) path.moveTo(px, py); else path.lineTo(px, py);
        }
        path.close();
    }

    // ------------------------------------------------------------------ stemmi (semplificati)

    private static void emblem(Canvas cv, Paint p, Style s, float x, float y) {
        switch (s.code) {
            case "IT": {                                         // stella nella ruota dentata
                p.setColor(0xFF4A4D52);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(1.6f);
                cv.drawCircle(x, y, 5.2f, p);
                p.setStyle(Paint.Style.FILL);
                for (int i = 0; i < 10; i++) {
                    double a = Math.PI * i / 5;
                    cv.drawCircle(x + (float) Math.sin(a) * 6, y - (float) Math.cos(a) * 6, 1, p);
                }
                star(p, cv, x, y, 3.8f);
                break;
            }
            case "DE":                                           // bollino della revisione sopra, sigillo del Land sotto
                disc(cv, p, x, 32, 17, 0xFF2D7FC4, 0xFF1D5E99);
                p.setColor(0xFFE9F1F8);
                for (int i = 0; i < 12; i++) {
                    double a = Math.PI * i / 6;
                    cv.drawCircle(x + (float) Math.sin(a) * 12.5f, 32 - (float) Math.cos(a) * 12.5f, 1.3f, p);
                }
                cv.drawCircle(x, 32, 4, p);
                disc(cv, p, x, 75, 22, 0xFFE4E6E8, 0xFF8D9196);
                shield(cv, p, x, 75, 17, 21, 0xFFF0C419, 0xFF55585C);
                p.setColor(0xFF22252A);
                cv.drawRect(x - 6, 70, x + 6, 73, p);
                cv.drawRect(x - 6, 76, x + 6, 79, p);
                break;
            case "AT":                                           // scudo rosso-bianco-rosso con la corona
                crown(cv, p, x, y - 24, 22, 0xFFE0B32A);
                shield(cv, p, x, y + 2, 30, 38, 0xFFD0202E, 0xFF6B1018);
                p.setColor(0xFFFFFFFF);
                cv.drawRect(x - 14.2f, y - 5, x + 14.2f, y + 5, p);
                break;
            case "HR": {                                         // scacchiera con la corona di scudi azzurri
                shield(cv, p, x, y + 4, 34, 42, 0xFFFFFFFF, 0xFFB01E2B);
                Path clip = shieldPath(x, y + 4, 34, 42);
                cv.save();
                cv.clipPath(clip);
                p.setColor(0xFFD0202E);
                for (int i = 0; i < 5; i++) for (int k = 0; k < 5; k++)
                    if ((i + k) % 2 == 0) cv.drawRect(x - 17 + i * 6.8f, y - 17 + k * 8.4f, x - 10.2f + i * 6.8f, y - 8.6f + k * 8.4f, p);
                cv.restore();
                p.setColor(0xFF3E8FD0);
                for (int i = -2; i <= 2; i++) cv.drawRect(x + i * 7 - 3, y - 28 + Math.abs(i) * 1.5f, x + i * 7 + 3, y - 19, p);
                break;
            }
            case "SK":                                           // doppia croce bianca sui monti blu
                shield(cv, p, x, y, 26, 32, 0xFFD0202E, 0xFF7E121B);
                cv.save();
                cv.clipPath(shieldPath(x, y, 26, 32));
                p.setColor(0xFF1B4FA5);
                cv.drawCircle(x, y + 14, 8, p);
                cv.drawCircle(x - 9, y + 14, 6, p);
                cv.drawCircle(x + 9, y + 14, 6, p);
                cv.restore();
                cross(cv, p, x, y - 1);
                break;
            case "HU":                                           // corona, strisce a sinistra e doppia croce a destra
                crown(cv, p, x, y - 22, 24, 0xFFE0B32A);
                shield(cv, p, x, y + 5, 30, 40, 0xFFD0202E, 0xFF6B1018);
                cv.save();
                cv.clipPath(shieldPath(x, y + 5, 30, 40));
                p.setColor(0xFFFFFFFF);
                for (int i = 0; i < 4; i++) cv.drawRect(x - 15, y - 10 + i * 9, x, y - 5.5f + i * 9, p);
                p.setColor(0xFF2E8B45);
                cv.drawCircle(x + 8, y + 24, 8, p);
                cv.restore();
                cv.save();
                cv.translate(x + 7.5f, y + 3);
                cv.scale(0.75f, 1);
                cross(cv, p, 0, 0);
                cv.restore();
                break;
            case "SI":                                           // castello bianco su rosso, come gli stemmi dei comuni
                shield(cv, p, x, y, 38, 42, 0xFFD0202E, 0xFF7E121B);
                p.setColor(0xFFFFFFFF);
                cv.drawRect(x - 12, y - 4, x + 12, y + 7, p);
                cv.drawRect(x - 12, y - 11, x - 6, y, p);
                cv.drawRect(x + 6, y - 11, x + 12, y, p);
                cv.drawRect(x - 3.5f, y - 14, x + 3.5f, y, p);
                p.setColor(0xFF3E9E45);
                cv.drawRect(x - 14, y + 7, x + 14, y + 11, p);
                break;
            case "LT":                                           // cavaliere bianco su rosso (sagoma)
                shield(cv, p, x, y, 34, 42, 0xFFD0202E, 0xFF7E121B);
                knight(cv, p, x, y);
                break;
            case "PL":                                           // ologramma
            case "MT":
                p.setColor(0xFF8FB4D6);
                r(cv, p, x, y, 7, 14);
                p.setColor(0xFFC9DEEE);
                r(cv, p, x, y, 4, 10);
                break;
            case "GR":                                           // sigillo della Repubblica sopra il trattino
                disc(cv, p, x, y, 13, 0xFFE9EAEB, 0xFF3A3D42);
                p.setColor(0xFF3A3D42);
                cv.drawRect(x - 6, y - 1.6f, x + 6, y + 1.6f, p);
                cv.drawRect(x - 1.6f, y - 6, x + 1.6f, y + 6, p);
                break;
            case "CZ":                                           // bollino rosso sopra, posto vuoto sotto
                disc(cv, p, x, 33, 16, 0xFFC8202F, 0xFFB9BCC0);
                disc(cv, p, x, 33, 6, 0xFFFFFFFF, 0xFFFFFFFF);
                disc(cv, p, x, 76, 17, 0xFFE9EAEB, 0xFFC4C7CA);
                break;
            default:
                break;
        }
    }

    private static void r(Canvas cv, Paint p, float x, float y, float hw, float hh) {
        cv.drawRoundRect(new RectF(x - hw, y - hh, x + hw, y + hh), 2.5f, 2.5f, p);
    }

    private static void star(Paint p, Canvas cv, float x, float y, float size) {
        Path path = new Path();
        star(path, x, y, size);
        cv.drawPath(path, p);
    }

    private static void disc(Canvas cv, Paint p, float x, float y, float radius, int fill, int edge) {
        p.setColor(edge);
        cv.drawCircle(x, y, radius, p);
        p.setColor(fill);
        cv.drawCircle(x, y, radius - 1.2f, p);
    }

    private static Path shieldPath(float x, float y, float w, float h) {
        float l = x - w / 2f, r = x + w / 2f, t = y - h / 2f, b = y + h / 2f;
        Path s = new Path();
        s.moveTo(l, t);
        s.lineTo(r, t);
        s.lineTo(r, t + h * 0.5f);
        s.cubicTo(r, t + h * 0.8f, x + w * 0.2f, b - h * 0.06f, x, b);
        s.cubicTo(x - w * 0.2f, b - h * 0.06f, l, t + h * 0.8f, l, t + h * 0.5f);
        s.close();
        return s;
    }

    private static void shield(Canvas cv, Paint p, float x, float y, float w, float h, int fill, int edge) {
        p.setColor(edge);
        cv.drawPath(shieldPath(x, y, w + 2, h + 2), p);
        p.setColor(fill);
        cv.drawPath(shieldPath(x, y, w, h), p);
    }

    private static void crown(Canvas cv, Paint p, float x, float y, float w, int color) {
        p.setColor(color);
        Path c = new Path();
        c.moveTo(x - w / 2f, y + 6);
        c.lineTo(x - w / 2f, y - 4);
        c.lineTo(x - w / 4f, y + 1);
        c.lineTo(x, y - 7);
        c.lineTo(x + w / 4f, y + 1);
        c.lineTo(x + w / 2f, y - 4);
        c.lineTo(x + w / 2f, y + 6);
        c.close();
        cv.drawPath(c, p);
    }

    private static void cross(Canvas cv, Paint p, float x, float y) {
        p.setColor(0xFFFFFFFF);
        cv.drawRect(x - 1.5f, y - 11, x + 1.5f, y + 9, p);
        cv.drawRect(x - 4.5f, y - 8, x + 4.5f, y - 5.2f, p);
        cv.drawRect(x - 6.5f, y - 2, x + 6.5f, y + 0.8f, p);
    }

    private static void knight(Canvas cv, Paint p, float x, float y) {
        p.setColor(0xFFFFFFFF);
        Path k = new Path();
        float[] q = {-11, 13, -8, 5, -10, 0, -6, -3, -1, -3, -1, -9, -5, -14, -3, -15, 1, -11, 3, -14, 6, -13, 5, -9, 6, -4,
                9, -8, 13, -5, 11, -2, 8, 2, 12, 7, 9, 8, 5, 4, -2, 5, -5, 8, -7, 13};
        k.moveTo(x + q[0], y + q[1]);
        for (int i = 2; i < q.length; i += 2) k.lineTo(x + q[i], y + q[i + 1]);
        k.close();
        cv.drawPath(k, p);
    }

    // ------------------------------------------------------------------ caratteri

    /**
     * Un carattere nel riquadro x, y, w, h con tratto t: linee e archi disegnati a tratto costante e tagliati dal riquadro
     * (le diagonali finiscono piatte, come sulle targhe). Varianti in {@code shapes}: «3» tre con la testa piatta (Italia),
     * «c» quattro chiuso, «d» sei e nove con la gamba diritta, «q» forme più squadrate, «f» grazie su 1 e I (Germania).
     */
    private static void glyph(Canvas cv, Paint p, char ch, float x, float y, float w, float h, float t, String shapes, int color) {
        boolean flat3 = shapes.indexOf('3') >= 0, closed4 = shapes.indexOf('c') >= 0, straight6 = shapes.indexOf('d') >= 0,
                serif = shapes.indexOf('f') >= 0;
        char mark = 0;                                           // accento irlandese o dieresi tedesca
        int acc = "ÁÉÍÓÚÄÖÜ".indexOf(ch);
        if (acc >= 0) { mark = acc < 5 ? '´' : '¨'; ch = "AEIOUAOU".charAt(acc); }
        p.setColor(color);
        if (mark == '´') {
            cv.save();
            cv.translate(x, y);
            Path a = new Path();
            a.moveTo(w * 0.4f, -h * 0.08f);
            a.lineTo(w * 0.55f, -h * 0.3f);
            a.lineTo(w * 0.9f, -h * 0.3f);
            a.lineTo(w * 0.6f, -h * 0.08f);
            a.close();
            cv.drawPath(a, p);
            cv.restore();
        } else if (mark == '¨') {                                // lettera più bassa con i due punti sopra
            cv.drawCircle(x + w * 0.27f, y + t * 0.55f, t * 0.55f, p);
            cv.drawCircle(x + w * 0.73f, y + t * 0.55f, t * 0.55f, p);
            y += t * 1.6f;
            h -= t * 1.6f;
        }
        if (ch == '9') {                                         // il nove è il sei capovolto
            cv.save();
            cv.rotate(180, x + w / 2f, y + h / 2f);
            glyph(cv, p, '6', x, y, w, h, t, shapes, color);
            cv.restore();
            return;
        }
        float a = t / 2f, L = a, R = w - a, T = a, B = h - a, C = w / 2f, e = t;
        float rx = (R - L) / 2f * (shapes.indexOf('q') >= 0 ? 0.72f : 1f), ry = Math.min(rx * 1.05f, h * 0.24f);
        float mid = h * 0.47f, tip = h * 0.255f;
        Pen g = new Pen();
        Paint.Join join = Paint.Join.MITER;
        switch (ch) {
            case '0': case 'O': case 'Q':
                ring(g, L, T, R, B, rx, ry);
                if (ch == 'Q') line(g, w * 0.58f, h * 0.74f, w * 0.96f, h * 1.02f);
                break;
            case '1': {
                float sx = serif ? w * 0.56f : R;
                line(g, sx, 0, sx, h);
                line(g, sx, T * 0.7f, sx - w * (serif ? 0.36f : 0.62f), h * 0.2f);
                if (serif) line(g, w * 0.12f, B, w, B);
                break;
            }
            case '2':
                g.moveTo(L, tip);
                g.lineTo(L, T + ry);
                arc(g, L + rx, T + ry, rx, ry, 180, 90);
                arc(g, R - rx, T + ry, rx, ry, 270, 90);
                g.cubicTo(R, h * 0.44f, R - w * 0.1f, h * 0.5f, w * 0.52f, h * 0.65f);
                g.lineTo(a * 1.15f, B);
                g.lineTo(w, B);
                break;
            case '3':
                if (flat3) {
                    g.moveTo(0, T);
                    g.lineTo(R + a * 0.1f, T);
                    g.lineTo(w * 0.28f, h * 0.44f);
                    float top3 = h * 0.44f, r3 = Math.min(rx * 1.1f, (B - top3) / 2f);
                    g.moveTo(w * 0.09f, top3);
                    g.lineTo(R - rx, top3);
                    arc(g, R - rx, top3 + r3, rx, r3, 270, 90);
                    g.lineTo(R, B - ry);
                    arc(g, R - rx, B - ry, rx, ry, 0, 90);
                } else {
                    float r1 = (mid - T) / 2f, r2 = (B - mid) / 2f, in = w * 0.03f;
                    g.moveTo(L, tip);
                    g.lineTo(L, T + Math.min(r1, ry));
                    arc(g, L + rx, T + Math.min(r1, ry), rx, Math.min(r1, ry), 180, 90);
                    arc(g, R - in - rx * 0.96f, T + r1, rx * 0.96f, r1, 270, 180);
                    g.lineTo(w * 0.34f, mid);
                    g.moveTo(R - rx, mid);
                    arc(g, R - rx, mid + r2, rx, r2, 270, 180);
                }
                g.lineTo(L + rx, B);
                arc(g, L + rx, B - ry, rx, ry, 90, 90);
                g.lineTo(L, h - tip);
                break;
            case '4':
                if (closed4) {
                    float sx = w * 0.74f;
                    g.moveTo(sx, h);
                    g.lineTo(sx, a * 0.4f);
                    g.lineTo(a * 1.1f, h * 0.7f);
                    g.lineTo(w, h * 0.7f);
                    line(g, 0, h * 0.7f, w, h * 0.7f);
                } else {
                    g.moveTo(w * 0.6f + e * 0.42f, -e);
                    g.lineTo(a * 1.15f, h * 0.76f);
                    g.lineTo(w, h * 0.76f);
                    line(g, w * 0.7f, h * 0.58f, w * 0.7f, h);
                }
                break;
            case '5': {
                float y5 = h * 0.385f, r5 = Math.min(ry * 1.05f, (B - y5) / 2f);
                g.moveTo(w * 0.95f, T);
                g.lineTo(L + w * 0.03f, T);
                g.lineTo(L + w * 0.03f, y5);
                g.lineTo(R - rx, y5);
                arc(g, R - rx, y5 + r5, rx, r5, 270, 90);
                g.lineTo(R, B - ry);
                arc(g, R - rx, B - ry, rx, ry, 0, 90);
                g.lineTo(L + rx, B);
                arc(g, L + rx, B - ry, rx, ry, 90, 90);
                g.lineTo(L, h - tip);
                break;
            }
            case '6': {
                float y6 = h * 0.4f, r6 = Math.min(ry * 1.05f, (B - y6) / 2f);
                ring(g, L, y6, R, B, rx, r6);
                g.moveTo(L, B - r6);
                if (straight6) {
                    g.lineTo(L, y6 + r6 * 0.9f);
                    g.cubicTo(L, h * 0.42f, L + w * 0.1f, h * 0.36f, w * 0.3f, h * 0.24f);
                    g.lineTo(w * 0.76f, -e * 1.2f);
                } else {
                    g.lineTo(L, T + ry);
                    arc(g, L + rx, T + ry, rx, ry, 180, 90);
                    arc(g, R - rx, T + ry, rx, ry, 270, 90);
                    g.lineTo(R, tip);
                }
                break;
            }
            case '7':
                if (serif) line(g, L * 0.9f, 0, L * 0.9f, h * 0.2f);
                g.moveTo(0, T);
                g.lineTo(R - a * 0.2f, T);
                g.lineTo(w * 0.36f - e * 0.35f, h + e);
                break;
            case '8': {
                float r1 = (mid - T) / 2f, r2 = (B - mid) / 2f, in = w * 0.04f;
                ring(g, L + in, T, R - in, mid, Math.min(rx, C - L - in), Math.min(r1, ry));
                ring(g, L, mid, R, B, rx, Math.min(r2, ry));
                break;
            }
            case 'A': {
                float half = t * 0.62f;
                g.moveTo(half - e * 0.3f, h + e);
                g.lineTo(C - t * 0.12f, a * 0.2f);
                g.lineTo(C + t * 0.12f, a * 0.2f);
                g.lineTo(w - half + e * 0.3f, h + e);
                line(g, w * 0.2f, h * 0.7f, w * 0.8f, h * 0.7f);
                break;
            }
            case 'B': {
                float r1 = (mid - T) / 2f, r2 = (B - mid) / 2f, b = Math.min(rx * 1.05f, w * 0.42f), in = w * 0.05f;
                line(g, L, 0, L, h);
                g.moveTo(L, T);
                g.lineTo(R - in - b, T);
                arc(g, R - in - b, T + r1, b, r1, 270, 180);
                g.lineTo(L, mid);
                g.moveTo(R - b, mid);
                arc(g, R - b, mid + r2, b, r2, 270, 180);
                g.lineTo(L, B);
                break;
            }
            case 'C': case 'G':
                g.moveTo(R, tip);
                g.lineTo(R, T + ry);
                arc(g, R - rx, T + ry, rx, ry, 0, -90);
                g.lineTo(L + rx, T);
                arc(g, L + rx, T + ry, rx, ry, 270, -90);
                g.lineTo(L, B - ry);
                arc(g, L + rx, B - ry, rx, ry, 180, -90);
                g.lineTo(R - rx, B);
                arc(g, R - rx, B - ry, rx, ry, 90, -90);
                if (ch == 'C') g.lineTo(R, h - tip);
                else { g.lineTo(R, h * 0.56f); g.lineTo(w * 0.48f, h * 0.56f); }
                break;
            case 'D': {
                float d = Math.min(rx * 1.15f, w * 0.44f), dy = Math.min(d * 1.05f, h * 0.24f);
                g.moveTo(L, T);
                g.lineTo(R - d, T);
                arc(g, R - d, T + dy, d, dy, 270, 90);
                g.lineTo(R, B - dy);
                arc(g, R - d, B - dy, d, dy, 0, 90);
                g.lineTo(L, B);
                g.close();
                break;
            }
            case 'E': case 'F':
                line(g, L, 0, L, h);
                line(g, 0, T, w * 0.96f, T);
                line(g, L, h * 0.48f, w * 0.84f, h * 0.48f);
                if (ch == 'E') line(g, 0, B, w * 0.98f, B);
                break;
            case 'H':
                line(g, L, 0, L, h);
                line(g, R, 0, R, h);
                line(g, L, h * 0.49f, R, h * 0.49f);
                break;
            case 'I':
                line(g, C, 0, C, h);
                if (serif) { line(g, 0, T, w, T); line(g, 0, B, w, B); }
                break;
            case 'J':
                g.moveTo(R, 0);
                g.lineTo(R, B - ry);
                arc(g, R - rx, B - ry, rx, ry, 0, 90);
                g.lineTo(L + rx, B);
                arc(g, L + rx, B - ry, rx, ry, 90, 90);
                g.lineTo(L, h - tip);
                break;
            case 'K':
                line(g, L, 0, L, h);
                line(g, w - t * 0.6f + e * 0.45f, -e * 0.8f, L, h * 0.64f);
                line(g, w * 0.36f, h * 0.42f, w - t * 0.58f + e * 0.42f, h + e);
                break;
            case 'L':
                line(g, L, 0, L, h);
                line(g, 0, B, w, B);
                break;
            case 'M':
                line(g, L, 0, L, h);
                line(g, R, 0, R, h);
                g.moveTo(L - t * 0.1f, -e * 0.5f);
                g.lineTo(C, h * 0.56f);
                g.lineTo(R + t * 0.1f, -e * 0.5f);
                join = Paint.Join.BEVEL;
                break;
            case 'N':
                line(g, L, 0, L, h);
                line(g, R, 0, R, h);
                line(g, L - t * 0.1f, -e * 0.3f, R + t * 0.1f, h + e * 0.3f);
                break;
            case 'P': case 'R': {
                float my = h * (ch == 'P' ? 0.55f : 0.53f), rp = (my - T) / 2f, b = Math.min(rx * 1.05f, w * 0.44f);
                line(g, L, 0, L, h);
                g.moveTo(L, T);
                g.lineTo(R - b, T);
                arc(g, R - b, T + rp, b, rp, 270, 180);
                g.lineTo(L, my);
                if (ch == 'R') line(g, w * 0.52f, my, w - t * 0.56f + e * 0.3f, h + e);
                break;
            }
            case 'S': {
                float y1 = T + ry, y2 = B - ry;
                g.moveTo(R, tip);
                g.lineTo(R, y1);
                arc(g, R - rx, y1, rx, ry, 0, -90);
                g.lineTo(L + rx, T);
                arc(g, L + rx, y1, rx, ry, 270, -90);
                g.cubicTo(L, y1 + (y2 - y1) * 0.62f, R, y1 + (y2 - y1) * 0.38f, R, y2);
                arc(g, R - rx, y2, rx, ry, 0, 90);
                g.lineTo(L + rx, B);
                arc(g, L + rx, y2, rx, ry, 90, 90);
                g.lineTo(L, h - tip);
                break;
            }
            case 'T':
                line(g, C, 0, C, h);
                line(g, 0, T, w, T);
                break;
            case 'U':
                g.moveTo(L, 0);
                g.lineTo(L, B - ry);
                arc(g, L + rx, B - ry, rx, ry, 180, -90);
                g.lineTo(R - rx, B);
                arc(g, R - rx, B - ry, rx, ry, 90, -90);
                g.lineTo(R, 0);
                break;
            case 'V': {
                float half = t * 0.6f;
                g.moveTo(half - e * 0.25f, -e);
                g.lineTo(C - t * 0.1f, h - a * 0.2f);
                g.lineTo(C + t * 0.1f, h - a * 0.2f);
                g.lineTo(w - half + e * 0.25f, -e);
                break;
            }
            case 'W':
                g.moveTo(a * 1.04f - e * 0.1f, -e);
                g.lineTo(w * 0.225f, h + e * 0.4f);
                g.lineTo(C, h * 0.5f);
                g.lineTo(w * 0.775f, h + e * 0.4f);
                g.lineTo(w - a * 1.04f + e * 0.1f, -e);
                join = Paint.Join.BEVEL;
                break;
            case 'X':
                line(g, t * 0.6f - e * 0.45f, -e, w - t * 0.6f + e * 0.45f, h + e);
                line(g, w - t * 0.6f + e * 0.45f, -e, t * 0.6f - e * 0.45f, h + e);
                break;
            case 'Y':
                line(g, t * 0.6f - e * 0.55f, -e, C, h * 0.55f);
                line(g, w - t * 0.6f + e * 0.55f, -e, C, h * 0.55f);
                line(g, C, h * 0.5f, C, h);
                break;
            case 'Z':
                g.moveTo(w * 0.03f, T);
                g.lineTo(R - a * 0.2f, T);
                g.lineTo(L + a * 0.2f, B);
                g.lineTo(w, B);
                break;
            default:
                break;
        }
        cv.save();
        cv.translate(x, y);
        cv.clipRect(0, 0, w, h);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(t);
        p.setStrokeCap(Paint.Cap.BUTT);
        p.setStrokeJoin(join);
        p.setStrokeMiter(6);
        cv.drawPath(g.path, p);
        p.setStyle(Paint.Style.FILL);
        cv.restore();
    }

    private static void line(Pen g, float x0, float y0, float x1, float y1) {
        g.moveTo(x0, y0);
        g.lineTo(x1, y1);
    }

    private static void arc(Pen g, float cx, float cy, float rx, float ry, float start, float sweep) {
        // un quarto di giro alla volta: seno e coseno di 0, 90, 180 e 270 gradi sono esatti
        int n = Math.round(Math.abs(sweep) / 90), q = Math.round(start / 90), d = sweep > 0 ? 1 : -1;
        for (int i = 0; i < n; i++, q += d) {
            int c0 = COS[q & 3], s0 = COS[(q + 3) & 3], c1 = COS[(q + d) & 3], s1 = COS[(q + d + 3) & 3];
            g.lineTo(cx + rx * c0, cy + ry * s0);
            g.cubicTo(cx + rx * (c0 + KAPPA * c1), cy + ry * (s0 + KAPPA * s1), cx + rx * (c1 + KAPPA * c0), cy + ry * (s1 + KAPPA * s0),
                    cx + rx * c1, cy + ry * s1);
        }
    }

    private static void ring(Pen g, float l, float t, float r, float b, float rx, float ry) {
        g.path.addRoundRect(l, t, r, b, rx, ry, Path.Direction.CW);
    }

    private static final int[] COS = {1, 0, -1, 0};
    private static final float KAPPA = 0.5523f;              // quarto d'ellisse con una curva di Bézier

    /** Path che salta i segmenti lunghi zero: con gli spigoli vivi lascerebbero una punta a caso tra una retta e un arco. */
    private static final class Pen {
        final Path path = new Path();
        private float x, y;

        void moveTo(float nx, float ny) { path.moveTo(nx, ny); x = nx; y = ny; }

        void lineTo(float nx, float ny) {
            if (Math.abs(nx - x) + Math.abs(ny - y) < 0.02f) return;
            path.lineTo(nx, ny);
            x = nx;
            y = ny;
        }

        void cubicTo(float ax, float ay, float bx, float by, float nx, float ny) {
            path.cubicTo(ax, ay, bx, by, nx, ny);
            x = nx;
            y = ny;
        }

        void close() { path.close(); }
    }

    // ------------------------------------------------------------------ targa sull'auto

    /** Disegna la targa sul quadrilatero dell'immagine: lo usano le tre viste dell'auto. Niente oggetti nuovi in onDraw. */
    static final class Painter {
        /** angoli sullo schermo: alto-sinistra, alto-destra, basso-destra, basso-sinistra (li riempie chi disegna) */
        final float[] quad = new float[8];
        private final float[] src = new float[8];
        private final Matrix m = new Matrix();
        private final Paint p = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        private final Prefs prefs;
        private int light = -1;
        // un filtro per livello di luce, creato la prima volta: mentre l'auto gira la luce cambia a ogni vista
        private final LightingColorFilter[] filters = new LightingColorFilter[256];

        Painter(Context c) { prefs = new Prefs(c); }

        /**
         * {@code car}: immagine dell'auto, {@code px} e {@code py}: centro della targa nell'immagine. Da lì si legge quanta luce
         * prende il bianco della targa, così quella disegnata non risulta più chiara o più scura dell'auto.
         */
        void draw(Canvas c, Bitmap car, float px, float py, int alpha) {
            String raw = prefs.plate();
            int country = index(prefs.plateCountry());
            if (raw == null) raw = "";
            if (raw.isEmpty() && country == 0) return;           // come prima: resta la targa vuota dell'immagine
            Bitmap b = bitmap(raw, country, Math.max(Math.abs(quad[2] - quad[0]), Math.abs(quad[4] - quad[6])));
            float w = b.getWidth(), h = b.getHeight();
            src[2] = src[4] = w;
            src[5] = src[7] = h;
            if (!m.setPolyToPoly(src, 0, quad, 0, 4)) return;
            int x = Math.round(px), y = Math.round(py), l = 255;
            if (car != null && x >= 0 && y >= 0 && x < car.getWidth() && y < car.getHeight()) {
                int argb = car.getPixel(x, y);
                l = Math.max(90, Math.max((argb >> 16) & 255, Math.max((argb >> 8) & 255, argb & 255)));
            }
            if (l != light) {
                light = l;
                int k = Math.min(255, Math.round(l * 255f / 246f));    // 246 = bianco della targa
                if (filters[k] == null) filters[k] = new LightingColorFilter(0xFF000000 | k << 16 | k << 8 | k, 0);
                p.setColorFilter(filters[k]);
            }
            p.setAlpha(alpha);
            c.drawBitmap(b, m, p);
        }
    }
}

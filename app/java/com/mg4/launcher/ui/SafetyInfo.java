package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.mg4.launcher.L;

import java.io.InputStream;

/**
 * 1.0.1.116 – scheda Sicurezza di Veicolo: le spiegazioni dei sistemi di assistenza (tasto «i»), con un'illustrazione
 * vista dall'alto per ognuno, e lo schema dell'auto con le zone dei sistemi accesi.
 *
 * Testi scritti a partire dal libretto MG4 MY23 in italiano (capitolo «Sistema di assistenza alla guida», pagine 207–233);
 * le velocità sono quelle del libretto, che le indica come valori di riferimento.
 * L'auto di riferimento nelle illustrazioni è la MG4 vista dall'alto, bianca col tetto nero (resa dallo stesso modello 3D
 * delle immagini dell'auto); gli altri veicoli sono MG4 grigie.
 */
final class SafetyInfo {
    static final int LIMITER = 0, SPEED_WARN = 1, FCW = 2, LANE = 3, BSD = 4, LCA = 5, DOW = 6, RCW = 7, RCTA = 8;

    private static boolean it() { return L.it(); }

    private static String tr(String it, String en) { return it() ? it : en; }

    // ------------------------------------------------------------------ testi

    private static final class Text {
        String title, sensor, caption;
        String[][] sections;   // {titolo, testo} o {titolo, "• riga\n• riga"}
    }

    private static Text text(int id) {
        Text x = new Text();
        switch (id) {
            case LIMITER:
                x.title = tr("Limitatore di velocità", "Speed limiter");
                x.sensor = tr("Telecamera anteriore e tasti a sinistra del volante", "Front camera and left steering-wheel buttons");
                x.caption = tr("L'auto non supera la velocità massima scelta", "The car does not exceed the chosen top speed");
                x.sections = new String[][]{
                        {tr("COSA FA", "WHAT IT DOES"), tr("Impedisce all'auto di superare una velocità massima: se la superi, rallenta piano fino a rientrare.",
                                "Keeps the car below a top speed: if you go over it, the car slows down gently.")},
                        {tr("LE SCELTE", "THE OPTIONS"), tr("• Manuale: scegli tu la velocità coi tasti a sinistra del volante (a passi di 5 km/h) e la attivi col tasto Pilota.\n"
                                + "• Intelligente: la velocità massima è il limite letto dai cartelli dalla telecamera.\n• Spento: nessun limite.",
                                "• Manual: you set the speed with the left steering-wheel buttons (5 km/h steps) and engage it with the Pilot button.\n"
                                        + "• Intelligent: the top speed is the limit read from road signs by the camera.\n• Off: no limit.")},
                        {tr("DA SAPERE", "GOOD TO KNOW"), tr("Premendo l'acceleratore a fondo superi il limite per un momento. Se la scelta non si può cambiare, controlla che la guida assistita (Pilota) sia spenta. La telecamera può sbagliare o non vedere un cartello: il limite giusto resta una tua responsabilità.",
                                "Flooring the accelerator lets you exceed the limit for a moment. If the option can't be changed, make sure assisted driving (Pilot) is off. The camera can misread or miss a sign: the right limit is still up to you.")}};
                break;
            case SPEED_WARN:
                x.title = tr("Avviso limite di velocità", "Speed limit warning");
                x.sensor = tr("Telecamera anteriore: riconoscimento dei cartelli", "Front camera: traffic sign recognition");
                x.caption = tr("Superi il limite letto dal cartello: il segnale lampeggia", "Over the limit read from the sign: the symbol flashes");
                x.sections = new String[][]{
                        {tr("COSA FA", "WHAT IT DOES"), tr("Legge i cartelli dei limiti e mostra il limite sul quadro strumenti. Se lo superi, il segnale lampeggia e compare un messaggio che ti invita a rallentare.",
                                "Reads speed limit signs and shows the limit on the instrument cluster. If you exceed it, the symbol flashes and a message asks you to slow down.")},
                        {tr("DA SAPERE", "GOOD TO KNOW"), tr("Non legge i limiti dipinti sull'asfalto né le scritte sotto i cartelli (orari, «tra 100 m», scuole). Con buio, maltempo o cartelli coperti può sbagliare o non vederli. Dopo un cambio di corsia o una svolta con la freccia il limite può azzerarsi fino al cartello successivo.",
                                "It does not read limits painted on the road or the text under signs (times, “in 100 m”, schools). In the dark, bad weather or with covered signs it may misread or miss them. After a lane change or a turn with the indicator the limit may reset until the next sign.")}};
                break;
            case FCW:
                x.title = tr("Collisione anteriore", "Forward collision");
                x.sensor = tr("Telecamera sul parabrezza e radar nel frontale", "Windscreen camera and front radar");
                x.caption = tr("L'auto davanti è troppo vicina: prima l'avviso, poi la frenata", "The car ahead is too close: first the warning, then braking");
                x.sections = new String[][]{
                        {tr("COSA FA", "WHAT IT DOES"), tr("Controlla veicoli e pedoni davanti a te, nella tua corsia, e avvisa quando c'è rischio di urto.",
                                "Watches vehicles and pedestrians ahead in your lane and warns you of a collision risk.")},
                        {tr("LE SCELTE", "THE OPTIONS"), tr("• Solo avviso: suono e messaggio sul quadro; frenare tocca a te.\n"
                                + "• Avviso e frenata automatica: se non reagisci, l'auto frena da sola per evitare l'urto o ridurne i danni. Se si ferma, resta ferma un attimo e poi ti ridà il controllo.\n"
                                + "• Sensibilità: quanto presto arriva l'avviso (Alta = prima, Bassa = più tardi).",
                                "• Warning only: chime and message on the cluster; braking is up to you.\n"
                                        + "• Warning and automatic braking: if you don't react, the car brakes by itself to avoid or reduce the impact. If it stops, it holds for a moment and then gives control back.\n"
                                        + "• Sensitivity: how early the warning comes (High = earlier, Low = later).")},
                        {tr("DA SAPERE", "GOOD TO KNOW"), tr("Funziona in D o in N, non in retromarcia. Premendo a fondo l'acceleratore puoi annullare una frenata che non serve. Vede meno bene veicoli di traverso o che entrano all'improvviso, camion alti, animali e veicoli senza luci di notte. La frenata automatica si spegne solo ad auto ferma, con conferma.",
                                "Works in D or N, not in reverse. Flooring the accelerator cancels an unneeded braking. It sees less well vehicles crossing or cutting in, tall trucks, animals and unlit vehicles at night. Automatic braking can only be switched off with the car stopped, after confirming.")}};
                break;
            case LANE:
                x.title = tr("Assistenza di corsia", "Lane assistance");
                x.sensor = tr("Telecamera anteriore: linee della corsia", "Front camera: lane markings");
                x.caption = tr("Una ruota sta per uscire dalla corsia: l'auto corregge lo sterzo", "A wheel is about to leave the lane: the car steers back");
                x.sections = new String[][]{
                        {tr("COSA FA", "WHAT IT DOES"), tr("Guarda le linee della corsia e interviene quando una ruota sta per superarle senza che tu abbia messo la freccia.",
                                "Watches the lane markings and acts when a wheel is about to cross them without the indicator on.")},
                        {tr("LE SCELTE", "THE OPTIONS"), tr("• Avviso: solo un segnale (suono o vibrazione del volante, a scelta).\n"
                                + "• Correzione: l'auto corregge lo sterzo per tenerti dentro le linee.\n"
                                + "• Emergenza: corregge anche verso cordoli e verso il traffico che arriva nella corsia accanto.\n"
                                + "• Sensibilità: quanto presto interviene.",
                                "• Warning: a signal only (chime or steering-wheel vibration, your choice).\n"
                                        + "• Correction: the car steers to keep you between the lines.\n"
                                        + "• Emergency: also steers away from kerbs and from oncoming traffic in the next lane.\n"
                                        + "• Sensitivity: how early it acts.")},
                        {tr("DA SAPERE", "GOOD TO KNOW"), tr("Si attiva sopra i 60 km/h e si spegne sotto i 55 km/h, con almeno una linea ben visibile. Non interviene se metti la freccia, freni forte, acceleri di colpo o con le quattro frecce accese. Tieni sempre le mani sul volante; meglio spegnerla nei cantieri e su strade rovinate.",
                                "Active above 60 km/h, off below 55 km/h, with at least one clearly visible line. It doesn't act with the indicator on, hard braking, sudden acceleration or hazard lights. Keep your hands on the wheel; better switch it off in roadworks and on poor roads.")}};
                break;
            case BSD:
                x.title = tr("Angolo cieco", "Blind spot");
                x.sensor = tr("Radar negli angoli del paraurti posteriore", "Radars in the rear bumper corners");
                x.caption = tr("Un'auto nell'angolo cieco: si accende la spia nello specchietto", "A car in the blind spot: the mirror light comes on");
                x.sections = new String[][]{
                        {tr("COSA FA", "WHAT IT DOES"), tr("Se un veicolo è nella zona che dagli specchietti non vedi, si accende la spia nello specchietto da quel lato.",
                                "If a vehicle is in the area your mirrors can't show, the light in that side's mirror comes on.")},
                        {tr("QUANDO TI AVVISA DI PIÙ", "WHEN IT WARNS MORE"), tr("Se metti la freccia verso quel lato mentre il veicolo è lì, la spia lampeggia: cambiare corsia è pericoloso.",
                                "If you signal towards that side while the vehicle is there, the light flashes: changing lane is dangerous.")},
                        {tr("DA SAPERE", "GOOD TO KNOW"), tr("Funziona sopra i 15 km/h. Guardrail, edifici a bordo strada, auto molto carica, neve o ghiaccio sul paraurti possono dare falsi allarmi; col traino si spegne. Prima di cambiare corsia guarda comunque e girati.",
                                "Works above 15 km/h. Guardrails, roadside buildings, a heavily loaded car, snow or ice on the bumper can cause false alarms; it switches off when towing. Always look before changing lane.")}};
                break;
            case LCA:
                x.title = tr("Cambio corsia", "Lane change assist");
                x.sensor = tr("Radar negli angoli del paraurti posteriore", "Radars in the rear bumper corners");
                x.caption = tr("Un'auto arriva veloce nella corsia accanto", "A car is coming fast in the next lane");
                x.sections = new String[][]{
                        {tr("COSA FA", "WHAT IT DOES"), tr("Avvisa dei veicoli che arrivano veloci da dietro nelle corsie accanto, prima ancora che entrino nell'angolo cieco.",
                                "Warns of vehicles coming fast from behind in the next lanes, even before they reach the blind spot.")},
                        {tr("COME TI AVVISA", "HOW IT WARNS"), tr("Si accende la spia nello specchietto da quel lato; se metti la freccia da quel lato, lampeggia.",
                                "The light in that side's mirror comes on; if you signal towards that side, it flashes.")},
                        {tr("DA SAPERE", "GOOD TO KNOW"), tr("Funziona sopra i 15 km/h. Con veicoli molto veloci o in curve strette può avvisare tardi o non avvisare.",
                                "Works above 15 km/h. With very fast vehicles or in tight bends it may warn late or not at all.")}};
                break;
            case DOW:
                x.title = tr("Apertura portiera", "Door open warning");
                x.sensor = tr("Radar posteriori, anche ad auto ferma", "Rear radars, also with the car stopped");
                x.caption = tr("Portiera che si apre mentre arriva una bici da dietro", "A door opening while a bike comes from behind");
                x.sections = new String[][]{
                        {tr("COSA FA", "WHAT IT DOES"), tr("Ad auto ferma controlla se da dietro arrivano auto, moto o biciclette.",
                                "With the car stopped, it checks for cars, motorbikes or bicycles coming from behind.")},
                        {tr("COME TI AVVISA", "HOW IT WARNS"), tr("Si accende la spia da quel lato; se apri lo stesso la portiera, la spia lampeggia e suona un allarme.",
                                "The light on that side comes on; if you open the door anyway, it flashes and an alarm sounds.")},
                        {tr("DA SAPERE", "GOOD TO KNOW"), tr("Utile in città quando parcheggi lungo la strada, anche per i passeggeri. È un aiuto: guarda sempre prima di aprire.",
                                "Useful in town when parked along the street, for passengers too. It's only a help: always look before opening.")}};
                break;
            case RCW:
                x.title = tr("Collisione posteriore", "Rear collision warning");
                x.sensor = tr("Radar posteriori", "Rear radars");
                x.caption = tr("Un'auto da dietro arriva troppo veloce: si avvisa chi ti segue", "A car behind is coming too fast: the follower is warned");
                x.sections = new String[][]{
                        {tr("COSA FA", "WHAT IT DOES"), tr("Se un veicolo dietro di te, nella tua corsia, rischia di tamponarti, l'auto avvisa chi ti segue.",
                                "If a vehicle behind you in your lane risks hitting you, the car warns the driver following.")},
                        {tr("COME TI AVVISA", "HOW IT WARNS"), tr("Le frecce posteriori lampeggiano (e si accendono le luci dei freni) per farti notare; sul quadro compare un avviso con un suono.",
                                "The rear indicators flash (and the brake lights come on) to make you visible; a warning with a chime appears on the cluster.")},
                        {tr("DA SAPERE", "GOOD TO KNOW"), tr("È un avviso per chi arriva: non frena l'auto.", "It warns the vehicle behind: it does not brake the car.")}};
                break;
            default:
                x.title = tr("Traffico in retromarcia", "Rear cross traffic");
                x.sensor = tr("Radar posteriori", "Rear radars");
                x.caption = tr("Esci in retromarcia e un'auto passa di traverso", "Reversing out while a car crosses behind");
                x.sections = new String[][]{
                        {tr("COSA FA", "WHAT IT DOES"), tr("In retromarcia controlla i veicoli che arrivano da destra e da sinistra dietro all'auto.",
                                "In reverse it watches vehicles approaching from the left and right behind the car.")},
                        {tr("LE SCELTE", "THE OPTIONS"), tr("• Avviso: spia dal lato giusto, triangolo sul display e suono.\n• Avviso e frenata: se non reagisci, l'auto frena da sola.\n• Spento.",
                                "• Warning: light on the right side, triangle on the display and chime.\n• Warning and braking: if you don't react, the car brakes by itself.\n• Off.")},
                        {tr("DA SAPERE", "GOOD TO KNOW"), tr("Utile per uscire da un parcheggio con poca visibilità. Muri, furgoni alti parcheggiati o un rimorchio possono nascondere i veicoli.",
                                "Useful when reversing out of a space with poor visibility. Walls, tall parked vans or a trailer can hide vehicles.")}};
                break;
        }
        return x;
    }

    // ------------------------------------------------------------------ tasto «i»

    /** Tondo con la «i»: tocco → finestra con la spiegazione. */
    static TextView button(Context c, FrameLayout root, Theme t, int id, float sizeDp) {
        TextView b = new TextView(c);
        b.setText("i");
        b.setTextColor(0xFFFFFFFF);
        b.setTypeface(Typeface.create(Typeface.SERIF, Typeface.BOLD_ITALIC));
        b.setTextSize(sizeDp * 0.56f);
        b.setGravity(Gravity.CENTER);
        b.setIncludeFontPadding(false);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(0x1AFFFFFF);
        g.setStroke(Ui.dp(c, 1.5f), 0xBFFFFFFF);
        b.setBackground(g);
        b.setClickable(true);
        b.setContentDescription(tr("Spiegazione", "Explanation"));
        b.setOnClickListener(v -> show(root, t, id));
        return b;
    }

    // ------------------------------------------------------------------ finestra

    static void show(FrameLayout root, Theme t, int id) {
        Context c = root.getContext();
        Text x = text(id);
        FrameLayout dim = new FrameLayout(c);
        dim.setBackgroundColor(0x9E0E081E);
        dim.setClickable(true);
        dim.setOnClickListener(v -> ((ViewGroup) dim.getParent()).removeView(dim));

        LinearLayout card = Ui.row(c);
        card.setGravity(Gravity.TOP);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xFA462D78, 0xFA34205C});
        bg.setCornerRadius(Ui.dp(c, 34));
        bg.setStroke(Ui.dp(c, 1), 0x40FFFFFF);
        card.setBackground(bg);
        card.setPadding(Ui.dp(c, 32), Ui.dp(c, 28), Ui.dp(c, 32), Ui.dp(c, 26));
        card.setClickable(true);

        // illustrazione + didascalia
        LinearLayout left = Ui.column(c);
        GradientDrawable ib = new GradientDrawable();
        ib.setCornerRadius(Ui.dp(c, 24));
        ib.setColor(0x73080619);
        left.setBackground(ib);
        left.setPadding(Ui.dp(c, 12), Ui.dp(c, 12), Ui.dp(c, 12), Ui.dp(c, 10));
        left.addView(new Illustration(c, id), new LinearLayout.LayoutParams(Ui.dp(c, 540), Ui.dp(c, 300)));
        TextView cap = Ui.text(c, x.caption, 15, 0xBFFFFFFF, Ui.REGULAR);
        cap.setGravity(Gravity.CENTER);
        left.addView(cap, Ui.margins(new LinearLayout.LayoutParams(Ui.dp(c, 540), -2), 0, Ui.dp(c, 8), 0, 0));
        card.addView(left, new LinearLayout.LayoutParams(-2, -2));

        // testo
        LinearLayout right = Ui.column(c);
        right.addView(Ui.text(c, x.title, 32, 0xFFFFFFFF, Ui.MEDIUM));
        right.addView(Ui.text(c, x.sensor, 16, 0xBFFFFFFF, Ui.REGULAR), Ui.margins(new LinearLayout.LayoutParams(-2, -2), 0, Ui.dp(c, 4), 0, Ui.dp(c, 4)));
        for (String[] s : x.sections) {
            TextView h = Ui.text(c, s[0], 16, 0xFFB9D6FF, Ui.MEDIUM);
            h.setLetterSpacing(0.05f);
            right.addView(h, Ui.margins(new LinearLayout.LayoutParams(-2, -2), 0, Ui.dp(c, 12), 0, Ui.dp(c, 4)));
            for (String line : s[1].split("\n")) {
                TextView p = Ui.text(c, line, 19, 0xF2FFFFFF, Ui.REGULAR);
                p.setLineSpacing(0, 1.12f);
                right.addView(p, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, Ui.dp(c, 2), 0, 0));
            }
        }
        TextView note = Ui.text(c, tr("Velocità indicative, dal libretto MG4 MY23. Questi sistemi aiutano: non sostituiscono la tua attenzione.",
                "Speeds are indicative, from the MG4 MY23 handbook. These systems help: they don't replace your attention."), 14, 0x99FFFFFF, Ui.REGULAR);
        right.addView(note, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, Ui.dp(c, 14), 0, 0));
        ScrollView sv = new ScrollView(c);
        sv.setVerticalScrollBarEnabled(false);
        sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        sv.addView(right);
        LinearLayout rc = Ui.column(c);
        rc.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));
        TextView ok = Ui.text(c, tr("Ho capito", "Got it"), 21, 0xFFFFFFFF, Ui.MEDIUM);
        ok.setGravity(Gravity.CENTER);
        ok.setPadding(Ui.dp(c, 34), 0, Ui.dp(c, 34), 0);
        ok.setBackground(Ui.round(0xFF1F6BFF, Ui.dp(c, 20)));
        ok.setClickable(true);
        ok.setOnClickListener(v -> ((ViewGroup) dim.getParent()).removeView(dim));
        LinearLayout okRow = Ui.row(c);
        okRow.setGravity(Gravity.END);
        okRow.addView(ok, new LinearLayout.LayoutParams(-2, Ui.dp(c, 58)));
        rc.addView(okRow, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, Ui.dp(c, 12), 0, 0));
        card.addView(rc, Ui.margins(new LinearLayout.LayoutParams(0, Ui.dp(c, 560), 1), Ui.dp(c, 32), 0, 0, 0));

        FrameLayout.LayoutParams cl = new FrameLayout.LayoutParams(Ui.dp(c, 1560), -2, Gravity.CENTER_HORIZONTAL | Gravity.TOP);
        cl.topMargin = Ui.dp(c, 40);
        dim.addView(card, cl);
        root.addView(dim, new FrameLayout.LayoutParams(-1, -1));
    }

    // ------------------------------------------------------------------ disegni

    private static Bitmap white, grey;

    private static Bitmap asset(Context c, String name) {
        try (InputStream in = c.getAssets().open("sicurezza/" + name)) {
            return BitmapFactory.decodeStream(in);
        } catch (Exception e) {
            return null;
        }
    }

    private static void load(Context c) {
        if (white == null) white = asset(c, "mg4_bianca.webp");
        if (grey == null) grey = asset(c, "mg4_grigia.webp");
    }

    /** Disegno comune: coordinate 540 × 300, poi scalate sulla vista. */
    private abstract static class Scene extends View {
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        final Path path = new Path();
        final RectF r = new RectF();
        final Matrix m = new Matrix();

        Scene(Context c) {
            super(c);
            load(c);
        }

        @Override
        protected void onDraw(Canvas cv) {
            float s = Math.min(getWidth() / 540f, getHeight() / 300f);
            cv.save();
            cv.translate((getWidth() - 540 * s) / 2f, (getHeight() - 300 * s) / 2f);
            cv.scale(s, s);
            scene(cv);
            cv.restore();
        }

        abstract void scene(Canvas cv);

        void fill(int col) {
            p.setShader(null);
            p.setPathEffect(null);
            p.setStyle(Paint.Style.FILL);
            p.setColor(col);
        }

        void stroke(int col, float w) {
            p.setShader(null);
            p.setPathEffect(null);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setStrokeWidth(w);
            p.setColor(col);
        }

        /** strada a tre corsie (linee a y = 100 e 200) */
        void road(Canvas cv) {
            fill(0xFF2A2440);
            cv.drawRect(0, 0, 540, 300, p);
            stroke(0x80FFFFFF, 3);
            p.setPathEffect(new DashPathEffect(new float[]{26, 18}, 0));
            cv.drawLine(0, 100, 540, 100, p);
            cv.drawLine(0, 200, 540, 200, p);
            stroke(0xB3FFFFFF, 4);
            cv.drawLine(0, 2, 540, 2, p);
            cv.drawLine(0, 298, 540, 298, p);
        }

        /** MG4 vista dall'alto, muso verso destra (rot in gradi), larga w */
        void car(Canvas cv, Bitmap b, float cx, float cy, float rot, float w) {
            if (b == null) {
                fill(b == white ? 0xFFE9E6F2 : 0xFF8F8AA3);
                r.set(cx - w / 2, cy - w * 0.28f, cx + w / 2, cy + w * 0.28f);
                cv.drawRoundRect(r, 18, 18, p);
                return;
            }
            float h = w * b.getHeight() / b.getWidth();
            m.reset();
            m.postScale(w / b.getWidth(), h / b.getHeight());
            m.postTranslate(-w / 2, -h / 2);
            m.postRotate(rot);
            m.postTranslate(cx, cy);
            p.setShader(null);
            p.setAlpha(255);
            cv.drawBitmap(b, m, p);
        }

        void poly(Canvas cv, int col, float... xy) {
            path.reset();
            path.moveTo(xy[0], xy[1]);
            for (int i = 2; i < xy.length; i += 2) path.lineTo(xy[i], xy[i + 1]);
            path.close();
            fill(col);
            cv.drawPath(path, p);
        }

        /** tondo rosso con «!» */
        void alert(Canvas cv, float x, float y, float rad) {
            fill(0xFFFF3B30);
            cv.drawCircle(x, y, rad, p);
            fill(0xFFFFFFFF);
            p.setTextAlign(Paint.Align.CENTER);
            p.setTextSize(rad * 1.1f);
            p.setFakeBoldText(true);
            cv.drawText("!", x, y + rad * 0.38f, p);
            p.setFakeBoldText(false);
        }

        /** pastiglia con testo */
        void pill(Canvas cv, float cx, float cy, String text, int col) {
            p.setTextSize(20);
            p.setFakeBoldText(true);
            float w = p.measureText(text) + 32;
            fill(col);
            r.set(cx - w / 2, cy - 22, cx + w / 2, cy + 22);
            cv.drawRoundRect(r, 12, 12, p);
            fill(0xFFFFFFFF);
            p.setTextSize(20);
            p.setFakeBoldText(true);
            p.setTextAlign(Paint.Align.CENTER);
            cv.drawText(text, cx, cy + 7, p);
            p.setFakeBoldText(false);
        }

        /** cartello di limite (cerchio rosso) */
        void sign(Canvas cv, float x, float y, String v) {
            fill(0xFFFFFFFF);
            cv.drawCircle(x, y, 30, p);
            stroke(0xFFE0262B, 7);
            cv.drawCircle(x, y, 27, p);
            fill(0xFF111111);
            p.setTextAlign(Paint.Align.CENTER);
            p.setTextSize(26);
            p.setFakeBoldText(true);
            cv.drawText(v, x, y + 9, p);
            p.setFakeBoldText(false);
        }

        /** archi di avviso verso destra (o sinistra con dir = -1) */
        void waves(Canvas cv, float x, float y, int dir, int col) {
            for (int k = 0; k < 3; k++) {
                stroke(col, 5);
                p.setAlpha(Math.round(255 * (1 - k * 0.25f)));
                float xx = x + dir * k * 26;
                path.reset();
                path.moveTo(xx, y - 24);
                path.quadTo(xx + dir * 13, y, xx, y + 24);
                cv.drawPath(path, p);
            }
            p.setAlpha(255);
        }

        /** linee di velocità dietro un veicolo che arriva veloce verso destra */
        void speedLines(Canvas cv, float x, float y) {
            stroke(0xB3FFFFFF, 4);
            for (int k = -1; k <= 1; k++) cv.drawLine(x - 70 + Math.abs(k) * 18, y + k * 18, x - 10, y + k * 18, p);
        }

        /** freccia a destra */
        void arrow(Canvas cv, float x0, float y, float x1) {
            stroke(0xFFFFFFFF, 4);
            cv.drawLine(x0, y, x1, y, p);
            cv.drawLine(x1, y, x1 - 10, y - 8, p);
            cv.drawLine(x1, y, x1 - 10, y + 8, p);
        }
    }

    private static final class Illustration extends Scene {
        private final int id;

        Illustration(Context c, int id) {
            super(c);
            this.id = id;
        }

        @Override
        void scene(Canvas cv) {
            road(cv);
            switch (id) {
                case LIMITER:
                    sign(cv, 470, 52, "50");
                    car(cv, white, 210, 150, 0, 160);
                    pill(cv, 210, 240, "max 50 km/h", 0xFF1F6BFF);
                    break;
                case SPEED_WARN:
                    sign(cv, 470, 52, "50");
                    stroke(0x99FFB547, 6);
                    cv.drawCircle(470, 52, 40, p);
                    car(cv, white, 230, 150, 0, 160);
                    alert(cv, 230, 62, 26);
                    pill(cv, 230, 248, "56 > 50", 0xFFE0262B);
                    break;
                case FCW:
                    poly(cv, 0x594DA3FF, 235, 150, 410, 108, 410, 192);
                    car(cv, white, 150, 150, 0, 160);
                    car(cv, grey, 455, 150, 0, 160);
                    for (int k = 0; k < 3; k++) {
                        stroke(0xFFFFB547, 5);
                        p.setAlpha(Math.round(255 * (1 - k * 0.25f)));
                        path.reset();
                        path.moveTo(300 + k * 28, 125);
                        path.quadTo(312 + k * 28, 150, 300 + k * 28, 175);
                        cv.drawPath(path, p);
                    }
                    p.setAlpha(255);
                    alert(cv, 150, 62, 28);
                    pill(cv, 250, 254, tr("FRENA", "BRAKING"), 0xFFFF3B30);
                    break;
                case LANE:
                    stroke(0xFFFFB547, 6);
                    cv.drawLine(230, 200, 420, 200, p);
                    car(cv, white, 280, 168, 9, 160);
                    stroke(0xFFFFFFFF, 5);
                    path.reset();
                    path.moveTo(380, 215);
                    path.quadTo(450, 205, 470, 150);
                    cv.drawPath(path, p);
                    cv.drawLine(470, 150, 458, 160, p);
                    cv.drawLine(470, 150, 474, 165, p);
                    pill(cv, 140, 255, tr("correzione sterzo", "steering correction"), 0xFF1F6BFF);
                    break;
                case BSD:
                    poly(cv, 0x54FFB547, 40, 8, 240, 8, 240, 96, 40, 96);
                    car(cv, white, 320, 150, 0, 160);
                    car(cv, grey, 140, 52, 0, 160);
                    fill(0x4DFFB547);
                    cv.drawCircle(345, 104, 22, p);
                    fill(0xFFFFB547);
                    cv.drawCircle(345, 104, 10, p);
                    break;
                case LCA:
                    car(cv, white, 350, 150, 0, 160);
                    car(cv, grey, 120, 52, 0, 160);
                    speedLines(cv, 40, 52);
                    stroke(0xB3FFB547, 3);
                    p.setPathEffect(new DashPathEffect(new float[]{10, 8}, 0));
                    r.set(196, 12, 300, 92);
                    cv.drawRoundRect(r, 12, 12, p);   // zona controllata, dietro di lato
                    fill(0x4DFFB547);
                    cv.drawCircle(375, 104, 22, p);
                    fill(0xFFFFB547);
                    cv.drawCircle(375, 104, 10, p);
                    cv.drawCircle(425, 126, 6, p);   // freccia accesa
                    break;
                case DOW:
                    poly(cv, 0x4DFF6B8A, 30, 168, 300, 168, 300, 210, 30, 210);
                    car(cv, white, 340, 250, 0, 160);
                    // portiera anteriore aperta verso l'esterno (bianca come l'auto, bordo scuro)
                    poly(cv, 0xFFE9E6F2, 356, 209, 318, 173, 304, 184, 342, 220);
                    stroke(0xFF2A2440, 2);
                    path.reset();
                    path.moveTo(356, 209);
                    path.lineTo(318, 173);
                    path.lineTo(304, 184);
                    path.lineTo(342, 220);
                    path.close();
                    cv.drawPath(path, p);
                    stroke(0xFFFFFFFF, 4);
                    cv.drawCircle(138, 190, 14, p);
                    cv.drawCircle(182, 190, 14, p);
                    path.reset();
                    path.moveTo(138, 190);
                    path.lineTo(160, 176);
                    path.lineTo(182, 190);
                    path.moveTo(160, 176);
                    path.lineTo(154, 166);
                    cv.drawPath(path, p);
                    arrow(cv, 210, 190, 246);
                    alert(cv, 300, 150, 24);
                    break;
                case RCW:
                    car(cv, white, 390, 150, 0, 160);
                    car(cv, grey, 130, 150, 0, 160);
                    speedLines(cv, 50, 150);
                    waves(cv, 290, 150, -1, 0xFFFF6B8A);
                    fill(0x66FFB547);
                    cv.drawCircle(316, 118, 16, p);
                    cv.drawCircle(316, 182, 16, p);
                    fill(0xFFFFB547);
                    cv.drawCircle(316, 118, 8, p);
                    cv.drawCircle(316, 182, 8, p);
                    break;
                default:   // RCTA: si esce in retromarcia da un posteggio (muso in basso) e un'auto passa di traverso
                    fill(0xFF241F38);
                    cv.drawRect(0, 150, 540, 300, p);
                    stroke(0x99FFFFFF, 3);
                    cv.drawLine(180, 160, 180, 300, p);
                    cv.drawLine(360, 160, 360, 300, p);
                    car(cv, white, 270, 205, 90, 150);
                    car(cv, grey, 90, 70, 0, 150);
                    arrow(cv, 175, 70, 225);
                    poly(cv, 0x40FF6B8A, 240, 135, 40, 20, 40, 140);
                    poly(cv, 0x40FF6B8A, 300, 135, 500, 20, 500, 140);
                    poly(cv, 0xFFFFC21A, 270, 18, 296, 62, 244, 62);
                    fill(0xFF111111);
                    p.setTextAlign(Paint.Align.CENTER);
                    p.setTextSize(28);
                    p.setFakeBoldText(true);
                    cv.drawText("!", 270, 57, p);
                    p.setFakeBoldText(false);
                    break;
            }
        }
    }

    /** Schema della scheda: MG4 dall'alto con le zone dei sistemi accesi (davanti, lati, dietro). */
    static final class Map extends Scene {
        private boolean front, sides, rear;

        Map(Context c) {
            super(c);
        }

        void set(boolean front, boolean sides, boolean rear) {
            if (front == this.front && sides == this.sides && rear == this.rear) return;
            this.front = front;
            this.sides = sides;
            this.rear = rear;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas cv) {
            float s = Math.min(getWidth() / 540f, getHeight() / 220f);
            cv.save();
            cv.translate((getWidth() - 540 * s) / 2f, (getHeight() - 220 * s) / 2f);
            cv.scale(s, s);
            scene(cv);
            cv.restore();
        }

        @Override
        void scene(Canvas cv) {
            stroke(0x59FFFFFF, 3);
            p.setPathEffect(new DashPathEffect(new float[]{22, 16}, 0));
            cv.drawLine(0, 12, 540, 12, p);
            cv.drawLine(0, 208, 540, 208, p);
            poly(cv, front ? 0x804DA3FF : 0x1AFFFFFF, 400, 110, 530, 40, 530, 180);
            poly(cv, rear ? 0x80FF6B8A : 0x1AFFFFFF, 20, 50, 125, 72, 125, 148, 20, 170);
            poly(cv, sides ? 0x80FFB547 : 0x1AFFFFFF, 150, 26, 330, 26, 330, 44, 150, 44);
            poly(cv, sides ? 0x80FFB547 : 0x1AFFFFFF, 150, 176, 330, 176, 330, 194, 150, 194);
            car(cv, white, 265, 110, 0, 280);
        }
    }
}

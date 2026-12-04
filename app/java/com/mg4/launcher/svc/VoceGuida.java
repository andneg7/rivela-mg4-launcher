package com.mg4.launcher.svc;

import android.content.Context;
import android.content.Intent;

/**
 * Chat C, 23/11/2026: tutorial dei comandi vocali (Impostazioni › Sistema › Comandi vocali). Qui solo i testi;
 * le righe le disegna {@code SettingsView} con il suo stile, attraverso {@link Pagina}.
 *
 * <p>Gli esempi sono frasi della grammatica di {@link VoceComandi} (verificate: ognuna è nella lista chiusa e viene
 * capita come il comando del suo gruppo; i finestrini sono segnati «in arrivo»). I comandi si dicono in italiano anche con il launcher in inglese.
 * Se si aggiunge o toglie un comando in {@link VoceComandi}, aggiornare anche qui.
 */
public final class VoceGuida {
    /** valore di {@link PhoneKey#EXTRA_OPEN} per aprire questa pagina (comando «aiuto») */
    public static final String OPEN_GUIDE = "guida_voce";

    /** Come {@code SettingsView} disegna la pagina: un titolo di gruppo, una riga con titolo e testo. */
    public interface Pagina {
        void titolo(String s);

        void riga(String titolo, String testo);
    }

    private VoceGuida() {}

    /** Riempie la pagina. */
    public static void build(boolean it, Pagina p) {
        p.titolo(it ? "Come si usa" : "How to use it");
        p.riga(it ? "Aprire Rivela" : "Open Rivela",
                it ? "Tasto voce del volante, pressione breve (se l'auto ce l'ha) · riquadro «Voce» del pannello rapido · «Ciao MG», se acceso"
                        : "Steering wheel voice key, short press (if the car has it) · «Voce» tile in the quick panel · «Ciao MG», if on");
        p.riga(it ? "Parlare" : "Speaking",
                it ? "Dopo il bip di' un comando breve. Rivela capisce solo i comandi di questa pagina, anche senza internet"
                        : "After the beep say a short command, in Italian. Rivela only understands the commands on this page, also offline");
        p.riga(it ? "Aiuto" : "Help",
                it ? "Di' «Aiuto» o «Cosa posso dire» per aprire questa pagina" : "Say «Aiuto» or «Cosa posso dire» to open this page");

        p.titolo(it ? "Cosa puoi dire" : "What you can say (in Italian)");
        p.riga(it ? "Clima" : "Climate",
                "«Accendi il clima» · «Spegni il clima» · «Metti il clima in automatico» · «Accendi l'aria condizionata»");
        p.riga(it ? "Temperatura" : "Temperature",
                "«Temperatura a 21 gradi» · «Alza la temperatura» · «Abbassa la temperatura» · «Ho freddo» · «Ho caldo»");
        p.riga(it ? "Ventola" : "Fan",
                "«Alza la ventola» · «Ventola a tre» · «Ventola al massimo» · «Più aria» · «Meno aria»");
        p.riga(it ? "Sbrinamento" : "Defrost", "«Sbrinamento parabrezza» · «Spegni lo sbrinamento»");
        p.riga(it ? "Sedili riscaldati" : "Heated seats",
                "«Scalda il sedile guida» · «Sedile passeggero livello due» · «Spegni i sedili»");
        p.riga(it ? "Volante riscaldato" : "Heated steering wheel", "«Scalda il volante» · «Spegni il volante»");
        // finestrini: le frasi ci sono già, ma il comando per muoverli non è ancora provato in auto (Voce: «non ancora disponibili»)
        p.riga(it ? "Finestrini (in arrivo)" : "Windows (coming soon)",
                "«Apri i finestrini» · «Chiudi i finestrini» · «Abbassa il finestrino» · «Alza il finestrino» — "
                        + (it ? "per ora Rivela risponde che non sono ancora disponibili" : "for now Rivela answers they are not available yet"));
        p.riga(it ? "Volume" : "Volume", "«Alza il volume» · «Più piano» · «Muto» · «Riattiva l'audio»");
        p.riga(it ? "Telefono" : "Phone",
                (it ? "«Chiama» e un nome della rubrica (es. «Chiama Mario») · " : "«Chiama» and a contact name (e.g. «Chiama Mario») · ")
                        + "«Rispondi» · «Riaggancia» · «Rifiuta» · «Richiama»");
        p.riga(it ? "Altro" : "Other", it ? "«Annulla» (dopo «Chiama …», prima che parta la chiamata)"
                : "«Annulla» (after «Chiama …», before the call starts)");
    }

    /** Dal comando a voce «aiuto»: apre il launcher sulla pagina (come il tasto cornetta apre il Telefono). */
    static void apri(Context ctx) {
        try {
            Intent i = new Intent(ctx, com.mg4.launcher.MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra(PhoneKey.EXTRA_OPEN, OPEN_GUIDE);
            ctx.startActivity(i);
            Diag.put("voce.guida", "aperta a voce");
        } catch (Throwable e) {
            Diag.put("voce.guida", "non aperta: " + e);
        }
    }
}

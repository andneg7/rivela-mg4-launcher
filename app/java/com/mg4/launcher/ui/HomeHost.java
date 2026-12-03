package com.mg4.launcher.ui;

import android.graphics.drawable.Drawable;
import android.widget.FrameLayout;

import com.mg4.launcher.apps.AppCatalog;

import java.util.List;

/**
 * 1.0.1.125: comandi che le schermate (home, Veicolo, Energia, Batteria) chiedono all'attività principale.
 * Prende il posto di HomeView.Host insieme alla home classica, che non c'è più.
 */
public interface HomeHost {
    void openApps();

    void openSettings();

    /** 20/11/2026: impostazioni › Sistema con il controllo degli aggiornamenti (dal pallino sull'icona dell'auto) */
    default void openUpdate() {
        openSettings();
    }

    /** torna alla pagina principale della home */
    default void showHome() {
    }

    /** apre il navigatore scelto nelle impostazioni, oppure quello indicato */
    void launchNavigator();

    void launchNavigator(String which);

    /** apre un'attività di un'app */
    void launch(String pkg, String cls);

    /** gestione energia dell'auto su una scheda: "ChargeManagementFragment" o "DischargeManagementFragment" (V2L) */
    void openEnergy(String module);

    List<AppCatalog.App> otherNavApps();

    /** false se l'app dell'auto non c'è su questo firmware (il tasto si spegne) */
    boolean canLaunch(String pkg, String cls);

    /** contenitore a tutto schermo per le conferme */
    FrameLayout overlay();

    /** app della pagina App, da mettere sulla barra */
    List<AppCatalog.App> barChoices();

    /** icona originale dell'app (per il disegno bianco sulla barra) */
    Drawable appIcon(AppCatalog.App a);

    boolean launchApp(AppCatalog.App a);
}

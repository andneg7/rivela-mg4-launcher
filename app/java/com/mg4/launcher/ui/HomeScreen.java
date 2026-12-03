package com.mg4.launcher.ui;

import com.mg4.launcher.svc.ConnClient;
import com.mg4.launcher.svc.MediaClient;
import com.mg4.launcher.svc.NavClient;
import com.mg4.launcher.svc.VehicleClient;

/** Versione privata: la home classica (HomeView) e quella nuova (NewHomeView) espongono gli stessi comandi. */
public interface HomeScreen {
    void onVehicle(VehicleClient.State s);

    void onConn(ConnClient.State s);

    void onMedia(MediaClient.State m);

    void onNav(NavClient.State n);

    void applyCarLook();

    void refreshNav();

    void updateClock();

    boolean isRightHand();

    /** Chiude popup e schermate aperte sopra la home; true se ce n'era almeno una. */
    boolean closePopup();
}

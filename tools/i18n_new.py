# -*- coding: utf-8 -*-
"""Testi aggiunti dalla 0.9.7 in poi, in italiano e inglese (le altre 6 lingue tolte il 29/11/2026).

Uniti da tools/i18n.py a quelli di S e PL. Le voci 0.9.7/0.9.8 erano state scritte direttamente negli strings.xml:
qui tornano nel generatore, così rigenerare non le perde."""

NEW = {

    # 1.0.0: unità distanza (punto 2)
    "set_dist_unit": ("Unità distanza", "Distance unit"),

    # 1.0.0: tasto 360 configurabile (punto 8)
    "set_cam360": ("Il tasto 360 apre", "The 360 button opens"),
    "cam360_original": ("360 originale", "Original 360"),
    "cam360_mg4": ("MG4 360", "MG4 360"),
    "cam360_app": ("Un'altra app", "Another app"),
    "cam360_hidden": ("Nascosto", "Hidden"),
    "cam360_pick_app": ("Scegli l'app", "Choose the app"),

    # 1.0.0: cartella loghi personali (punto 11, sezione Radio e loghi) e riquadro mappa/media/CarPlay/AA (sezione Home)
    "set_nav_default": ("Navigatore predefinito", "Default navigator"),
    "set_nav_default_sub": ("Cosa apre il riquadro mappa quando tocchi \"Vai\"; con CarPlay/Android Auto collegato compare anche come scelta", "What the map panel opens when you tap \"Go\"; with CarPlay/Android Auto connected it also appears as a choice"),
    "nav_default_mg": ("Navigatore MG", "MG navigator"),
    "nav_default_phone": ("CarPlay / Android Auto", "CarPlay / Android Auto"),

    # (ChargeManagementViewModel.chargingLockButtonClick → setChargingLockSwitch(2), transazione 16)
    "cb_unlock": ("Sblocca presa", "Unlock socket"),
    "cb_unlock_title": ("Sbloccare la presa di ricarica?", "Unlock the charging socket?"),
    "cb_unlock_msg": ("Il comando va all'auto come dal pulsante della pagina Gestione ricarica.", "The command goes to the car as from the button on the Charge management page."),
    "cb_unlock_wait": ("L'auto non ha ancora mandato lo stato della presa: riprova tra poco.", "The car hasn't sent the socket status yet: try again shortly."),

}

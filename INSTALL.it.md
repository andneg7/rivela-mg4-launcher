# Installare Rivela MG4 Launcher

🇬🇧 [English](INSTALL.md)

> ⚠️ **Progetto non ufficiale**, non affiliato a SAIC Motor o MG Motor. Si usa **a proprio rischio**, senza garanzia.

## 1. Compatibilità
| Radio | Stato |
|---|---|
| **SWI68** (SAIC, Android 9, schermo 1920×720) su **MG4 Luxury MY23** | provata ogni giorno |
| SWI68 su altri allestimenti della MG4 (Standard, Comfort, XPOWER…) o altri anni | **non provata**: dovrebbe partire, ma alcune funzioni dell'auto potrebbero non rispondere |
| SWI69 o altre radio | **non supportata** da questo APK |

Per sapere quale radio hai: guarda la versione del software nelle informazioni di sistema dell'auto (inizia con `SWI68`).

## 2. Prima di installare
- Il launcher è un'**app di sistema**: l'APK delle Release è firmato con la chiave di piattaforma che usano le radio
  SWI68 provate. Se la tua radio usa un'altra chiave, l'installazione funziona ma molte funzioni non andranno.
- Se nell'auto c'è già un'app con il pacchetto `com.mg4.launcher` (per esempio un'altra versione presa altrove),
  **disinstallala prima**: Android non installa sopra un'app con firma diversa o con un numero di versione più alto.
- Scarica l'APK **solo dalla pagina Releases di questo repository**.

## 3. Installazione
**Con una chiavetta USB** (se nell'auto hai un gestore di file):
1. Copia `RivelaMG4Launcher-<versione>.apk` su una chiavetta FAT32 e inseriscila nell'auto.
2. Apri il file con il gestore di file e scegli **Installa**. Se Android lo chiede, consenti l'installazione da quella app.

**Con un computer** (se hai già un collegamento `adb` con la radio):
```
adb install -r RivelaMG4Launcher-<versione>.apk
```

## 4. Primo avvio
1. Premi il tasto **Home**: se Android chiede quale home usare, scegli **Rivela MG4 Launcher** e poi **Sempre**.
2. Il launcher attiva da solo il suo **servizio di accessibilità** (serve per riaprirsi all'accensione e per i tasti
   al volante). Controlla in Impostazioni di Android › Accessibilità che «Rivela» sia acceso; se non lo è, accendilo a mano.
3. Se Android chiede i permessi (microfono, posizione, contatti, telefono), **consentili**: servono all'assistente
   vocale, al meteo e al telefono.
4. Al primo avvio il launcher chiede se mandare i **rapporti di diagnosi anonimi** (spenti di serie, si cambiano in
   Impostazioni › Sistema › Diagnostica e log).

## 5. Aggiornamenti
Il launcher controlla da solo le Release di questo repository (senza account e senza token) e mostra un avviso quando
c'è una versione nuova. Di serie controlla solo con il **Wi-Fi**; i dati 4G dell'auto si possono permettere nelle
impostazioni. GitHub accetta circa 60 controlli all'ora per indirizzo IP: se compare «rifiutato», riprova più tardi.

## 6. Avvertenze
- Alcune funzioni parlano con le centraline dell'auto (clima, ricarica, finestrini). **Non usarle in marcia.**
- Il blocco dei video in marcia è una funzione del launcher, non una garanzia di rispetto del codice della strada.
- Telecamere, eCall e avvisi di sicurezza dell'auto restano quelli di serie.
- I dati di consumi e ricariche sono in `Documenti/RivelaMG4` e restano anche dopo la disinstallazione.

## 7. Disinstallare
- **Dall'auto:** Impostazioni del launcher › Sistema › **«Togli Rivela dall'auto»**. Rimette la home MG di serie, toglie
  il servizio di accessibilità e disinstalla il launcher.
- **Con un computer:** `adb uninstall com.mg4.launcher`, poi tasto Home e scegli la home MG.

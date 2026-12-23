[🇬🇧 English](README.md) | 🇮🇹 Italiano

<p align="center"><img src="docs/img/logo-it.svg" alt="Rivela MG4 Launcher" width="680"></p>

# Rivela MG4 Launcher

<p align="center">
<a href="https://github.com/andneg7/rivela-mg4-launcher/releases/latest"><img alt="version" src="https://img.shields.io/github/v/release/andneg7/rivela-mg4-launcher?logo=github&label=version&color=1e6eeb"></a>
<a href="https://github.com/andneg7/rivela-mg4-launcher/stargazers"><img alt="Stars" src="https://img.shields.io/github/stars/andneg7/rivela-mg4-launcher?logo=github&style=flat"></a>
<img alt="Android" src="https://img.shields.io/badge/Android-9-3ddc84?logo=android&logoColor=white">
<img alt="MG4" src="https://img.shields.io/badge/MG4-Electric-e4002b">
<img alt="Freeware" src="https://img.shields.io/badge/Freeware-free-2ea44f">
<a href="https://github.com/andneg7/rivela-mg4-launcher/issues"><img alt="Issues" src="https://img.shields.io/github/issues/andneg7/rivela-mg4-launcher?logo=github&label=issues"></a>
<a href="https://github.com/andneg7/rivela-mg4-launcher/releases"><img alt="Download" src="https://img.shields.io/github/downloads/andneg7/rivela-mg4-launcher/total?logo=github&label=download"></a>
</p>

<p align="center"><a href="https://ko-fi.com/rivela360"><img alt="Offrimi un caffè su Ko-fi" src="https://img.shields.io/badge/☕%20Offrimi%20un%20caffè-Ko--fi-ff5e5b?logo=kofi&logoColor=white&style=for-the-badge"></a> <a href="https://www.paypal.me/anegri18"><img alt="Dona con PayPal" src="https://img.shields.io/badge/Dona-PayPal-0070ba?logo=paypal&logoColor=white&style=for-the-badge"></a><br><sub>Rivela MG4 Launcher è gratuito e lo faccio da solo, nel tempo libero. Se ti piace, offrimi un caffè ☕</sub></p>

Una schermata principale alternativa per l'infotainment della **MG4**, unità **SWI68** (software SAIC 1.0+, Android 9,
schermo 1920 × 720). Sostituisce il launcher di serie con riquadri grandi e leggibili e mette in un solo posto le pagine
di veicolo, energia, media e telefono, pensate per essere usate durante la guida.

Scritto in Java con il solo SDK di Android 9 (API 28): niente Gradle, niente AndroidX, nessuna libreria grafica esterna.

> Le schermate sono prese da un emulatore Android (1920 × 720, 160 dpi) con la **modalità demo** del launcher:
> i dati dell'auto, le stazioni radio, i brani e lo storico delle ricariche sono simulati. L'interfaccia è in inglese,
> alcuni contenuti della demo restano in italiano. Sull'emulatore non ci sono la mappa di Android Auto, la radio online
> e le impostazioni audio; i valori della pagina Batteria e il volume nelle foto sono simulati. Schermate della versione 1.0.5 e, per le funzioni più nuove, della versione successiva; YouTube e Tagliando
> sono di una versione precedente. Nella foto di YouTube le miniature dei video sono sfocate; targa e città del meteo sono state tolte dalle immagini.

---

## In evidenza

### Una home fatta di widget

![Spostare e ridimensionare i widget](docs/img/home-widgets.gif)

La home non è una pagina fissa: è una griglia di **widget** (8 colonne × 2 righe) da sistemare come si vuole.
Tieni premuto per entrare in modifica, **trascina** un widget in una cella libera, **tira i bordi** per farlo più largo,
più stretto, a piena o mezza altezza, toccalo per **toglierlo** e rimettilo dal modo modifica; *Reset* torna alla disposizione di serie. I widget restano
esattamente dove li metti, anche con celle vuote.

Widget disponibili: **Batteria**, **Meteo**, **Musica**, **Navigazione** (frecce o la mappa di Android Auto),
**Auto** (3D, fino a 4 colonne) e **Gomme**. Alcune disposizioni possibili:

| | |
|---|---|
| ![Auto larga](docs/img/layout-1.webp) | ![Navigazione a 4 colonne](docs/img/layout-2.webp) |

![Modifica: tocco su un widget](docs/img/edit-mode.webp)

### Layout salvati

![Impostazioni › Home e barra › Layout della home](docs/img/home-layouts.webp)

Quando la home ti piace, **salvala con un nome** e richiamala con un tocco: per esempio una per tutti i giorni e una per i
viaggi. Ogni layout ricorda insieme i **widget** (posto e misura) e i **tasti della barra** in basso, e nell'elenco si
riconosce dalla miniatura. Dai tre puntini si rinomina, si aggiorna con la home di adesso o si elimina. La *Disposizione di
serie* resta sempre disponibile, e se la home attuale non è salvata il launcher avvisa prima di cambiarla. Si trova in
*Impostazioni › Home e barra › Layout della home*.

### La mappa di Android Auto nella home

> 📷 **Foto in arrivo:** la mappa di Android Auto nel widget Navigazione (sull'emulatore non si può mostrare).

Con **MG4Link** (Android Auto senza fili) la mappa extra di Android Auto (Google Maps, Waze) si vede dal vivo **dentro
il widget Navigazione** della home, accanto a batteria, musica e auto, senza passare alla schermata intera di Android
Auto. Frecce, numero dell'uscita nelle rotonde e cartelli di autostrada arrivano anche sul quadro strumenti.

### Navigazione sul quadro strumenti

![Frecce di navigazione sul quadro strumenti](docs/img/cluster-nav.webp)

*Disegno calcolato dal codice del launcher (il quadro è un secondo schermo 800 × 480 che l'emulatore non ha): non è una foto.*

Le indicazioni di **MG4Link** (Android Auto) arrivano sul quadro strumenti del guidatore: frecce come Google Maps,
distanza, via, numero dell'uscita nelle rotonde, disegno delle corsie per uscite e bivi e il cartello di autostrada o
strada principale (verde o blu, col numero della strada). Si vedono anche ora di arrivo, km rimasti e batteria
all'arrivo. Col joystick si cambia pagina del quadro e la scheda **Navigazione** può mostrare le frecce o la mappa.
Tutto si accende e si spegne in *Impostazioni › Home › Quadro strumenti*.

### Ricarica sul quadro strumenti

![Popup di ricarica sul quadro strumenti](docs/img/cluster-charge-it.webp)

*Disegno calcolato dal codice del launcher, non una foto.*

Quando parte una ricarica, sul quadro si apre un popup con l'anello della batteria e il segno del limite, **AC** o
**DC**, la potenza in kW, i kWh aggiunti e il tempo al limite. In ricarica rapida DC una seconda pagina, raggiunta con
su/giù del joystick, disegna la **curva di ricarica** (kW per percentuale di batteria) con potenza di picco e media.
Si chiude da solo a fine ricarica.

### Riepilogo del viaggio

![Popup di fine viaggio](docs/img/trip-popup-it.webp)

*Disegno dal progetto grafico con numeri di esempio, non una foto.*

Quando parcheggi (in P, dopo almeno 1 km) un popup riassume il viaggio: distanza, consumo, costo, energia, energia
recuperata, velocità media e batteria. Il clima da remoto resta separato dai consumi di guida. Tutti i viaggi sono
salvati in `Documenti/RivelaMG4` e elencati per mese in *Energia › Consumi › Viaggi*. Il popup è spento di serie e si
accende in *Viaggi*.

![Storico dei viaggi](docs/img/trips.webp)

Lo storico dei viaggi come appare sull'emulatore con un viaggio della demo.

### Colori e cerchi

![Tutte le combinazioni di colori e cerchi](docs/img/car-colors-wheels.webp)

*Schermate dall'emulatore, ritagliate sull'auto.*

L'auto in 3D nella home, nelle pagine *Veicolo* e in *Energia* è uguale alla tua MG4: **8 colori della carrozzeria**
(Dover White, Pebble Black, Camden Grey, Medal Silver, XPOWER Hunter Green, Brighton Blue, Dynamic Red, Fizzy Orange) e
**3 allestimenti** con i loro cerchi in 3D (Luxury / Trophy 18", X-Power 18" con pinze arancioni, Luxury MY22 17"), più
l'interruttore del tetto nero. L'Hunter Green esiste solo sull'X-Power e l'X-Power ha sempre il tetto nero, quindi il
launcher non lascia scegliere altre combinazioni.

Due stili: **Enhanced** (72 viste, l'auto gira in modo fluido) e **Classiche** (8 viste). Fari, frecce, luci freno e
retronebbia si accendono sul disegno come sull'auto. Tutto si sceglie in *Impostazioni › Auto*. Il pacchetto di immagini
della combinazione scelta (circa 6 MB) lo scarica il launcher da questo repository (`releases/auto/`), senza token.

### La targa sull'auto

![Impostazioni › Auto › Targa: scelta del paese](docs/img/settings-plate.webp)

L'auto disegnata può avere la sua targa: si sceglie uno dei **27 paesi UE** e si scrive il numero, che resta solo
nell'auto. La targa italiana ha i caratteri come quelli veri; gli altri stemmi sono semplificati. Senza numero la targa
resta vuota.

### I messaggi del telefono nella home

> 📷 **Foto in arrivo:** i messaggi di WhatsApp, Telegram e SMS nella home.

La radio da sola non legge i messaggi del telefono, quindi il launcher ha una piccola app da mettere sul telefono,
**Rivela Notifiche**. Manda all'auto via Bluetooth le notifiche nuove di WhatsApp, Telegram e SMS, solo quando il
telefono è collegato all'auto, e funziona insieme ad Android Auto e MG4Link.

Il codice dell'app è in `sonda-notifiche/` e si compila come il launcher (vedi [sonda-notifiche/LEGGIMI.md](sonda-notifiche/LEGGIMI.md)); l'APK pronto è qui: [RivelaNotifiche.apk](https://github.com/andneg7/rivela-mg4-launcher/raw/main/releases/telefono/RivelaNotifiche.apk) (`releases/telefono/`). È firmato con la chiave dell'autore, quindi uno compilato da sé non si aggiorna sopra di esso.

- Accanto all'ora compare un'icona per ogni app con messaggi (bianca, colorata o nel cerchio).
- Toccando l'icona si leggono mittente e testo degli ultimi messaggi; con uno swipe dall'alto si vedono tutti.
- Con uno swipe di lato un messaggio si toglie dall'auto e si chiude la notifica anche sul telefono.
- I **vocali di WhatsApp** si ascoltano dal riquadro (serve Rivela Notifiche 12 col permesso di leggere i file).
- Sul quadro strumenti le pagine del joystick mostrano i tre messaggi più recenti; il tasto centrale li segna come letti.
- Mittenti e testi restano solo in memoria: non vengono mai scritti su file né nei log.

### YouTube

![YouTube con SmartTube](docs/img/youtube.webp)

YouTube si apre dalla pagina *App* con **SmartTube**, che il launcher installa da F-Droid (controllando la firma) e che
usa un lettore nativo che funziona su questa radio. Il launcher aggiunge sopra un tasto *Indietro* e **blocca ogni app
video appena l'auto esce da P**.

---

## Tutte le pagine

### Home

![Home](docs/img/home.webp)

La home è una griglia di riquadri che si spostano e cambiano misura (tieni premuto, poi *Sposta*): **Batteria**
(carica, autonomia, stato della ricarica con un anello che pulsa mentre carica), **Meteo**, **Musica** (in più misure,
con il cambio sorgente), **Navigazione** (frecce svolta per svolta o la mappa di Android Auto tramite MG4Link),
l'**Auto** in 3D con porte, gomme e temperature (ricorda la vista scelta a ogni avvio), e **Gomme** con le quattro pressioni. Senza un percorso attivo, il riquadro Navigazione mostra una riga **Casa** con la distanza e la batteria prevista all'arrivo. In alto l'ora, i flussi d'aria del
clima e le icone dei messaggi (WhatsApp, Telegram, SMS con l'app del telefono). La barra in basso ha
sedili, volante, ventola, clima, musica, telecamera 360°, telefono e Android Auto; ogni tasto si può cambiare.

### Clima rapido

![Pannello rapido del clima](docs/img/climate-panel.webp)

Toccando la temperatura nella barra si apre il **pannello rapido del clima**: AUTO, A/C, ricircolo, ventola (si regola
con uno swipe sulla barra) e direzione dell'aria. I tasti si accendono di blu se raffredda e di arancio se scalda.
Tenendo premuta la temperatura si apre il clima completo.

### Volume dal volante

![Pillola del volume in alto nella home](docs/img/volume-pill.webp)

Regolando il volume della musica dal joystick del volante compare solo una **piccola pillola in alto** con livello e numero,
al posto della barra grande dell'auto, e sparisce da sola. Con la manopola, durante una chiamata o mentre parla il
navigatore resta la barra di prima.

### Ora e data

![Ora e data](docs/img/clock.webp)

Toccando l'orologio si apre **Ora e data**: ora automatica, formato 24 ore, ora, data e fuso orario, come nelle
impostazioni dell'auto.

### Tema giorno

![Home col tema giorno](docs/img/home-day.webp)

Temi automatico, giorno e notte. In automatico il launcher segue le luci dell'auto e l'ora del tramonto,
e l'interfaccia dell'auto segue lo sfondo notte del launcher. Nelle foto c'è lo sfondo **Glow**, qui nella versione giorno; quello di serie è **Carbon** (giorno e notte, con trama diagonale); nelle Impostazioni c'è la guida per usare sfondi personali.

### Sfondi che cambiano da soli

![Impostazioni › Schermo: rotazione degli sfondi](docs/img/wallpaper-rotation.webp)

Il launcher può **cambiare sfondo da solo**: all'accensione, ogni ora, ogni 6 ore, ogni giorno o ogni settimana. Con una
spunta sulle miniature si scelgono gli sfondi da far girare, compresi quelli personali. Il cambio avviene solo con la home
davanti, senza interrompere quello che stai facendo. Di serie è spento; si accende con **Cambia** in
*Impostazioni › Schermo*, alla voce *Sfondo*.

### La tua MG4

![La tua MG4](docs/img/my-mg4.webp)

Tenendo premuta l'auto nella home si apre **La tua MG4** a schermo intero: l'auto si gira trascinandola col dito, con
dati tecnici, carica, autonomia, pressione e temperatura delle gomme (treni estivo/invernale), promemoria del tagliando e libretto di uso e manutenzione (PDF in italiano, `releases/manuale/`, scaricato dal launcher al primo uso).

### Veicolo

![Veicolo › Guida](docs/img/vehicle-drive.webp)

**Guida:** modalità di guida, livello di recupero dell'energia, modalità Custom, One pedal e Auto Hold, con le
spiegazioni del libretto. I tasti stella del volante possono comandare One pedal.

![Veicolo › Sicurezza](docs/img/vehicle-safety.webp)

**Sicurezza:** frenata d'emergenza e avviso di collisione, mantenimento di corsia, angolo cieco e traffico in
retromarcia, disegnati sulla MG4 vista dall'alto.

![Veicolo › Comfort](docs/img/vehicle-comfort.webp)

**Comfort:** porte e specchietti, modo di sblocco e tasti stella del volante.

![Veicolo › Luci](docs/img/vehicle-lights.webp)

**Luci:** abbaglianti automatici, luci di accompagnamento e di benvenuto, risposta di «trova la mia auto».

![Tagliando](docs/img/service.webp)

**Tagliando:** storico, officina e costo, con promemoria (a tagliando scaduto una chiave rossa lampeggia all'avvio).

### Energia

![Energia › Ricarica](docs/img/energy-charging.webp)

**Ricarica:** stato del cavo, barra km/% con il limite di carica, ricarica programmata, corrente AC, sblocco della presa.
Facoltativo: clima da remoto a fine ricarica di casa con la corrente della wallbox (spento di serie). Lo storico della wallbox può arrivare da V2C o, in via **sperimentale**, da una wallbox Daze: usa un accesso non ufficiale al cloud di Daze, aggiornato al suo nuovo servizio ma non ancora provato con un account vero, e può smettere di funzionare se Daze lo cambia.

![Energia › Consumi](docs/img/energy-consumption.webp)

**Consumi:** grafico in kWh/100 km che si riempie guidando, con il clima da remoto separato dai consumi di guida,
e lo storico dei viaggi.

![Storico ricariche](docs/img/charge-history.webp)

**Storico ricariche** per mese: la **spesa del mese** in evidenza accanto ai kWh, poi numero di ricariche, giorno, ora,
percentuali, kWh e costo. Salvato in `Documenti/RivelaMG4`, quindi resta anche dopo una disinstallazione.

![Menu di una ricarica](docs/img/charge-menu.webp)

Toccando una ricarica la si può correggere:

- **kWh erogati:** scrivi quelli segnati dalla colonnina o dalla wallbox, che comprendono le perdite. Valgono per i totali del
  mese e per il costo calcolato col prezzo al kWh; lasciando vuoto tornano quelli misurati.
- **Costo totale:** l'importo pagato davvero, al posto di quello calcolato.
- **Elimina ricarica:** toglie quella sola ricarica dall'elenco e dai totali, dopo una conferma. Non si può recuperare e non
  ritorna dalla wallbox.

![Curva DC](docs/img/dc-curve.webp)

**Curva DC:** potenza per percentuale di batteria di ogni ricarica rapida, con la potenza di picco.

![Scarica (V2L)](docs/img/v2l.webp)

**Scarica (V2L):** corrente dall'auto verso apparecchi esterni, con lo sblocco della presa.

![Energia › Batteria](docs/img/energy-battery.webp)

**Batteria:** celle, temperature e stato di salute letti da un dongle OBD Bluetooth LE (solo lettura). Il dongle può essere
collegato all'auto oppure al telefono, che lo passa all'auto tramite Rivela Notifiche. Un **tasto grande** accende e spegne
il **riscaldamento della batteria** e diventa arancione quando è acceso; il comando c'è anche senza dongle.

Durante una ricarica, un popup sul quadro strumenti mostra batteria, kW, kWh e tempo al limite.

### Media

![Media › Radio FM](docs/img/media-radio.webp)

Radio FM e DAB+ con preferite e loghi delle stazioni, radio online (di serie solo col Wi-Fi), Bluetooth, USB,
Spotify e Android Auto in un unico lettore.

![Media › USB](docs/img/media-usb.webp)

**USB:** album a carosello e brano in riproduzione. I video della chiavetta partono solo ad auto ferma.

### Telefono

![Telefono](docs/img/phone.webp)

Chiamate in vivavoce, rubrica e chiamate recenti via Bluetooth, con l'abbinamento dentro il launcher. Con MG4Link il banner dell'auto in Android Auto resta nascosto.
Funziona insieme ad Android Auto (MG4Link) e agli adattatori CarPlay.

### App e File manager

![App](docs/img/apps.webp)

**App:** tutte le app della radio in una pagina, quelle di serie e quelle installate.

![File manager](docs/img/file-manager.webp)

**File manager:** i file dell'auto e della chiavetta USB: copia, sposta, rinomina, elimina, espelli e formatta. Foto,
musica e video si aprono qui (i video solo ad auto in P).

### Impostazioni

![Impostazioni › Auto](docs/img/settings-car.webp)

**Auto:** colore, tetto nero, allestimento, stile Enhanced o Classiche, targa e come si vede l'auto nella home.

![Impostazioni › Home e barra](docs/img/settings-home.webp)

**Home e barra:** layout salvati, unità di misura, riga in alto, tasti della barra, messaggi e quadro strumenti.

![Impostazioni › Schermo](docs/img/settings-display.webp)

**Schermo:** tema automatico, giorno o notte, sfondi e loro rotazione; lingua (italiano o inglese, oppure come l'auto).

![Dati usati](docs/img/data-usage.webp)

**Dati usati:** traffico per giorno e per app, il piano dati MG e, se si vuole, il blocco del 4G per le app scelte.

![Impostazioni › Sistema › Voce](docs/img/settings-voice.webp)

**Voce:** l'assistente vocale offline (*«Ciao MG»*, basato su Vosk), il tasto voce del volante, i comandi vocali
e il collegamento con la telemetria in diretta di ABRP.

![Impostazioni › Sistema](docs/img/settings-system.webp)

**Sistema:** aggiornamenti del launcher (di serie solo col Wi-Fi), silenzio durante il clima da remoto, blocco dei video
in marcia.

**Sistema › Segnala un problema:** rapporto anonimo allo sviluppatore, con due interruttori, entrambi spenti di serie.

---

## Compatibilità

| | |
|---|---|
| Auto | MG4 Electric (provato su Luxury MY23) |
| Unità | SAIC **SWI68**, software 1.0 o successivo |
| Android | 9 (API 28) |
| Schermo | 1920 × 720, 160 dpi |
| Lingue | italiano, inglese |

Altre unità (per esempio SWI69) per ora non sono supportate.

## Compilare

Servono Linux (o WSL), JDK 17, Python 3, `curl` e `zip`.

```
bash tools/scarica-strumenti.sh     # android.jar, d8, apksig, aapt2 in tools/ (non nel repository)
bash tools/scarica-vosk.sh          # facoltativo: librerie dell'assistente vocale
KEYSTORE=/percorso/platform.p12 KEY_PASS=... KEY_ALIAS=... ./build.sh
```

L'APK esce in `build/`. Testi e traduzioni si generano da `tools/i18n.py` (`python3 tools/i18n.py`).
Senza token l'APK non invia log e controlla gli aggiornamenti in modo anonimo dalle Release GitHub di questo repository.

**Rapporti di diagnosi anonimi:** spenti di serie; al primo avvio il launcher chiede se mandarli (si cambia in Impostazioni › Sistema › Diagnostica e log). Se accesi, partono all'accensione e dopo un errore (al massimo 6 al giorno) con un codice casuale dell'installazione: versione, stato e errori del launcher, senza targa, telaio, posizione, nomi, numeri di telefono, reti Wi-Fi o Bluetooth, e senza logcat.

## Firma e installazione

APK pronto: [Release di GitHub](https://github.com/andneg7/rivela-mg4-launcher/releases). Passo per passo: [INSTALL.it.md](INSTALL.it.md).

> [!WARNING]
> **Per disinstallare Rivela, usa tassativamente Impostazioni › Sistema › «Togli Rivela dall'auto».** La rimozione diretta da Android o tramite ADB può causare problemi di funzionamento. Leggi la [procedura obbligatoria di disinstallazione](INSTALL.it.md#7-disinstallare).

Il launcher gira come **app di sistema**, quindi va firmato con la chiave di piattaforma dell'unità:
vedi [keys/LEGGIMI.md](keys/LEGGIMI.md). Per installare un APK sull'unità serve accedervi (per esempio dalle opzioni
sviluppatore e con adb); questa procedura qui non è descritta. Dopo la prima installazione il launcher si aggiorna
da solo dalle sue impostazioni.

Per provarlo senza auto basta un emulatore Android 9 con schermo 1920 × 720 a 160 dpi
(`adb shell wm density 160`): il launcher parte da solo in modalità demo.

## Avvertenze

- Si usa **a proprio rischio**, senza nessuna garanzia.
- Alcune funzioni parlano con le centraline dell'auto (clima, ricarica, impostazioni di guida) e possono avere effetti
  sull'auto. Non cambiare impostazioni durante la guida.
- Il blocco dei video in marcia è una funzione del launcher, non una garanzia di rispetto del codice della strada.

## Freeware e donazioni

**Rivela MG4 Launcher è freeware**: si scarica e si usa gratis, senza pubblicità, senza funzioni a pagamento e senza registrazione. Il codice è pubblicato per poterlo leggere e compilare, ma tutti i diritti sono riservati (vedi [LICENSE](LICENSE)).
Se ti è utile e vuoi sostenere il lavoro, puoi **offrirmi un caffè** su Ko-fi (o con PayPal): è una donazione libera e facoltativa. Non dà diritto a nulla in più: nessuna funzione extra, nessun supporto garantito, nessuna priorità.

<p align="center"><a href="https://ko-fi.com/rivela360"><img alt="Offrimi un caffè su Ko-fi" src="https://img.shields.io/badge/☕%20Offrimi%20un%20caffè-Ko--fi-ff5e5b?logo=kofi&logoColor=white&style=for-the-badge"></a> <a href="https://www.paypal.me/anegri18"><img alt="Dona con PayPal" src="https://img.shields.io/badge/Dona-PayPal-0070ba?logo=paypal&logoColor=white&style=for-the-badge"></a></p>

## Licenze

- **Codice:** tutti i diritti riservati, vedi [LICENSE](LICENSE).
- **Immagini dell'auto e modello 3D:** CC BY-NC-SA 4.0, modello di MattDoesBlender, vedi [LICENSE-ASSETS.md](LICENSE-ASSETS.md).
- **Componenti di terzi:** vedi [THIRD-PARTY.md](THIRD-PARTY.md).

Progetto non ufficiale, non affiliato, approvato o sostenuto da SAIC Motor o MG Motor.
MG, MG4 e il logo MG sono marchi dei rispettivi proprietari, usati solo per indicare la compatibilità.

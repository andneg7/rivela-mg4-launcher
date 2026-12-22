# Rivela Notifiche (app per il telefono / phone app)

🇬🇧 English below.

App per il **telefono** (Android 8+), non per l'auto. Conta le notifiche nuove di WhatsApp, Telegram e SMS e manda
all'auto, via Bluetooth (RFCOMM), quale app, quanti messaggi e mittente e testo degli ultimi tre per app, solo quando
il telefono è collegato all'auto. Nessun permesso Internet: niente esce dal telefono se non verso l'auto.
Il launcher la riceve con `MsgProbe` (stesso UUID del servizio Bluetooth in `CarLink.SERVICE_UUID`).

## Compilare
Stessi strumenti del launcher (`bash tools/scarica-strumenti.sh`). Nel repository **non c'è nessuna chiave**:
crea la tua una volta sola e tienila fuori dal repository (o in `keys/`, esclusa da git).
```
keytool -genkeypair -keystore ~/telefono.p12 -storetype PKCS12 -alias telefono -keyalg RSA -keysize 2048 \
  -validity 10000 -dname "CN=Rivela Notifiche"
KEYSTORE=~/telefono.p12 KEY_PASS=<la tua password> KEY_ALIAS=telefono bash sonda-notifiche/build-sonda-notifiche.sh
```
L'APK esce in `build/sonda-notifiche/RivelaNotifiche.apk`. Non usare la chiave di prova AOSP del launcher: Play Protect
blocca sul telefono le app firmate con quella. Un APK firmato con la tua chiave non si installa sopra quello pronto in
`releases/telefono/RivelaNotifiche.apk` (firmato con la chiave dell'autore): prima va disinstallato.

## Usare
Installa l'APK sul telefono, aprilo, concedi l'**accesso alle notifiche** e scegli l'auto tra i dispositivi Bluetooth
abbinati. Mittenti e testi restano solo in memoria, nel telefono e nell'auto.
Facoltativo: con il permesso di leggere i file, i vocali di WhatsApp si ascoltano dal riquadro messaggi dell'auto
(anche l'audio passa solo via Bluetooth e resta in memoria).

---

# Rivela Notifiche (phone app)

App for the **phone** (Android 8+), not for the car. It counts new WhatsApp, Telegram and SMS notifications and sends
to the car over Bluetooth (RFCOMM) which app, how many messages, and sender and text of the latest three per app, only
while the phone is connected to the car. No Internet permission: nothing leaves the phone except towards the car.
The launcher receives it in `MsgProbe` (same Bluetooth service UUID as `CarLink.SERVICE_UUID`).

## Build
Same tools as the launcher (`bash tools/scarica-strumenti.sh`). **No key is included** in this repository: create your
own once and keep it outside the repository (or in `keys/`, ignored by git).
```
keytool -genkeypair -keystore ~/telefono.p12 -storetype PKCS12 -alias telefono -keyalg RSA -keysize 2048 \
  -validity 10000 -dname "CN=Rivela Notifiche"
KEYSTORE=~/telefono.p12 KEY_PASS=<your password> KEY_ALIAS=telefono bash sonda-notifiche/build-sonda-notifiche.sh
```
The APK is written to `build/sonda-notifiche/RivelaNotifiche.apk`. Do not use the launcher's AOSP test key: Play
Protect blocks phone apps signed with it. An APK signed with your key cannot update over the ready-made one in
`releases/telefono/RivelaNotifiche.apk` (signed with the author's key): uninstall that first.

## Use
Install the APK on the phone, open it, grant **notification access** and pick the car among the paired Bluetooth
devices (the app interface is in Italian). Senders and texts are kept only in memory, on the phone and in the car.
Optional: with the file permission, WhatsApp voice notes can be played from the car's message panel (audio also goes
only over Bluetooth and stays in memory).

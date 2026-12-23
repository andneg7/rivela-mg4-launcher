🇬🇧 English | [🇮🇹 Italiano](README.it.md)

<p align="center"><img src="docs/img/logo-en.svg" alt="Rivela MG4 Launcher" width="680"></p>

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

<p align="center"><a href="https://ko-fi.com/rivela360"><img alt="Buy me a coffee on Ko-fi" src="https://img.shields.io/badge/☕%20Buy%20me%20a%20coffee-Ko--fi-ff5e5b?logo=kofi&logoColor=white&style=for-the-badge"></a> <a href="https://www.paypal.me/anegri18"><img alt="Donate with PayPal" src="https://img.shields.io/badge/Donate-PayPal-0070ba?logo=paypal&logoColor=white&style=for-the-badge"></a><br><sub>Rivela MG4 Launcher is free and made by one person in his spare time. If you enjoy it, buy me a coffee ☕</sub></p>

An alternative home screen for the **MG4** infotainment unit **SWI68** (SAIC software 1.0+, Android 9, 1920 × 720 screen).
It replaces the stock launcher with large, readable tiles and brings vehicle, energy, media and phone pages
into one place, designed to be used while driving.

Written in plain Java with the Android 9 (API 28) SDK only: no Gradle, no AndroidX, no third-party UI libraries.

> Screenshots were taken on an Android emulator (1920 × 720, 160 dpi) running the launcher's built-in **demo mode**:
> the car data, radio stations, songs and charging history you see are simulated. Some demo content stays in Italian.
> On the emulator the Android Auto map, online radio and the audio settings are not available; the values on the Battery page and the volume in the pictures are simulated. Screenshots of version 1.0.5 and, for the newest features, of the version after it;
> YouTube and Service are from an earlier version. Video thumbnails in the YouTube picture are blurred; the number plate and the weather city have been removed from the pictures.

---

## Highlights

### A home screen made of widgets

![Moving and resizing widgets](docs/img/home-widgets.gif)

The home screen is not a fixed page: it is a grid of **widgets** (8 columns × 2 rows) that you arrange the way you like.
Long press to enter edit mode, **drag** a widget to any free cell, **pull its edges** to make it wider, narrower,
full or half height, tap it to **remove** it, and add it back from edit mode; *Reset* restores the default layout. Widgets stay exactly where you put them,
empty cells included.

Available widgets: **Battery**, **Weather**, **Music**, **Navigation** (arrows or the Android Auto map),
**Car** (3D, up to 4 columns) and **Tyres**. A few of the layouts you can build:

| | |
|---|---|
| ![Wide car](docs/img/layout-1.webp) | ![Navigation 4 columns](docs/img/layout-2.webp) |

![Edit mode: tap a widget](docs/img/edit-mode.webp)

### Saved layouts

![Settings › Home and bar › Home layouts](docs/img/home-layouts.webp)

When you like your home screen, **save it with a name** and bring it back with one tap: for example one for every day and
one for trips. Each layout remembers both the **widgets** (position and size) and the **bottom bar buttons**, and a
thumbnail shows what it looks like. The three dots let you rename it, update it with the current home or delete it. The
*Standard layout* is always there, and if the current home is not saved the launcher warns you before changing it. Find it in
*Settings › Home and bar › Home layouts*.

### Android Auto map on the home screen

> 📷 **Photo coming soon:** the Android Auto map inside the Navigation widget (it cannot be shown on the emulator).

With **MG4Link** (wireless Android Auto), the extra map of Android Auto (Google Maps, Waze) is shown live **inside the
Navigation widget** of the home screen, next to battery, music and car: no need to switch to the full Android Auto
screen. Turn-by-turn arrows, the exit number at roundabouts and motorway signs also go to the instrument cluster.

### Navigation on the instrument cluster

![Navigation arrows on the instrument cluster](docs/img/cluster-nav.webp)

*Drawn from the launcher's code (the cluster is a second 800 × 480 screen that the emulator does not have): not a photo.*

The turn-by-turn instructions of **MG4Link** (Android Auto) are sent to the driver's instrument cluster: Google Maps-style
arrows, distance, street name, the exit number in roundabouts, lane drawing for exits and junctions, and the motorway or
main-road sign (green or blue, with the road number). Arrival time, remaining km and battery at arrival are shown too.
With the joystick you can change the cluster page, and the **Navigation** tab can show arrows or the map. Everything
can be switched on or off in *Settings › Home › Instrument cluster*.

### Charging on the instrument cluster

![Charging pop-up on the instrument cluster](docs/img/cluster-charge-en.webp)

*Drawn from the launcher's code, not a photo.*

When a charge starts, a pop-up opens on the cluster with the battery ring and the charge limit mark, **AC** or **DC**,
the power in kW, the energy added in kWh and the time to the limit. During a DC fast charge a second page, reached
with the joystick up/down, draws the **charging curve** (kW by battery percentage) with peak and average power.
It closes by itself when the charge ends.

### Trip summary

![Trip summary pop-up](docs/img/trip-popup-en.webp)

*Drawn from the design with example numbers, not a photo.*

When you park (in P, after at least 1 km) a pop-up summarises the trip: distance, consumption, cost, energy, regenerated
energy, average speed and battery. Remote climate is kept apart from driving consumption. All trips are saved in
`Documents/RivelaMG4` and listed by month in *Energy › Consumption › Trips*. The pop-up is off by default and is switched
on in *Trips*.

![Trip history](docs/img/trips.webp)

The trip history, as it appears on the emulator with a demo trip.

### Colours and wheels

![All colour and wheel combinations](docs/img/car-colors-wheels.webp)

*Screenshots from the emulator, cropped on the car.*

The 3D car on the home screen, in the *Vehicle* pages and in *Energy* matches your MG4: **8 body colours** (Dover White,
Pebble Black, Camden Grey, Medal Silver, XPOWER Hunter Green, Brighton Blue, Dynamic Red, Fizzy Orange) and **3 trim
levels** with their own 3D wheels (Luxury / Trophy 18", X-Power 18" with orange calipers, Luxury MY22 17"), plus the
black roof switch. Hunter Green comes only on the X-Power, and the X-Power always has a black roof, so the launcher does
not let you pick other combinations.

Two styles: **Enhanced** (72 views, the car turns smoothly) and **Classic** (8 views). Headlights, indicators, brake
lights and rear fog light come on in the drawing as they do on the car. Everything is chosen in *Settings › Car*. The
image package of the chosen combination (about 6 MB) is downloaded by the launcher from this repository
(`releases/auto/`); no token is needed.

### The number plate on the car

![Settings › Car › Number plate: choosing the country](docs/img/settings-plate.webp)

The drawn car can carry its own number plate: pick one of the **27 EU countries** and type the number, which stays in the
car only. The Italian plate has true-to-life characters; the emblems of the other countries are simplified. Without a
number the plate stays blank.

### Phone messages on the home screen

> 📷 **Photo coming soon:** WhatsApp, Telegram and SMS messages on the home screen.

The head unit cannot read the phone's messages by itself, so the launcher comes with a small companion app for the
phone, **Rivela Notifiche**. It sends the new WhatsApp, Telegram and SMS notifications to the car over Bluetooth, only
while the phone is connected to the car, and works together with Android Auto and MG4Link.

The app's source is in `sonda-notifiche/` and is built like the launcher (see [sonda-notifiche/LEGGIMI.md](sonda-notifiche/LEGGIMI.md)); a ready-made APK is here: [RivelaNotifiche.apk](https://github.com/andneg7/rivela-mg4-launcher/raw/main/releases/telefono/RivelaNotifiche.apk) (`releases/telefono/`). It is signed with the author's own key, so a self-built one cannot update over it.

- An icon for each app appears next to the clock when you have messages (white, coloured or in a circle).
- Tap an icon to read sender and text of the latest messages; swipe down from the top to see them all.
- Swipe a message sideways to dismiss it in the car and close its notification on the phone too.
- **WhatsApp voice notes** can be played from the message box (needs Rivela Notifiche 12 with permission to read files).
- On the instrument cluster the joystick pages show the three most recent messages; the centre key marks them as read.
- Senders and texts are kept only in memory: they are never written to disk or to the logs.

### YouTube

![YouTube with SmartTube](docs/img/youtube.webp)

YouTube opens from the *Apps* page through **SmartTube**, which the launcher installs from F-Droid (signature checked)
and plays with a native player that works on this head unit. The launcher adds a *Back* button on top of it and
**blocks every video app as soon as the car leaves P**.

---

## All pages

### Home

![Home](docs/img/home.webp)

The home screen is a grid of tiles that you can move and resize (long press, then *Move*): **Battery** (state of charge,
range, charging status with a ring that pulses while charging), **Weather**, **Music** (in several sizes, with source
switching), **Navigation** (turn-by-turn arrows, or the Android Auto map through MG4Link), the **Car** in 3D with doors,
tyres and temperatures (it remembers the view you chose at every start), and **Tyres** with the four pressures. When no route is active, the Navigation tile shows a **Home** line with the distance and the expected battery on arrival. The top bar shows the time, the climate airflow and
message icons (WhatsApp, Telegram, SMS through the companion phone app). The bottom bar holds seats, steering wheel,
fan, climate, music, 360° camera, phone and Android Auto; each button can be changed.

### Quick climate

![Quick climate panel](docs/img/climate-panel.webp)

Tap the temperature in the bar to open the **quick climate panel**: AUTO, A/C, recirculation, fan (swipe on the bar) and
airflow direction. The buttons light up blue when cooling and orange when heating. Long press the temperature to open
the full climate page.

### Volume from the steering wheel

![Volume pill at the top of the home screen](docs/img/volume-pill.webp)

When you change the music volume with the steering wheel joystick, only a **small pill at the top** appears, with level and
number, instead of the car's large bar, and it goes away by itself. With the volume knob, during a call or while the
navigation is speaking, the usual bar stays.

### Date and time

![Date and time](docs/img/clock.webp)

Tap the clock to open **Date and time**: automatic time, 24-hour format, time, date and time zone, as in the car's own
settings.

### Day theme

![Home with the day theme](docs/img/home-day.webp)

Automatic, day and night themes. In automatic mode the launcher follows the car's lights and the sunset time,
and the car's own UI follows the launcher's night background. The pictures use the **Glow** wallpaper, here in its day version; the default one is **Carbon** (day and night, with a diagonal weave); the settings explain how to use your own wallpapers.

### Wallpapers that change by themselves

![Settings › Display: wallpaper rotation](docs/img/wallpaper-rotation.webp)

The launcher can **change the wallpaper automatically**: at start-up, every hour, every 6 hours, every day or every week.
Tick the thumbnails to choose which wallpapers take part, your own included. The change happens only while the home screen
is in front, so it never interrupts what you are doing. It is off by default; turn it on with **Change** in
*Settings › Display*, under *Wallpaper*.

### Your MG4

![Your MG4](docs/img/my-mg4.webp)

Long press the car on the home screen to open **Your MG4** in full screen: drag the car to turn it, with technical data,
state of charge, range, tyre pressures and temperatures (summer/winter tyre sets), service reminder and the owner's manual (Italian PDF, `releases/manuale/`, downloaded by the launcher on first use).

### Vehicle

![Vehicle › Driving](docs/img/vehicle-drive.webp)

**Driving:** drive modes, energy recovery level, Custom mode, One pedal and Auto Hold, with the explanations from the
owner's manual. The steering wheel star buttons can be assigned to One pedal.

![Vehicle › Safety](docs/img/vehicle-safety.webp)

**Safety:** emergency braking and collision warning, lane keeping, blind spot detection and rear cross traffic alert,
drawn on a top view of the MG4.

![Vehicle › Comfort](docs/img/vehicle-comfort.webp)

**Comfort:** doors and mirrors, unlocking behaviour and the steering wheel star buttons.

![Vehicle › Lights](docs/img/vehicle-lights.webp)

**Lights:** automatic high beam, follow-me-home and welcome lights, and the "find my car" response.

![Service](docs/img/service.webp)

**Service:** service history, workshop and cost, and a reminder (a red key blinks at start-up when the service is overdue).

### Energy

![Energy › Charging](docs/img/energy-charging.webp)

**Charging:** cable status, range/percentage bar with the charge limit, scheduled charging, AC current, charge port unlock.
Optional: remote climate at the end of a home charge using wallbox power (off by default). The wallbox history can come from V2C or, as an **experimental** feature, from a Daze wallbox: it uses an unofficial login to the Daze cloud, updated to its new service but not yet tested with a real account, and it may stop working if Daze changes it.

![Energy › Consumption](docs/img/energy-consumption.webp)

**Consumption:** kWh/100 km chart that fills as you drive, with remote climate kept apart from driving consumption,
and a trip history.

![Charging history](docs/img/charge-history.webp)

**Charging history** per month: the amount **spent this month** stands out next to the kWh, followed by number of charges,
day, time, percentages, kWh and cost. Stored in `Documents/RivelaMG4`, so it survives an uninstall.

![Menu of a charge](docs/img/charge-menu.webp)

Tap a charge to correct it:

- **kWh delivered:** type the figure shown by the charger or wallbox, which includes the losses. It is used for the monthly
  totals and for the cost worked out from the price per kWh; leave it empty to go back to the measured value.
- **Total cost:** the amount you actually paid, instead of the calculated one.
- **Delete charge:** removes that single charge from the list and the totals, after a confirmation. It cannot be restored and
  does not come back from the wallbox.

![DC charging curve](docs/img/dc-curve.webp)

**DC curve:** power by battery percentage for each fast charge, with the peak power.

![Discharge (V2L)](docs/img/v2l.webp)

**Discharge (V2L):** vehicle-to-load (power from the car to external devices) with the charge port unlock.

![Energy › Battery](docs/img/energy-battery.webp)

**Battery:** cell data, temperatures and state of health read from a Bluetooth LE OBD dongle (read only). The dongle can be
connected to the car or to the phone, which passes it on through Rivela Notifiche. A **large button** turns **battery
heating** on and off, and is orange when it is on; the control is there even without a dongle.

During a charge, a pop-up on the instrument cluster shows battery, kW, kWh and time to the limit.

### Media

![Media › FM radio](docs/img/media-radio.webp)

FM and DAB+ radio with favourites and station logos, online radio (Wi-Fi only by default), Bluetooth, USB,
Spotify and Android Auto in a single player.

![Media › USB](docs/img/media-usb.webp)

**USB:** albums in a carousel and the current track. Videos from a USB stick play only when the car is parked.

### Phone

![Phone](docs/img/phone.webp)

Hands-free calls, contacts and recent calls over Bluetooth, with pairing inside the launcher. Works alongside
Android Auto (MG4Link) and CarPlay adapters. With MG4Link the car's own banner in Android Auto stays hidden.

### Apps and File manager

![Apps](docs/img/apps.webp)

**Apps:** every app on the head unit in one page, both stock and installed.

![File manager](docs/img/file-manager.webp)

**File manager:** the files of the car and of the USB drive: copy, move, rename, delete, eject and format. Photos, music
and videos open here (videos only with the car in P).

### Settings

![Settings › Car](docs/img/settings-car.webp)

**Car:** paint colour, black roof, trim level, Enhanced or Classic style, number plate and how the car is shown on the
home screen.

![Settings › Home and bar](docs/img/settings-home.webp)

**Home and bar:** saved layouts, units, top bar, bar buttons, messages and instrument cluster.

![Settings › Display](docs/img/settings-display.webp)

**Display:** automatic, day or night theme, wallpapers and their rotation; language (Italian or English, or the same as the car).

![Data usage](docs/img/data-usage.webp)

**Data usage:** data traffic per day and per app, the MG data plan, and an optional per-app 4G block.

![Settings › System › Voice](docs/img/settings-voice.webp)

**Voice:** the offline voice assistant (*"Ciao MG"*, based on Vosk), the steering wheel voice button,
voice commands and the ABRP live telemetry link.

![Settings › System](docs/img/settings-system.webp)

**System:** launcher updates (Wi-Fi only by default), silence during remote climate, video block while driving.

**System › Report a problem:** an anonymous report to the developer, with two switches, both off by default.

---

## Compatibility

| | |
|---|---|
| Car | MG4 Electric (tested on Luxury MY23) |
| Head unit | SAIC **SWI68**, software 1.0 or later |
| Android | 9 (API 28) |
| Screen | 1920 × 720, 160 dpi |
| Languages | Italian, English |

Other head units (for example SWI69) are not supported for now.

## Build

You need Linux (or WSL), JDK 17, Python 3, `curl` and `zip`.

```
bash tools/scarica-strumenti.sh     # android.jar, d8, apksig, aapt2 into tools/ (not in the repository)
bash tools/scarica-vosk.sh          # optional: voice assistant libraries
KEYSTORE=/path/platform.p12 KEY_PASS=... KEY_ALIAS=... ./build.sh
```

The APK is written to `build/`. Texts and translations are generated from `tools/i18n.py`
(`python3 tools/i18n.py`). Without tokens the APK sends no logs and checks for updates anonymously
on the GitHub releases of this repository.

**Anonymous diagnostic reports:** off by default; on first start the launcher asks whether to send them (change it in Settings › System › Diagnostics and logs). When on, they are sent at power-on and after an error (at most 6 a day) with a random installation code: launcher version, status and errors, without plate, VIN, location, names, phone numbers, Wi-Fi or Bluetooth networks, and without logcat.

## Signing and installation

Ready-made APK: [GitHub releases](https://github.com/andneg7/rivela-mg4-launcher/releases). Step by step: [INSTALL.md](INSTALL.md).

> [!WARNING]
> **To uninstall Rivela, you must use Settings › System › «Remove Rivela from the car».** Direct removal through Android or ADB may cause malfunctions. See the [mandatory uninstall procedure](INSTALL.md#7-uninstalling).

The launcher runs as a **system app**, so it must be signed with the head unit's platform key:
see [keys/LEGGIMI.md](keys/LEGGIMI.md). Installing an APK on the head unit requires access to the unit
(for example through its developer settings and adb); that procedure is not covered here.
After the first installation the launcher can update itself from its settings.

To try it without a car, install the APK on an Android 9 emulator with a 1920 × 720 screen at 160 dpi
(`adb shell wm density 160`): the launcher starts its demo mode automatically.

## Disclaimer

- Use **at your own risk**, with no warranty of any kind.
- Some features talk to the car's control units (climate, charging, drive settings) and may affect the car.
  Do not change settings while driving.
- Blocking video while driving is a launcher feature, not a guarantee of compliance with traffic laws.

## Freeware and donations

**Rivela MG4 Launcher is freeware**: free to download and use, with no ads, no paid features and no sign-up. The source code is published so you can read and build it, but all rights are reserved (see [LICENSE](LICENSE)).
If it is useful to you and you want to support the work, you can **buy me a coffee** on Ko-fi (or via PayPal): it is a free, optional donation. It entitles you to nothing extra: no extra features, no guaranteed support, no priority.

<p align="center"><a href="https://ko-fi.com/rivela360"><img alt="Buy me a coffee on Ko-fi" src="https://img.shields.io/badge/☕%20Buy%20me%20a%20coffee-Ko--fi-ff5e5b?logo=kofi&logoColor=white&style=for-the-badge"></a> <a href="https://www.paypal.me/anegri18"><img alt="Donate with PayPal" src="https://img.shields.io/badge/Donate-PayPal-0070ba?logo=paypal&logoColor=white&style=for-the-badge"></a></p>

## Licenses

- **Code:** all rights reserved, see [LICENSE](LICENSE).
- **Car images and 3D model:** CC BY-NC-SA 4.0, model by MattDoesBlender, see [LICENSE-ASSETS.md](LICENSE-ASSETS.md).
- **Third-party components:** see [THIRD-PARTY.md](THIRD-PARTY.md).

Unofficial project, not affiliated with, endorsed or supported by SAIC Motor or MG Motor.
MG, MG4 and the MG logo are trademarks of their respective owners, used only to describe compatibility.

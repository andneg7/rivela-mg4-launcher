# Installing Rivela MG4 Launcher

🇮🇹 [Italiano](INSTALL.it.md)

> ⚠️ **Unofficial project**, not affiliated with SAIC Motor or MG Motor. Use it **at your own risk**, without warranty.

## 1. Compatibility
| Head unit | Status |
|---|---|
| **SWI68** (SAIC, Android 9, 1920×720 screen) on **MG4 Luxury MY23** | tested every day |
| SWI68 on other MG4 trims (Standard, Comfort, XPOWER…) or model years | **not tested**: it should start, but some car functions may not respond |
| SWI69 or other head units | **not supported** by this APK |

To find your head unit: look at the software version in the car's system information (it starts with `SWI68`).

## 2. Before installing
- The launcher is a **system app**: the APK in the Releases is signed with the platform key used by the SWI68 units
  tested. If your unit uses a different key, it will install but many functions will not work.
- If the car already has an app with the package `com.mg4.launcher` (for example another version from elsewhere),
  **uninstall it first**: Android will not install over an app with a different signature or a higher version number.
- Download the APK **only from the Releases page of this repository**.

## 3. Installation
**With a USB stick** (if the car has a file manager):
1. Copy `RivelaMG4Launcher-<version>.apk` to a FAT32 USB stick and plug it into the car.
2. Open the file in the file manager and choose **Install**. If Android asks, allow installs from that app.

**With a computer** (if you already have an `adb` connection to the head unit):
```
adb install -r RivelaMG4Launcher-<version>.apk
```

## 4. First start
1. Press the **Home** button: if Android asks which home to use, choose **Rivela MG4 Launcher**, then **Always**.
2. The launcher turns on its own **accessibility service** (it reopens the launcher at power-on and handles the steering
   wheel keys). Check in Android Settings › Accessibility that «Rivela» is on; if it is not, turn it on by hand.
3. If Android asks for permissions (microphone, location, contacts, phone), **allow them**: the voice assistant,
   weather and phone need them.
4. On first start the launcher asks whether to send **anonymous diagnostic reports** (off by default, change it in
   Settings › System › Diagnostics and logs).

## 5. Updates
The launcher checks the Releases of this repository by itself (no account, no token) and shows a notice when a new
version is out. By default it checks only on **Wi-Fi**; the car's 4G data can be allowed in the settings. GitHub allows
about 60 checks per hour per IP address: if you see «refused», try again later.

## 6. Warnings
- Some functions talk to the car's control units (climate, charging, windows). **Do not use them while driving.**
- Blocking videos while driving is a launcher feature, not a guarantee of complying with traffic laws.
- Cameras, eCall and the car's safety warnings stay the stock ones.
- Consumption and charging data are kept in `Documents/RivelaMG4` and stay after uninstalling.

## 7. Uninstalling

> [!WARNING]
> **Uninstalling through Rivela is mandatory.** Do not uninstall the launcher directly through Android settings, ADB or other app managers: bypassing the built-in procedure may leave settings and services unrestored and cause problems with the infotainment system or the stock MG launcher.

- With the car parked, open **launcher Settings › System › «Remove Rivela from the car»**.
- The procedure restores the stock MG home, removes the accessibility service and uninstalls the launcher.
- If Rivela will not start and the built-in procedure is inaccessible, do not force an uninstall: seek support before using ADB.

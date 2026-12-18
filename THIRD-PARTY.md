# Third-party components / Componenti di terzi

| Component / Componente | Where / Dove | License / Licenza |
|---|---|---|
| 3D model «2025 MG MG4 (GLB)» by MattDoesBlender | `app/assets/car2d`, `car3d.bin` | CC BY-NC-SA 4.0, see [LICENSE-ASSETS.md](LICENSE-ASSETS.md) |
| [Vosk](https://alphacephei.com/vosk/) `vosk-android` 0.3.47 | downloaded by `tools/scarica-vosk.sh`, not in the repository / scaricato, non nel repository | Apache License 2.0 |
| Vosk model `vosk-model-small-it-0.22` | downloaded by the app on first use / scaricato dall'app al primo uso | Apache License 2.0 |
| [JNA](https://github.com/java-native-access/jna) 5.13.0 | downloaded by `tools/scarica-vosk.sh` / scaricato | Apache License 2.0 or LGPL 2.1 |
| Font Rajdhani (Indian Type Foundry) | `app/assets/fonts` | SIL Open Font License 1.1, see `app/assets/fonts/OFL-Rajdhani.txt` |
| Voice prompts / Risposte vocali | `app/assets/voce` | Generated with Chatterbox (Resemble AI, MIT) guided by the CC0 «paola» recordings (OHF-Voice/voice-datasets); see `tools/voce/genera-voce.py` |
| EGM96 geoid (Europe excerpt) | `app/res/raw/geoide_europa.bin` | Public domain (NGA/NASA) |
| Owner's manual MG4 Electric MY23 (Italian PDF) / Manuale di uso e manutenzione | `releases/manuale/` | © SAIC Motor / MG Motor. **Not covered by this project's licenses** / non coperto dalle licenze di questo progetto; kept only so that the launcher's manual page works, removed on request of the rights holder / presente solo perché funzioni la pagina del manuale, rimosso su richiesta del titolare |
| Sectigo / USERTrust root certificates | `app/res/raw/*.crt` | Public root CA certificates |
| Android build tools (aapt2, d8, apksig), `android-all` (Robolectric) | downloaded by `tools/scarica-strumenti.sh`, not in the repository | Apache License 2.0 |

## Online services used by the app / Servizi online usati dall'app
Open Charge Map (data CC BY-SA 4.0, needs your own API key / serve una chiave propria), radio-browser.info,
Open-Meteo, OpenStreetMap Nominatim (data © OpenStreetMap contributors, ODbL), ipapi.co, ipwho.is,
iTunes Search (cover art), A Better Routeplanner (Iternio), V2C cloud, GitHub API. Each service has its own terms.
Ogni servizio ha le sue condizioni d'uso.

## Trademarks / Marchi
MG, MG4, SAIC, Android, Android Auto, Apple CarPlay, YouTube and the other names are trademarks of their owners.
They are used only to describe compatibility. / Sono usati solo per indicare la compatibilità.

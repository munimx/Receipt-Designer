# Receipt Designer

An offline Android app for designing receipts in a spreadsheet-like grid and printing them on Bluetooth
thermal printers (ESC/POS, 58 mm and 80 mm). The preview is the exact picture that is sent to the printer.

- Android 8 or newer. No internet permission, accounts or analytics.
- Requirements and decisions: [docs/requirements.md](docs/requirements.md)
- Checks to do on a real phone and printer: [docs/phone-test.md](docs/phone-test.md)

## Build

Needs JDK 21 and the Android SDK (platform 37.2).

```bash
./gradlew assembleRelease testDebugUnitTest
```

The APK is written to `app/build/outputs/apk/release/app-release.apk`. After an intended change to the
rendering, `./gradlew testDebugUnitTest -PupdateGolden` rewrites the reference images; look at them before committing.

The bundled fonts are under the SIL Open Font License: Noto (`app/src/main/assets/fonts/OFL.txt`) and Inconsolata
(`OFL-Inconsolata.txt` beside it). The Inconsolata files are made from the variable font in google/fonts at width 63.15
and weights 600 and 900, without hinting.

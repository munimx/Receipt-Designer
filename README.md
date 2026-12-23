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

The bundled Noto fonts are under the SIL Open Font License (`app/src/main/assets/fonts/OFL.txt`).

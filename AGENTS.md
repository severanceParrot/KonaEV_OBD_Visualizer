# AGENTS.md: setting up Kona Trips for a new owner

You are an AI coding agent helping a Hyundai Kona Electric owner build and install this app. Follow these steps in order. Ask the owner only where a step says **Ask**. Explain each thing they must do by hand in plain words, because they may not be a developer.

The human-facing guide is [README.md](README.md). This file is the same process, written for agents.

## Ground rules
- **Never commit secrets.** `*.jks`, `keystore.properties` and `local.properties` are git-ignored. Keep it that way. Never print key passwords in chat or logs.
- **Don't change app behaviour** unless the owner asks. Don't bring back removed experiments (a live 3D engine crashed on phones; the car is pre-rendered frames in `assets/car`). Version, package name and capacity are the only expected edits.
- **Protect their data.** Before any uninstall, or a switch between the sideloaded and Play builds, have the owner use **Settings → Back up trips** in the app. Uninstalling deletes every trip.
- Builds need JDK 17+ and Android SDK platform 36. If Android Studio is installed, use its bundled JDK (`JAVA_HOME` = Android Studio's `jbr`) and its SDK (`ANDROID_HOME`, usually `~/Library/Android/sdk` on macOS, `%LOCALAPPDATA%\Android\Sdk` on Windows, `~/Android/Sdk` on Linux). The first build downloads Gradle 8.10.2 and dependencies, which takes a few minutes.

## Step 0: Learn about the owner's setup
**Ask:**
1. Which Kona? Model year, country, battery (39.2 kWh or 64 kWh).
2. Which OBD adapter? It must be **Bluetooth Classic** ELM327-type. BLE-only adapters (many "iOS compatible" ones) won't work. Recommend the **vLinker MC+**. The Vgate iCar Pro doesn't wake by itself on EVs, so trips won't start automatically.
3. Do they want **Android Auto**? If yes, they need a Google Play developer account (one-time US$25). See Step 4.
4. Their computer OS, and whether Android Studio is installed.

## Step 1: Adapt to their car (only if needed)
The app is set up for the **India 39.2 kWh** Kona Electric (90 cells, ₹, km, psi, °C).
- **64 kWh pack:** set `CAPACITY_KWH = 64.0` in `app/src/main/java/com/akki/konatrip/Trips.kt`. The 64 kWh pack has **98** cells: `CarData.cells` in `Obd.kt` holds 96, and the cell map in `Health.kt`/`Home.kt` assumes 90. Tell the owner the cell view may be incomplete until that is extended, using the 220105 reply for the last cells (check it against their debug data first).
- **Currency:** ₹ is hardcoded in `Charging.kt`, `TripDetail.kt` and `MainActivity.kt` (Setup), and `rupees()` uses Indian digit grouping. Change it only if they ask.
- OBD decoding is in `Obd.kt` (`Kona.apply`). The last four `Kona.SLOW` requests are undecoded probes, logged raw only; leave them unless the owner asks. The byte offsets are community guesses verified on one car. If a reading looks wrong, ask the owner for **Settings → Share debug data** and compare the raw bytes.

## Step 2: Build and install the phone app (sideload)
1. The phone needs Developer options and USB debugging on (tap Build number 7 times). Connect it and accept the debugging prompt. Check with `adb devices`.
2. Build and install:
   ```bash
   ./gradlew installSideDebug
   ```
   (`gradlew.bat` on Windows.) The package is `com.akki.konatrip`.
3. Optional check: `./gradlew testSideDebugUnitTest --tests '*ParseTest*' --tests '*ChargeTest*' --tests '*ScoreTest*' --tests '*TrimTest*'`. Skip the Robolectric screenshot tests (`ScreensTest`). It is slow and can hang.

## Step 3: First run (the owner does this on the phone)
Walk them through it:
1. Pair the OBD adapter in Android **Bluetooth settings** (PIN `1234` or `0000`), with the car in READY.
2. **Settings → OBD adapter →** allow Bluetooth and pick the adapter (**Show all paired devices** if it isn't listed).
3. **Settings → Electricity price**: their home rate per kWh. The default 8 is a placeholder.
4. **Live tab →** tap the plug button at the top right, and allow location and notifications. If they denied location before, they must allow it in Android **Settings → Apps → Kona Trips → Permissions**, because the app won't ask again.
5. Optional: **Settings → Start automatically → Choose your car** (the car's own Bluetooth), then set location to **Allow all the time**.

## Step 4: Android Auto (needs Google Play)
Android Auto hides sideloaded apps of this kind, even with its "Unknown sources" developer setting. The app must come from Google Play. Use a private **internal testing** release in the owner's own Play Console account. It needs no review and only invited testers see it.

1. **Ask** for a package name they own, for example `com.theirname.konatrips`. It must be unique on Play and can't change later.
2. Create an upload key **on their machine**, and let them type the passwords:
   ```bash
   keytool -genkeypair -v -keystore upload-key.jks -alias upload -keyalg RSA -keysize 2048 -validity 10000
   ```
   Write `keystore.properties` in the repo root (git-ignored):
   ```properties
   storeFile=upload-key.jks
   storePassword=...
   keyAlias=upload
   keyPassword=...
   ```
   Tell them to back up `upload-key.jks` and the passwords somewhere safe. Losing them means asking Google for an upload key reset.
3. Set `playAppId=<their package>` in `gradle.properties` (or pass `-PplayAppId=...`), then build:
   ```bash
   ./gradlew bundlePlayRelease
   ```
   Output: `app/build/outputs/bundle/playRelease/app-play-release.aab`. Check that it is signed with their key: `keytool -printcert -jarfile app/build/outputs/bundle/playRelease/app-play-release.aab`.
4. The owner does this in [Play Console](https://play.google.com/console). You can't upload for them:
   - **Create app** (app, free, accept the declarations).
   - **Test and release → Testing → Internal testing → Testers**: create an email list with the Google account on their phone and save it.
   - **Create new release**: accept Play App Signing, upload the `.aab`, name it (e.g. "Kona Trips 0.26"), then **Next → Save and publish**.
   - Play may ask for App content first (privacy policy URL, data safety, ads, target audience). Honest short answers: no ads, adults, location collected and kept on the device only, nothing shared.
   - If asked, add the **Android Auto** form factor (Advanced settings → Form factors).
   - Open the tester **opt-in link** on the phone, accept, and install from the Play Store. The first time can take up to an hour.
5. If the sideloaded build is installed, move the data: **Back up trips** in the old app, install the Play app, **Restore** in the new one, then uninstall the old one.
6. In the car, open **Kona Trips** from the Android Auto launcher (needs car app API 6 or later, which current Android Auto has).

**Cars:** `Cars.kt` has the list (`CarModel`), each one's OBD decoder and per-car folders and prefs: use `Cars.dir` and `Cars.prefs`, never `filesDir` directly. Phone pictures are in `assets/stage*`, the drawn car screen's in `src/internal/assets/<art>`; both come from `tools/kona-render` (car screen: render.py, scene.py; phone: `stage/`; `tiago.py` turns the petrol model into the EV).

**Car screens:** `play` = tiles, for any track. `internal` (`./gradlew bundleInternalRelease`) = the drawn, moving screen in `app/src/internal`, for Play's internal testing track only; never upload or promote it to closed, open or production.

**Updating later:** raise `versionCode` and `versionName` in `app/build.gradle.kts`, run `./gradlew bundlePlayRelease`, and the owner uploads a new internal testing release.

## Troubleshooting
| Symptom | Likely cause |
|---|---|
| "Can't reach the dongle" | Adapter not paired, car not in READY, adapter asleep (unplug and replug a Vgate), or another app holds the Bluetooth link. |
| Trips never start by themselves | Auto start not set, or the adapter sleeps (Vgate on EVs). |
| No route on the map | Location not allowed, or "Allow all the time" is missing for auto-started trips. |
| App missing in Android Auto | Installed by sideload rather than from Play, or the tester opt-in wasn't accepted. |
| `SDK location not found` | Create `local.properties` with `sdk.dir=/path/to/Android/sdk`, or set `ANDROID_HOME`. |
| Play rejects the upload | `versionCode` not raised, wrong signing key, or `targetSdk` below what Play now requires. |

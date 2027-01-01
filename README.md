# Voltbook: an OBD trip and battery dashboard for the Hyundai Kona Electric

An Android app that reads the Kona Electric over a Bluetooth OBD adapter. It logs every trip (GPS route, energy, driving style), every charge (with charge curves and an optional cost log), and battery and car health. On the car's Android Auto screen it shows four tabs of readings: the car, the current trip, range since the last full charge, and tyres and temperatures. A charging list replaces them while the car charges.

The phone app has four tabs, light or dark with the phone: **Home** (how many days the battery lasts at your usual pace, what you can reach, the last drive and the readings you pin; it turns into a power dial while you drive), **Trips** (this week against the last, what changes your range, every drive; each has a slider along it, comparisons with your usual, graphs and every reading, measured ones only), **Charging** (when it will be ready, what it costs, every charge with its curve) and **Health** (known problems of your car model checked against its own readings, then battery, cells, tyres and 12 V, with a report to share). **Upkeep** (jobs ahead, costs and the logbook) opens from Health or from Settings, the icon at the top right; a low tyre or a job coming due also shows on Home. The readings pinned on Home are a dashboard you edit in place under **Settings → Dashboard**: tap a widget to resize or remove it, hold and drag to move it. Each car has its own, and only the readings that car sends are offered. Units (km or miles, °C or °F, psi, bar or kPa, and six efficiency units) are set in **Settings → Units**. Trips can be exported as JSON for your own analysis.

All data stays on the phone. There is no account, server or analytics.

> **Using an AI coding agent?** Point it at [`AGENTS.md`](AGENTS.md). It holds step-by-step setup instructions written for agents (Claude Code, Codex, Cursor and others). For example: *"Read AGENTS.md and set this app up for my car."*

**Two cars.** The Hyundai Kona Electric (39.2 kWh) and the Tata Tiago EV (24 or 19.2 kWh). Pick yours on first start, or tap the car's name on Home. Each car keeps its own trips, charges and adapter. The Tiago's readings are taken from what owners of other Tata EVs found and are not yet checked on a Tiago; it sends no tyre pressures, cabin temperature or single cells.

**Where to?** Enter a destination on Trips and the app says what will be left in the battery when you get there, after a thirsty drive, and after driving back. The road comes from OpenStreetMap's route service and its hills from Open-Meteo, neither of which needs an account; the battery sum is the app's own, from how your car has driven (`Arrival.kt`). It follows along as you drive, on the car screen too, and looks for a new road when you leave this one. It knows no traffic. Suggestions while you type come from Photon's free server (photon.komoot.io), which is meant for occasional searches: before a public release run our own or pay for a service. Also check FOSSGIS's terms for apps and Play's data safety form (the position goes to both services).

**Doors, regen level, your colour.** An open door, bonnet or boot shows on the car seen from above (`Doors.kt`). The regen level stands under the power on cars that send it (the Tiago). Both are read as owners of sister cars found them, and a reading that can't be right is left out. Tap the car's name on Home to paint the car any colour: each picture has a mask of its painted parts, made by `tools/kona-render/mask.py` and `stage/mask.js` (`Coat.kt`).

**Two car screens.** The `play` build uses the tiles above and is the one for open testing and production. The `internal` build has a drawn, moving screen instead: flat and matte like a Tesla's dash, with a rendered Kona, light by day and dark by night, laid out for the Kona's wide display and adapting to square and split ones. It shows what the car's own dash doesn't. The first page, Drive, is one living scene: the Kona fades in and its lights come on when the car starts, the camera swings behind it, and the road runs at your real speed under a sky that follows the sun, with light stretching ahead for power used and streaming back for power regained. Tap it for an X-ray (energy moving between battery and motor, the battery coloured by its temperature), a range map (how far you can go and still get home with 10 %, over roads you have driven; road distance is taken as 1.4 times the straight line) and the drive's route coloured by consumption, which also draws itself when a drive ends. The other pages are Power and speed (speed, power and battery, moving with every reading, in twelve themes: Standard, the default, one dial with the car on its road inside, Cockpit, Classic, Arcade, Lounge, Core, Track, Chrono, Roadster (three dials in bright rings), Five dials (overlapping, white by day), Hexagon and Twin arcs; choose one in the phone's Settings or tap the page in the car; each is light by day and dark at night, and its background runs on behind Android Auto's floating bar), This trip, Since last charge (of any size), Battery health, Tyres, and, while plugged in, Charging: the whole screen fills with light to the battery's level, faster on a fast charger. **Settings → Car screens** on the phone chooses which pages show and in what order, including the earlier Drive page (Drive, classic), and whether charging is the full-screen light or the earlier, plainer page. A tyre that hasn't reported yet shows as waiting, and nothing is worked out from the four until it has. Changing page flies the camera around the car. Google [doesn't review Android Auto on the internal testing track](https://developer.android.com/training/cars/distribute), but blocks drawn screens on open testing and production, so upload `internal` to **internal testing only** and never promote it. Its code and pictures live in `app/src/internal`, so the other builds can't contain them. Pages you made in the designer show on the `play` car screen only.

**Get the app:** [Voltbook (earlier Kona Trips) on Google Play](https://play.google.com/store/apps/details?id=dev.akki.konacluster) (India). Google rejected 0.33 (version code 56) for its drawn, animated Android Auto screen. 0.36 (version code 59) moves Android Auto to plain text tabs to pass that review, and 0.38 (code 61) turns them into icon tiles that say what the readings mean, with a tap for detail; 0.34 hid phantom charges logged before 0.33. Until a version is approved the link may show "not found". You can also build it yourself with the steps below.

## Screenshots

| Car | Trips | Trip detail | Health |
|---|---|---|---|
| <img src="docs/screenshots/car.png" width="200" alt="Car tab"> | <img src="docs/screenshots/trips.png" width="200" alt="Trips tab"> | <img src="docs/screenshots/trip-detail.png" width="200" alt="Trip detail"> | <img src="docs/screenshots/health.png" width="200" alt="Health tab"> |

| Charging | Upkeep: battery | Upkeep: car logs | Trip temperatures |
|---|---|---|---|
| <img src="docs/screenshots/charging.png" width="200" alt="Charging tab"> | <img src="docs/screenshots/upkeep-battery.png" width="200" alt="Upkeep battery trends"> | <img src="docs/screenshots/upkeep-car-logs.png" width="200" alt="Upkeep car logs"> | <img src="docs/screenshots/trip-temperatures.png" width="200" alt="Outside, cabin and battery temperature over a trip"> |

**Your own dashboards**

| Custom Car tab | Designer: phone | Designer: car screen | Units |
|---|---|---|---|
| <img src="docs/screenshots/dashboard.png" width="200" alt="A custom Car tab dashboard"> | <img src="docs/screenshots/designer-phone.png" width="200" alt="Dashboard designer with live phone preview"> | <img src="docs/screenshots/designer-car.png" width="200" alt="Dashboard designer for the car screen"> | <img src="docs/screenshots/units.png" width="200" alt="Setup with units"> |

**Android Auto**

The car screen uses Android Auto's own tab and grid templates: each tab is up to six tiles, each a white line icon that shows the state (the battery fills to your %, a tyre tile lights its wheel and shows it hollow when low), one value and a short label. Tapping a tile opens a still detail screen with up to four rows saying what the values mean; Back returns. Google Play only lets turn-by-turn navigation apps draw their own car screen, and allows no animation on it, so 0.35 replaced the drawn car pages (which Play rejected in 0.33). Icons change only when a value does. Needs Android Auto with car app API 6 or later.

- **Car:** battery %, range, km before 20 %, the extra range at a steady 80 vs 100 km/h, outside and cabin temperature. Detail adds what climate and electronics cost per hour standing.
- **Trip:** this (or the last) trip's distance and time, how it compares with your usual and the likeliest reason (speed, hard driving, climbing, slow traffic), efficiency, regen as km, and the battery % you'd be back with on the same drive home.
- **Since charge:** km and % used since the last full charge, average, when you'll next need to charge at your pace, cost, time since.
- **Tyres:** one tile per tyre, battery temperature, cell balance. For the first 2 minutes after the car starts it shows "Settling", because the sensors read oddly until then.
- **Charge** (the first tab while plugged in): power, %, time to 80 % (DC) or full (AC), range added, cost so far, kWh added.

Before the car has been read once, the car screen shows a short setup message instead. Tabs use short names in the car (Car, Trip, Since charge, Tyres). Your own pages show their readings as tiles too. Before the car has been read once, it shows a short setup message instead. Needs Android Auto with car app API 6 or later.

---

## What you need

| | |
|---|---|
| **Car** | Hyundai Kona Electric 2019–2023 (first generation, "OS"). Written and tested on the **India 39.2 kWh** version. See [Other Kona versions](#other-kona-versions). |
| **OBD adapter** | A Bluetooth **Classic** ELM327-type adapter (shows up as a normal paired Bluetooth device). Tested with the Vgate iCar Pro BT 3.0. **Recommended: vLinker MC+**, because the Vgate doesn't wake up by itself on electric cars and stops trips from starting automatically. Bluetooth LE-only adapters won't work. |
| **Phone** | Android 12 or newer, 64-bit (arm64). |
| **Computer** | Windows, macOS or Linux with [Android Studio](https://developer.android.com/studio) (it installs the JDK and Android SDK for you). |
| **For Android Auto** | A [Google Play developer account](https://play.google.com/console/signup) (one-time US$25). See [Why Android Auto needs Google Play](#why-android-auto-needs-google-play). |

---

## 1. Build and install on your phone (no Android Auto)

This gets the phone app running. Do this first even if you want Android Auto.

1. Install Android Studio and open this folder (**File → Open**). Let it finish syncing. It downloads Gradle and the Android SDK, including platform 36.
2. On the phone: **Settings → About phone →** tap **Build number** 7 times, then turn on **Developer options → USB debugging**. Connect it by USB and accept the prompt.
3. In Android Studio, open **Build Variants** (left edge) and pick **`sideDebug`**. Press **Run ▶**.

   Or from a terminal:
   ```bash
   ./gradlew installSideDebug          # macOS / Linux
   gradlew.bat installSideDebug        # Windows
   ```
4. The app is called **Voltbook** (package `com.akki.konatrip`).

## 2. First-time setup in the app

1. Pair the OBD adapter in the phone's **Bluetooth settings** first (PIN is usually `1234` or `0000`). The car must be on (READY) or the adapter powered.
2. Open **Voltbook → Settings → OBD adapter**, allow Bluetooth, and pick your adapter. If it's not listed, tap **Show all paired devices**.
3. **Settings → Electricity price**: enter what you pay per kWh at home. The default (₹8) is only a placeholder.
4. Go to the **Car** tab and tap the Bluetooth chip at the top right. Allow **location** (for the route map) and **notifications** (the recording notice).
5. Optional: **Settings → Start automatically → Choose your car** and pick the car's own Bluetooth (the one used for calls). Recording then starts when the phone connects to the car. For the route map on these trips, set the app's location permission to **Allow all the time**.

Trips appear on the **Trips** tab after you drive at least 300 m. Charges are logged on the **Charging** tab.

**Before you reinstall or uninstall:** use **Settings → Back up trips → Save backup**. Uninstalling deletes all trips. Note that the backup file in Downloads holds your full GPS history.

---

## 3. Android Auto

### Why Android Auto needs Google Play
Android Auto only shows apps that were installed from Google Play. A sideloaded build is hidden even with Android Auto's "Unknown sources" developer option turned on (Android Auto 17.7 and later). The free and private way through is **your own Play Console app on the internal testing track**. It needs no Google review, only you (and up to 100 testers you invite) can see it, and it installs from the Play Store like a normal app.

### Steps
1. **Pick your own package name**, for example `com.yourname.konatrips`. It must be unique on Google Play, and it can never change for that Play app.
2. **Make a signing key** (once). Keep it safe and never commit it.
   ```bash
   keytool -genkeypair -v -keystore upload-key.jks -alias upload -keyalg RSA -keysize 2048 -validity 10000
   ```
   Then create `keystore.properties` next to this README (it is git-ignored):
   ```properties
   storeFile=upload-key.jks
   storePassword=YOUR_STORE_PASSWORD
   keyAlias=upload
   keyPassword=YOUR_KEY_PASSWORD
   ```
3. **Build the Play bundle** with your package name:
   ```bash
   ./gradlew bundlePlayRelease -PplayAppId=com.yourname.konatrips
   ```
   The file is `app/build/outputs/bundle/playRelease/app-play-release.aab`. To skip the `-P` each time, add `playAppId=com.yourname.konatrips` to `gradle.properties`.
4. In [Play Console](https://play.google.com/console): **Create app** (app, free). Then under **Test and release → Testing → Internal testing**:
   - **Testers** tab: create an email list with your own Google account (the one on your phone) and save.
   - **Create new release**: accept **Play App Signing** (Google keeps the final signing key, and your key becomes the "upload key"), upload the `.aab`, give it a name, then **Save and publish**.
   - Under **Advanced settings → Form factors**, add **Android Auto** if Play asks for it.
   - Play may ask you to fill in a few App content items first (privacy policy, data safety, target audience). For internal testing, short honest answers are enough: the app collects location and stores it only on the device.
5. Open the **opt-in link** from the Testers tab on the phone, accept, and install from the Play Store. It can take up to an hour to appear the first time.
6. Connect the phone to the car. In Android Auto's launcher, open **Voltbook**. Tap the tabs at the top to change pages.

**Updates:** raise `versionCode` (and `versionName`) in `app/build.gradle.kts`, build again (step 3), and upload a new internal testing release.

**Moving from the sideloaded app to the Play app:** they are different packages, so they don't share data. Save a backup in the old app (Settings → Back up trips), install the Play app, then restore it there (Settings → Restore).

---

## Range calculation

None of the range figures are read from the car. The Kona's own range estimate isn't readable over OBD, so the app works range out from the battery and your logged trips. Every range the app shows (home screen, Android Auto) uses the same sum. If this logic changes, update this section. The code is `kwhLeft` and `recentPer100` in `Trips.kt`.

**1. Energy left in the battery**

`energy left = displayed battery % × 39.2 kWh × battery health %`

- **Displayed battery %** is the same % the car's cluster shows (OBD 220105). The BMS's own % (220101) is only used until the displayed one arrives. It reads a few points higher, because it includes the hidden buffers at the top and bottom of the pack (for example BMS 29% while the cluster showed 25%).
- **39.2 kWh** is the usable capacity Hyundai quotes for this pack, so the hidden buffers are already left out. Set `CAPACITY_KWH` for a 64 kWh car.
- **Battery health** (SOH, 220105) is the share of the original capacity the pack still holds. An older pack holds less, so the same % means fewer kWh.
- Driving below 0% is possible on the bottom buffer, but the app doesn't count on it.

**2. Your consumption**

`your kWh/100 km` = the average over your last 500 km of logged trips, newest first, with the newest 100 km counted twice.

- Trip energy is the battery's own volts × amps added up over the trip. This is energy out of the battery, without charging losses, and it matched the car's own kWh/100.
- Counting the newest 100 km twice makes the figure follow how you drive now, without jumping on one odd trip. Car makers' range estimates work the same way.
- Trips under 1 km are skipped. Until 5 km are logged, the app assumes 14 kWh/100 km.
- During a drive, the trip in progress counts as the newest trip.

**3. Range**

`range = energy left ÷ your kWh/100 km × 100`

Example: 88% × 39.2 kWh × 96% health = 33.1 kWh, at 12.8 kWh/100 km = 259 km.

**4. Range at steady speed (Android Auto car tab)**

`kWh/100 km at speed v = 6.5 + 0.000972 × v² + (climate and electronics kW × 100 ÷ v)`

- **6.5 kWh/100 km** is tyres and drivetrain at a steady speed. It's a guess (`Insights.ROLL` in `CarApp.kt`) to be fitted against real highway logs.
- **0.000972 × v²** is air drag: ½ × 1.2 kg/m³ air × 0.68 m² drag area, at 90% drivetrain efficiency.
- **Climate and electronics kW** is what the car drew while standing still on your trips since the last charge. Until it's measured, the app uses 0.67 kW.

**5. Where the trip's energy went (trip detail)**

The head unit shows a Driving / Climate / Electronics / Battery care split, but the car doesn't share it over OBD. The trip page estimates two parts instead. **Climate + electronics** = the power the car drew while stopped on that trip, multiplied by the whole trip time. **Driving** is the rest. It appears once a trip has at least a minute of standing still.

**Not modelled yet:** cold weather. A cold battery delivers less energy, and heating it costs energy. This rarely matters in India's climate, so it's left out for now.

## Other Kona versions
Things are set up for the **India 39.2 kWh, 90-cell** Kona Electric:
- Battery capacity is `CAPACITY_KWH = 39.2` in `app/src/main/java/com/akki/konatrip/Trips.kt`. The 64 kWh pack also has 98 cells, but the app reads 96 cell slots and the cell map shows 90.
- Money is shown in ₹. Units are chosen in **Settings → Units** (km or miles, °C or °F, psi/bar/kPa, and kWh/100 km, km/kWh, Wh/km, kWh/100 mi, mi/kWh or Wh/mi). Data is always stored metric. Service intervals stay in km.
- The OBD byte offsets come from community tables (evDash, JejuSoul) and were checked on one car. If a value looks wrong, use **Settings → Share debug data** (the latest raw replies from the car) to compare against `Obd.kt`.
- Four requests at the end of `Kona.SLOW` (climate 7B3 220101/220102, motor 7E2 2101/2102) are probes: they are read and saved in the debug data but not decoded yet. They are there to find the climate and electronics power the head unit shows.

---

## Project layout
| File | What it does |
|---|---|
| `Obd.kt` | Bluetooth ELM327 link, the Kona PIDs and how each byte is decoded |
| `TripService.kt` | Foreground service: polls the car, records trips, detects charging |
| `Trips.kt` | Trip samples, summaries, driving score, storage, settings (`Prefs`) |
| `Charging.kt` | Charge log, charge curves and cost |
| `CarApp.kt` | Android Auto: an IOT category car app showing your car pages as tabs of text rows (templates only) |
| `Pics.kt`, `Facts.kt` | The graphs, gauges and page frame every phone page is made of; what they say, worked out from recorded drives |
| `Home.kt`, `TripsUi.kt`, `Analysis.kt`, `TripDetail.kt`, `Health.kt`, `MainActivity.kt` | Phone screens (Jetpack Compose); Setup is in `MainActivity.kt` |
| `Charts.kt`, `Ui.kt` | Trip charts (`TripChart`, `EnergyBars`) and shared UI pieces |
| `Dash.kt`, `Designer.kt` | Customisable dashboards: the reading catalogue (`Widgets`), saved layouts (`Dash`), and the designer with its live preview |
| `Units.kt` | Display units (distance, temperature, pressure, efficiency) |
| `TripExport.kt` | Export for analysis: one trip as JSON, or every trip as a zip with a README describing each column |
| `AutoStart.kt` | Starts recording when the phone connects to the car's Bluetooth |
| `TripBackup.kt` | Backup and restore to a zip in Downloads |
| `app/src/test/` | Unit tests and Robolectric screenshot tests (`./gradlew testSideDebugUnitTest`) |

Data on the phone (app-private storage): `files/trips/<id>.csv` (one row per ~second: GPS, speed, power, outside/cabin/battery temperatures, tyre pressures and temperatures, and more) and `.sum` summaries, `files/charges.csv`, `files/charge-readings/`, and `files/raw_latest.txt` (debug).

## Privacy
Everything is stored only on the phone. The app makes two kinds of network request: map tiles from OpenStreetMap, and place names for trip start and end points from Android's geocoder (Google). Backups and shared debug files leave the phone only when you choose to share them.

## Credits
The car renders are made from ["2019 Hyundai Kona EV"](https://sketchfab.com/3d-models/2019-hyundai-kona-ev-9d48397817094507a4e77f526b0cdb9e) by tonielpro520 on Sketchfab, licensed CC BY 4.0. The internal build's pictures (`app/src/internal/assets/kona`) are rendered in Blender from the same model (`tools/kona-render`), and its lettering is [Inter](https://github.com/rsms/inter) and, for the themes, Encode Sans Expanded, DM Serif Text, Oswald, Michroma, Jost, Oxanium, Saira SemiCondensed, Chakra Petch, Titillium Web, Barlow Condensed and Libre Bodoni (all SIL Open Font License). Maps © OpenStreetMap contributors. PID tables thanks to the evDash and JejuSoul projects.

The Tiago renders are made from ["Tata Tiago"](https://sketchfab.com/3d-models/tata-tiago-7ae10b287a184453b19a83ed5b37c007) by BHP3D (model and textures: RAY GAMER X) on Sketchfab, licensed [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/), repainted and changed to look like the EV. The model page says it comes from a GTA mod, so check its origin before using these pictures in a public release.

## Licence
The code is MIT licensed (see `LICENSE`). The car renders in `app/src/main/assets/car`, `app/src/main/assets/aa` and `app/src/internal/assets/kona` keep the 3D model's CC BY 4.0 licence and its credit above. Hyundai and Kona are trademarks of Hyundai Motor Company. This project is not affiliated with Hyundai.

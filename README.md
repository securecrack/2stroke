# 2Stroke 3.0 — Ride Tracker & Automatic Speed Test

Car and bike ride tracker with route history, analytics, and hands-free acceleration timing.
Installs directly over RX100 / 2Stroke V2.2 using the same signing key (`com.rx100.speed`),
so your existing rides and run history are preserved.

> **Install over your old app. Do not uninstall first**, or your saved ride history is deleted.

## Download the APK
Open **Releases** and install `2Stroke-3.0.9-release.apk` (or take the APK artifact from the
**Actions** tab). Allow installing from this source when Android asks.

## Automatic speed test (no manual start/stop of timing)
The SPEED TEST and RIDE tabs feature a **Yamaha RX100-style analog speedometer** (0�120 km/h scale, chrome bezel, black
dial, cream numerals at 20 km/h steps, `YAMAHA` / `km/h` dial text, red sweep needle and target marker). Use the **ANALOG / DIGITAL** button
in the top bar to switch to the clean **digital meter** (large digits, KM/H and a target progress
bar). Your choice is remembered.

1. The app opens on the **SPEED TEST** tab; choose **BIKE** or **CAR**, and pick one of the **SPEED TESTS** at the
   top of the screen:
   - BIKE: `0–40`, `0–50`, `0–60`, `0–100` km/h
   - CAR: `0–60`, `0–100`, `0–120`, `0–160` km/h
   - **CUSTOM**: any target from `10` to `300` km/h
2. Press **START SPEED TEST**. **This does not start the clock** — it only arms the bike's
   movement detection. The timer stays at `0.00 s` until you actually move.
3. Sit still or roll off normally. The app watches GPS speed (and the phone's motion sensor)
   and starts counting **only at the moment the vehicle actually begins to move**.
   If you are already rolling when you press START, timing starts from your press, never before.
4. The moment you reach the target, a **result popup shows exactly how many seconds it took**
   (for example `4.85 s` for `0–40 km/h`), plus max speed and peak acceleration. The result is
   **saved automatically** and can be reviewed anytime in **RUN HISTORY** (best time per target
   and the last 40 runs). If the app is in the background, a heads-up notification shows the
   same time. Come to a stop, launch again, and the next run is timed automatically — no extra
   button presses.
5. The test keeps running with the screen locked or while you use other tabs. Press
   **STOP SPEED TEST** (or the Stop action in the notification) to finish.

### Second START: long ride / how many km you rode
The SPEED TEST tab has a second big button, **START LONG RIDE · KM COUNTER**, right below the speed
test button. It records the distance you cover, updates **KM COVERED** live and saves the ride to
your history and the MAP tab when you press **STOP LONG RIDE · KM COUNTER**. It works
independently of the speed test, so you can use either or both.

Poor GPS accuracy, walking, slow creep, braking, and signal loss never produce a false result.

## Ride tracking
- Choose **BIKE** or **CAR** in the top bar, on the RIDE tab, or on the SPEED TEST tab.
- Press **START RIDE** and **STOP RIDE** when you finish. Only saved rides count in totals.
- Auto-pause after 5 minutes stationary; resumes automatically when you move again.
- Manual PAUSE requires a manual RESUME.
- Works with the screen locked (foreground service + wake lock).

## Where you have ridden
- **MAP** tab shows all your routes, colour-coded by vehicle (orange BIKE, blue CAR), with
  filters for **THIS / LAST RIDE**, **TODAY**, **EVERYWHERE** and vehicle.
- Built-in OpenStreetMap map needs internet for map tiles only; your routes stay on the phone.
- **GOOGLE MAPS** opens your route in the Google Maps app (or browser), and **EXPORT GPX**
  shares a GPX/KML file you can import into Google Maps / My Maps, Drive or another mapping app.
- Tap any ride in DAILY, STATS or the ride list to see its speed chart, route, GPS accuracy
  and delete option.

## How numbers are calculated
- Daily km: all saved rides that **started** on that date.
- Average speed: distance / moving time.
- GPS fixes worse than 25 m and impossible jumps are ignored; drift while parked is not counted.
- Top speed needs two agreeing GPS speed readings.

## First ride checklist
1. Allow **precise** location and notifications.
2. **RIDE** tab > **BACKGROUND TRACKING HELP** > set battery use to *Unrestricted*.
3. Go outdoors for a clear GPS fix before testing.

GPS timing is an estimate. Use only on a closed course or private road, mount your phone
securely, and never look at the screen while riding.

## Building from source
The Gradle project lives in the repository root; `rx100.keystore` signs the release build.
Run `./gradlew testDebugUnitTest assembleRelease` with JDK 17 and Android SDK 35 installed.
The GitHub Actions workflow runs the tests, builds both APKs, and publishes a Release on push.









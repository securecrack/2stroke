# 2Stroke 3.1 - Ride Tracker & Automatic Speed Test

Car and bike ride tracker with route history, analytics, and hands-free acceleration timing.
Installs directly over RX100 / 2Stroke V2.2 or 3.0.x using the same signing key (`com.rx100.speed`),
so your existing rides and run history are preserved.

> **Install over your old app. Do not uninstall first**, or your saved ride history is deleted.

## Download the APK
Open **Releases** and install `2Stroke-3.1.0-release.apk` (or take the APK artifact from the
**Actions** tab). Allow installing from this source when Android asks.

## What's new in 3.1.0: accuracy upgrade
- **GPS warm-up gate.** The speed test no longer arms on the first rough fix. It waits for a stable
  burst of accurate, high-rate GNSS fixes (plus at least 4 satellites when GNSS status is available)
  before the clock can start. On a cold start the panel shows `WARMING UP` with a progress bar and
  then `LOCKED`.
- **Stricter fix filtering.** Horizontal accuracy must be within +/-12 m (was 15 m) and reported
  speed accuracy within 1.0 m/s (was 2.0 m/s). NaN, zero and infinite readings are rejected. Weak
  fixes that arrive mid-run are skipped and counted instead of bending the speed trace.
- **GNSS signal panel** on the SPEED TEST tab: satellites used/visible, fix accuracy, GPS rate (Hz),
  speed accuracy, fix state and warm-up progress - live even before a test starts.
- **Interpolated split times.** Every run records `0-10`, `0-20`, `0-30` ... km/h splits,
  interpolated between the two valid fixes that bracket each crossing (never from the smoothed
  display speed), and lists them in the result popup.
- **GPS quality score per run.** Each saved run is rated `VALID`, `CAUTION` or `LOW CONFIDENCE`
  from average/worst fix accuracy, speed accuracy, sample rate, sample count and skipped weak
  points. Quality and splits are saved in RUN HISTORY; `LOW CONFIDENCE` runs are excluded from
  `BEST` times.

## Automatic speed test (no manual start/stop of timing)
The SPEED TEST and RIDE tabs feature a **Yamaha RX100-style analog speedometer** (0-120 km/h scale, chrome bezel, black
dial, cream numerals at 20 km/h steps, `YAMAHA` / `km/h` dial text, red sweep needle and target marker). Use the **ANALOG / DIGITAL** button
in the top bar to switch to the clean **digital meter** (large digits, KM/H and a target progress
bar). Your choice is remembered.

1. The app opens on the **SPEED TEST** tab; choose **BIKE** or **CAR**, and pick one of the **SPEED TESTS** at the
   top of the screen:
   - BIKE: `0-40`, `0-50`, `0-60`, `0-100` km/h
   - CAR: `0-60`, `0-100`, `0-120`, `0-160` km/h
   - **CUSTOM**: any target from `10` to `300` km/h
2. Press **START SPEED TEST**. **This does not start the clock** - it only arms the bike's
   movement detection. While the GNSS panel shows `WARMING UP`, hold still for a few seconds until
   it shows `LOCKED` (the gate arms itself automatically). The timer stays at `0.00 s` until you
   actually move.
3. Sit still or roll off normally. The app watches GPS speed (and the phone's motion sensor)
   and starts counting **only at the moment the vehicle actually begins to move**.
   If you are already rolling when you press START, timing starts from your press, never before.
4. The moment you reach the target, a **result popup shows exactly how many seconds it took**
   (for example `4.85 s` for `0-40 km/h`), plus max speed, peak acceleration, the GPS quality
   label, average fix accuracy, sample rate and the split times. The result is **saved
   automatically** and can be reviewed anytime in **RUN HISTORY**. If the app is in the
   background, a heads-up notification shows the same time. Come to a stop, launch again, and the
   next run is timed automatically - no extra button presses.
5. The test keeps running with the screen locked or while you use other tabs. Press
   **STOP SPEED TEST** (or the Stop action in the notification) to finish.

### Second START: long ride / how many km you rode
The SPEED TEST tab has a second big button, **START LONG RIDE / KM COUNTER**, right below the speed
test button. It records the distance you cover, updates **KM COVERED** live and saves the ride to
your history and the MAP tab when you press **STOP LONG RIDE / KM COUNTER**. It works
independently of the speed test, so you can use either or both.

Poor GPS accuracy, an un-warmed receiver, walking, slow creep, braking, and signal loss never produce a false result.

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
- Speed-test timing uses only Doppler-speed fixes with <= 12 m horizontal accuracy and
  <= 1.0 m/s speed accuracy. Start and target crossings are interpolated between the two valid
  fixes that bracket the event, and the target reading must be confirmed by the next good fix.

## First ride checklist
1. Allow **precise** location and notifications.
2. **RIDE** tab > **BACKGROUND TRACKING HELP** > set battery use to *Unrestricted*.
3. Go outdoors for a clear GPS fix before testing and wait for `LOCKED` in the GNSS panel.

GPS timing is an estimate. Use only on a closed course or private road, mount your phone
securely, and never look at the screen while riding.

## Building from source
The Gradle project lives in the repository root; `rx100.keystore` signs the release build.
Run `./gradlew testDebugUnitTest assembleRelease` with JDK 17 and Android SDK 35 installed.
The GitHub Actions workflow runs the tests, builds both APKs, and publishes a Release on push.

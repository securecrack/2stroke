# RX100 V2.2: Complete Ride Analytics Edition

## Put it on a new GitHub repository (one time)
1. Create a **Private** repository (the project contains your app signing key).
2. Add file > Create new file. Name it `.github/workflows/build-apk.yml`, paste the whole
   `build-apk.yml` file, and commit to `main`.
3. Add file > Upload files. Upload `RX100-V2.2-AUTO-EXTRACT.zip` itself (do not unzip) and commit.
4. Open the **Actions** tab and wait for **Build RX100 APK** to turn green.

## Download the APK
Open **Releases** and download `RX100-V2.2-release.apk` (or take the `RX100-V2.2-APKs`
artifact from the Actions run). Open it on the phone and allow installing from that source.
Install over your old app. **Do not uninstall first**, or your run history is deleted.

## First ride
1. Allow **precise** location and notifications.
2. RIDE tab > BACKGROUND TRACKING HELP > set battery use to Unrestricted.
3. Press START RIDE outdoors. Press STOP RIDE when finished; only saved rides count in totals.

## How numbers are calculated
- Daily km: all saved rides that **started** on that date.
- Average speed: distance / moving time.
- GPS fixes worse than 25 m and impossible jumps are ignored. Drift while parked is not counted.
- Top speed needs two agreeing GPS speed readings.
- Auto-pause after 5 minutes stationary; resumes on movement in the same ride.
- Manual PAUSE needs a manual RESUME.

## Map
OpenStreetMap; needs internet for the map pictures only. Routes are stored on the phone.

## Test these on your phone
Ride a known distance and compare with the odometer; ride with the screen locked; stop over
5 minutes and move off; swipe the app away while recording; run the 0-40 timer.

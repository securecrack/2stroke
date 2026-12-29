package com.rx100.speed.track

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import com.rx100.speed.HistoryStore
import com.rx100.speed.LocationSource
import com.rx100.speed.MainActivity
import com.rx100.speed.R
import com.rx100.speed.Vehicle
import java.util.Locale

/** What the screen shows while a ride is being recorded. */
data class Live(
    val rideId: Long,
    val startMs: Long,
    /** Current time on the ride's clock when this was published. */
    val nowMs: Long,
    val totals: Totals,
    val mode: Mode,
    val moving: Boolean,
    val speed: Double,
    val accuracyM: Double?,
    val lat: Double?,
    val lon: Double?,
    val vehicle: Vehicle = Vehicle.BIKE
) {
    val elapsedMs get() = (nowMs - startMs).coerceAtLeast(0)
}

/**
 * Foreground service that records a ride, including with the screen locked. All ride state is
 * owned by one worker thread; the screen only reads the immutable [live] snapshot.
 */
class TrackingService : Service() {

    private lateinit var thread: HandlerThread
    private lateinit var worker: Handler
    private lateinit var db: RideDb
    private var source: LocationSource? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private var engine: RideEngine? = null
    private var rideId = 0L
    private var startMs = 0L
    private var vehicle = Vehicle.BIKE
    private var accuracy: Double? = null
    private var lat: Double? = null
    private var lon: Double? = null
    private var lastFixElapsed = 0L
    private var lastSaveElapsed = 0L
    private var lastNotifyElapsed = 0L
    /** Turns the monotonic clock into wall time, so that a clock change cannot upset a ride. */
    private val timeBase = System.currentTimeMillis() - SystemClock.elapsedRealtime()

    private fun now() = timeBase + SystemClock.elapsedRealtime()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        db = RideDb.get(this)
        thread = HandlerThread("rx100-ride").apply { start() }
        worker = Handler(thread.looper)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: ACTION_START // null: restarted by Android
        if (!goForeground()) {
            stopSelf()
            return START_NOT_STICKY
        }
        val restarted = intent == null
        worker.post {
            try {
                handle(action, restarted)
            } catch (e: Exception) {
                Log.e(TAG, "ride command failed", e)
                error = "Ride tracking error: ${e.message}"
                stopTracking()
            }
        }
        return START_STICKY
    }

    private fun handle(action: String, restarted: Boolean) {
        when (action) {
            ACTION_START -> if (engine == null) begin(restarted)
            ACTION_PAUSE -> engine?.let { it.pause(now()); persist(emptyList()); publish() } ?: stopTracking()
            ACTION_RESUME -> engine?.let { it.resume(now()); persist(emptyList()); publish() } ?: stopTracking()
            ACTION_STOP -> finishRide()
        }
    }

    private fun begin(restarted: Boolean) {
        val saved = db.active()
        if (saved == null && restarted) {
            stopTracking()
            return
        }
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            error = "Precise location permission is needed to record a ride"
            stopTracking()
            return
        }
        val autoPause = getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_AUTO_PAUSE, true)
        val e = RideEngine(autoPause)
        if (saved != null) {
            rideId = saved.ride.id
            startMs = saved.ride.startMs
            vehicle = saved.ride.vehicle
            e.restore(saved.ride.totals, saved.mode, saved.pausedSinceMs, db.lastSample(rideId))
        } else {
            startMs = now()
            vehicle = HistoryStore(this).vehicle
            rideId = db.create(startMs, vehicle)
        }
        engine = e
        db.closeStale(rideId)
        error = null

        wakeLock = (getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "rx100:ride")
            .apply { setReferenceCounted(false); acquire(WAKE_LIMIT_MS) }
        source = LocationSource(this, ::onLocation, thread.looper, 1000L).also { it.start() }
        publish()
        worker.postDelayed(ticker, 1000)
    }

    private val ticker = object : Runnable {
        override fun run() {
            val e = engine ?: return
            val t = SystemClock.elapsedRealtime()
            if (t - lastFixElapsed > 5_000) {
                e.signalLost()
                accuracy = null
            }
            if (t - lastSaveElapsed > 10_000) persist(emptyList())
            if (t - lastNotifyElapsed > 5_000) {
                lastNotifyElapsed = t
                getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification())
            }
            publish()
            worker.postDelayed(this, 1000)
        }
    }

    private fun onLocation(location: Location) {
        val e = engine ?: return
        val time = timeBase + location.elapsedRealtimeNanos / 1_000_000
        // Ignore cached positions from before the ride or delivered very late.
        if (time < startMs - 3_000 || now() - time > 10_000) return
        lastFixElapsed = SystemClock.elapsedRealtime()
        accuracy = if (location.hasAccuracy()) location.accuracy.toDouble() else null
        val a = accuracy ?: return
        if (a <= RideEngine.MAX_ACCURACY_M) {
            lat = location.latitude
            lon = location.longitude
        }
        val samples = e.onFix(
            GeoFix(
                time, location.latitude, location.longitude, a,
                if (location.hasSpeed()) location.speed.toDouble() else null,
                if (location.hasSpeedAccuracy()) location.speedAccuracyMetersPerSecond.toDouble() else null
            )
        )
        persist(samples)
        publish()
    }

    private fun persist(samples: List<Sample>) {
        val e = engine ?: return
        lastSaveElapsed = SystemClock.elapsedRealtime()
        val t = now()
        // Totals are stored without the pause in progress; paused_since covers that.
        db.save(rideId, samples, e.totals(), e.mode, e.pausedSinceMs, t, vehicle = vehicle)
    }

    private fun publish() {
        val e = engine ?: return
        val t = now()
        live = Live(rideId, startMs, t, e.totals(t), e.mode, e.moving, e.speed, accuracy, lat, lon, vehicle)
    }

    private fun finishRide() {
        val e = engine
        if (e != null) {
            val end = now()
            db.save(rideId, emptyList(), e.finish(end), e.mode, 0, end, done = true, vehicle = vehicle)
            lastSaved = rideId
        } else {
            db.active()?.let { db.closeStale(0); lastSaved = it.ride.id }
        }
        stopTracking()
    }

    private fun stopTracking() {
        worker.removeCallbacks(ticker)
        source?.stop()
        source = null
        engine = null
        live = null
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        // A ride still open here stays in the database and can be resumed from the app.
        worker.post {
            worker.removeCallbacks(ticker)
            source?.stop()
            persist(emptyList())
            engine = null
            live = null
            wakeLock?.let { if (it.isHeld) it.release() }
        }
        thread.quitSafely()
        super.onDestroy()
    }

    private fun goForeground(): Boolean = try {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Ride recording", NotificationManager.IMPORTANCE_LOW)
        )
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } else {
            startForeground(NOTIFICATION_ID, notification())
        }
        true
    } catch (e: Exception) {
        // Android may refuse a restart in the background without "Allow all the time".
        Log.w(TAG, "could not start in the foreground", e)
        error = "Android stopped ride tracking. Open RX100 to resume the ride."
        false
    }

    private fun notification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val s = live
        val title = when (s?.mode) {
            Mode.AUTO_PAUSED -> "Ride auto-paused"
            Mode.MANUAL_PAUSED -> "Ride paused: tap to resume"
            else -> "Recording your ride"
        }
        val text = if (s == null) "Waiting for GPS" else
            "%.2f km  ·  %d:%02d".format(
                Locale.US, s.totals.distanceM / 1000, s.elapsedMs / 3_600_000, s.elapsedMs / 60_000 % 60
            )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    companion object {
        private const val TAG = "RX100"
        private const val CHANNEL = "ride"
        private const val NOTIFICATION_ID = 100
        private const val WAKE_LIMIT_MS = 24 * 3_600_000L

        const val PREFS = "rx100_ride"
        const val KEY_AUTO_PAUSE = "auto_pause"

        const val ACTION_START = "com.rx100.speed.START"
        const val ACTION_STOP = "com.rx100.speed.STOP"
        const val ACTION_PAUSE = "com.rx100.speed.PAUSE"
        const val ACTION_RESUME = "com.rx100.speed.RESUME"

        /** Non-null while a ride is being recorded. */
        @Volatile var live: Live? = null
            private set
        @Volatile var lastSaved = 0L
        @Volatile var error: String? = null

        /** Call from a visible screen: Android only allows location services to start from one. */
        fun send(context: Context, action: String) {
            context.startForegroundService(Intent(context, TrackingService::class.java).setAction(action))
        }
    }
}

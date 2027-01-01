package com.rx100.speed.engine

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
import android.os.SystemClock
import android.util.Log
import com.rx100.speed.GnssSource
import com.rx100.speed.HistoryStore
import com.rx100.speed.LocationSource
import com.rx100.speed.MainActivity
import com.rx100.speed.MotionSource
import com.rx100.speed.R
import com.rx100.speed.Run
import java.util.Locale

/** Snapshot published to the timer screen while automatic detection is active. */
data class TimerLive(
    val phase: RunEngine.Phase,
    val speedKmh: Double,
    val targetKmh: Int,
    val elapsedSeconds: Double,
    val maxKmh: Double,
    val accel: Double,
    val peakAccel: Double,
    val goodSignal: Boolean,
    val message: String?,
    val resultSeq: Int,
    val lastResult: RunEngine.Result? = null,
    val avgHz: Double = 0.0,
    val accuracyM: Double? = null,
    val speedAccuracy: Double? = null,
    val satsUsed: Int? = null,
    val satsVisible: Int? = null,
    val warmupReady: Boolean = false,
    val warmupReason: String = "",
    val warmupProgress: Double = 0.0,
    val liveSplits: Map<Int, Double> = emptyMap()
)

/**
 * Foreground service that keeps automatic launch detection and timing running with the screen
 * locked or while the app is in the background. Press START once; every launch is timed and saved
 * automatically until you press STOP.
 *
 * Accuracy: the engine is only armed after [WarmupGate] confirms a stable burst of accurate,
 * high-rate GNSS fixes (with enough satellites when GNSS status is available). Until then the
 * timer stays in [RunEngine.Phase.IDLE] and the UI shows "WARMING UP GPS".
 */
class TimerService : Service() {

    private lateinit var thread: HandlerThread
    private lateinit var worker: Handler
    private var source: LocationSource? = null
    private var motion: MotionSource? = null
    private var gnss: GnssSource? = null
    private var engine: RunEngine? = null
    private var gate: WarmupGate? = null
    private var armedByGate = false
    private var lastFixElapsed = 0L
    private var lastFixTimeNs = 0L
    private var lastNotifyElapsed = 0L
    private var resultSeq = 0
    private var lastResult: RunEngine.Result? = null
    private var lastAccuracy: Double? = null
    private var lastSpeedAccuracy: Double? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        thread = HandlerThread("rx100-timer").apply { start() }
        worker = Handler(thread.looper)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: ACTION_DISARM
        if (action == ACTION_DISARM) {
            stopTracking()
            return START_NOT_STICKY
        }
        if (action == ACTION_TARGET) {
            val t = intent?.getIntExtra(EXTRA_TARGET, 40) ?: return START_NOT_STICKY
            worker.post {
                engine?.let {
                    it.targetKmh = t.coerceIn(RunEngine.MIN_TARGET_KMH, RunEngine.MAX_TARGET_KMH)
                    publish(); notifyNow()
                }
            }
            return START_NOT_STICKY
        }
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            error = "Precise location permission is needed for the speed test"
            stopSelf()
            return START_NOT_STICKY
        }
        if (!goForeground()) {
            stopSelf()
            return START_NOT_STICKY
        }
        val target = intent?.getIntExtra(EXTRA_TARGET, HistoryStore(this).preset)
            ?.coerceIn(RunEngine.MIN_TARGET_KMH, RunEngine.MAX_TARGET_KMH) ?: 40
        worker.post {
            try {
                arm(target)
            } catch (e: Exception) {
                Log.e(TAG, "speed test failed", e)
                error = "Speed test error: ${e.message}"
                stopTracking()
            }
        }
        return START_STICKY
    }

    private fun arm(target: Int) {
        if (engine != null) return
        val e = RunEngine(target)
        engine = e
        val g = WarmupGate()
        gate = g
        armedByGate = false
        lastSpeed = 0.0
        error = null
        resultSeq = 0
        lastResult = null
        lastAccuracy = null
        lastSpeedAccuracy = null
        lastFixElapsed = 0L
        lastFixTimeNs = 0L
        motion = MotionSource(this, { time, magnitude -> e.onMotion(time, magnitude) }, worker.looper)
            .also { it.start() }
        source = LocationSource(this, ::onLocation, worker.looper, 200L).also { it.start() }
        gnss = GnssSource(this, { used, visible ->
            worker.post {
                val gg = gate ?: return@post
                gg.onGnss(used, visible)
                maybeArmFromGate(lastFixTimeNs)
                publish()
            }
        }, worker.looper).also { it.start() }
        publish()
        notifyNow()
        worker.postDelayed(ticker, 200)
    }

    private val ticker = object : Runnable {
        override fun run() {
            val e = engine ?: return
            val t = SystemClock.elapsedRealtime()
            if (t - lastFixElapsed > 4_000) {
                e.signalLost()
                lastFixElapsed = 0L
            }
            e.tick(SystemClock.elapsedRealtimeNanos())
            if (t - lastNotifyElapsed > 2_000) {
                lastNotifyElapsed = t
                notifyNow()
            }
            publish()
            worker.postDelayed(this, 200)
        }
    }

    /** Arms the engine once the GPS warm-up gate reports a stable, accurate fix stream. */
    private fun maybeArmFromGate(nowNs: Long) {
        val e = engine ?: return
        val g = gate ?: return
        if (armedByGate || !g.ready || e.phase != RunEngine.Phase.IDLE) return
        val last = e.lastFix ?: return
        if (nowNs - last.timeNs > RunEngine.MAX_GAP_NS) return
        armedByGate = true
        e.arm(last.timeNs, lastSpeed >= RunEngine.STILL_SPEED)
    }

    private fun onLocation(location: Location) {
        val e = engine ?: return
        if (!location.hasSpeed() || !location.hasAccuracy()) return
        lastFixElapsed = SystemClock.elapsedRealtime()
        lastAccuracy = location.accuracy.toDouble()
        lastSpeedAccuracy = if (location.hasSpeedAccuracy()) location.speedAccuracyMetersPerSecond.toDouble() else null
        lastFixTimeNs = location.elapsedRealtimeNanos
        val fix = RunEngine.Fix(
            timeNs = location.elapsedRealtimeNanos,
            speed = location.speed.toDouble(),
            accuracyM = location.accuracy.toDouble(),
            speedAccuracy = lastSpeedAccuracy,
            lat = location.latitude,
            lon = location.longitude,
            altitudeM = if (location.hasAltitude()) location.altitude else null,
            bearingDeg = if (location.hasBearing()) location.bearing.toDouble() else null
        )
        gate?.onFix(fix)
        val result = e.onFix(fix)
        lastSpeed = e.speed
        maybeArmFromGate(fix.timeNs)
        if (result != null) {
            resultSeq++
            lastResult = result
            val history = HistoryStore(this)
            val vehicle = history.vehicle
            history.add(Run(System.currentTimeMillis(), result, vehicle))
            notifyNow()
            if (!MainActivity.timerVisible) showResultAlert(result, vehicle.label)
        }
        publish()
    }

    private fun publish() {
        val e = engine ?: return
        val g = gate
        live = TimerLive(
            phase = e.phase,
            speedKmh = e.speed * 3.6,
            targetKmh = e.targetKmh,
            elapsedSeconds = e.elapsedSeconds(SystemClock.elapsedRealtimeNanos()),
            maxKmh = e.maxSpeed * 3.6,
            accel = e.accel,
            peakAccel = e.peakAccel,
            goodSignal = e.goodSignal,
            message = e.message,
            resultSeq = resultSeq,
            lastResult = lastResult,
            avgHz = g?.hz ?: 0.0,
            accuracyM = lastAccuracy,
            speedAccuracy = lastSpeedAccuracy,
            satsUsed = g?.satsUsed,
            satsVisible = g?.satsVisible,
            warmupReady = g?.ready ?: false,
            warmupReason = g?.reason ?: "",
            warmupProgress = g?.progress ?: 0.0,
            liveSplits = e.liveSplits
        )
    }

    private fun stopTracking() {
        worker.removeCallbacks(ticker)
        source?.stop()
        source = null
        motion?.stop()
        motion = null
        gnss?.stop()
        gnss = null
        engine = null
        gate = null
        armedByGate = false
        live = null
        lastSpeed = 0.0
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        worker.post {
            worker.removeCallbacks(ticker)
            source?.stop()
            motion?.stop()
            gnss?.stop()
            engine = null
            gate = null
            live = null
        }
        thread.quitSafely()
        super.onDestroy()
    }

    private fun goForeground(): Boolean = try {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Speed test", NotificationManager.IMPORTANCE_LOW)
        )
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } else {
            startForeground(NOTIFICATION_ID, notification())
        }
        true
    } catch (e: Exception) {
        Log.w(TAG, "could not start speed test in foreground", e)
        error = "Android stopped the speed test. Open 2Stroke to start it again."
        false
    }

    private fun notifyNow() {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification())
    }

    /** Heads-up popup when a target is reached while another tab or app is in front. */
    private fun showResultAlert(result: RunEngine.Result, vehicle: String) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(RESULT_CHANNEL, "Speed test results", NotificationManager.IMPORTANCE_HIGH)
        )
        val open = PendingIntent.getActivity(
            this, 2, Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(EXTRA_OPEN_TIMER, true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = Notification.Builder(this, RESULT_CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("0–${result.targetKmh} km/h in %.2f s".format(Locale.US, result.seconds))
            .setContentText("$vehicle · ${result.quality.label} · saved to run history · tap for details")
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_STATUS)
            .build()
        manager.notify(RESULT_NOTIFICATION_ID, n)
    }

    private fun notification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(EXTRA_OPEN_TIMER, true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, TimerService::class.java).setAction(ACTION_DISARM),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val s = live
        val last = lastResult
        val sats = s?.satsUsed?.let { u -> " | $u/${s.satsVisible ?: 0} sats" } ?: ""
        val title = when {
            s != null && !s.warmupReady -> "2Stroke warming up GPS"
            s?.phase == RunEngine.Phase.RUNNING -> "Timing 0–${s.targetKmh} km/h"
            last != null -> "Last: 0–${last.targetKmh} km/h in %.2f s (${last.quality.label})".format(Locale.US, last.seconds)
            s?.phase == RunEngine.Phase.ARMED -> "Speed test armed · waiting for movement"
            s?.phase == RunEngine.Phase.WAIT_STILL -> "Speed test armed · stop to re-arm"
            else -> "Speed test ready"
        }
        val text = when {
            s != null && !s.warmupReady -> "${s.warmupReason} | %.1f Hz$sats".format(Locale.US, s.avgHz)
            s?.phase == RunEngine.Phase.RUNNING -> "%.2f s  ·  %.0f km/h  ·  GPS %.1f Hz$sats".format(Locale.US, s.elapsedSeconds, s.speedKmh, s.avgHz)
            s != null -> "%.0f km/h  ·  %.1f Hz$sats  ·  acc %.0fm".format(Locale.US, s.speedKmh, s.avgHz, s.accuracyM ?: 0.0)
            else -> "Tap to open"
        }
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop test", stop)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    companion object {
        private const val TAG = "RX100Timer"
        private const val CHANNEL = "speed_test"
        private const val RESULT_CHANNEL = "speed_test_result"
        private const val NOTIFICATION_ID = 101
        private const val RESULT_NOTIFICATION_ID = 102

        const val ACTION_ARM = "com.rx100.speed.TIMER_ARM"
        const val ACTION_DISARM = "com.rx100.speed.TIMER_DISARM"
        const val ACTION_TARGET = "com.rx100.speed.TIMER_TARGET"
        const val EXTRA_TARGET = "target"
        const val EXTRA_OPEN_TIMER = "open_timer"

        @Volatile var live: TimerLive? = null
            private set
        @Volatile var error: String? = null
        /** Last known speed (m/s), shared with the UI so arming while already moving works. */
        @Volatile var lastSpeed: Double = 0.0

        fun send(context: Context, action: String, target: Int? = null) {
            val intent = Intent(context, TimerService::class.java).setAction(action)
            if (target != null) intent.putExtra(EXTRA_TARGET, target)
            context.startForegroundService(intent)
        }
    }
}

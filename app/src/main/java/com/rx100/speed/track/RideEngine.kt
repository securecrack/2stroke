package com.rx100.speed.track

import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** One GPS reading. Times are milliseconds, speeds metres per second. */
data class GeoFix(
    val timeMs: Long,
    val lat: Double,
    val lon: Double,
    val accuracyM: Double,
    val speed: Double? = null,
    val speedAccuracy: Double? = null
)

/** A point worth storing: used for the route map and the speed graph. */
data class Sample(
    val timeMs: Long,
    val lat: Double,
    val lon: Double,
    val speed: Double,
    val accuracyM: Double,
    val segment: Int
)

enum class Mode { RECORDING, AUTO_PAUSED, MANUAL_PAUSED }

/** Everything about a ride that must survive the app being killed. */
data class Totals(
    val distanceM: Double = 0.0,
    val movingMs: Long = 0,
    val topSpeed: Double = 0.0,
    val pausedMs: Long = 0,
    val accuracySum: Double = 0.0,
    val accuracyCount: Int = 0,
    val accuracyBest: Double = 0.0,
    val accuracyWorst: Double = 0.0,
    val rejected: Int = 0
)

/**
 * Turns a stream of GPS fixes into ride statistics. Pure Kotlin so it can be unit tested.
 *
 * Rules that keep the numbers honest:
 *  - fixes worse than [MAX_ACCURACY_M] are ignored;
 *  - position jumps that no motorcycle could make are ignored;
 *  - distance is only added while movement is confirmed, so drift at a standstill counts as zero;
 *  - top speed needs two consecutive agreeing Doppler readings.
 */
class RideEngine(var autoPause: Boolean = true) {

    var mode = Mode.RECORDING
        private set
    var moving = false
        private set
    var speed = 0.0
        private set
    var segment = 0
        private set
    /** Start of the current pause, or 0 when not paused. */
    var pausedSinceMs = 0L
        private set

    private var distanceM = 0.0
    private var movingMs = 0L
    private var topSpeed = 0.0
    private var pausedMs = 0L
    private var accuracySum = 0.0
    private var accuracyCount = 0
    private var accuracyBest = 0.0
    private var accuracyWorst = 0.0
    private var rejected = 0

    private var last: GeoFix? = null
    /** Distance has been counted up to this point. */
    private var anchor: GeoFix? = null
    private var stationaryMs = 0L
    private var startCount = 0
    private var onsetMs: Long? = null
    private var slowSince: GeoFix? = null
    private var outliers = 0
    private var topPrevious: Pair<Long, Double>? = null
    private var lastSampleMs = 0L

    fun totals(nowMs: Long = 0L) = Totals(
        distanceM, movingMs, topSpeed,
        pausedMs + if (pausedSinceMs > 0 && nowMs > pausedSinceMs) nowMs - pausedSinceMs else 0,
        accuracySum, accuracyCount, accuracyBest, accuracyWorst, rejected
    )

    /** Continue a ride that was interrupted (app killed, phone restarted). */
    fun restore(t: Totals, savedMode: Mode, savedPausedSinceMs: Long, lastSample: Sample?) {
        distanceM = t.distanceM; movingMs = t.movingMs; topSpeed = t.topSpeed; pausedMs = t.pausedMs
        accuracySum = t.accuracySum; accuracyCount = t.accuracyCount
        accuracyBest = t.accuracyBest; accuracyWorst = t.accuracyWorst; rejected = t.rejected
        mode = savedMode
        pausedSinceMs = savedPausedSinceMs
        moving = false
        speed = 0.0
        if (lastSample != null) {
            segment = lastSample.segment
            val f = GeoFix(lastSample.timeMs, lastSample.lat, lastSample.lon, lastSample.accuracyM)
            last = f
            anchor = f
            lastSampleMs = f.timeMs
        }
    }

    fun pause(nowMs: Long) {
        if (mode == Mode.MANUAL_PAUSED) return
        if (mode == Mode.RECORDING) {
            addTail(last)
            pausedSinceMs = nowMs
        }
        mode = Mode.MANUAL_PAUSED
        stopMoving()
        speed = 0.0
    }

    fun resume(nowMs: Long) {
        if (mode == Mode.RECORDING) return
        endPause(nowMs)
        // Whatever was travelled while manually paused is deliberately not counted.
        last = null
        anchor = null
        segment++
        stopMoving()
        stationaryMs = 0
    }

    /** Call when no fix has arrived for a while, so a stale speed is not shown. */
    fun signalLost() {
        speed = 0.0
    }

    /** Count the last few metres before the ride is closed. */
    fun finish(endMs: Long): Totals {
        if (mode == Mode.RECORDING) addTail(last)
        if (pausedSinceMs > 0) endPause(endMs, keepMode = true)
        return totals()
    }

    /** Returns the points to store for this fix (usually none or one). */
    fun onFix(fix: GeoFix): List<Sample> {
        if (!valid(fix)) {
            rejected++
            return emptyList()
        }
        var prev = last
        if (prev != null && fix.timeMs <= prev.timeMs) {
            // A large step backwards means the clock changed: start a fresh segment.
            if (prev.timeMs - fix.timeMs < 60_000) return emptyList()
            last = null; anchor = null; prev = null; segment++; stopMoving()
        }
        val doppler = dopplerSpeed(fix)

        if (mode == Mode.MANUAL_PAUSED) {
            speed = doppler?.takeIf { it >= STOP_SPEED } ?: 0.0
            return emptyList()
        }
        recordAccuracy(fix.accuracyM)

        val from = anchor
        if (prev == null || from == null) {
            last = fix
            anchor = fix
            speed = doppler?.takeIf { it >= START_SPEED } ?: 0.0
            return listOf(sample(fix, speed))
        }

        val dtMs = fix.timeMs - prev.timeMs
        val dt = dtMs / 1000.0
        val step = distance(prev, fix)

        if (dtMs > GAP_MS) return afterGap(fix, from, dtMs)

        val reach = max(doppler ?: 0.0, speed) * dt * 3 + 50 + fix.accuracyM
        val impossible = (step / dt > MAX_SPEED && step > fix.accuracyM + prev.accuracyM) ||
            (doppler != null && step > reach)
        if (impossible) {
            rejected++
            // Several in a row means the earlier position was the wrong one: move to the new one
            // without counting the distance in between.
            if (++outliers >= 5) {
                last = fix; anchor = fix; segment++; outliers = 0; stopMoving()
            }
            return emptyList()
        }
        outliers = 0
        last = fix

        val estimate = doppler ?: (step / dt)
        return if (moving) whileMoving(fix, prev, dtMs, estimate, doppler)
        else whileStopped(fix, prev, dtMs, doppler)
    }

    private fun whileStopped(fix: GeoFix, prev: GeoFix, dtMs: Long, doppler: Double?): List<Sample> {
        val from = anchor ?: fix
        val away = distance(from, fix)
        val looksMoving = if (doppler != null) {
            (doppler >= START_SPEED && away >= max(8.0, fix.accuracyM)) ||
                away >= max(100.0, 4 * fix.accuracyM)
        } else {
            away >= max(30.0, 2.5 * fix.accuracyM)
        }
        if (doppler != null && doppler >= START_SPEED) {
            if (onsetMs == null) onsetMs = prev.timeMs
        } else if (!looksMoving) {
            onsetMs = null
        }
        startCount = if (looksMoving) startCount + 1 else 0

        if (startCount >= 2) {
            if (mode == Mode.AUTO_PAUSED) endPause(fix.timeMs)
            moving = true
            distanceM += away
            movingMs += (fix.timeMs - (onsetMs ?: prev.timeMs)).coerceIn(0, GAP_MS)
            anchor = fix
            stationaryMs = 0
            startCount = 0
            onsetMs = null
            slowSince = null
            speed = doppler ?: (away / max(1.0, dtMs / 1000.0))
            updateTop(fix, doppler)
            return listOf(sample(fix, speed))
        }

        speed = 0.0
        topPrevious = doppler?.let { fix.timeMs to it }
        if (!looksMoving) stationaryMs += dtMs
        if (autoPause && mode == Mode.RECORDING && stationaryMs >= AUTO_PAUSE_MS) {
            mode = Mode.AUTO_PAUSED
            pausedSinceMs = fix.timeMs
        }
        // A sparse zero-speed point keeps stops visible in the graph. Position stays at the anchor.
        return if (fix.timeMs - lastSampleMs >= STOP_SAMPLE_MS)
            listOf(sample(from.copy(timeMs = fix.timeMs), 0.0)) else emptyList()
    }

    private fun whileMoving(
        fix: GeoFix, prev: GeoFix, dtMs: Long, estimate: Double, doppler: Double?
    ): List<Sample> {
        if (estimate < STOP_SPEED) {
            val since = slowSince ?: fix.also { slowSince = it }
            speed = 0.0
            topPrevious = doppler?.let { fix.timeMs to it }
            if (fix.timeMs - since.timeMs >= STOP_CONFIRM_MS) {
                addTail(since)
                stopMoving()
                anchor = fix
                stationaryMs = fix.timeMs - since.timeMs
                return listOf(sample(fix, 0.0))
            }
            return emptyList()
        }
        slowSince = null
        movingMs += dtMs
        val from = anchor ?: prev
        val away = distance(from, fix)
        // Longer steps when accuracy is poor, so that jitter does not inflate the distance.
        if (away >= (2 * fix.accuracyM).coerceIn(MIN_STEP_M, MAX_STEP_M)) {
            distanceM += away
            anchor = fix
        }
        val shown = updateTop(fix, doppler) ?: estimate.coerceAtMost(MAX_SPEED)
        speed = shown
        return listOf(sample(fix, shown))
    }

    /** No usable fix for a while: tunnel, weak signal, or the app was killed. */
    private fun afterGap(fix: GeoFix, from: GeoFix, dtMs: Long): List<Sample> {
        val straight = distance(from, fix)
        val average = straight / (dtMs / 1000.0)
        last = fix
        segment++
        topPrevious = null
        outliers = 0
        stopMoving()
        speed = 0.0
        if (dtMs <= MAX_BRIDGE_MS && straight >= 100 && average >= START_SPEED && average <= 40) {
            // The straight line is never longer than the road actually ridden.
            if (mode == Mode.AUTO_PAUSED) endPause(fix.timeMs)
            distanceM += straight
            movingMs += dtMs
            stationaryMs = 0
            anchor = fix
        } else if (straight >= max(100.0, 4 * fix.accuracyM)) {
            anchor = fix
            stationaryMs = 0
        }
        val here = anchor ?: fix
        return listOf(sample(here.copy(timeMs = fix.timeMs), 0.0))
    }

    private fun addTail(to: GeoFix?) {
        val from = anchor ?: return
        if (!moving || to == null) return
        val d = distance(from, to)
        if (d >= max(5.0, to.accuracyM)) {
            distanceM += d
            anchor = to
        }
    }

    private fun stopMoving() {
        moving = false
        startCount = 0
        onsetMs = null
        slowSince = null
    }

    private fun endPause(nowMs: Long, keepMode: Boolean = false) {
        if (pausedSinceMs > 0 && nowMs > pausedSinceMs) pausedMs += nowMs - pausedSinceMs
        pausedSinceMs = 0
        if (!keepMode) mode = Mode.RECORDING
    }

    /** Returns the reading to plot, or null when there is no Doppler speed. */
    private fun updateTop(fix: GeoFix, doppler: Double?): Double? {
        if (doppler == null) {
            topPrevious = null
            return null
        }
        val before = topPrevious
        topPrevious = fix.timeMs to doppler
        if (before == null) return doppler
        val dt = (fix.timeMs - before.first) / 1000.0
        if (dt <= 0 || dt > 3.5) return doppler
        if (abs(doppler - before.second) / dt > MAX_ACCEL) return before.second // spike
        if (fix.accuracyM <= TOP_ACCURACY_M) {
            val agreed = min(doppler, before.second)
            if (agreed >= START_SPEED && agreed > topSpeed) topSpeed = agreed
        }
        return doppler
    }

    private fun recordAccuracy(a: Double) {
        accuracySum += a
        accuracyCount++
        if (accuracyBest == 0.0 || a < accuracyBest) accuracyBest = a
        if (a > accuracyWorst) accuracyWorst = a
    }

    private fun sample(f: GeoFix, v: Double): Sample {
        lastSampleMs = f.timeMs
        return Sample(f.timeMs, f.lat, f.lon, v, f.accuracyM, segment)
    }

    private fun valid(f: GeoFix) =
        f.accuracyM.isFinite() && f.accuracyM > 0 && f.accuracyM <= MAX_ACCURACY_M &&
            f.lat.isFinite() && f.lon.isFinite() && abs(f.lat) <= 90 && abs(f.lon) <= 180 &&
            !(f.lat == 0.0 && f.lon == 0.0)

    private fun dopplerSpeed(f: GeoFix): Double? {
        val s = f.speed ?: return null
        if (!s.isFinite() || s < 0 || s > MAX_SPEED) return null
        if (f.speedAccuracy != null && f.speedAccuracy > MAX_SPEED_ACCURACY) return null
        return s
    }

    companion object {
        const val MAX_ACCURACY_M = 25.0
        const val TOP_ACCURACY_M = 15.0
        const val MAX_SPEED = 55.0            // 198 km/h
        const val MAX_ACCEL = 8.0             // m/s²
        const val MAX_SPEED_ACCURACY = 2.0
        const val START_SPEED = 1.4           // 5 km/h
        const val STOP_SPEED = 0.8            // 3 km/h
        const val STOP_CONFIRM_MS = 3_000L
        const val MIN_STEP_M = 12.0
        const val MAX_STEP_M = 30.0
        const val GAP_MS = 15_000L
        const val MAX_BRIDGE_MS = 300_000L
        const val STOP_SAMPLE_MS = 30_000L
        const val AUTO_PAUSE_MS = 300_000L    // 5 minutes

        /** Great-circle distance in metres. */
        fun distance(a: GeoFix, b: GeoFix): Double {
            val r = 6_371_008.8
            val p1 = Math.toRadians(a.lat)
            val p2 = Math.toRadians(b.lat)
            val dp = p2 - p1
            val dl = Math.toRadians(b.lon - a.lon)
            val h = sin(dp / 2) * sin(dp / 2) + cos(p1) * cos(p2) * sin(dl / 2) * sin(dl / 2)
            return 2 * r * asin(min(1.0, sqrt(h)))
        }
    }
}

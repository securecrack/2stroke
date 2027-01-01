package com.rx100.speed.engine

import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * Automatic launch detection and acceleration timing. Pure Kotlin so it can be unit tested.
 * All times are elapsed-realtime nanoseconds; all speeds are metres per second.
 *
 * Pressing [arm] does NOT start the clock. The engine watches GPS (and the motion sensor for a
 * more precise launch instant) and starts counting only when the vehicle actually begins to move.
 * Once a target is reached, the result is emitted and the engine automatically re-arms after the
 * vehicle stops, so repeated runs need no button presses.
 *
 * Accuracy rules:
 *  - Only Doppler-speed fixes with good horizontal and speed accuracy are accepted.
 *  - Target and split crossings are interpolated between the two valid fixes that bracket the
 *    crossing; display smoothing is never used for timing.
 *  - The target reading must be confirmed by the next good fix (single spikes are rejected).
 *  - Every run carries a GPS quality summary so weak runs are visibly flagged in history.
 */
class RunEngine(initialTargetKmh: Int = 40) {

    /** Target speed in km/h. Changing it while not timing rebuilds the live split table. */
    var targetKmh: Int = initialTargetKmh.coerceIn(MIN_TARGET_KMH, MAX_TARGET_KMH)
        set(value) {
            field = value.coerceIn(MIN_TARGET_KMH, MAX_TARGET_KMH)
            if (phase != Phase.RUNNING) {
                hitSplits.clear()
                buildSplitTargets()
            }
        }

    enum class Phase { IDLE, WAIT_STILL, ARMED, RUNNING }

    data class Quality(
        val samples: Int = 0,
        val avgAccuracyM: Double = 0.0,
        val maxAccuracyM: Double = 0.0,
        val avgSpeedAccuracy: Double? = null,
        val maxSpeedAccuracy: Double? = null,
        val avgHz: Double = 0.0,
        val gpsGaps: Int = 0,              // weak/inaccurate fixes ignored during the run
        val score: Int = 0,                // 0-100
        val label: String = "UNKNOWN",
        val notes: List<String> = emptyList()
    )

    data class Result(
        val targetKmh: Int,
        val seconds: Double,
        val maxKmh: Double,
        val peakAccel: Double,
        val splits: Map<Int, Double> = emptyMap(), // target km/h -> interpolated seconds
        val quality: Quality = Quality(),
        val rawSamples: List<Fix> = emptyList()
    )

    data class Fix(
        val timeNs: Long,
        val speed: Double,
        val accuracyM: Double,
        val speedAccuracy: Double? = null,
        val lat: Double? = null,
        val lon: Double? = null,
        val altitudeM: Double? = null,
        val bearingDeg: Double? = null
    )

    var phase = Phase.IDLE
        private set
    var speed = 0.0
        private set
    var accel = 0.0
        private set
    var peakAccel = 0.0
        private set
    var maxSpeed = 0.0
        private set
    var goodSignal = false
        private set
    var message: String? = null
        private set
    var startNs = 0L
        private set
    var lastFix: Fix? = null
        private set

    private var stillSince: Long? = null
    private var lastStillNs = 0L
    private var launch: Fix? = null
    private var creepSince: Long? = null
    private var runMax = 0.0
    private var finishNs: Long? = null
    private var armedAtNs = 0L
    private var rollingStart = false

    // motion sensor onset tracking
    private var episodeStart: Long? = null
    private var onsetNs: Long? = null

    // quality / samples / splits
    private val samples = ArrayList<Fix>(512)
    private var skippedFixes = 0
    private val splitTargets = linkedSetOf<Int>()
    private val hitSplits = linkedMapOf<Int, Double>()

    /** Speed splits captured so far in the current run (live display only). */
    val liveSplits: Map<Int, Double> get() = hitSplits.toMap()

    fun reset() {
        phase = Phase.IDLE
        speed = 0.0; accel = 0.0; peakAccel = 0.0; maxSpeed = 0.0
        goodSignal = false; message = null; startNs = 0L
        lastFix = null; stillSince = null; lastStillNs = 0L
        armedAtNs = 0L; rollingStart = false
        clearRun()
    }

    /** Begin automatic detection at [nowNs]. Works whether the vehicle is still or already rolling. */
    fun arm(nowNs: Long, rolling: Boolean? = null) {
        val known = lastFix?.takeIf { nowNs - it.timeNs <= MAX_GAP_NS }
        rollingStart = rolling ?: ((known?.speed ?: speed) >= STILL_SPEED)
        armedAtNs = nowNs
        lastStillNs = if (rollingStart) 0L else (known?.timeNs ?: nowNs)
        phase = Phase.ARMED
        maxSpeed = known?.speed ?: 0.0
        message = null
        clearRun()
    }

    /** Stop automatic detection completely. */
    fun disarm() {
        phase = Phase.IDLE
        clearRun()
        message = null
    }

    private fun clearRun() {
        launch = null; creepSince = null; runMax = 0.0; finishNs = null
        episodeStart = null; onsetNs = null
        samples.clear(); skippedFixes = 0
        hitSplits.clear(); splitTargets.clear()
        buildSplitTargets()
    }

    private fun buildSplitTargets() {
        splitTargets.clear()
        SPLIT_KMH.filter { it <= MAX_TARGET_KMH }.forEach { splitTargets += it }
        splitTargets += targetKmh.coerceIn(MIN_TARGET_KMH, MAX_TARGET_KMH)
    }

    fun elapsedSeconds(nowNs: Long): Double =
        if (phase != Phase.RUNNING) 0.0
        else max(0.0, ((finishNs ?: nowNs) - startNs) / 1e9)

    /** [magnitude] is low-pass filtered linear acceleration in m/s². */
    fun onMotion(timeNs: Long, magnitude: Double) {
        if (phase != Phase.ARMED) return
        if (magnitude > ONSET_LEVEL) {
            val start = episodeStart ?: timeNs.also { episodeStart = it }
            if (timeNs - start >= ONSET_HOLD_NS) onsetNs = start
        } else {
            episodeStart = null
            // Keep a confirmed onset only while GPS has a chance to catch up.
            val o = onsetNs
            if (o != null && timeNs - o > 2_500_000_000L) onsetNs = null
        }
    }

    /** Call a few times per second so that a lost signal is noticed. */
    fun tick(nowNs: Long) {
        val l = lastFix ?: return
        if (nowNs - l.timeNs > MAX_GAP_NS) signalLost()
    }

    /** Cancel the current run when no GPS readings arrive (e.g. screen off, blocked signal). */
    fun signalLost() = loseSignal("GPS signal lost")

    private fun loseSignal(reason: String) {
        goodSignal = false
        stillSince = null
        accel = 0.0
        lastFix = null
        if (phase != Phase.IDLE) {
            message = if (phase == Phase.RUNNING) "Run cancelled: $reason" else reason
            // Re-arm automatically once GPS and motion return.
            phase = Phase.WAIT_STILL
            clearRun()
        }
    }

    /** Returns a result on the fix that confirms the target was reached. */
    fun onFix(fix: Fix): Result? {
        val prev = lastFix
        if (prev != null && fix.timeNs <= prev.timeNs) return null

        if (!isUsable(fix)) {
            goodSignal = false
            stillSince = null
            if (phase == Phase.RUNNING) skippedFixes++
            if (prev != null && fix.timeNs - prev.timeNs > MAX_GAP_NS) loseSignal("GPS too inaccurate")
            return null
        }
        if (prev != null && fix.timeNs - prev.timeNs > MAX_GAP_NS) loseSignal("GPS signal lost")

        val before = lastFix
        var rawAccel = 0.0
        if (before != null) {
            val dt = (fix.timeNs - before.timeNs) / 1e9
            if (dt > 0) rawAccel = (fix.speed - before.speed) / dt
            // Physically implausible jump for a road vehicle: ignore the reading.
            if (rawAccel > MAX_ACCEL || rawAccel < -2 * MAX_ACCEL) return null
        }
        goodSignal = true
        lastFix = fix
        speed = if (fix.speed < STILL_SPEED) 0.0 else fix.speed
        accel = if (before == null) 0.0 else 0.6 * rawAccel + 0.4 * accel
        if (speed == 0.0) accel = 0.0
        maxSpeed = max(maxSpeed, speed)

        return when (phase) {
            Phase.IDLE -> null
            Phase.WAIT_STILL -> { waitStill(fix); null }
            Phase.ARMED -> { armed(fix); if (phase == Phase.RUNNING) running(before, fix) else null }
            Phase.RUNNING -> running(before, fix)
        }
    }

    /** Doppler-speed fixes must have plausible horizontal and speed accuracy. */
    private fun isUsable(fix: Fix): Boolean {
        if (!fix.accuracyM.isFinite() || fix.accuracyM <= 0.0 || fix.accuracyM > MAX_ACCURACY_M) return false
        if (!fix.speed.isFinite() || fix.speed < 0.0) return false
        val sa = fix.speedAccuracy
        if (sa != null && (!sa.isFinite() || sa < 0.0 || sa > MAX_SPEED_ACCURACY)) return false
        return true
    }

    private fun waitStill(fix: Fix) {
        if (fix.speed >= STILL_SPEED) {
            stillSince = null
            return
        }
        val since = stillSince ?: fix.timeNs.also { stillSince = it }
        if (fix.timeNs - since >= STILL_NS) {
            clearRun()
            phase = Phase.ARMED
            lastStillNs = fix.timeNs
            rollingStart = false
            message = null
        }
    }

    private fun armed(fix: Fix) {
        val first = launch
        if (first == null) {
            when {
                fix.speed < STILL_SPEED -> {
                    lastStillNs = fix.timeNs
                    creepSince = null
                    if (rollingStart && fix.timeNs - armedAtNs > 2_000_000_000L) rollingStart = false
                }
                fix.speed >= LAUNCH_SPEED -> {
                    if (fix.speedAccuracy != null && fix.speedAccuracy > MAX_SPEED_ACCURACY) return
                    if (rollingStart) {
                        // Already moving when START was pressed: never count time before the press,
                        // but start at the detected motion onset rather than at the button press.
                        val onset = onsetNs?.takeIf { it >= armedAtNs && it <= fix.timeNs }
                        startNs = onset ?: armedAtNs.coerceAtMost(fix.timeNs)
                        beginRun(fix, fix.speed)
                    } else {
                        launch = fix
                    }
                }
                else -> {
                    val c = creepSince ?: fix.timeNs.also { creepSince = it }
                    // Slow crawl or rolling traffic: stay armed and wait for a real launch.
                    if (fix.timeNs - c > 5_000_000_000L) creepSince = null
                }
            }
            return
        }
        // Second reading must agree before the timer is accepted.
        if (fix.speed >= CONFIRM_SPEED && fix.speed > first.speed + 0.3) {
            startNs = estimateStart(first, fix)
            beginRun(fix, fix.speed)
            runMax = first.speed
        } else if (fix.speed < LAUNCH_SPEED) {
            launch = null
            onsetNs = null
            if (fix.speed < STILL_SPEED) lastStillNs = fix.timeNs
        } else if (fix.timeNs - first.timeNs > CONFIRM_WINDOW_NS) {
            // Moving steadily, not accelerating (e.g. rolling or walking): keep watching.
            launch = null
            onsetNs = null
        }
        // Otherwise wait: fast GPS chips deliver several readings before CONFIRM_SPEED.
    }

    private fun beginRun(fix: Fix, currentSpeed: Double) {
        phase = Phase.RUNNING
        peakAccel = 0.0
        maxSpeed = max(maxSpeed, currentSpeed)
        runMax = currentSpeed
        launch = null
        message = null
        samples.clear(); skippedFixes = 0
        hitSplits.clear()
    }

    private fun estimateStart(first: Fix, second: Fix): Long {
        // A "still" reading (< 3 km/h) can already be just after the real start, so allow 1 s before it.
        val earliest = max(armedAtNs, lastStillNs - 1_000_000_000L)
        val onset = onsetNs
        if (onset != null && onset >= earliest && onset <= first.timeNs) return onset
        // No usable sensor onset: extend the GPS speed line back to zero.
        val a = (second.speed - first.speed) / ((second.timeNs - first.timeNs) / 1e9)
        if (a <= 0.01) return first.timeNs
        val t = first.timeNs - (first.speed / a * 1e9).toLong()
        return t.coerceIn(earliest, first.timeNs)
    }

    /** Interpolated crossing time for every split reached between two fixes. */
    private fun recordSpeedSplits(prevSpeed: Double, prevTime: Long, fix: Fix) {
        if (fix.speed <= prevSpeed || fix.timeNs <= prevTime) return
        for (tKmh in splitTargets) {
            if (hitSplits.containsKey(tKmh)) continue
            val t = tKmh / 3.6
            if (fix.speed >= t && prevSpeed < t) {
                val share = ((t - prevSpeed) / (fix.speed - prevSpeed)).coerceIn(0.0, 1.0)
                val cross = prevTime + ((fix.timeNs - prevTime) * share).toLong()
                if (cross < startNs) continue
                hitSplits[tKmh] = max(0.0, (cross - startNs) / 1e9)
            }
        }
    }

    private fun running(before: Fix?, fix: Fix): Result? {
        samples += fix
        runMax = max(runMax, fix.speed)
        peakAccel = max(peakAccel, accel)
        if (before != null) recordSpeedSplits(before.speed, before.timeNs, fix)

        val target = targetKmh / 3.6
        val prevSpeed = before?.speed ?: 0.0
        val prevTime = before?.timeNs ?: startNs

        val crossed = finishNs
        if (crossed != null) {
            if (fix.speed >= target * 0.9) return finish(crossed)
            finishNs = null // single spike: keep timing
        } else if (fix.speed >= target) {
            val share = if (fix.speed > prevSpeed) ((target - prevSpeed) / (fix.speed - prevSpeed)).coerceIn(0.0, 1.0) else 1.0
            finishNs = max(startNs, prevTime + ((fix.timeNs - prevTime) * share).toLong())
            // Wait one more good fix to confirm the target (anti-spike).
            return null
        }

        val reason = when {
            fix.speed < STILL_SPEED -> "stopped before target"
            fix.speed < runMax - DROP_LIMIT -> "slowed before target"
            fix.timeNs - startNs > TIMEOUT_NS -> "took too long"
            else -> null
        }
        if (reason != null) {
            message = "Run cancelled: $reason"
            // Automatically re-arm once the vehicle comes to a stop.
            phase = Phase.WAIT_STILL
            stillSince = null
            clearRun()
        }
        return null
    }

    private fun finish(crossedNs: Long): Result {
        val finalSeconds = max(0.0, (crossedNs - startNs) / 1e9)
        if (!hitSplits.containsKey(targetKmh)) hitSplits[targetKmh] = finalSeconds
        val quality = buildQuality()
        val result = Result(
            targetKmh = targetKmh,
            seconds = finalSeconds,
            maxKmh = runMax * 3.6,
            peakAccel = peakAccel,
            splits = hitSplits.toSortedMap(),
            quality = quality,
            rawSamples = samples.toList()
        )
        phase = Phase.WAIT_STILL
        stillSince = null
        message = null
        clearRun()
        return result
    }

    /** GPS quality summary for the samples captured during the run. */
    fun buildQuality(): Quality {
        val count = samples.size
        val avgAcc = if (count == 0) 0.0 else samples.map { it.accuracyM }.average()
        val maxAcc = samples.maxOfOrNull { it.accuracyM } ?: 0.0
        val speedAccs = samples.mapNotNull { it.speedAccuracy?.takeIf { v -> v.isFinite() } }
        val avgSa = if (speedAccs.isEmpty()) null else speedAccs.average()
        val maxSa = speedAccs.maxOrNull()
        val durationNs = if (samples.size >= 2) (samples.last().timeNs - samples.first().timeNs).coerceAtLeast(1L) else 1L
        val hz = if (samples.size < 2) 0.0 else (samples.size - 1) / (durationNs / 1e9)

        val notes = mutableListOf<String>()
        var score = 100
        if (avgAcc > 8) { score -= 15; notes += "Average GPS accuracy is weak" }
        else if (avgAcc > 5) { score -= 5; notes += "Average GPS accuracy is moderate" }
        if (maxAcc > 10) { score -= 10; notes += "Some GPS points were low accuracy" }
        if (avgSa != null && avgSa > 0.8) { score -= 15; notes += "Speed accuracy is limited" }
        if (maxSa != null && maxSa > 1.0) { score -= 10; notes += "Speed accuracy spikes detected" }
        if (hz < 0.8) { score -= 20; notes += "Low GPS sample rate" }
        else if (hz < 2.0) { score -= 5; notes += "Moderate GPS sample rate" }
        if (skippedFixes > 0) { score -= min(20, skippedFixes * 5); notes += "Weak GPS points ignored (%d)".format(Locale.US, skippedFixes) }
        if (samples.size < 4) { score -= 20; notes += "Few GPS samples" }
        score = score.coerceIn(0, 100)
        val label = when {
            score >= 80 -> "VALID"
            score >= 55 -> "CAUTION"
            else -> "LOW CONFIDENCE"
        }
        if (notes.isEmpty()) notes += "Good GPS quality"
        return Quality(count, avgAcc, maxAcc, avgSa, maxSa, hz, skippedFixes, score, label, notes)
    }

    companion object {
        const val STILL_SPEED = 0.8          // ~3 km/h, absorbs GPS noise
        const val STILL_NS = 2_000_000_000L
        const val LAUNCH_SPEED = 1.5
        const val CONFIRM_SPEED = 2.5
        const val CONFIRM_WINDOW_NS = 2_500_000_000L
        const val MAX_ACCURACY_M = 12.0      // stricter phone-GPS gate
        const val MAX_SPEED_ACCURACY = 1.0   // m/s
        const val MAX_ACCEL = 12.0
        const val MAX_GAP_NS = 3_000_000_000L
        const val DROP_LIMIT = 3.0
        const val TIMEOUT_NS = 120_000_000_000L
        const val ONSET_LEVEL = 0.8
        const val ONSET_HOLD_NS = 250_000_000L
        const val MIN_TARGET_KMH = 10
        const val MAX_TARGET_KMH = 300

        /** Standard speed splits (km/h) recorded for every run when crossed. */
        val SPLIT_KMH = listOf(10, 20, 30, 40, 50, 60, 80, 100, 120, 140, 160, 180, 200)
    }
}

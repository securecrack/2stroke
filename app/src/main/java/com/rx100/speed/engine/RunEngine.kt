package com.rx100.speed.engine

import kotlin.math.max

/**
 * Automatic launch detection and acceleration timing. Pure Kotlin so it can be unit tested.
 * All times are elapsed-realtime nanoseconds; all speeds are metres per second.
 *
 * Pressing [arm] does NOT start the clock. The engine watches GPS (and the motion sensor for a
 * more precise launch instant) and starts counting only when the vehicle actually begins to move.
 * Once a target is reached, the result is emitted and the engine automatically re-arms after the
 * vehicle stops, so repeated runs need no button presses.
 */
class RunEngine(var targetKmh: Int = 40) {

    enum class Phase { IDLE, WAIT_STILL, ARMED, RUNNING }

    data class Result(
        val targetKmh: Int,
        val seconds: Double,
        val maxKmh: Double,
        val peakAccel: Double
    )

    data class Fix(
        val timeNs: Long,
        val speed: Double,
        val accuracyM: Double,
        val speedAccuracy: Double? = null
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

    private var last: Fix? = null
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

    fun reset() {
        phase = Phase.IDLE
        speed = 0.0; accel = 0.0; peakAccel = 0.0; maxSpeed = 0.0
        goodSignal = false; message = null; startNs = 0L
        last = null; stillSince = null; lastStillNs = 0L
        armedAtNs = 0L; rollingStart = false
        clearRun()
    }

    /** Begin automatic detection at [nowNs]. Works whether the vehicle is still or already rolling. */
    fun arm(nowNs: Long, rolling: Boolean? = null) {
        val known = last?.takeIf { nowNs - it.timeNs <= MAX_GAP_NS }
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
        val l = last ?: return
        if (nowNs - l.timeNs > MAX_GAP_NS) signalLost()
    }

    /** Cancel the current run when no GPS readings arrive (e.g. screen off, blocked signal). */
    fun signalLost() = loseSignal("GPS signal lost")

    private fun loseSignal(reason: String) {
        goodSignal = false
        stillSince = null
        accel = 0.0
        last = null
        if (phase != Phase.IDLE) {
            message = if (phase == Phase.RUNNING) "Run cancelled: $reason" else reason
            // Re-arm automatically once GPS and motion return.
            phase = Phase.WAIT_STILL
            clearRun()
        }
    }

    /** Returns a result on the fix that confirms the target was reached. */
    fun onFix(fix: Fix): Result? {
        val prev = last
        if (prev != null && fix.timeNs <= prev.timeNs) return null

        val bad = fix.accuracyM > MAX_ACCURACY_M ||
            (fix.speedAccuracy != null && fix.speedAccuracy > MAX_SPEED_ACCURACY) ||
            fix.speed.isNaN() || fix.speed < 0
        if (bad) {
            goodSignal = false
            stillSince = null
            if (prev != null && fix.timeNs - prev.timeNs > MAX_GAP_NS) loseSignal("GPS too inaccurate")
            return null
        }
        if (prev != null && fix.timeNs - prev.timeNs > MAX_GAP_NS) loseSignal("GPS signal lost")

        val before = last
        var rawAccel = 0.0
        if (before != null) {
            rawAccel = (fix.speed - before.speed) / ((fix.timeNs - before.timeNs) / 1e9)
            // Physically implausible jump for a road vehicle: ignore the reading.
            if (rawAccel > MAX_ACCEL || rawAccel < -2 * MAX_ACCEL) return null
        }
        goodSignal = true
        last = fix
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
    }

    private fun estimateStart(first: Fix, second: Fix): Long {
        // A "still" reading (< 3 km/h) can already be just after the real start, so allow 1 s before it.
        val earliest = max(armedAtNs, lastStillNs - 1_000_000_000L)
        val onset = onsetNs
        if (onset != null && onset >= earliest && onset <= first.timeNs) return onset
        // No usable sensor onset: extend the GPS speed line back to zero.
        val a = (second.speed - first.speed) / ((second.timeNs - first.timeNs) / 1e9)
        val t = first.timeNs - (first.speed / a * 1e9).toLong()
        return t.coerceIn(earliest, first.timeNs)
    }

    private fun running(before: Fix?, fix: Fix): Result? {
        val target = targetKmh / 3.6
        val prevSpeed = before?.speed ?: 0.0
        val prevTime = before?.timeNs ?: startNs
        runMax = max(runMax, fix.speed)
        peakAccel = max(peakAccel, accel)

        val crossed = finishNs
        if (crossed != null) {
            if (fix.speed >= target * 0.9) return finish(crossed)
            finishNs = null // single spike: keep timing
        } else if (fix.speed >= target) {
            val share = if (fix.speed > prevSpeed) (target - prevSpeed) / (fix.speed - prevSpeed) else 1.0
            finishNs = prevTime + ((fix.timeNs - prevTime) * share.coerceIn(0.0, 1.0)).toLong()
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
        val result = Result(targetKmh, max(0.0, (crossedNs - startNs) / 1e9), runMax * 3.6, peakAccel)
        phase = Phase.WAIT_STILL
        stillSince = null
        message = null
        clearRun()
        return result
    }

    companion object {
        const val STILL_SPEED = 0.8          // ~3 km/h, absorbs GPS noise
        const val STILL_NS = 2_000_000_000L
        const val LAUNCH_SPEED = 1.5
        const val CONFIRM_SPEED = 2.5
        const val CONFIRM_WINDOW_NS = 2_500_000_000L
        const val MAX_ACCURACY_M = 15.0
        const val MAX_SPEED_ACCURACY = 2.0
        const val MAX_ACCEL = 12.0
        const val MAX_GAP_NS = 3_000_000_000L
        const val DROP_LIMIT = 3.0
        const val TIMEOUT_NS = 90_000_000_000L
        const val ONSET_LEVEL = 0.8
        const val ONSET_HOLD_NS = 250_000_000L
        const val MIN_TARGET_KMH = 10
        const val MAX_TARGET_KMH = 300
    }
}

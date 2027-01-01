package com.rx100.speed.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RunEngineTest {
    private fun ns(s: Double) = (s * 1e9).toLong()

    /** Feeds GPS fixes at [hz] following speed(t); returns every result. */
    private fun drive(
        engine: RunEngine, until: Double, hz: Int = 1, from: Double = 0.0,
        accuracy: Double = 5.0, speed: (Double) -> Double
    ): List<RunEngine.Result> {
        val out = mutableListOf<RunEngine.Result>()
        var i = (from * hz).toInt()
        while (i <= (until * hz).toInt()) {
            val t = i.toDouble() / hz
            engine.onFix(RunEngine.Fix(ns(100 + t), speed(t), accuracy))?.let(out::add)
            i++
        }
        return out
    }

    /** Standstill until t0, then constant acceleration a. */
    private fun launch(t0: Double, a: Double) = { t: Double -> if (t < t0) 0.0 else a * (t - t0) }

    @Test fun idleUntilArmIsPressed() {
        val e = RunEngine(40)
        drive(e, 20.0, speed = launch(5.0, 3.0))
        assertEquals(RunEngine.Phase.IDLE, e.phase)
        assertEquals(0, drive(e, 30.0, from = 21.0, speed = launch(5.0, 3.0)).size)
    }

    @Test fun armsAfterTwoSecondsStill() {
        val e = RunEngine()
        drive(e, 2.0) { 0.0 }
        e.arm(ns(102.0))
        assertEquals(RunEngine.Phase.ARMED, e.phase)
        e.onFix(RunEngine.Fix(ns(103.0), 0.0, 5.0))
        assertEquals(RunEngine.Phase.ARMED, e.phase)
    }

    @Test fun armDoesNotStartTheClockItself() {
        val e = RunEngine(40)
        drive(e, 5.0) { 0.0 }
        e.arm(ns(105.0))
        assertEquals(0.0, e.elapsedSeconds(ns(105.0)), 0.0)
        assertEquals(RunEngine.Phase.ARMED, e.phase)
        drive(e, 9.0, from = 5.0, speed = launch(7.0, 3.0))
        // The clock began at t=7 (real movement), NOT at t=5 (arm press).
        assertEquals(2.0, e.elapsedSeconds(ns(109.0)), 0.05)
    }

    @Test fun timesEveryPresetAtOneHz() {
        for (target in listOf(40, 50, 60, 100)) {
            val e = RunEngine(target)
            drive(e, 5.0) { 0.0 }
            e.arm(ns(105.0))
            val results = drive(e, 30.0, from = 5.0, speed = launch(7.4, 3.0))
            assertEquals(1, results.size)
            assertEquals(target / 3.6 / 3.0, results[0].seconds, 0.06)
            assertEquals(target, results[0].targetKmh)
            assertEquals(3.0, results[0].peakAccel, 0.15)
        }
    }

    @Test fun timesCustomTarget() {
        for (target in listOf(25, 75, 120, 180)) {
            val e = RunEngine(target)
            drive(e, 5.0) { 0.0 }
            e.arm(ns(105.0))
            val results = drive(e, 30.0, from = 5.0, speed = launch(7.4, 4.0))
            assertEquals(1, results.size)
            assertEquals(target / 3.6 / 4.0, results[0].seconds, 0.06)
        }
    }

    @Test fun timesCorrectlyWithFastGps() {
        for (hz in listOf(2, 5, 10)) {
            val e = RunEngine(60)
            drive(e, 5.0, hz = hz) { 0.0 }
            e.arm(ns(105.0))
            val results = drive(e, 20.0, hz = hz, from = 5.0, speed = launch(7.4, 3.0))
            assertEquals(1, results.size)
            assertEquals(60 / 3.6 / 3.0, results[0].seconds, 0.06)
        }
    }

    @Test fun rollingStartTimesFromArmPress() {
        val e = RunEngine(60)
        drive(e, 5.0, speed = launch(3.0, 2.0)) // already moving ~4 m/s at arm time
        e.arm(ns(105.0))
        val results = drive(e, 20.0, from = 5.0, speed = launch(3.0, 2.0))
        assertEquals(1, results.size)
        // 60 km/h = 16.67 m/s; started at 2*(5-3)=4 m/s at arm time, so 6.33 s after arm.
        assertEquals((60 / 3.6 - 4.0) / 2.0, results[0].seconds, 0.15)
    }

    @Test fun rollingStartFromRecentPreviewSpeed() {
        val e = RunEngine(60)
        drive(e, 5.0, speed = launch(3.0, 2.0))
        e.arm(ns(105.0), rolling = true)
        val results = drive(e, 20.0, from = 5.0, speed = launch(3.0, 2.0))
        assertEquals(1, results.size)
        assertEquals((60 / 3.6 - 4.0) / 2.0, results[0].seconds, 0.15)
    }

    @Test fun sensorOnsetSetsStart() {
        val e = RunEngine(40)
        drive(e, 5.0) { 0.0 }
        e.arm(ns(105.0))
        var result: RunEngine.Result? = null
        for (i in 500..1500) {
            val t = i / 100.0
            e.onMotion(ns(100 + t), if (t >= 7.4) 3.0 else 0.0)
            if (i % 20 == 0) {
                e.onFix(RunEngine.Fix(ns(100 + t), launch(7.4, 3.0)(t), 5.0))?.let { result = it }
            }
        }
        assertNotNull(result)
        assertEquals(40 / 3.6 / 3.0, result!!.seconds, 0.06)
    }

    @Test fun gpsNoiseAndSingleSpikeDoNotStart() {
        val e = RunEngine()
        drive(e, 5.0) { 0.0 }
        e.arm(ns(105.0))
        drive(e, 20.0, from = 5.0) { t -> if (t.toInt() == 10) 2.0 else if (t.toInt() % 2 == 0) 0.6 else 0.0 }
        assertEquals(RunEngine.Phase.ARMED, e.phase)
    }

    @Test fun walkingDoesNotStart() {
        val e = RunEngine()
        drive(e, 5.0) { 0.0 }
        e.arm(ns(105.0))
        drive(e, 30.0, from = 5.0) { t -> if (t < 5) 0.0 else 1.6 }
        assertEquals(RunEngine.Phase.ARMED, e.phase)
    }

    @Test fun brakingCancelsRun() {
        val e = RunEngine(100)
        drive(e, 5.0) { 0.0 }
        e.arm(ns(105.0))
        val results = drive(e, 20.0, from = 5.0) { t -> if (t < 7) 0.0 else if (t < 12) (t - 7) * 3 else maxOf(0.0, 15 - (t - 12) * 5) }
        assertEquals(0, results.size)
    }

    @Test fun poorAccuracyNeverArms() {
        val e = RunEngine()
        drive(e, 10.0, accuracy = 50.0) { 0.0 }
        e.arm(ns(110.0))
        assertEquals(RunEngine.Phase.ARMED, e.phase)
    }

    @Test fun lostSignalCancelsRun() {
        val e = RunEngine(100)
        drive(e, 5.0) { 0.0 }
        e.arm(ns(105.0))
        drive(e, 9.0, from = 5.0, speed = launch(7.0, 3.0))
        assertEquals(RunEngine.Phase.RUNNING, e.phase)
        e.tick(ns(113.0))
        assertEquals(RunEngine.Phase.WAIT_STILL, e.phase)
        assertNotNull(e.message)
    }

    @Test fun autoRearmsForRepeatedRunsWithoutAnotherPress() {
        val e = RunEngine(40)
        drive(e, 5.0) { 0.0 }
        e.arm(ns(105.0))
        val one = { t: Double ->
            when {
                t < 7 -> 0.0
                t < 12 -> (t - 7) * 3
                t < 17 -> maxOf(0.0, 15 - (t - 12) * 4)
                else -> 0.0
            }
        }
        val results = drive(e, 55.0, from = 5.0) { t -> one(t % 30) }
        assertEquals(2, results.size)
        assertEquals(RunEngine.Phase.ARMED, e.phase)
    }

    @Test fun disarmStopsAutomaticTiming() {
        val e = RunEngine(40)
        drive(e, 5.0) { 0.0 }
        e.arm(ns(105.0))
        e.disarm()
        val results = drive(e, 30.0, from = 5.0, speed = launch(7.0, 3.0))
        assertEquals(0, results.size)
        assertEquals(RunEngine.Phase.IDLE, e.phase)
    }

    @Test fun duplicateTimestampIgnored() {
        val e = RunEngine()
        e.onFix(RunEngine.Fix(ns(1.0), 0.0, 5.0))
        assertNull(e.onFix(RunEngine.Fix(ns(1.0), 9.0, 5.0)))
        assertEquals(0.0, e.speed, 0.0)
    }

    @Test fun weakAccuracyFixesAreIgnored() {
        val e = RunEngine(40)
        drive(e, 5.0) { 0.0 }
        e.arm(ns(105.0))
        // 13 m is worse than the 12 m gate: fixes are dropped, so no launch is detected.
        val results = drive(e, 30.0, from = 5.0, accuracy = 13.0, speed = launch(7.4, 3.0))
        assertEquals(0, results.size)
        // After MAX_GAP_NS without a usable fix the engine reports the signal as lost and waits.
        assertEquals(RunEngine.Phase.WAIT_STILL, e.phase)
        assertTrue(e.message!!.contains("inaccurate"))
    }

    @Test fun looseSpeedAccuracyIsRejected() {
        val e = RunEngine(40)
        var i = 0
        fun feed(t: Double, sa: Double?) {
            e.onFix(RunEngine.Fix(ns(100 + t), launch(7.4, 3.0)(t), 5.0, sa))
        }
        while (i <= 50) { feed(i / 10.0, 1.5); i++ } // 0..5 s, no movement
        e.arm(ns(105.0))
        var result: RunEngine.Result? = null
        for (j in 51..250) {
            // 1.5 m/s speed accuracy is worse than the 1.0 m/s gate -> never accepted.
            result = e.onFix(RunEngine.Fix(ns(100 + j / 10.0), launch(7.4, 3.0)(j / 10.0), 5.0, 1.5)) ?: result
        }
        assertNull(result)
        assertEquals(RunEngine.Phase.ARMED, e.phase)
    }

    @Test fun goodSpeedAccuracyIsAccepted() {
        val e = RunEngine(40)
        var i = 0
        while (i <= 50) {
            e.onFix(RunEngine.Fix(ns(100 + i / 10.0), 0.0, 5.0, 0.3)); i++
        }
        e.arm(ns(105.0))
        var result: RunEngine.Result? = null
        for (j in 51..250) {
            result = e.onFix(RunEngine.Fix(ns(100 + j / 10.0), launch(7.4, 3.0)(j / 10.0), 5.0, 0.3)) ?: result
        }
        assertNotNull(result)
        assertEquals(40 / 3.6 / 3.0, result!!.seconds, 0.06)
    }

    @Test fun splitsAreInterpolatedBetweenFixes() {
        val e = RunEngine(100)
        drive(e, 5.0, hz = 5) { 0.0 }
        e.arm(ns(105.0))
        val results = drive(e, 25.0, hz = 5, from = 5.0, speed = launch(7.4, 3.0))
        assertEquals(1, results.size)
        val r = results[0]
        for (target in listOf(10, 20, 30, 40, 50, 60, 80, 100)) {
            val expected = target / 3.6 / 3.0
            val got = r.splits[target]
            assertNotNull("missing split $target", got)
            assertEquals("split $target", expected, got!!, 0.03)
        }
        assertEquals(r.seconds, r.splits.getValue(100), 1e-9)
    }

    @Test fun targetChangeRebuildsSplitTable() {
        val e = RunEngine(40)
        drive(e, 5.0) { 0.0 }
        e.arm(ns(105.0))
        e.targetKmh = 75
        val results = drive(e, 30.0, from = 5.0, speed = launch(7.4, 3.0))
        assertEquals(1, results.size)
        val r = results[0]
        assertEquals(75, r.targetKmh)
        assertEquals(r.seconds, r.splits.getValue(75), 1e-9)
        assertNotNull(r.splits[60])
        assertNotNull(r.splits[50])
    }

    @Test fun cleanFastRunIsValidWithHighQuality() {
        val e = RunEngine(60)
        drive(e, 5.0, hz = 5) { 0.0 }
        e.arm(ns(105.0))
        val results = drive(e, 25.0, hz = 5, from = 5.0, accuracy = 4.0, speed = launch(7.4, 3.0))
        assertEquals(1, results.size)
        val r = results[0]
        val q = r.quality
        assertEquals("VALID", q.label)
        assertEquals(100, q.score)
        assertEquals(4.0, q.avgAccuracyM, 0.0001)
        assertEquals(4.0, q.maxAccuracyM, 0.0001)
        assertEquals(5.0, q.avgHz, 0.2) // fixes were fed at 5 Hz
        assertTrue(q.samples >= 10)
        assertEquals(q.samples, r.rawSamples.size)
        assertEquals(0, q.gpsGaps)
        assertEquals("Good GPS quality", q.notes.first())
    }

    @Test fun weakSlowRunIsFlaggedAsCaution() {
        val e = RunEngine(40)
        drive(e, 5.0, accuracy = 11.0) { 0.0 }
        e.arm(ns(105.0))
        val results = drive(e, 30.0, from = 5.0, accuracy = 11.0, speed = launch(7.4, 3.0))
        assertEquals(1, results.size)
        val q = results[0].quality
        // 11 m accuracy (weak average + low-accuracy point) at 1 Hz loses 30 points.
        assertEquals("CAUTION", q.label)
        assertEquals(70, q.score)
        assertEquals(1.0, q.avgHz, 0.05)
        assertTrue(q.notes.any { it.contains("weak") })
    }

    @Test fun weakFixDuringRunIsSkippedButRunCompletes() {
        fun run(injectBad: Boolean): RunEngine.Result {
            val e = RunEngine(100)
            val out = mutableListOf<RunEngine.Result>()
            var i = 0
            while (i <= 50) {
                e.onFix(RunEngine.Fix(ns(100 + i / 5.0), 0.0, 5.0)); i++
            }
            e.arm(ns(105.0))
            for (j in 51..140) {
                val t = j / 5.0
                if (injectBad && j == 70) {
                    // One garbage fix (30 m accuracy) in the middle of the pull.
                    assertNull(e.onFix(RunEngine.Fix(ns(100 + t), 30.0, 30.0)))
                }
                e.onFix(RunEngine.Fix(ns(100 + t), launch(7.4, 3.0)(t), 5.0))?.let(out::add)
            }
            assertEquals(1, out.size)
            return out[0]
        }
        val clean = run(false)
        val withBad = run(true)
        assertEquals(clean.seconds, withBad.seconds, 1e-9)
        assertEquals(0, clean.quality.gpsGaps)
        assertEquals(1, withBad.quality.gpsGaps)
        assertEquals(95, withBad.quality.score)
        assertEquals(withBad.quality.samples, withBad.rawSamples.size)
        assertTrue(withBad.quality.notes.any { it.contains("Weak GPS points ignored (1)") })
    }

    @Test fun nonFiniteFixesAreRejected() {
        val e = RunEngine(40)
        e.onFix(RunEngine.Fix(ns(1.0), 0.0, Double.NaN))
        assertNull(e.lastFix)
        e.onFix(RunEngine.Fix(ns(2.0), Double.NaN, 5.0))
        assertNull(e.lastFix)
        e.onFix(RunEngine.Fix(ns(3.0), 0.0, 5.0, Double.NaN))
        assertNull(e.lastFix)
        e.onFix(RunEngine.Fix(ns(4.0), 0.0, 0.0))
        assertNull(e.lastFix)
        // A valid fix is accepted afterwards.
        e.onFix(RunEngine.Fix(ns(5.0), 0.0, 5.0))
        assertNotNull(e.lastFix)
    }
}

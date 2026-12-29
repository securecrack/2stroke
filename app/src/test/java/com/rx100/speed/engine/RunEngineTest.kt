package com.rx100.speed.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
}

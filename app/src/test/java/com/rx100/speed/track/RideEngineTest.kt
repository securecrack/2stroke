package com.rx100.speed.track

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.util.Random
import kotlin.math.cos

class RideEngineTest {
    private val lat0 = 12.97
    private val lon0 = 77.59
    private val t0 = 1_800_000_000_000L
    private val metresPerDegree = 111_195.0

    private fun fix(
        second: Int, north: Double, east: Double = 0.0, speed: Double? = 0.0, accuracy: Double = 5.0
    ) = GeoFix(
        t0 + second * 1000L,
        lat0 + north / metresPerDegree,
        lon0 + east / (metresPerDegree * cos(Math.toRadians(lat0))),
        accuracy, speed
    )

    /** Ride north at [v] m/s from [fromSecond] for [seconds]; returns the final position. */
    private fun ride(e: RideEngine, fromSecond: Int, seconds: Int, v: Double, north: Double): Double {
        var p = north
        for (i in 0 until seconds) {
            p += v
            e.onFix(fix(fromSecond + i, p, speed = v))
        }
        return p
    }

    private fun stand(e: RideEngine, fromSecond: Int, seconds: Int, north: Double) {
        for (i in 0 until seconds) e.onFix(fix(fromSecond + i, north, speed = 0.0))
    }

    @Test fun measuresDistanceMovingTimeAndSpeed() {
        val e = RideEngine()
        e.onFix(fix(0, 0.0))
        ride(e, 1, 600, 10.0, 0.0)
        val t = e.finish(t0 + 600_000)
        assertEquals(6000.0, t.distanceM, 20.0)
        assertEquals(600_000.0, t.movingMs.toDouble(), 3000.0)
        assertEquals(10.0, t.topSpeed, 0.01)
        assertEquals(10.0, t.distanceM / (t.movingMs / 1000.0), 0.1)
    }

    @Test fun driftWhileParkedCountsNothing() {
        val e = RideEngine()
        val r = Random(7)
        for (i in 0 until 1800) {
            // Position wanders within the reported accuracy, with small phantom speeds.
            e.onFix(fix(i, r.nextGaussian() * 4, r.nextGaussian() * 4, r.nextDouble() * 1.2, 8.0))
        }
        val t = e.finish(t0 + 1_800_000)
        assertEquals(0.0, t.distanceM, 0.0)
        assertEquals(0L, t.movingMs)
        assertEquals(0.0, t.topSpeed, 0.0)
    }

    @Test fun positionJumpAtStandstillIsIgnored() {
        val e = RideEngine()
        stand(e, 0, 10, 0.0)
        e.onFix(fix(10, 900.0, speed = 0.0))
        stand(e, 11, 10, 0.0)
        assertEquals(0.0, e.totals().distanceM, 0.0)
        assertTrue(e.totals().rejected >= 1)
    }

    @Test fun jumpWhileMovingIsNotCounted() {
        val e = RideEngine()
        e.onFix(fix(0, 0.0))
        var p = ride(e, 1, 100, 10.0, 0.0)
        e.onFix(fix(101, p + 2000, speed = 10.0))
        p += 10
        ride(e, 102, 100, 10.0, p)
        assertEquals(2010.0, e.finish(t0 + 201_000).distanceM, 40.0)
    }

    @Test fun speedSpikeDoesNotBecomeTopSpeed() {
        val e = RideEngine()
        e.onFix(fix(0, 0.0))
        var p = ride(e, 1, 30, 12.0, 0.0)
        p += 12
        e.onFix(fix(31, p, speed = 45.0))
        ride(e, 32, 30, 12.0, p)
        assertEquals(12.0, e.totals().topSpeed, 0.01)
    }

    @Test fun inaccurateFixesAreIgnored() {
        val e = RideEngine()
        e.onFix(fix(0, 0.0))
        e.onFix(fix(1, 500.0, speed = 30.0, accuracy = 80.0))
        assertEquals(0.0, e.totals().distanceM, 0.0)
        assertEquals(1, e.totals().rejected)
    }

    @Test fun autoPausesAfterFiveMinutesAndResumes() {
        val e = RideEngine()
        e.onFix(fix(0, 0.0))
        val p = ride(e, 1, 60, 10.0, 0.0)
        stand(e, 61, 299, p)
        assertEquals(Mode.RECORDING, e.mode)
        stand(e, 360, 10, p)
        assertEquals(Mode.AUTO_PAUSED, e.mode)
        stand(e, 370, 230, p)
        val after = ride(e, 600, 60, 10.0, p)
        assertEquals(Mode.RECORDING, e.mode)
        val t = e.finish(t0 + 660_000)
        assertEquals(after, t.distanceM, 30.0)
        assertEquals(120_000.0, t.movingMs.toDouble(), 8000.0)
        assertTrue("paused ${t.pausedMs}", t.pausedMs in 220_000..260_000)
    }

    @Test fun autoPauseCanBeSwitchedOff() {
        val e = RideEngine(autoPause = false)
        stand(e, 0, 900, 0.0)
        assertEquals(Mode.RECORDING, e.mode)
    }

    @Test fun badSignalDoesNotTriggerAutoPause() {
        val e = RideEngine()
        stand(e, 0, 5, 0.0)
        for (i in 5 until 900) e.onFix(fix(i, 0.0, accuracy = 100.0))
        assertEquals(Mode.RECORDING, e.mode)
    }

    @Test fun manualPauseExcludesDistance() {
        val e = RideEngine()
        e.onFix(fix(0, 0.0))
        var p = ride(e, 1, 60, 10.0, 0.0)
        e.pause(t0 + 61_000)
        p = ride(e, 61, 60, 10.0, p)
        assertEquals(Mode.MANUAL_PAUSED, e.mode)
        e.resume(t0 + 121_000)
        e.onFix(fix(121, p))
        ride(e, 122, 60, 10.0, p)
        val t = e.finish(t0 + 182_000)
        assertEquals(1200.0, t.distanceM, 30.0)
        assertEquals(60_000L, t.pausedMs)
    }

    @Test fun shortTunnelIsBridgedLongGapIsNot() {
        val e = RideEngine()
        e.onFix(fix(0, 0.0))
        var p = ride(e, 1, 60, 10.0, 0.0)
        p += 600 // 60 s without a fix
        e.onFix(fix(120, p, speed = 10.0))
        ride(e, 121, 60, 10.0, p)
        assertEquals(1800.0, e.totals().distanceM, 40.0)
        val before = e.totals().distanceM
        e.onFix(fix(4000, 50_000.0, speed = 10.0))
        assertEquals(before, e.totals().distanceM, 0.1)
    }

    @Test fun restoreContinuesTheSameRide() {
        val first = RideEngine()
        first.onFix(fix(0, 0.0))
        var lastSample: Sample? = null
        var p = 0.0
        for (i in 1..100) {
            p += 10
            first.onFix(fix(i, p, speed = 10.0)).lastOrNull()?.let { lastSample = it }
        }
        val second = RideEngine()
        second.restore(first.totals(), Mode.RECORDING, 0, lastSample)
        ride(second, 101, 100, 10.0, p)
        assertEquals(2000.0, second.finish(t0 + 201_000).distanceM, 50.0)
    }

    @Test fun noisyRideStaysWithinFivePercent() {
        val e = RideEngine()
        val r = Random(3)
        var ex = 0.0
        var ey = 0.0
        var p = 0.0
        e.onFix(fix(0, 0.0))
        for (i in 1..900) {
            p += 9.0
            // Real GPS error drifts slowly rather than jumping independently each second.
            ex = 0.9 * ex + r.nextGaussian() * 1.3
            ey = 0.9 * ey + r.nextGaussian() * 1.3
            e.onFix(fix(i, p + ex, ey, 9.0 + r.nextGaussian() * 0.2, 6.0))
        }
        assertEquals(8100.0, e.finish(t0 + 900_000).distanceM, 405.0)
    }

    @Test fun dailyTotalsAddEveryRideOfThatDate() {
        fun saved(id: Long, day: String, metres: Double, movingS: Long, top: Double) = Ride(
            id, day, t0, t0 + (movingS + 60) * 1000,
            Totals(distanceM = metres, movingMs = movingS * 1000, topSpeed = top)
        )
        val all = listOf(
            saved(1, "2026-12-21", 5000.0, 600, 15.0),
            saved(2, "2026-12-23", 3000.0, 300, 18.0),
            saved(3, "2026-12-23", 7000.0, 700, 22.0),
            saved(4, "2026-11-30", 1000.0, 100, 9.0)
        )
        val day = Stats.summarize(Stats.inPeriod(all, LocalDate.parse("2026-12-23"), Period.DAY))
        assertEquals(2, day.rides)
        assertEquals(10_000.0, day.distanceM, 0.0)
        assertEquals(1_120_000L, day.elapsedMs)
        assertEquals(1_000_000L, day.movingMs)
        assertEquals(10.0, day.averageSpeed, 0.0001)
        assertEquals(22.0, day.topSpeed, 0.0)

        val date = LocalDate.parse("2026-12-23") // Wednesday
        assertEquals(15_000.0, Stats.summarize(Stats.inPeriod(all, date, Period.WEEK)).distanceM, 0.0)
        assertEquals(15_000.0, Stats.summarize(Stats.inPeriod(all, date, Period.MONTH)).distanceM, 0.0)
        val months = Stats.buckets(all, Period.MONTH, date, 3)
        assertEquals(listOf(0.0, 1000.0, 15_000.0), months.map { it.summary.distanceM })
    }
}

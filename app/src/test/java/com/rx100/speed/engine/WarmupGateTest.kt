package com.rx100.speed.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WarmupGateTest {
    private fun ns(s: Double) = (s * 1e9).toLong()
    private fun fix(t: Double, acc: Double = 5.0, sa: Double? = 0.3) =
        RunEngine.Fix(ns(t), 0.0, acc, sa)

    @Test fun needsFourGoodFixesOverTime() {
        val g = WarmupGate()
        assertFalse(g.onFix(fix(0.0)))
        assertFalse(g.onFix(fix(0.5)))
        assertFalse(g.onFix(fix(1.0)))
        assertFalse(g.onFix(fix(1.5))) // 4 fixes but span only 1.5 s < 2.5 s
        assertFalse(g.ready)
        assertFalse(g.onFix(fix(2.0))) // span 2.0 s < 2.5 s
        assertTrue(g.onFix(fix(2.6)))  // span 2.6 s, 6 fixes -> ready
        assertEquals("GPS locked - ready", g.reason)
        assertTrue(g.hz > 1.5)
        assertEquals(1.0, g.progress, 0.0001)
    }

    @Test fun lowSatellitesBlockReadiness() {
        val g = WarmupGate()
        g.onGnss(used = 2, visible = 12)
        for (i in 0..8) g.onFix(fix(i.toDouble()))
        assertFalse(g.ready)
        assertEquals(2, g.satsUsed)
        assertEquals(12, g.satsVisible)
        assertTrue(g.reason.contains("satellites"))
        g.onGnss(used = 7, visible = 12)
        assertTrue(g.ready)
    }

    @Test fun weakFixInWindowBlocksUntilItAgesOut() {
        val g = WarmupGate()
        for (i in 0..5) g.onFix(fix(i.toDouble()))
        assertTrue(g.ready)
        assertFalse(g.onFix(fix(6.0, acc = 15.0)))
        assertFalse(g.ready)
        assertTrue(g.reason.contains("Weak GPS"))
        // Feed good fixes at 1 Hz until the bad one falls out of the 5 s window.
        for (i in 7..12) g.onFix(fix(i.toDouble()))
        assertTrue(g.ready)
    }

    @Test fun speedAccuracyTooLooseBlocksReadiness() {
        val g = WarmupGate()
        for (i in 0..6) g.onFix(fix(i.toDouble(), sa = 1.4))
        assertFalse(g.ready)
        assertTrue(g.reason.contains("Speed accuracy"))
    }

    @Test fun outOfOrderAndInvalidFixesIgnored() {
        val g = WarmupGate()
        for (i in 0..3) g.onFix(fix(i.toDouble()))
        val before = g.goodCount
        g.onFix(fix(1.5))
        g.onFix(RunEngine.Fix(ns(10.0), 0.0, Double.NaN, 0.3))
        assertEquals(before, g.goodCount)
    }

    @Test fun resetClearsState() {
        val g = WarmupGate()
        g.onGnss(6, 14)
        for (i in 0..5) g.onFix(fix(i.toDouble()))
        assertTrue(g.ready)
        g.reset()
        assertFalse(g.ready)
        assertEquals(0.0, g.progress, 0.0001)
        assertEquals(null, g.satsUsed)
    }

    @Test fun progressGrowsBeforeReady() {
        val g = WarmupGate()
        g.onGnss(6, 14)
        g.onFix(fix(0.0))
        val p1 = g.progress
        g.onFix(fix(1.0))
        g.onFix(fix(2.0))
        assertTrue(g.progress > p1)
        assertTrue(g.progress < 1.0)
    }
}

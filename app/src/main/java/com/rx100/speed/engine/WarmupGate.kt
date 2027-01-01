package com.rx100.speed.engine

import java.util.Locale
import kotlin.math.min

/**
 * GPS warm-up / stability gate. A run is only armed after the receiver has delivered a
 * consecutive burst of accurate, low-speed-accuracy fixes at a usable rate (and enough
 * satellites when GNSS status is available). Pure Kotlin so it is unit tested.
 */
class WarmupGate(
    private val windowNs: Long = 5_000_000_000L,
    private val minFixes: Int = 4,
    private val minSpanNs: Long = 2_500_000_000L,
    private val maxAccuracyM: Double = 10.0,
    private val maxSpeedAccuracy: Double = 1.0,
    private val minHz: Double = 0.8,
    private val minSats: Int = 4
) {
    private data class Entry(val timeNs: Long, val accuracyM: Double, val speedAccuracy: Double?)

    private val recent = ArrayDeque<Entry>()

    var satsUsed: Int? = null
        private set
    var satsVisible: Int? = null
        private set
    var hasGnss: Boolean = false
        private set
    var ready: Boolean = false
        private set
    var reason: String = "Waiting for GPS"
        private set
    var hz: Double = 0.0
        private set
    var goodCount: Int = 0
        private set

    /** 0..1 warm-up progress for the signal panel. */
    var progress: Double = 0.0
        private set

    fun reset() {
        recent.clear()
        satsUsed = null; satsVisible = null; hasGnss = false
        ready = false; reason = "Waiting for GPS"; hz = 0.0; goodCount = 0; progress = 0.0
    }

    fun onGnss(used: Int, visible: Int) {
        hasGnss = true
        satsUsed = used
        satsVisible = visible
        evaluate()
    }

    fun onFix(fix: RunEngine.Fix): Boolean {
        if (!fix.accuracyM.isFinite() || fix.speed < 0 || fix.speed.isNaN()) return ready
        // Reject out-of-order fixes so the rolling window stays consistent.
        val last = recent.lastOrNull()
        if (last != null && fix.timeNs <= last.timeNs) return ready
        recent.addLast(Entry(fix.timeNs, fix.accuracyM, fix.speedAccuracy))
        // Drop outdated fixes; any bad fix in the window blocks readiness.
        while (recent.isNotEmpty() && fix.timeNs - recent.first().timeNs > windowNs) recent.removeFirst()
        evaluate()
        return ready
    }

    private fun evaluate() {
        val good = recent.filter { e ->
            e.accuracyM > 0 && e.accuracyM <= maxAccuracyM &&
                (e.speedAccuracy == null || (e.speedAccuracy.isFinite() && e.speedAccuracy in 0.0..maxSpeedAccuracy))
        }
        goodCount = good.size
        val spanNs = if (good.size >= 2) good.last().timeNs - good.first().timeNs else 0L
        hz = if (spanNs > 0) (good.size - 1) / (spanNs / 1e9) else 0.0

        // Progress: fixes, time span, rate and satellites each contribute.
        val pFixes = min(1.0, good.size.toDouble() / minFixes)
        val pSpan = min(1.0, spanNs.toDouble() / minSpanNs)
        val pHz = min(1.0, hz / minHz)
        val pSats = if (hasGnss) min(1.0, (satsUsed ?: 0).toDouble() / minSats) else 1.0
        progress = min(1.0, (pFixes + pSpan + pHz + pSats) / 4.0)

        val weakSa = recent.any { it.speedAccuracy != null && (!it.speedAccuracy.isFinite() || it.speedAccuracy > maxSpeedAccuracy) }
        val weakAccEntry = recent.lastOrNull { it.accuracyM <= 0.0 || it.accuracyM > maxAccuracyM }
        val failReason: String? = when {
            weakSa -> "Speed accuracy too loose"
            weakAccEntry != null -> "Weak GPS (+/-%.0f m)".format(Locale.US, maxOf(0.0, weakAccEntry.accuracyM))
            good.size < minFixes -> "Warming up GPS (%d/%d fixes)".format(Locale.US, good.size, minFixes)
            spanNs < minSpanNs -> "Stabilising GPS - hold still"
            hz < minHz -> "Low GPS rate (%.1f Hz)".format(Locale.US, hz)
            hasGnss && (satsUsed ?: 0) < minSats -> "Waiting for satellites (%d/%d)".format(Locale.US, satsUsed ?: 0, minSats)
            else -> null
        }
        if (failReason == null) {
            ready = true
            progress = 1.0
            reason = "GPS locked - ready"
        } else {
            ready = false
            reason = failReason
        }
    }
}

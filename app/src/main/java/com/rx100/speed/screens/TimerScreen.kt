package com.rx100.speed.screens

import android.app.AlertDialog
import android.graphics.Color
import android.location.Location
import android.os.SystemClock
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.rx100.speed.GnssSource
import com.rx100.speed.LocationSource
import com.rx100.speed.MainActivity
import com.rx100.speed.R
import com.rx100.speed.Vehicle
import com.rx100.speed.engine.RunEngine
import com.rx100.speed.engine.TimerService
import com.rx100.speed.engine.WarmupGate
import com.rx100.speed.track.TrackingService
import com.rx100.speed.ui.Fmt
import com.rx100.speed.ui.LineBarView
import com.rx100.speed.ui.MeterView
import com.rx100.speed.ui.Palette
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/**
 * Automatic launch speed test. Press START once; the clock starts only when the vehicle actually
 * moves, and the engine automatically re-arms after each completed run.
 */
class TimerScreen(host: MainActivity) : Screen(host) {
    private val history = host.history
    private val locations = LocationSource(host, ::onPreviewLocation, intervalMs = 200L)
    private var previewGnss: GnssSource? = null
    private var previewGate = WarmupGate()
    private var previewSpeedAccuracy: Double? = null
    private var lastFixPillKey = ""

    private val statusPill = ui.pill("READY", Palette.blueSoft, Palette.blue)
    private val fixPill = ui.pill("NO FIX", Palette.orangeSoft, Palette.orangeDark)
    private val satsTile = ui.Tile("SATS USED/VIS")
    private val fixTile = ui.Tile("FIX ± M")
    private val rateTile = ui.Tile("RATE HZ")
    private val accTile = ui.Tile("SPD ACC M/S")
    private val warmBar = LineBarView(host)
    private val warmText = ui.label("Waiting for GPS", 11f, Palette.muted, bold = false, gravity = Gravity.START)
    private val gauge = MeterView(host)
    private val timerText = ui.label("0.00 s", 44f, Palette.orangeDark)
    private val targetLabel = ui.label("", 13f, Palette.muted)
    private val maxTile = ui.Tile("MAX KM/H", "0")
    private val accelTile = ui.Tile("ACCEL · M/S²", "0.0")
    private val peakTile = ui.Tile("PEAK · M/S²", "0.0")
    private val bestTile = ui.Tile("BEST · S", "—")
    private val kmTile = ui.Tile("KM COVERED", "0.00")
    private val startButton = ui.button("▶  START SPEED TEST", Palette.orange, Color.WHITE, 16f) { toggle() }
    private val kmButton = ui.button("▶  START LONG RIDE · KM COUNTER", Palette.blue, Color.WHITE, 16f) { toggleKm() }
    private val historyButton = ui.button("RUN HISTORY", Palette.surface, Palette.ink, 13f) { showHistory() }
    private val mapButton = ui.button("VIEW ON MAP", Palette.surface, Palette.ink, 13f) { host.showTab(4) }
    private val fixButton = ui.button("", Palette.orange, Color.WHITE) { host.openFix() }
    private val vehicleChips = mapOf(
        Vehicle.BIKE to ui.chip("BIKE", true, R.drawable.ic_bike) { host.setVehicle(Vehicle.BIKE) },
        Vehicle.CAR to ui.chip("CAR", false, R.drawable.ic_car) { host.setVehicle(Vehicle.CAR) }
    )
    private val presetButtons = mutableMapOf<Int, TextView>()
    private val customChip = ui.chip("CUSTOM", false) { askCustomTarget() }
    private val resultView = ui.column()

    private var targetKmh = if (history.vehicle == Vehicle.BIKE) 40 else 60
    private var customSelected = false
    private var previewStarted = false
    private var previewSpeedKmh = 0.0
    private var lastAccuracy: Float? = null
    private var lastResultSeq = 0
    private var shownSpeed = 0.0
    private var lastPhase: RunEngine.Phase? = null
    private var lastPillBg = 0
    private var lastPillFg = 0
    private var lastStartBg = 0
    private var lastKmBg = 0
    private var lastSavedKm = 0.0

    override val view: View

    init {
        // Start with the saved preset if it belongs to the current vehicle; otherwise its default.
        val defaults = history.vehicle.presets
        if (history.preset in defaults) targetKmh = history.preset
        else if (history.preset != history.customTarget) {
            targetKmh = history.preset.coerceIn(RunEngine.MIN_TARGET_KMH, RunEngine.MAX_TARGET_KMH)
            customSelected = true
        }
        lastResultSeq = TimerService.live?.resultSeq ?: 0

        val page = ui.column()
        ui.add(page, ui.title("SPEED TEST", "Retro analog meter · timing starts when you move"))

        // GNSS signal panel: satellites, fix accuracy, rate, speed accuracy and warm-up gate.
        val gpsCard = ui.card()
        val gnssHeader = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        gnssHeader.addView(ui.label("GNSS SIGNAL", 11f, Palette.muted, gravity = Gravity.START).apply { letterSpacing = 0.16f },
            LinearLayout.LayoutParams(0, -2, 1f))
        gnssHeader.addView(fixPill)
        gpsCard.addView(gnssHeader)
        gpsCard.addView(ui.row(satsTile.view, fixTile.view, rateTile.view, accTile.view))
        ui.add(gpsCard, warmBar, top = 6, height = ui.dp(6))
        ui.add(gpsCard, warmText, top = 6)
        ui.add(page, gpsCard, top = 8)

        ui.add(page, ui.section("VEHICLE"))
        ui.add(page, ui.row(*vehicleChips.values.toTypedArray()))
        vehicleChips.forEach { (v, b) -> ui.select(b, v == history.vehicle) }

        ui.add(page, ui.section("SPEED TESTS · TAP A TARGET"))
        val chips = ui.rowFixed(*(defaults.map { kmh ->
            ui.chip("0–$kmh", kmh == targetKmh && !customSelected) {
                selectTarget(kmh, false)
            }.also { presetButtons[kmh] = it }
        } + customChip).toTypedArray(), height = ui.dp(46))
        ui.add(page, chips)

        // Both START buttons sit above the meter so they are always visible without scrolling.
        ui.add(page, ui.label("TWO SEPARATE STARTS", 12f, Palette.orangeDark, gravity = Gravity.START), top = 8)
        ui.add(page, startButton, top = 4, height = ui.dp(60))
        ui.add(page, kmButton, top = 6, height = ui.dp(60))
        ui.add(page, ui.row(bestTile.view, kmTile.view), top = 6)
        ui.add(page, fixButton, top = 8)

        val hero = ui.card(border = false)
        hero.addView(statusPill)
        val gaugeWrap = FrameLayout(host)
        gauge.setMode(history.meterMode)
        gaugeWrap.addView(gauge, FrameLayout.LayoutParams(ui.dp(280), ui.dp(260)).apply {
            gravity = Gravity.CENTER
        })
        hero.addView(gaugeWrap, LinearLayout.LayoutParams(-1, ui.dp(260)))
        ui.add(hero, timerText)
        ui.add(hero, targetLabel, top = 2)
        ui.add(page, hero, top = 8)

        ui.add(page, ui.row(maxTile.view, accelTile.view, peakTile.view), top = 6)
        ui.add(page, ui.row(historyButton, mapButton), top = 2)

        ui.add(page, ui.card().apply {
            addView(ui.label("HOW IT WORKS", 12f, Palette.orangeDark, gravity = Gravity.START))
            addView(ui.label(
                "1. START SPEED TEST only arms the sensors — the clock does NOT start when you\n" +
                    "   press it. Timing begins only when the bike actually starts moving.\n" +
                    "2. Choose a target (0–40/50/60/100 or CUSTOM); each finished run is saved and\n" +
                    "   the next run re-arms itself automatically.\n" +
                    "3. START LONG RIDE · KM COUNTER is separate: it records how many km you ride,\n" +
                    "   saves the ride to your history and shows it on the MAP tab.\n" +
                    "4. Both work with the screen locked. Press the matching STOP button to finish.",
                13f, Palette.muted, bold = false, gravity = Gravity.START
            ).apply { setPadding(0, ui.dp(6), 0, 0) })
        }, top = 12)

        ui.add(page, ui.label(
            "GPS times are estimates. Use only on a closed course or private road. " +
                "Mount your phone securely and never look at the screen while riding.",
            12f, Palette.muted, bold = false
        ), top = 12)

        resultView.apply {
            gravity = Gravity.CENTER
            setBackgroundColor(Palette.bg)
            setPadding(ui.dp(22), ui.dp(22), ui.dp(22), ui.dp(22))
            visibility = View.GONE
            isClickable = true
            setOnClickListener { visibility = View.GONE }
        }
        view = FrameLayout(host).apply {
            addView(ui.scroll(page))
            addView(resultView, FrameLayout.LayoutParams(-1, -1))
        }
        render()
    }

    override fun onShow() {
        updateTracking()
        host.background {
            lastSavedKm = host.db.completed().maxByOrNull { it.startMs }?.distanceM ?: 0.0
        }
        // If a target was reached while another tab was open, show its result now.
        consumeResult()
        render()
    }

    override fun onMeterModeChanged() {
        gauge.setMode(history.meterMode)
    }

    override fun onHide() {
        stopPreview()
    }

    override fun onTick() {
        updateTracking()
        TimerService.error?.let { TimerService.error = null; host.message(it) }
        consumeResult()
        render()
    }

    /** Show the result popup once for each newly reached target, even if another tab was open. */
    private fun consumeResult() {
        val snap = TimerService.live ?: return
        if (snap.resultSeq > lastResultSeq) {
            lastResultSeq = snap.resultSeq
            snap.lastResult?.let { showResult(it) }
        }
    }

    override fun onBack(): Boolean {
        if (resultView.visibility != View.VISIBLE) return false
        resultView.visibility = View.GONE
        return true
    }

    private fun updateTracking() {
        val active = TimerService.live != null
        if (!active && !previewStarted && host.hasPermission() && host.gpsEnabled()) {
            startPreview()
        } else if (active && previewStarted) {
            stopPreview()
        } else if (previewStarted && (!host.hasPermission() || !host.gpsEnabled())) {
            stopPreview()
        }
    }

    /** Live GNSS panel + warm-up preview while no speed test is running. */
    private fun startPreview() {
        previewStarted = true
        previewGate = WarmupGate()
        locations.start()
        previewGnss = GnssSource(host, { used, visible -> previewGate.onGnss(used, visible) }).also { it.start() }
    }

    private fun stopPreview() {
        previewStarted = false
        locations.stop()
        previewGnss?.stop()
        previewGnss = null
        previewSpeedKmh = 0.0
        lastAccuracy = null
        previewSpeedAccuracy = null
        previewGate.reset()
        shownSpeed = 0.0
    }

    private fun onPreviewLocation(location: Location) {
        if (!location.hasSpeed() || !location.hasAccuracy()) return
        lastAccuracy = location.accuracy
        previewSpeedAccuracy = if (location.hasSpeedAccuracy()) location.speedAccuracyMetersPerSecond.toDouble() else null
        if (location.speed > RunEngine.STILL_SPEED) {
            previewSpeedKmh = location.speed * 3.6
        } else previewSpeedKmh = 0.0
        TimerService.lastSpeed = previewSpeedKmh / 3.6
        previewGate.onFix(
            RunEngine.Fix(
                location.elapsedRealtimeNanos,
                location.speed.toDouble(),
                location.accuracy.toDouble(),
                previewSpeedAccuracy
            )
        )
    }

    private fun toggle() {
        if (TimerService.live != null) {
            try {
                TimerService.send(host, TimerService.ACTION_DISARM)
            } catch (e: Exception) {
                host.message("Could not stop the speed test: ${e.message}")
            }
        } else {
            if (!host.hasPermission() || !host.gpsEnabled()) {
                host.openFix()
                return
            }
            try {
                TimerService.send(host, TimerService.ACTION_ARM, targetKmh)
            } catch (e: Exception) {
                host.message("Android would not start the speed test: ${e.message}")
            }
        }
        render()
    }

    /** Separate start/stop for the km counter; saves a ride so distance appears in history and map. */
    private fun toggleKm() {
        if (TrackingService.live != null) {
            host.command(TrackingService.ACTION_STOP)
        } else {
            host.startRide()
        }
        render()
    }

    private fun selectTarget(kmh: Int, custom: Boolean) {
        targetKmh = kmh.coerceIn(RunEngine.MIN_TARGET_KMH, RunEngine.MAX_TARGET_KMH)
        customSelected = custom
        if (!custom) {
            history.preset = targetKmh
        }
        if (TimerService.live != null) {
            try {
                TimerService.send(host, TimerService.ACTION_TARGET, targetKmh)
            } catch (_: Exception) { /* keep UI state */ }
        }
        styleTargets()
        render()
    }

    private fun styleTargets() {
        presetButtons.forEach { (kmh, button) -> ui.select(button, !customSelected && kmh == targetKmh) }
        customChip.setTextIfChanged(if (customSelected) "0–$targetKmh" else "CUSTOM")
        ui.select(customChip, customSelected)
    }

    private fun askCustomTarget() {
        val input = EditText(host).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = "10 – ${RunEngine.MAX_TARGET_KMH}"
            setText(history.customTarget.toString())
            setSelection(text.length)
        }
        val pad = ui.dp(20)
        AlertDialog.Builder(host)
            .setTitle("Set your own target speed")
            .setMessage("Enter target speed in km/h (10–${RunEngine.MAX_TARGET_KMH})")
            .setView(input.apply { setPadding(pad, ui.dp(8), pad, ui.dp(8)) })
            .setPositiveButton("Set") { _, _ ->
                val value = input.text.toString().toIntOrNull()
                if (value == null || value !in RunEngine.MIN_TARGET_KMH..RunEngine.MAX_TARGET_KMH) {
                    host.message("Enter a speed between ${RunEngine.MIN_TARGET_KMH} and ${RunEngine.MAX_TARGET_KMH} km/h")
                } else {
                    history.customTarget = value
                    selectTarget(value, true)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun render() {
        val snap = TimerService.live
        val permitted = host.hasPermission()
        val enabled = host.gpsEnabled()
        val phase = snap?.phase ?: RunEngine.Phase.IDLE

        fixButton.visibility = if (permitted && enabled) View.GONE else View.VISIBLE
        fixButton.setTextIfChanged(if (!permitted) "ALLOW PRECISE LOCATION" else "TURN ON LOCATION")

        // ---- GNSS signal panel + warm-up gate ----
        val satsUsed = if (snap != null) snap.satsUsed else previewGate.satsUsed
        val satsVisible = if (snap != null) snap.satsVisible else previewGate.satsVisible
        val accuracy: Double? = if (snap != null) snap.accuracyM else lastAccuracy?.toDouble()
        val speedAcc = if (snap != null) snap.speedAccuracy else previewSpeedAccuracy
        val hz = if (snap != null) snap.avgHz else previewGate.hz
        val ready = if (snap != null) snap.warmupReady else previewGate.ready
        val progress = if (snap != null) snap.warmupProgress else previewGate.progress
        val reason = when {
            !permitted -> "Precise location permission needed"
            !enabled -> "Location is turned off"
            else -> if (snap != null) snap.warmupReason else previewGate.reason
        }
        satsTile.value.setTextIfChanged(if (satsUsed != null) "$satsUsed/${satsVisible ?: 0}" else "--")
        fixTile.value.setTextIfChanged(accuracy?.let { "%.1f".format(Locale.US, it) } ?: "--")
        rateTile.value.setTextIfChanged(if (hz > 0.0) "%.1f".format(Locale.US, hz) else "--")
        accTile.value.setTextIfChanged(speedAcc?.let { "%.2f".format(Locale.US, it) } ?: "--")

        val (fixText, fixBg, fixFg) = when {
            !permitted -> Triple("NO ACCESS", Palette.redSoft, Palette.red)
            !enabled -> Triple("GPS OFF", Palette.redSoft, Palette.red)
            accuracy == null -> Triple("SEARCHING", Palette.orangeSoft, Palette.orangeDark)
            accuracy > RunEngine.MAX_ACCURACY_M -> Triple("WEAK FIX", Palette.redSoft, Palette.red)
            !ready -> Triple("WARMING UP", Palette.orangeSoft, Palette.orangeDark)
            else -> Triple("LOCKED", Palette.greenSoft, Palette.green)
        }
        fixPill.setTextIfChanged(fixText)
        val fixKey = "$fixBg|$fixFg"
        if (fixKey != lastFixPillKey) {
            lastFixPillKey = fixKey
            fixPill.background = ui.box(fixBg, 12, fixFg, 1)
            fixPill.setTextColor(fixFg)
        }
        warmBar.set(if (!permitted || !enabled) 0.0 else progress, if (ready) Palette.green else Palette.orange)
        warmText.setTextIfChanged(reason)

        val (pillText, pillBg, pillFg) = when {
            !permitted || !enabled -> Triple("GPS REQUIRED", Palette.redSoft, Palette.red)
            snap != null && !snap.warmupReady && phase != RunEngine.Phase.RUNNING ->
                Triple("WARMING UP GPS", Palette.orangeSoft, Palette.orangeDark)
            phase == RunEngine.Phase.RUNNING -> Triple("● TIMING LAUNCH", Palette.greenSoft, Palette.green)
            phase == RunEngine.Phase.ARMED -> Triple("● ARMED · WAIT FOR MOVEMENT", Palette.greenSoft, Palette.green)
            phase == RunEngine.Phase.WAIT_STILL -> Triple("RE-ARMING · COME TO A STOP", Palette.blueSoft, Palette.blue)
            snap?.message != null -> Triple("RE-ARMING", Palette.orangeSoft, Palette.orangeDark)
            else -> Triple("READY · ARM SPEED TEST", Palette.blueSoft, Palette.blue)
        }
        statusPill.setTextIfChanged(pillText)
        if (pillBg != lastPillBg || pillFg != lastPillFg) {
            lastPillBg = pillBg; lastPillFg = pillFg
            statusPill.background = ui.box(pillBg, 20)
            statusPill.setTextColor(pillFg)
        }

        val speed = snap?.speedKmh ?: previewSpeedKmh
        shownSpeed += (speed - shownSpeed) * 0.35
        if (kotlin.math.abs(speed - shownSpeed) < 0.05) shownSpeed = speed
        val target = snap?.targetKmh ?: targetKmh
        gauge.setSpeed(
            shownSpeed, target, history.vehicle.maxGaugeKmh, "km/h",
            when {
                snap != null && !snap.warmupReady && phase != RunEngine.Phase.RUNNING -> "WARMING UP GPS"
                phase == RunEngine.Phase.RUNNING -> "TARGET 0–$target"
                phase == RunEngine.Phase.ARMED -> "WAITING FOR LAUNCH"
                phase == RunEngine.Phase.WAIT_STILL -> "STOP TO RE-ARM"
                else -> "AUTO START ENABLED"
            }
        )

        timerText.setTextIfChanged("%.2f s".format(Locale.US, snap?.elapsedSeconds ?: 0.0))
        targetLabel.setTextIfChanged(
            if (snap != null && !snap.warmupReady) "WAITING FOR STABLE GPS BEFORE ARMING"
            else "0–$target KM/H  ·  ${history.vehicle.label}"
        )
        maxTile.value.setTextIfChanged("%.0f".format(Locale.US, snap?.maxKmh ?: 0.0))
        accelTile.value.setTextIfChanged("%.1f".format(Locale.US, snap?.accel ?: 0.0))
        peakTile.value.setTextIfChanged("%.1f".format(Locale.US, snap?.peakAccel ?: 0.0))
        val best = history.bestByTarget()[target]?.result?.seconds
        bestTile.value.setTextIfChanged(best?.let { "%.2f".format(Locale.US, it) } ?: "—")

        val active = snap != null
        val kmLive = TrackingService.live
        kmTile.value.setTextIfChanged(Fmt.km(kmLive?.totals?.distanceM ?: lastSavedKm, 2))
        startButton.setTextIfChanged(if (active) "■  STOP SPEED TEST" else "▶  START SPEED TEST (0–$target)")
        val startBg = if (active) Palette.red else Palette.orange
        if (startBg != lastStartBg) {
            lastStartBg = startBg
            startButton.background = ui.box(startBg, 16)
        }
        kmButton.setTextIfChanged(if (kmLive != null) "■  STOP LONG RIDE · KM COUNTER" else "▶  START LONG RIDE · KM COUNTER")
        val kmBg = if (kmLive != null) Palette.red else Palette.blue
        if (kmBg != lastKmBg) {
            lastKmBg = kmBg
            kmButton.background = ui.box(kmBg, 16)
        }
        styleTargets()
        if (lastPhase != phase) {
            lastPhase = phase
            if (phase == RunEngine.Phase.RUNNING) resultView.visibility = View.GONE
        }
        host.keepAwake(active || kmLive != null || snap?.phase == RunEngine.Phase.RUNNING)
    }

    private fun showResult(r: RunEngine.Result) {
        timerText.text = "%.2f s".format(Locale.US, r.seconds)
        val best = history.bestByTarget()[r.targetKmh]?.result?.seconds
        resultView.removeAllViews()
        fun line(text: String, size: Float, color: Int, bold: Boolean = true) =
            resultView.addView(ui.label(text, size, color, bold = bold), LinearLayout.LayoutParams(-1, -2))
        line("TARGET REACHED", 14f, Palette.orangeDark)
        line("0–${r.targetKmh} KM/H  ·  ${history.vehicle.label}", 22f, Palette.ink)
        line("TOOK", 13f, Palette.muted)
        line("%.2f s".format(Locale.US, r.seconds), 72f, Palette.orange)
        line("SECONDS TO REACH ${r.targetKmh} KM/H (GPS estimate)", 13f, Palette.muted)

        // GPS quality summary: was this run trustworthy?
        val q = r.quality
        val qColor = when (q.label) {
            "VALID" -> Palette.green
            "CAUTION" -> Palette.orangeDark
            else -> Palette.red
        }
        line("GPS QUALITY: ${q.label}  ·  ${q.score}/100", 15f, qColor)
        if (q.samples > 0) {
            line(
                "%.1f Hz  ·  avg ±%.1f m  ·  max ±%.1f m  ·  %d samples%s".format(
                    Locale.US, q.avgHz, q.avgAccuracyM, q.maxAccuracyM, q.samples,
                    if (q.gpsGaps > 0) "  ·  ${q.gpsGaps} weak point(s) skipped" else ""
                ),
                12f, Palette.muted, bold = false
            )
        }
        val splitLine = r.splits.entries
            .filter { it.key < r.targetKmh && it.value > 0.0 }
            .joinToString("   ") { "0–${it.key}: %.2f s".format(Locale.US, it.value) }
        if (splitLine.isNotEmpty()) line("Splits  $splitLine", 13f, Palette.ink, bold = false)
        q.notes.firstOrNull { it != "Good GPS quality" }?.let { line(it, 12f, Palette.muted, bold = false) }

        line("Max speed  %.1f km/h   ·   Peak acceleration  %.1f m/s²"
            .format(Locale.US, r.maxKmh, r.peakAccel), 15f, Palette.ink)
        if (best != null) line("Best for 0–${r.targetKmh}:  %.2f s".format(Locale.US, best), 15f, Palette.green)
        line("SAVED TO RUN HISTORY · RE-ARMING AUTOMATICALLY", 13f, Palette.green)
        resultView.addView(ui.button("VIEW SAVED RUNS", Palette.surface, Palette.ink, 13f) {
            resultView.visibility = View.GONE
            showHistory()
        }.apply { setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10)) },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(12) })
        line("Tap outside to close. Stop and launch again for another run.", 12f, Palette.muted)
        resultView.visibility = View.VISIBLE
    }

    private fun showHistory() {
        val format = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
        val runs = history.all()
        val best = history.bestByTarget().entries.joinToString("\n") { (target, run) ->
            "Best 0–$target (${run.vehicle.label}):  %.2f s".format(Locale.US, run.result.seconds)
        }
        val text = if (runs.isEmpty()) "No runs saved yet." else best + "\n\n" + runs.take(40).joinToString("\n\n") {
            val r = it.result
            val q = r.quality
            val qText = if (q.samples > 0) "\nGPS ${q.label}  ·  %.1f Hz  ·  avg ±%.1f m".format(Locale.US, q.avgHz, q.avgAccuracyM) else ""
            "${format.format(Date(it.dateMs))}  ·  ${it.vehicle.label}$qText\n0–${r.targetKmh} km/h:  %.2f s\nMax %.1f km/h  ·  Peak %.1f m/s²"
                .format(Locale.US, r.seconds, r.maxKmh, r.peakAccel)
        }
        AlertDialog.Builder(host)
            .setTitle("Run history")
            .setMessage(text)
            .setPositiveButton("Close", null)
            .setNegativeButton("Clear all") { _, _ ->
                AlertDialog.Builder(host)
                    .setMessage("Delete all saved speed tests?")
                    .setPositiveButton("Delete") { _, _ -> history.clear() }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
            .show()
    }
}

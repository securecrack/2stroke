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
import com.rx100.speed.LocationSource
import com.rx100.speed.MainActivity
import com.rx100.speed.R
import com.rx100.speed.Vehicle
import com.rx100.speed.engine.RunEngine
import com.rx100.speed.engine.TimerService
import com.rx100.speed.track.TrackingService
import com.rx100.speed.ui.Fmt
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
    private val locations = LocationSource(host, ::onPreviewLocation, intervalMs = 300L)

    private val gpsText = ui.label("", 12f, Palette.orangeDark)
    private val statusPill = ui.pill("READY", Palette.blueSoft, Palette.blue)
    private val gauge = MeterView(host)
    private val timerText = ui.label("0.00 s", 44f, Palette.orangeDark)
    private val targetLabel = ui.label("", 13f, Palette.muted)
    private val maxTile = ui.Tile("MAX KM/H", "0")
    private val accelTile = ui.Tile("ACCEL Â· M/SÂ²", "0.0")
    private val peakTile = ui.Tile("PEAK Â· M/SÂ²", "0.0")
    private val bestTile = ui.Tile("BEST Â· S", "â€”")
    private val kmTile = ui.Tile("KM COVERED", "0.00")
    private val startButton = ui.button("â–¶  START SPEED TEST", Palette.orange, Color.WHITE, 16f) { toggle() }
    private val kmButton = ui.button("â–¶  START LONG RIDE Â· KM COUNTER", Palette.blue, Color.WHITE, 16f) { toggleKm() }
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
        ui.add(page, ui.title("SPEED TEST", "Retro analog meter Â· timing starts when you move"))

        val gpsCard = ui.card()
        ui.add(gpsCard, gpsText)
        ui.add(page, gpsCard, top = 8)

        ui.add(page, ui.section("VEHICLE"))
        ui.add(page, ui.row(*vehicleChips.values.toTypedArray()))
        vehicleChips.forEach { (v, b) -> ui.select(b, v == history.vehicle) }

        ui.add(page, ui.section("SPEED TESTS Â· TAP A TARGET"))
        val chips = ui.rowFixed(*(defaults.map { kmh ->
            ui.chip("0â€“$kmh", kmh == targetKmh && !customSelected) {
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
                "1. START SPEED TEST only arms the sensors â€” the clock does NOT start when you\n" +
                    "   press it. Timing begins only when the bike actually starts moving.\n" +
                    "2. Choose a target (0â€“40/50/60/100 or CUSTOM); each finished run is saved and\n" +
                    "   the next run re-arms itself automatically.\n" +
                    "3. START LONG RIDE Â· KM COUNTER is separate: it records how many km you ride,\n" +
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
            previewStarted = true
            locations.start()
        } else if (active && previewStarted) {
            stopPreview()
        } else if (previewStarted && (!host.hasPermission() || !host.gpsEnabled())) {
            stopPreview()
        }
    }

    private fun stopPreview() {
        previewStarted = false
        locations.stop()
        previewSpeedKmh = 0.0
        lastAccuracy = null
        shownSpeed = 0.0
    }

    private fun onPreviewLocation(location: Location) {
        lastAccuracy = if (location.hasAccuracy()) location.accuracy else null
        if (location.hasSpeed() && location.speed > RunEngine.STILL_SPEED) {
            previewSpeedKmh = location.speed * 3.6
        } else previewSpeedKmh = 0.0
        TimerService.lastSpeed = previewSpeedKmh / 3.6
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
        customChip.setTextIfChanged(if (customSelected) "0â€“$targetKmh" else "CUSTOM")
        ui.select(customChip, customSelected)
    }

    private fun askCustomTarget() {
        val input = EditText(host).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = "10 â€“ ${RunEngine.MAX_TARGET_KMH}"
            setText(history.customTarget.toString())
            setSelection(text.length)
        }
        val pad = ui.dp(20)
        AlertDialog.Builder(host)
            .setTitle("Set your own target speed")
            .setMessage("Enter target speed in km/h (10â€“${RunEngine.MAX_TARGET_KMH})")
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
        val accuracy = snap?.let { null } ?: lastAccuracy

        fixButton.visibility = if (permitted && enabled) View.GONE else View.VISIBLE
        fixButton.setTextIfChanged(if (!permitted) "ALLOW PRECISE LOCATION" else "TURN ON LOCATION")
        gpsText.setTextIfChanged(when {
            !permitted -> "â— PRECISE LOCATION NOT ALLOWED"
            !enabled -> "â— LOCATION IS OFF"
            snap != null && !snap.goodSignal -> "â— WAITING FOR ACCURATE GPSâ€¦"
            accuracy == null -> "â— SEARCHING FOR GPSâ€¦"
            accuracy <= 8 -> "â— GPS EXCELLENT  Â±%.0f m".format(Locale.US, accuracy)
            accuracy <= 15 -> "â— GPS GOOD  Â±%.0f m".format(Locale.US, accuracy)
            else -> "â— GPS WEAK  Â±%.0f m: not counted".format(Locale.US, accuracy)
        })
        gpsText.setTextColor(if (permitted && enabled && (snap == null || snap.goodSignal)) Palette.green else Palette.orangeDark)

        val (pillText, pillBg, pillFg) = when {
            !permitted || !enabled -> Triple("GPS REQUIRED", Palette.redSoft, Palette.red)
            phase == RunEngine.Phase.RUNNING -> Triple("â— TIMING LAUNCH", Palette.greenSoft, Palette.green)
            phase == RunEngine.Phase.ARMED -> Triple("â— ARMED Â· WAIT FOR MOVEMENT", Palette.greenSoft, Palette.green)
            phase == RunEngine.Phase.WAIT_STILL -> Triple("RE-ARMING Â· COME TO A STOP", Palette.blueSoft, Palette.blue)
            snap?.message != null -> Triple("RE-ARMING", Palette.orangeSoft, Palette.orangeDark)
            else -> Triple("READY Â· ARM SPEED TEST", Palette.blueSoft, Palette.blue)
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
                phase == RunEngine.Phase.RUNNING -> "TARGET 0â€“$target"
                phase == RunEngine.Phase.ARMED -> "WAITING FOR LAUNCH"
                phase == RunEngine.Phase.WAIT_STILL -> "STOP TO RE-ARM"
                else -> "AUTO START ENABLED"
            }
        )

        timerText.setTextIfChanged("%.2f s".format(Locale.US, snap?.elapsedSeconds ?: 0.0))
        targetLabel.setTextIfChanged("0â€“$target KM/H  Â·  ${history.vehicle.label}")
        maxTile.value.setTextIfChanged("%.0f".format(Locale.US, snap?.maxKmh ?: 0.0))
        accelTile.value.setTextIfChanged("%.1f".format(Locale.US, snap?.accel ?: 0.0))
        peakTile.value.setTextIfChanged("%.1f".format(Locale.US, snap?.peakAccel ?: 0.0))
        val best = history.bestByTarget()[target]?.result?.seconds
        bestTile.value.setTextIfChanged(best?.let { "%.2f".format(Locale.US, it) } ?: "â€”")

        val active = snap != null
        val kmLive = TrackingService.live
        kmTile.value.setTextIfChanged(Fmt.km(kmLive?.totals?.distanceM ?: lastSavedKm, 2))
        startButton.setTextIfChanged(if (active) "â–   STOP SPEED TEST" else "â–¶  START SPEED TEST (0â€“$target)")
        val startBg = if (active) Palette.red else Palette.orange
        if (startBg != lastStartBg) {
            lastStartBg = startBg
            startButton.background = ui.box(startBg, 16)
        }
        kmButton.setTextIfChanged(if (kmLive != null) "â–   STOP LONG RIDE Â· KM COUNTER" else "â–¶  START LONG RIDE Â· KM COUNTER")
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
        fun line(text: String, size: Float, color: Int) =
            resultView.addView(ui.label(text, size, color), LinearLayout.LayoutParams(-1, -2))
        line("TARGET REACHED", 14f, Palette.orangeDark)
        line("0â€“${r.targetKmh} KM/H  Â·  ${history.vehicle.label}", 22f, Palette.ink)
        line("TOOK", 13f, Palette.muted)
        line("%.2f s".format(Locale.US, r.seconds), 72f, Palette.orange)
        line("SECONDS TO REACH ${r.targetKmh} KM/H (GPS estimate)", 13f, Palette.muted)
        line("Max speed  %.1f km/h   Â·   Peak acceleration  %.1f m/sÂ²"
            .format(Locale.US, r.maxKmh, r.peakAccel), 15f, Palette.ink)
        if (best != null) line("Best for 0â€“${r.targetKmh}:  %.2f s".format(Locale.US, best), 15f, Palette.green)
        line("SAVED TO RUN HISTORY Â· RE-ARMING AUTOMATICALLY", 13f, Palette.green)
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
            "Best 0â€“$target (${run.vehicle.label}):  %.2f s".format(Locale.US, run.result.seconds)
        }
        val text = if (runs.isEmpty()) "No runs saved yet." else best + "\n\n" + runs.take(40).joinToString("\n\n") {
            val r = it.result
            "${format.format(Date(it.dateMs))}  Â·  ${it.vehicle.label}\n0â€“${r.targetKmh} km/h:  %.2f s\nMax %.1f km/h  Â·  Peak %.1f m/sÂ²"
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


package com.rx100.speed.screens

import android.app.AlertDialog
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import com.rx100.speed.LocationSource
import com.rx100.speed.MainActivity
import com.rx100.speed.R
import com.rx100.speed.Vehicle
import com.rx100.speed.track.Live
import com.rx100.speed.track.Mode
import com.rx100.speed.track.RideEngine
import com.rx100.speed.track.Stats
import com.rx100.speed.track.Summary
import com.rx100.speed.track.TrackingService
import com.rx100.speed.ui.Fmt
import com.rx100.speed.ui.Palette
import com.rx100.speed.ui.MeterView
import com.rx100.speed.ui.TwoStrokeArtView
import java.time.LocalDate

/** Ride tracker and lifetime odometer: the home tab. */
class RideScreen(host: MainActivity) : Screen(host) {
    private val odometer = ui.label("0.0 km", 46f, Color.WHITE)
    private val since = ui.label("", 12f, Color.WHITE)
    private val today = ui.label("", 14f, Palette.blue)
    private val gps = ui.label("", 13f, Palette.orangeDark)
    private val status = ui.pill("READY WHEN YOU ARE", Palette.blueSoft, Palette.blue)
    private val gauge = MeterView(host)
    private val distance = ui.Tile("DISTANCE KM", "0.00")
    private val duration = ui.Tile("RIDE TIME", "0:00:00")
    private val moving = ui.Tile("MOVING TIME", "0:00:00")
    private val average = ui.Tile("AVG KM/H")
    private val top = ui.Tile("TOP KM/H")
    private val paused = ui.Tile("PAUSED", "0:00:00")
    private val vehicleChips = mapOf(
        Vehicle.BIKE to ui.chip("BIKE", true, R.drawable.ic_bike) { host.setVehicle(Vehicle.BIKE) },
        Vehicle.CAR to ui.chip("CAR", false, R.drawable.ic_car) { host.setVehicle(Vehicle.CAR) }
    )
    private val start = ui.button("â–¶  START RIDE", Palette.orange, Color.WHITE, 20f) { host.startRide() }
    private val pause = ui.button("") { togglePause() }
    private val stop = ui.button("â–   STOP RIDE", Palette.red, Color.WHITE) { confirmStop() }
    private val controls = ui.rowFixed(pause, stop, height = ui.dp(60))
    private val fix = ui.button("", Palette.orange, Color.WHITE) { host.openFix() }
    private val mapShortcut = ui.button("VIEW RIDES ON MAP", Palette.blueSoft, Palette.blue, 14f, R.drawable.ic_nav_map) {
        host.showTab(4)
    }
    private val autoPauseButton = ui.button("") {}
    private val keepScreenButton = ui.button("") {}
    private val themeButton = ui.button("") {}

    private var saved = Summary()
    private var todaySaved = Summary()
    private var preview: LocationSource? = null
    private var previewAccuracy: Float? = null
    private var previewSpeed = 0.0
    private var previewAt = 0L
    private var shownSpeed = 0.0
    private var lastPillBg = 0
    private var lastPillFg = 0
    private var lastLiveId = -1L
    private var ticks = 0

    override val view: View

    init {
        val page = ui.column()
        ui.add(page, ui.title("YOUR RIDES", "Car & bike tracking with route history"))

        val odo = ui.card(Color.TRANSPARENT, 20, false).apply {
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                intArrayOf(Palette.heroStart, Palette.heroEnd)
            ).apply { cornerRadius = ui.dp(20).toFloat() }
        }
        ui.add(odo, ui.label("LIFETIME DISTANCE", 11f, Color.WHITE).apply {
            gravity = Gravity.START; letterSpacing = 0.12f
        })
        ui.add(odo, odometer)
        ui.add(odo, since)
        ui.add(page, odo, top = 6)
        ui.add(page, today, top = 8)

        ui.add(page, ui.section("VEHICLE"))
        ui.add(page, ui.row(*vehicleChips.values.toTypedArray()))
        vehicleChips.forEach { (v, b) -> ui.select(b, v == host.history.vehicle) }

        val gpsCard = ui.card()
        ui.add(gpsCard, gps)
        ui.add(page, gpsCard, top = 8)

        val hero = ui.card()
        hero.gravity = Gravity.CENTER_HORIZONTAL
        hero.addView(status, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = ui.dp(2) })
        val gaugeWrap = LinearLayout(host).apply { gravity = Gravity.CENTER }
        gauge.setMode(host.history.meterMode)
        gaugeWrap.addView(gauge, LinearLayout.LayoutParams(ui.dp(272), ui.dp(272)))
        hero.addView(gaugeWrap)
        ui.add(page, hero, top = 8)

        ui.add(page, ui.row(distance.view, duration.view, moving.view), top = 6)
        ui.add(page, ui.row(average.view, top.view, paused.view))

        ui.add(page, start, top = 10, height = ui.dp(68))
        ui.add(page, controls, top = 8)
        ui.add(page, fix, top = 8)
        ui.add(page, mapShortcut, top = 8)

        ui.add(page, TwoStrokeArtView(host), top = 12, height = ui.dp(96))

        ui.add(page, ui.section("SETTINGS"))
        autoPauseButton.setOnClickListener { host.autoPause = !host.autoPause; renderSettings() }
        keepScreenButton.setOnClickListener { host.keepScreen = !host.keepScreen; renderSettings() }
        themeButton.setOnClickListener { host.history.night = !host.history.night; host.recreate() }
        ui.add(page, autoPauseButton, top = 4)
        ui.add(page, keepScreenButton, top = 6)
        ui.add(page, themeButton, top = 6)
        ui.add(page, ui.button("BACKGROUND TRACKING HELP", Palette.surface, Palette.ink, 13f) {
            host.showBackgroundHelp()
        }, top = 6)

        ui.add(page, ui.label(
            "Mount your phone securely and never operate it while riding.", 12f, Palette.muted, bold = false
        ), top = 12)

        view = ui.scroll(page)
    }

    private fun renderSettings() {
        autoPauseButton.text = "AUTO-PAUSE AFTER 5 MIN STOPPED:  ${if (host.autoPause) "ON" else "OFF"}"
        keepScreenButton.text = "KEEP SCREEN ON WHILE RIDING:  ${if (host.keepScreen) "ON" else "OFF"}"
        themeButton.text = "NIGHT THEME:  ${if (host.history.night) "ON" else "OFF"}"
        vehicleChips.forEach { (v, b) -> ui.select(b, v == host.history.vehicle) }
    }

    override fun onShow() {
        reload()
        ticks = 0
        renderSettings()
    }

    override fun onMeterModeChanged() {
        gauge.setMode(host.history.meterMode)
    }

    override fun onHide() = stopPreview()

    private fun reload() {
        val rides = host.db.completed()
        saved = Stats.summarize(rides)
        val day = LocalDate.now().toString()
        todaySaved = Stats.summarize(rides.filter { it.day == day })
        since.text = if (rides.isEmpty()) "Your lifetime odometer starts with your first ride"
        else "${saved.rides} rides since ${Fmt.date(LocalDate.parse(rides.minOf { it.day }))}"
        mapShortcut.visibility = if (rides.isEmpty()) View.GONE else View.VISIBLE
    }

    override fun onTick() {
        val id = TrackingService.lastSaved
        if (id != 0L) {
            TrackingService.lastSaved = 0L
            reload()
            host.openRide(id)
            return
        }
        TrackingService.error?.let {
            TrackingService.error = null
            host.message(it)
        }
        if (ticks++ % 3 != 0) return

        val live = TrackingService.live
        if ((live?.rideId ?: -1L) != lastLiveId) {
            lastLiveId = live?.rideId ?: -1L
            reload()
        }
        val permitted = host.hasPermission()
        val enabled = host.gpsEnabled()
        if (live == null && permitted && enabled) startPreview() else stopPreview()
        fix.visibility = if (permitted && enabled) View.GONE else View.VISIBLE
        fix.setTextIfChanged(if (!permitted) "ALLOW PRECISE LOCATION" else "TURN ON LOCATION")
        start.visibility = if (live == null) View.VISIBLE else View.GONE
        controls.visibility = if (live == null) View.GONE else View.VISIBLE
        host.keepAwake(live != null && host.keepScreen && live.mode == Mode.RECORDING)

        val accuracy = if (live != null) live.accuracyM else
            previewAccuracy?.takeIf { System.currentTimeMillis() - previewAt < 5000 }?.toDouble()
        showGps(permitted, enabled, accuracy)
        show(live, accuracy)
    }

    private fun show(live: Live?, accuracy: Double?) {
        val rideM = live?.totals?.distanceM ?: 0.0
        odometer.setTextIfChanged("${Fmt.km(saved.distanceM + rideM, 1)} km")
        today.setTextIfChanged("Today: ${Fmt.km(todaySaved.distanceM, 1)} km in ${todaySaved.rides} saved rides")

        val v = when {
            live != null -> live.speed
            accuracy != null -> previewSpeed
            else -> 0.0
        }
        shownSpeed += (v * 3.6 - shownSpeed) * 0.35
        if (kotlin.math.abs(v * 3.6 - shownSpeed) < 0.05) shownSpeed = v * 3.6
        gauge.setSpeed(
            shownSpeed, null, host.history.vehicle.maxGaugeKmh, "km/h",
            when (live?.mode) {
                null -> "READY TO RIDE"
                Mode.MANUAL_PAUSED -> "PAUSED"
                Mode.AUTO_PAUSED -> "AUTO-PAUSED"
                else -> if (live.moving) "â— RECORDING" else "STOPPED"
            }
        )

        val (pillText, pillBg, pillFg) = when {
            live == null -> Triple("READY WHEN YOU ARE", Palette.blueSoft, Palette.blue)
            live.mode == Mode.MANUAL_PAUSED -> Triple("PAUSED Â· PRESS RESUME", Palette.orangeSoft, Palette.orangeDark)
            live.mode == Mode.AUTO_PAUSED -> Triple("AUTO-PAUSED Â· RESUMES ON MOVEMENT", Palette.orangeSoft, Palette.orangeDark)
            accuracy == null -> Triple("RECORDING Â· WAITING FOR GPS", Palette.orangeSoft, Palette.orangeDark)
            live.moving -> Triple("â— RECORDING", Palette.greenSoft, Palette.green)
            else -> Triple("â— RECORDING Â· STOPPED", Palette.blueSoft, Palette.blue)
        }
        status.setTextIfChanged(pillText)
        if (pillBg != lastPillBg || pillFg != lastPillFg) {
            lastPillBg = pillBg; lastPillFg = pillFg
            status.background = ui.box(pillBg, 20)
            status.setTextColor(pillFg)
        }

        val t = live?.totals
        distance.value.setTextIfChanged(Fmt.km(rideM))
        duration.value.setTextIfChanged(Fmt.duration(live?.elapsedMs ?: 0))
        moving.value.setTextIfChanged(Fmt.duration(t?.movingMs ?: 0))
        paused.value.setTextIfChanged(Fmt.duration(t?.pausedMs ?: 0))
        average.value.setTextIfChanged(
            if (t != null && t.movingMs > 0) Fmt.kmh(t.distanceM / (t.movingMs / 1000.0)) else "â€”"
        )
        top.value.setTextIfChanged(if (t != null && t.topSpeed > 0) Fmt.kmh(t.topSpeed) else "â€”")
        pause.setTextIfChanged(if (live?.mode == Mode.MANUAL_PAUSED) "â–¶  RESUME" else "âšâš  PAUSE")
    }

    private fun showGps(permitted: Boolean, enabled: Boolean, accuracy: Double?) {
        val (text, color) = when {
            !permitted -> "PRECISE LOCATION NOT ALLOWED" to Palette.red
            !enabled -> "LOCATION IS OFF" to Palette.red
            accuracy == null -> "SEARCHING FOR GPSâ€¦" to Palette.orangeDark
            accuracy <= 6 -> "â–®â–®â–®â–®  GPS EXCELLENT  Â±%.0f m".format(accuracy) to Palette.green
            accuracy <= 12 -> "â–®â–®â–®â–¯  GPS GOOD  Â±%.0f m".format(accuracy) to Palette.green
            accuracy <= RideEngine.MAX_ACCURACY_M -> "â–®â–®â–¯â–¯  GPS FAIR  Â±%.0f m".format(accuracy) to Palette.orangeDark
            else -> "â–®â–¯â–¯â–¯  GPS WEAK  Â±%.0f m: not counted".format(accuracy) to Palette.red
        }
        gps.setTextIfChanged(text)
        gps.setTextColor(color)
    }

    private fun startPreview() {
        if (preview != null) return
        preview = LocationSource(host, { location ->
            previewAccuracy = if (location.hasAccuracy()) location.accuracy else null
            val s = if (location.hasSpeed()) location.speed.toDouble() else 0.0
            previewSpeed = if (s < RideEngine.STOP_SPEED) 0.0 else s
            previewAt = System.currentTimeMillis()
        }, intervalMs = 1000L).also { it.start() }
    }

    private fun stopPreview() {
        preview?.stop()
        preview = null
        previewAccuracy = null
        previewSpeed = 0.0
        shownSpeed = 0.0
    }

    private fun togglePause() {
        val live = TrackingService.live ?: return
        host.command(
            if (live.mode == Mode.MANUAL_PAUSED) TrackingService.ACTION_RESUME else TrackingService.ACTION_PAUSE
        )
    }

    private fun confirmStop() {
        AlertDialog.Builder(host)
            .setMessage("Stop and save this ride?")
            .setPositiveButton("Stop and save") { _, _ -> host.command(TrackingService.ACTION_STOP) }
            .setNegativeButton("Keep riding", null)
            .show()
    }
}


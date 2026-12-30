package com.rx100.speed.screens

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.rx100.speed.MainActivity
import com.rx100.speed.R
import com.rx100.speed.track.Ride
import com.rx100.speed.track.Summary
import com.rx100.speed.ui.Fmt
import com.rx100.speed.ui.Palette
import com.rx100.speed.ui.Ui
import java.time.LocalDate

/** Avoid repeated accessibility events (and relayouts) when a live value has not changed. */
fun TextView.setTextIfChanged(value: String) {
    if (text?.toString() != value) text = value
}

/** One tab of the app. [onShow] and [onHide] also follow the activity's resume and pause. */
abstract class Screen(protected val host: MainActivity) {
    protected val ui: Ui = host.ui
    abstract val view: View
    open fun onShow() {}
    open fun onHide() {}
    /** Called ten times a second while the tab is visible. */
    open fun onTick() {}
    open fun onMeterModeChanged() {}
    /** Return true if the back button was used up. */
    open fun onBack() = false
}

/** The statistics block shared by the daily and analytics screens. */
class SummaryTiles(private val ui: Ui) {
    private val rides = ui.Tile("RIDES")
    private val riding = ui.Tile("RIDING TIME")
    private val moving = ui.Tile("MOVING TIME")
    private val average = ui.Tile("AVG KM/H")
    private val highest = ui.Tile("TOP KM/H")
    private val stopped = ui.Tile("STOPPED TIME")

    val view: LinearLayout = ui.column().apply {
        addView(ui.row(rides.view, riding.view, moving.view))
        addView(ui.row(average.view, highest.view, stopped.view))
    }

    fun show(s: Summary) {
        rides.value.text = s.rides.toString()
        riding.value.text = Fmt.duration(s.elapsedMs)
        moving.value.text = Fmt.duration(s.movingMs)
        average.value.text = if (s.movingMs > 0) Fmt.kmh(s.averageSpeed) else "—"
        highest.value.text = if (s.topSpeed > 0) Fmt.kmh(s.topSpeed) else "—"
        stopped.value.text = Fmt.duration((s.elapsedMs - s.movingMs).coerceAtLeast(0))
    }
}

/** Fills [list] with one tappable card per ride, showing its vehicle badge. */
fun showRideList(host: MainActivity, list: LinearLayout, rides: List<Ride>, empty: String) {
    val ui = host.ui
    list.removeAllViews()
    if (rides.isEmpty()) {
        ui.add(list, ui.label(empty, 14f, Palette.muted, bold = false))
        return
    }
    rides.sortedByDescending { it.startMs }.forEach { ride ->
        val card = ui.card().apply {
            isClickable = true
            isFocusable = true
            setOnClickListener { host.openRide(ride.id) }
        }
        val head = LinearLayout(host).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(ui.icon(
            if (ride.vehicle == com.rx100.speed.Vehicle.CAR) R.drawable.ic_car else R.drawable.ic_bike,
            18,
            if (ride.vehicle == com.rx100.speed.Vehicle.CAR) Palette.blue else Palette.orange
        ))
        head.addView(ui.label(
            "  ${Fmt.date(LocalDate.parse(ride.day))}  ·  ${Fmt.time(ride.startMs)}",
            13f, Palette.muted, gravity = Gravity.START
        ), LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(ui.label(ride.vehicle.label, 10f, Palette.orangeDark))
        ui.add(card, head)

        ui.add(card, ui.label("${Fmt.km(ride.distanceM)} km", 26f, Palette.orangeDark).apply { gravity = Gravity.START }, top = 4)
        val average = if (ride.movingMs > 0) Fmt.kmh(ride.distanceM / (ride.movingMs / 1000.0)) else "—"
        ui.add(card, ui.label(
            "${Fmt.duration(ride.elapsedMs)}  ·  avg $average  ·  top ${Fmt.kmh(ride.totals.topSpeed)} km/h",
            12f, Palette.muted, bold = false, gravity = Gravity.START
        ), top = 2)
        ui.add(list, card, top = 8)
    }
}

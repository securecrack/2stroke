package com.rx100.speed.screens

import android.graphics.Color
import android.view.View
import android.widget.LinearLayout
import com.rx100.speed.MainActivity
import com.rx100.speed.R
import com.rx100.speed.Vehicle
import com.rx100.speed.track.TrackingService
import com.rx100.speed.ui.Palette
import com.rx100.speed.ui.RouteMapView
import java.time.LocalDate

/** Where you have ridden: current/last ride, today or everywhere, in car or bike. */
class MapScreen(host: MainActivity) : Screen(host) {
    private enum class Show { RIDE, TODAY, ALL }

    private var showing = Show.ALL
    private var vehicle: Vehicle? = null
    private var request = 0
    private var ticks = 0
    private val chips = mapOf(
        Show.RIDE to ui.chip("THIS / LAST RIDE") { choose(Show.RIDE) },
        Show.TODAY to ui.chip("TODAY") { choose(Show.TODAY) },
        Show.ALL to ui.chip("EVERYWHERE") { choose(Show.ALL) }
    )
    private val vehicleChips = mapOf<Vehicle?, android.widget.TextView>(
        null to ui.chip("ALL") { chooseVehicle(null) },
        Vehicle.BIKE to ui.chip("BIKE", false, R.drawable.ic_bike) { chooseVehicle(Vehicle.BIKE) },
        Vehicle.CAR to ui.chip("CAR", false, R.drawable.ic_car) { chooseVehicle(Vehicle.CAR) }
    )
    private val map = RouteMapView(host)

    override val view: View = ui.column().apply {
        setBackgroundColor(Palette.bg)
        setPadding(ui.dp(10), ui.dp(8), ui.dp(10), ui.dp(8))
        addView(ui.label("WHERE YOU HAVE RIDDEN", 18f, Palette.ink, gravity = 3).apply {
            setPadding(ui.dp(4), ui.dp(2), ui.dp(4), ui.dp(6))
        })
        addView(ui.row(*chips.values.toTypedArray()))
        addView(ui.row(*vehicleChips.values.toTypedArray()))
        addView(ui.rowFixed(
            ui.button("GOOGLE MAPS", Palette.orange, Color.WHITE, 12f, R.drawable.ic_nav_map) {
                host.openGoogleMaps(selectedIds())
            },
            ui.button("EXPORT GPX", Palette.blue, Color.WHITE, 12f, R.drawable.ic_nav_daily) {
                host.exportGpx(selectedIds(), "2Stroke routes")
            },
            height = ui.dp(48)
        ))
        addView(map, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = ui.dp(8) })
    }

    override fun onShow() = choose(if (TrackingService.live != null) Show.RIDE else showing)

    override fun onTick() {
        // Follow a ride in progress.
        if (++ticks % 50 == 0 && TrackingService.live != null && showing == Show.RIDE) load(fit = false)
    }

    private fun choose(what: Show) {
        showing = what
        chips.forEach { (s, button) -> ui.select(button, s == what) }
        load(fit = true)
    }

    private fun chooseVehicle(v: Vehicle?) {
        vehicle = v
        vehicleChips.forEach { (key, button) -> ui.select(button, key == v) }
        load(fit = true)
    }

    /** Ids matching the current scope and vehicle filter (null means all rides). */
    private fun selectedIds(): Set<Long>? {
        val live = TrackingService.live
        val all = host.db.completed().filter { vehicle == null || it.vehicle == vehicle }
        return when (showing) {
            Show.ALL -> all.map { it.id }.toSet()
            Show.TODAY -> {
                val day = LocalDate.now().toString()
                (all.filter { it.day == day }.map { it.id } + listOfNotNull(live?.rideId)).toSet()
            }
            Show.RIDE -> listOfNotNull(live?.rideId ?: all.firstOrNull()?.id).toSet()
        }
    }

    private fun load(fit: Boolean) {
        val live = TrackingService.live
        val what = showing
        val chosenVehicle = vehicle
        val mine = ++request
        host.background {
            val ids = selectedIds()
            val routes = host.db.routesDetailed(ids, if (what == Show.ALL) 25.0 else 8.0)
                .filter { chosenVehicle == null || it.vehicle == chosenVehicle }
            val here = if (live?.lat != null && live.lon != null) doubleArrayOf(live.lat, live.lon) else null
            host.runOnUiThread {
                if (mine == request) map.draw(routes, here, fit, markEnds = what == Show.RIDE)
            }
        }
    }
}

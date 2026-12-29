package com.rx100.speed.screens

import android.app.AlertDialog
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import com.rx100.speed.MainActivity
import com.rx100.speed.R
import com.rx100.speed.ui.Fmt
import com.rx100.speed.ui.Palette
import com.rx100.speed.ui.RouteMapView
import com.rx100.speed.ui.SpeedChartView
import java.time.LocalDate

/** A page shown on top of the tabs; [close] releases anything it holds. */
class Overlay(val view: View, val close: () -> Unit)

/** A full-screen map of a chosen set of rides. */
fun routeOverlay(host: MainActivity, title: String, rideIds: Set<Long>): Overlay {
    val ui = host.ui
    val map = RouteMapView(host)
    val page = ui.column().apply {
        setBackgroundColor(Palette.bg)
        setPadding(ui.dp(10), ui.dp(8), ui.dp(10), ui.dp(10))
    }
    ui.add(page, ui.button("◀  BACK", Palette.surface, Palette.ink, 14f) { host.closeOverlay() })
    ui.add(page, ui.label(title, 18f, Palette.orangeDark), top = 6)
    ui.add(page, ui.rowFixed(
        ui.button("GOOGLE MAPS", Palette.orange, Color.WHITE, 12f, R.drawable.ic_nav_map) {
            host.openGoogleMaps(rideIds)
        },
        ui.button("EXPORT GPX", Palette.blue, Color.WHITE, 12f, R.drawable.ic_nav_daily) {
            host.exportGpx(rideIds, "2Stroke $title")
        },
        height = ui.dp(48)
    ), top = 8)
    page.addView(map, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = ui.dp(8) })
    map.draw(host.db.routesDetailed(rideIds, 8.0), null, fit = true, markEnds = false)
    return Overlay(page) { map.destroy() }
}

/** Everything about one saved ride. Returns null if it no longer exists. */
fun rideOverlay(host: MainActivity, rideId: Long): Overlay? {
    val ui = host.ui
    val ride = host.db.ride(rideId) ?: return null
    val t = ride.totals
    val samples = host.db.samples(rideId)
    val page = ui.column()

    ui.add(page, ui.button("◀  BACK", Palette.surface, Palette.ink, 14f) { host.closeOverlay() })
    val head = LinearLayout(host).apply { gravity = Gravity.CENTER_VERTICAL }
    head.addView(ui.icon(
        if (ride.vehicle == com.rx100.speed.Vehicle.CAR) R.drawable.ic_car else R.drawable.ic_bike,
        22, if (ride.vehicle == com.rx100.speed.Vehicle.CAR) Palette.blue else Palette.orange
    ))
    head.addView(ui.label("  ${Fmt.date(LocalDate.parse(ride.day))}", 22f, Palette.orangeDark, gravity = Gravity.START))
    ui.add(page, head, top = 8)

    val hero = ui.card(Color.TRANSPARENT, 20, false).apply {
        background = android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
            intArrayOf(Palette.heroStart, Palette.heroEnd)
        ).apply { cornerRadius = ui.dp(20).toFloat() }
    }
    ui.add(hero, ui.label("${Fmt.km(ride.distanceM)} km", 50f, Color.WHITE))
    ui.add(hero, ui.label("TOTAL DISTANCE  ·  ${ride.vehicle.label}", 12f, Color.WHITE))
    ui.add(page, hero, top = 6)

    val times = ui.card()
    ui.add(times, ui.label("Started:  ${Fmt.dateTime(ride.startMs)}", 14f, Palette.muted).apply { gravity = 3 })
    ui.add(times, ui.label("Ended:    ${Fmt.dateTime(ride.endMs)}", 14f, Palette.muted).apply { gravity = 3 })
    ui.add(page, times, top = 8)

    fun tile(title: String, value: String) = ui.Tile(title, value).view
    val average = if (ride.movingMs > 0) Fmt.kmh(ride.distanceM / (ride.movingMs / 1000.0)) else "—"
    val overall = if (ride.elapsedMs > 0) Fmt.kmh(ride.distanceM / (ride.elapsedMs / 1000.0)) else "—"
    ui.add(page, ui.row(
        tile("AVG MOVING KM/H", average),
        tile("TOP KM/H", if (t.topSpeed > 0) Fmt.kmh(t.topSpeed) else "—")
    ), top = 6)
    ui.add(page, ui.row(tile("TOTAL TIME", Fmt.duration(ride.elapsedMs)), tile("MOVING TIME", Fmt.duration(ride.movingMs))))
    ui.add(page, ui.row(tile("STATIONARY TIME", Fmt.duration(ride.stationaryMs)), tile("OF WHICH PAUSED", Fmt.duration(t.pausedMs))))
    ui.add(page, ui.row(tile("AVG INCL. STOPS KM/H", overall)))

    ui.add(page, ui.rowFixed(
        ui.button("GOOGLE MAPS", Palette.orange, Color.WHITE, 13f, R.drawable.ic_nav_map) {
            host.openGoogleMaps(setOf(rideId))
        },
        ui.button("EXPORT GPX", Palette.blue, Color.WHITE, 13f, R.drawable.ic_nav_daily) {
            host.exportGpx(setOf(rideId), "2Stroke ride ${Fmt.date(LocalDate.parse(ride.day))}")
        },
        height = ui.dp(50)
    ), top = 10)

    ui.add(page, ui.section("SPEED (KM/H) OVER TIME"))
    val chart = SpeedChartView(host)
    chart.setData(samples.map { ((it.timeMs - ride.startMs) / 60_000f) to (it.speed * 3.6).toFloat() })
    val chartCard = ui.card()
    ui.add(chartCard, chart, height = ui.dp(200))
    ui.add(page, chartCard)

    ui.add(page, ui.section("ROUTE"))
    val map = RouteMapView(host)
    ui.add(page, ui.card().apply { addView(map, LinearLayout.LayoutParams(-1, ui.dp(320))) })
    map.draw(host.db.routesDetailed(setOf(rideId), 5.0), null, fit = true)

    ui.add(page, ui.section("GPS ACCURACY"))
    val gps = ui.card()
    val text = if (t.accuracyCount == 0) "No accurate GPS readings were received." else
        "Average ±%.1f m\nBest ±%.1f m  ·  Worst used ±%.1f m\n%d readings used  ·  %d rejected".format(
            t.accuracySum / t.accuracyCount, t.accuracyBest, t.accuracyWorst, t.accuracyCount, t.rejected
        )
    ui.add(gps, ui.label(text, 14f, Palette.muted, bold = false).apply { gravity = 3 })
    ui.add(page, gps)

    ui.add(page, ui.button("DELETE THIS RIDE", Palette.redSoft, Palette.red, 14f) {
        AlertDialog.Builder(host)
            .setMessage("Delete this ride? Its distance will be removed from your totals.")
            .setPositiveButton("Delete") { _, _ ->
                host.db.delete(rideId)
                host.closeOverlay()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }, top = 16)

    return Overlay(ui.scroll(page)) { map.destroy() }
}

package com.rx100.speed.screens

import android.view.View
import com.rx100.speed.MainActivity
import com.rx100.speed.Vehicle
import com.rx100.speed.track.Bucket
import com.rx100.speed.track.Period
import com.rx100.speed.track.Ride
import com.rx100.speed.track.Stats
import com.rx100.speed.ui.BarChartView
import com.rx100.speed.ui.Fmt
import com.rx100.speed.ui.Palette
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** Today, week, month and lifetime totals, with vehicle and day/week/month breakdown. */
class StatsScreen(host: MainActivity) : Screen(host) {
    private var rides: List<Ride> = emptyList()
    private var period = Period.DAY
    private var vehicle: Vehicle? = null
    private var buckets: List<Bucket> = emptyList()
    private var selected = -1

    private val today = ui.Tile("TODAY KM", color = Palette.orangeSoft)
    private val week = ui.Tile("THIS WEEK KM", color = Palette.orangeSoft)
    private val month = ui.Tile("THIS MONTH KM", color = Palette.orangeSoft)
    private val lifetime = ui.Tile("LIFETIME KM", color = Palette.orangeSoft)
    private val count = ui.Tile("TOTAL RIDES")
    private val riding = ui.Tile("RIDING HOURS")
    private val moving = ui.Tile("MOVING HOURS")
    private val average = ui.Tile("OVERALL AVG KM/H")
    private val top = ui.Tile("HIGHEST KM/H")
    private val filters = Period.values().associateWith { p -> ui.button(p.name) { choose(p) } }
    private val vehicleFilters = mapOf<Vehicle?, android.widget.TextView>(
        null to ui.chip("ALL") { chooseVehicle(null) },
        Vehicle.BIKE to ui.chip("BIKE", false, com.rx100.speed.R.drawable.ic_bike) { chooseVehicle(Vehicle.BIKE) },
        Vehicle.CAR to ui.chip("CAR", false, com.rx100.speed.R.drawable.ic_car) { chooseVehicle(Vehicle.CAR) }
    )
    private val chart = BarChartView(host) { selected = it; showSelected() }
    private val selectedTitle = ui.label("", 17f, Palette.orangeDark)
    private val tiles = SummaryTiles(ui)
    private val rideList = ui.column()

    override val view: View

    init {
        val page = ui.column()
        ui.add(page, ui.title("RIDE ANALYTICS", "Totals, trends and per-vehicle breakdown"))
        ui.add(page, ui.row(today.view, week.view), top = 8)
        ui.add(page, ui.row(month.view, lifetime.view))
        ui.add(page, ui.section("ALL TIME"))
        ui.add(page, ui.row(count.view, riding.view, moving.view))
        ui.add(page, ui.row(average.view, top.view))

        ui.add(page, ui.section("VEHICLE"))
        ui.add(page, ui.row(*vehicleFilters.values.toTypedArray()))
        ui.add(page, ui.section("PERIOD"))
        ui.add(page, ui.row(*filters.values.toTypedArray()))
        val card = ui.card()
        ui.add(card, chart, height = ui.dp(170))
        ui.add(card, ui.label("Tap a bar to see that period", 12f, Palette.muted, bold = false))
        ui.add(page, card, top = 6)
        ui.add(page, selectedTitle, top = 10)
        ui.add(page, tiles.view)
        ui.add(page, ui.section("RIDES IN THIS PERIOD"))
        ui.add(page, rideList)
        view = ui.scroll(page)
    }

    override fun onShow() {
        rides = host.db.completed()
        val now = LocalDate.now()
        fun km(list: List<Ride>) = Fmt.km(list.sumOf { it.distanceM }, 1)
        today.value.text = km(Stats.inPeriod(rides, now, Period.DAY))
        week.value.text = km(Stats.inPeriod(rides, now, Period.WEEK))
        month.value.text = km(Stats.inPeriod(rides, now, Period.MONTH))
        lifetime.value.text = km(rides)
        val all = Stats.summarize(rides)
        count.value.text = all.rides.toString()
        riding.value.text = "%.1f".format(all.elapsedMs / 3_600_000.0)
        moving.value.text = "%.1f".format(all.movingMs / 3_600_000.0)
        average.value.text = if (all.movingMs > 0) Fmt.kmh(all.averageSpeed) else "—"
        top.value.text = if (all.topSpeed > 0) Fmt.kmh(all.topSpeed) else "—"
        chooseVehicle(vehicle)
    }

    private fun chooseVehicle(v: Vehicle?) {
        vehicle = v
        vehicleFilters.forEach { (key, button) -> ui.select(button, key == v) }
        choose(period)
    }

    private fun choose(chosen: Period) {
        period = chosen
        filters.forEach { (p, button) -> ui.select(button, p == period) }
        val filtered = Stats.byVehicle(rides, vehicle)
        buckets = Stats.buckets(filtered, period, LocalDate.now(), if (period == Period.DAY) 14 else 12)
        selected = buckets.size - 1
        showSelected()
    }

    private fun showSelected() {
        val bucket = buckets.getOrNull(selected) ?: return
        chart.setData(buckets.map { it.summary.distanceM / 1000 }, buckets.map { it.label }, selected)
        val tag = vehicle?.let { "  ·  ${it.label}" } ?: ""
        selectedTitle.text = when (period) {
            Period.DAY -> Fmt.date(bucket.start)
            Period.WEEK -> "Week of ${Fmt.date(bucket.start)}"
            Period.MONTH -> bucket.start.format(DateTimeFormatter.ofPattern("MMMM yyyy"))
        } + "  ·  ${Fmt.km(bucket.summary.distanceM, 1)} km$tag"
        tiles.show(bucket.summary)
        showRideList(host, rideList, bucket.rides, "No rides in this period.")
    }
}

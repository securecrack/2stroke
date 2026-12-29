package com.rx100.speed.screens

import android.app.DatePickerDialog
import android.graphics.Color
import android.view.View
import android.widget.LinearLayout
import com.rx100.speed.MainActivity
import com.rx100.speed.R
import com.rx100.speed.track.Ride
import com.rx100.speed.track.Stats
import com.rx100.speed.ui.Fmt
import com.rx100.speed.ui.Palette
import java.time.LocalDate
import java.time.ZoneId

/** Kilometres and statistics for any chosen date. */
class DailyScreen(host: MainActivity) : Screen(host) {
    private var date = LocalDate.now()
    private var rides: List<Ride> = emptyList()

    private val previous = ui.button("◀", Palette.surface, Palette.ink, 15f) { select(date.minusDays(1)) }
    private val picker = ui.button("") { pick() }
    private val next = ui.button("▶", Palette.surface, Palette.ink, 15f) { if (date < LocalDate.now()) select(date.plusDays(1)) }
    private val total = ui.label("", 50f, Color.WHITE)
    private val caption = ui.label("", 13f, Color.WHITE)
    private val tiles = SummaryTiles(ui)
    private val map = ui.button("SHOW THIS DAY ON THE MAP", Palette.blue, Color.WHITE, 14f, R.drawable.ic_nav_map) {
        host.openMap(Fmt.date(date), dayRides().map { it.id }.toSet())
    }
    private val rideList = ui.column()
    private val recent = ui.column()
    private var shownToday = date

    override val view: View

    init {
        val page = ui.column()
        ui.add(page, ui.title("DAILY KILOMETRES", "Rides are counted on the day they started"))

        val bar = LinearLayout(host)
        bar.addView(previous, LinearLayout.LayoutParams(ui.dp(56), ui.dp(52)))
        bar.addView(picker, LinearLayout.LayoutParams(0, ui.dp(52), 1f).apply {
            leftMargin = ui.dp(6); rightMargin = ui.dp(6)
        })
        bar.addView(next, LinearLayout.LayoutParams(ui.dp(56), ui.dp(52)))
        ui.add(page, bar, top = 10)

        val card = ui.card(Color.TRANSPARENT, 20, false).apply {
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                intArrayOf(Palette.heroStart, Palette.heroEnd)
            ).apply { cornerRadius = ui.dp(20).toFloat() }
        }
        ui.add(card, ui.label("DISTANCE ON THIS DATE", 11f, Color.WHITE).apply {
            gravity = 3; letterSpacing = 0.12f
        })
        ui.add(card, total)
        ui.add(card, caption)
        ui.add(page, card, top = 10)
        ui.add(page, tiles.view, top = 8)
        ui.add(page, ui.row(
            map,
            ui.button("GOOGLE MAPS", Palette.orangeSoft, Palette.orangeDark, 13f) {
                host.openGoogleMaps(dayRides().map { it.id }.toSet())
            }
        ), top = 6)
        ui.add(page, ui.section("RIDES ON THIS DATE"))
        ui.add(page, rideList)
        ui.add(page, ui.section("RECENT RIDING DAYS"))
        ui.add(page, recent)
        view = ui.scroll(page)
    }

    override fun onShow() {
        val today = LocalDate.now()
        if (date == shownToday) date = today
        shownToday = today
        rides = host.db.completed()
        render()
    }

    private fun select(chosen: LocalDate) {
        date = chosen
        render()
    }

    private fun dayRides() = rides.filter { it.day == date.toString() }

    private fun render() {
        val list = dayRides()
        val summary = Stats.summarize(list)
        picker.text = "📅  ${Fmt.date(date)}"
        next.alpha = if (date < LocalDate.now()) 1f else 0.3f
        total.text = "${Fmt.km(summary.distanceM)} km"
        caption.text = if (list.isEmpty()) "No saved rides on this date"
        else "Total of ${summary.rides} saved ${if (summary.rides == 1) "ride" else "rides"}"
        tiles.show(summary)
        map.visibility = if (list.isEmpty()) View.GONE else View.VISIBLE
        showRideList(host, rideList, list, "A ride counts on the date it started, once you press STOP RIDE.")

        recent.removeAllViews()
        rides.groupBy { it.day }.entries.sortedByDescending { it.key }.take(14).forEach { (day, dayList) ->
            val d = LocalDate.parse(day)
            val km = Fmt.km(dayList.sumOf { it.distanceM }, 1)
            ui.add(recent, ui.button("${Fmt.date(d)}   ·   $km km   ·   ${dayList.size} ${if (dayList.size == 1) "ride" else "rides"}") {
                select(d)
                (view as android.widget.ScrollView).smoothScrollTo(0, 0)
            }, top = 6)
        }
    }

    private fun pick() {
        DatePickerDialog(host, { _, y, m, d -> select(LocalDate.of(y, m + 1, d)) },
            date.year, date.monthValue - 1, date.dayOfMonth
        ).apply {
            datePicker.maxDate =
                LocalDate.now().atTime(23, 59).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        }.show()
    }
}

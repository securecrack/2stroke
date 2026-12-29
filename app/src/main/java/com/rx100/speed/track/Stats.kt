package com.rx100.speed.track

import com.rx100.speed.Vehicle
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/** One saved ride. [day] is the local date (yyyy-MM-dd) on which the ride started. */
data class Ride(
    val id: Long,
    val day: String,
    val startMs: Long,
    val endMs: Long,
    val totals: Totals,
    val vehicle: Vehicle = Vehicle.BIKE
) {
    val elapsedMs get() = (endMs - startMs).coerceAtLeast(0)
    val movingMs get() = totals.movingMs.coerceAtMost(elapsedMs)
    val stationaryMs get() = elapsedMs - movingMs
    val distanceM get() = totals.distanceM
}

data class Summary(
    val rides: Int = 0,
    val distanceM: Double = 0.0,
    val elapsedMs: Long = 0,
    val movingMs: Long = 0,
    val topSpeed: Double = 0.0
) {
    /** Total distance divided by moving time, in metres per second. */
    val averageSpeed get() = if (movingMs > 0) distanceM / (movingMs / 1000.0) else 0.0
}

enum class Period { DAY, WEEK, MONTH }

data class Bucket(val start: LocalDate, val label: String, val summary: Summary, val rides: List<Ride>)

object Stats {
    fun summarize(rides: List<Ride>) = Summary(
        rides.size,
        rides.sumOf { it.distanceM },
        rides.sumOf { it.elapsedMs },
        rides.sumOf { it.movingMs },
        rides.maxOfOrNull { it.totals.topSpeed } ?: 0.0
    )

    fun periodStart(date: LocalDate, period: Period): LocalDate = when (period) {
        Period.DAY -> date
        Period.WEEK -> date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        Period.MONTH -> date.withDayOfMonth(1)
    }

    fun inPeriod(rides: List<Ride>, date: LocalDate, period: Period): List<Ride> {
        val start = periodStart(date, period)
        return rides.filter { periodStart(LocalDate.parse(it.day), period) == start }
    }

    /** The last [count] periods ending with the one containing [today], oldest first. */
    fun buckets(rides: List<Ride>, period: Period, today: LocalDate, count: Int): List<Bucket> {
        val grouped = rides.groupBy { periodStart(LocalDate.parse(it.day), period) }
        val format = DateTimeFormatter.ofPattern(if (period == Period.MONTH) "MMM" else "d/M", Locale.US)
        val newest = periodStart(today, period)
        return (count - 1 downTo 0).map { back ->
            val n = back.toLong()
            val start = when (period) {
                Period.DAY -> newest.minusDays(n)
                Period.WEEK -> newest.minusWeeks(n)
                Period.MONTH -> newest.minusMonths(n)
            }
            val list = grouped[start].orEmpty()
            Bucket(start, start.format(format), summarize(list), list)
        }
    }

    fun byVehicle(rides: List<Ride>, vehicle: Vehicle?) =
        if (vehicle == null) rides else rides.filter { it.vehicle == vehicle }
}

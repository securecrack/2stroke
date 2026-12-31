package com.rx100.speed

import android.content.Context
import com.rx100.speed.engine.RunEngine
import com.rx100.speed.ui.MeterMode
import org.json.JSONArray
import org.json.JSONObject

/** BIKE or CAR; used for ride tagging, default speed-test presets and statistics. */
enum class Vehicle(val label: String) {
    BIKE("BIKE"), CAR("CAR");

    val presets get() = if (this == BIKE) listOf(40, 50, 60, 100) else listOf(60, 100, 120, 160)
    val maxGaugeKmh get() = if (this == BIKE) 120 else 240
}

data class Run(val dateMs: Long, val result: RunEngine.Result, val vehicle: Vehicle = Vehicle.BIKE)

/** Keeps the last 300 runs and user preferences in private app storage. */
class HistoryStore(context: Context) {
    private val prefs = context.getSharedPreferences("rx100", Context.MODE_PRIVATE)

    var preset: Int
        get() = prefs.getInt("preset", 40)
        set(value) = prefs.edit().putInt("preset", value).apply()

    var customTarget: Int
        get() = prefs.getInt("custom_target", 75).coerceIn(RunEngine.MIN_TARGET_KMH, RunEngine.MAX_TARGET_KMH)
        set(value) = prefs.edit().putInt("custom_target", value.coerceIn(RunEngine.MIN_TARGET_KMH, RunEngine.MAX_TARGET_KMH)).apply()

    var vehicle: Vehicle
        get() = if (prefs.getInt("vehicle", 0) == 1) Vehicle.CAR else Vehicle.BIKE
        set(value) = prefs.edit().putInt("vehicle", if (value == Vehicle.CAR) 1 else 0).apply()

    var night: Boolean
        get() = prefs.getBoolean("night", false)
        set(value) = prefs.edit().putBoolean("night", value).apply()

    var meterMode: MeterMode
        get() = if (prefs.getString("meter_mode", "ANALOG") == "DIGITAL") MeterMode.DIGITAL else MeterMode.ANALOG
        set(value) = prefs.edit().putString("meter_mode", value.name).apply()

    fun add(run: Run) {
        val old = read()
        val out = JSONArray()
        out.put(
            JSONObject()
                .put("date", run.dateMs)
                .put("target", run.result.targetKmh)
                .put("seconds", run.result.seconds)
                .put("max", run.result.maxKmh)
                .put("peak", run.result.peakAccel)
                .put("vehicle", if (run.vehicle == Vehicle.CAR) 1 else 0)
        )
        for (i in 0 until minOf(old.length(), 299)) out.put(old.getJSONObject(i))
        prefs.edit().putString("runs", out.toString()).apply()
    }

    fun all(): List<Run> {
        val array = read()
        return (0 until array.length()).map {
            val o = array.getJSONObject(it)
            Run(
                o.getLong("date"),
                RunEngine.Result(o.getInt("target"), o.getDouble("seconds"), o.getDouble("max"), o.getDouble("peak")),
                if (o.optInt("vehicle", 0) == 1) Vehicle.CAR else Vehicle.BIKE
            )
        }
    }

    /** Best time for each target speed, grouped and sorted by target. */
    fun bestByTarget(): Map<Int, Run> = all()
        .groupBy { it.result.targetKmh }
        .mapValues { (_, runs) -> runs.minBy { it.result.seconds } }
        .toSortedMap()

    fun clear() = prefs.edit().remove("runs").apply()

    private fun read(): JSONArray =
        runCatching { JSONArray(prefs.getString("runs", "[]")) }.getOrDefault(JSONArray())
}


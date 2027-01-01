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

/** Keeps the last 300 runs (with GPS quality and speed splits) and user preferences in private app storage. */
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
        val r = run.result
        val q = r.quality
        val splits = JSONObject()
        r.splits.forEach { (k, v) -> splits.put(k.toString(), v) }
        val notes = JSONArray()
        q.notes.forEach { notes.put(it) }
        val quality = JSONObject()
            .put("samples", q.samples)
            .put("avgAccuracyM", q.avgAccuracyM)
            .put("maxAccuracyM", q.maxAccuracyM)
            .put("avgSpeedAccuracy", q.avgSpeedAccuracy ?: JSONObject.NULL)
            .put("maxSpeedAccuracy", q.maxSpeedAccuracy ?: JSONObject.NULL)
            .put("avgHz", q.avgHz)
            .put("gpsGaps", q.gpsGaps)
            .put("score", q.score)
            .put("label", q.label)
            .put("notes", notes)
        out.put(
            JSONObject()
                .put("date", run.dateMs)
                .put("target", r.targetKmh)
                .put("seconds", r.seconds)
                .put("max", r.maxKmh)
                .put("peak", r.peakAccel)
                .put("vehicle", if (run.vehicle == Vehicle.CAR) 1 else 0)
                .put("splits", splits)
                .put("quality", quality)
        )
        for (i in 0 until minOf(old.length(), 299)) out.put(old.getJSONObject(i))
        prefs.edit().putString("runs", out.toString()).apply()
    }

    fun all(): List<Run> {
        val array = read()
        return (0 until array.length()).mapNotNull { i ->
            runCatching { fromJson(array.getJSONObject(i)) }.getOrNull()
        }
    }

    private fun fromJson(o: JSONObject): Run {
        val splitsObj = o.optJSONObject("splits")
        val splits = linkedMapOf<Int, Double>()
        if (splitsObj != null) {
            val keys = splitsObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val kmh = k.toIntOrNull() ?: continue
                splits[kmh] = splitsObj.optDouble(k, 0.0)
            }
        }
        val q = o.optJSONObject("quality")
        val notes = ArrayList<String>()
        val notesArr = q?.optJSONArray("notes")
        if (notesArr != null) for (i in 0 until notesArr.length()) notes += notesArr.optString(i)
        fun optDoubleOrNull(key: String): Double? =
            if (q == null || !q.has(key) || q.isNull(key)) null else q.optDouble(key).takeIf { it.isFinite() }
        val quality = if (q == null) RunEngine.Quality() else RunEngine.Quality(
            samples = q.optInt("samples", 0),
            avgAccuracyM = q.optDouble("avgAccuracyM", 0.0),
            maxAccuracyM = q.optDouble("maxAccuracyM", 0.0),
            avgSpeedAccuracy = optDoubleOrNull("avgSpeedAccuracy"),
            maxSpeedAccuracy = optDoubleOrNull("maxSpeedAccuracy"),
            avgHz = q.optDouble("avgHz", 0.0),
            gpsGaps = q.optInt("gpsGaps", 0),
            score = q.optInt("score", 0),
            label = q.optString("label", "UNKNOWN"),
            notes = notes
        )
        return Run(
            o.getLong("date"),
            RunEngine.Result(
                targetKmh = o.getInt("target"),
                seconds = o.getDouble("seconds"),
                maxKmh = o.getDouble("max"),
                peakAccel = o.getDouble("peak"),
                splits = splits.toSortedMap(),
                quality = quality
            ),
            if (o.optInt("vehicle", 0) == 1) Vehicle.CAR else Vehicle.BIKE
        )
    }

    /**
     * Best time for each target speed, grouped and sorted by target. Runs whose GPS quality is
     * LOW CONFIDENCE are not eligible for a best time (legacy runs without quality data are kept).
     */
    fun bestByTarget(): Map<Int, Run> = all()
        .filter { it.result.quality.samples == 0 || it.result.quality.label != "LOW CONFIDENCE" }
        .groupBy { it.result.targetKmh }
        .mapValues { (_, runs) -> runs.minBy { it.result.seconds } }
        .toSortedMap()

    fun clear() = prefs.edit().remove("runs").apply()

    private fun read(): JSONArray =
        runCatching { JSONArray(prefs.getString("runs", "[]")) }.getOrDefault(JSONArray())
}

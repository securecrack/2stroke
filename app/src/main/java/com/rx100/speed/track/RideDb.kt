package com.rx100.speed.track

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.rx100.speed.Vehicle
import java.time.Instant
import java.time.ZoneId

/** The ride currently being recorded, as last saved to disk. */
data class ActiveRide(
    val ride: Ride,
    val mode: Mode,
    val pausedSinceMs: Long,
    val updatedMs: Long
)

/** One unbroken stretch of a route, tagged with the vehicle used. */
data class RouteLine(
    val points: List<DoubleArray>,
    val vehicle: Vehicle = Vehicle.BIKE
)

/**
 * Permanent ride storage in the app's private SQLite database. It survives restarts and app
 * updates. Schema changes must migrate with ALTER TABLE; never drop these tables.
 */
class RideDb private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "rides.db", null, VERSION) {

    override fun onConfigure(db: SQLiteDatabase) {
        db.enableWriteAheadLogging()
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE rides(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                day TEXT NOT NULL,
                start_ms INTEGER NOT NULL,
                end_ms INTEGER NOT NULL,
                updated_ms INTEGER NOT NULL,
                done INTEGER NOT NULL DEFAULT 0,
                mode INTEGER NOT NULL DEFAULT 0,
                paused_since INTEGER NOT NULL DEFAULT 0,
                distance REAL NOT NULL DEFAULT 0,
                moving_ms INTEGER NOT NULL DEFAULT 0,
                top_speed REAL NOT NULL DEFAULT 0,
                paused_ms INTEGER NOT NULL DEFAULT 0,
                acc_sum REAL NOT NULL DEFAULT 0,
                acc_count INTEGER NOT NULL DEFAULT 0,
                acc_best REAL NOT NULL DEFAULT 0,
                acc_worst REAL NOT NULL DEFAULT 0,
                rejected INTEGER NOT NULL DEFAULT 0,
                vehicle INTEGER NOT NULL DEFAULT 0
            )"""
        )
        db.execSQL(
            """CREATE TABLE samples(
                ride_id INTEGER NOT NULL,
                t_ms INTEGER NOT NULL,
                lat REAL NOT NULL,
                lon REAL NOT NULL,
                speed REAL NOT NULL,
                accuracy REAL NOT NULL,
                segment INTEGER NOT NULL
            )"""
        )
        db.execSQL("CREATE INDEX samples_ride ON samples(ride_id, t_ms)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // V2.2 rides were all tagged BIKE by default.
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE rides ADD COLUMN vehicle INTEGER NOT NULL DEFAULT 0")
        }
    }

    fun create(startMs: Long, vehicle: Vehicle = Vehicle.BIKE): Long {
        val day = Instant.ofEpochMilli(startMs).atZone(ZoneId.systemDefault()).toLocalDate().toString()
        return writableDatabase.insertOrThrow("rides", null, ContentValues().apply {
            put("day", day)
            put("start_ms", startMs)
            put("end_ms", startMs)
            put("updated_ms", startMs)
            put("vehicle", if (vehicle == Vehicle.CAR) 1 else 0)
        })
    }

    /** Stores new points and the running totals in one transaction. */
    fun save(
        id: Long, samples: List<Sample>, totals: Totals, mode: Mode, pausedSinceMs: Long,
        nowMs: Long, done: Boolean = false, vehicle: Vehicle? = null
    ) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            samples.forEach { s ->
                db.insert("samples", null, ContentValues().apply {
                    put("ride_id", id)
                    put("t_ms", s.timeMs)
                    put("lat", s.lat)
                    put("lon", s.lon)
                    put("speed", s.speed)
                    put("accuracy", s.accuracyM)
                    put("segment", s.segment)
                })
            }
            db.update("rides", ContentValues().apply {
                put("end_ms", nowMs)
                put("updated_ms", nowMs)
                put("done", if (done) 1 else 0)
                put("mode", mode.ordinal)
                put("paused_since", pausedSinceMs)
                put("distance", totals.distanceM)
                put("moving_ms", totals.movingMs)
                put("top_speed", totals.topSpeed)
                put("paused_ms", totals.pausedMs)
                put("acc_sum", totals.accuracySum)
                put("acc_count", totals.accuracyCount)
                put("acc_best", totals.accuracyBest)
                put("acc_worst", totals.accuracyWorst)
                put("rejected", totals.rejected)
                if (vehicle != null) put("vehicle", if (vehicle == Vehicle.CAR) 1 else 0)
            }, "id=?", arrayOf(id.toString()))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Completed rides, newest first. */
    fun completed(): List<Ride> = query("done=1", null).map { it.ride }

    fun ride(id: Long): Ride? = query("id=?", arrayOf(id.toString())).firstOrNull()?.ride

    fun active(): ActiveRide? = query("done=0", null).firstOrNull()

    /** Closes rides left open by a crash (all except [keepId]), using what was last saved. */
    fun closeStale(keepId: Long) {
        writableDatabase.execSQL(
            "UPDATE rides SET done=1, end_ms=updated_ms WHERE done=0 AND id<>?", arrayOf<Any>(keepId)
        )
    }

    fun delete(id: Long) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("samples", "ride_id=?", arrayOf(id.toString()))
            db.delete("rides", "id=?", arrayOf(id.toString()))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun samples(rideId: Long): List<Sample> =
        readableDatabase.rawQuery(
            "SELECT t_ms,lat,lon,speed,accuracy,segment FROM samples WHERE ride_id=? ORDER BY t_ms",
            arrayOf(rideId.toString())
        ).use { c ->
            val out = ArrayList<Sample>(c.count)
            while (c.moveToNext()) out.add(toSample(c, 0))
            out
        }

    fun lastSample(rideId: Long): Sample? =
        readableDatabase.rawQuery(
            "SELECT t_ms,lat,lon,speed,accuracy,segment FROM samples WHERE ride_id=? ORDER BY t_ms DESC LIMIT 1",
            arrayOf(rideId.toString())
        ).use { c -> if (c.moveToFirst()) toSample(c, 0) else null }

    /**
     * Route lines for the map: one list of [lat, lon] per unbroken stretch, thinned so points are
     * at least [minGapM] apart. Pass null to get every ride.
     */
    fun routesDetailed(rideIds: Set<Long>?, minGapM: Double): List<RouteLine> {
        if (rideIds != null && rideIds.isEmpty()) return emptyList()
        val where = if (rideIds == null) "" else
            "WHERE s.ride_id IN (${rideIds.joinToString(",") { it.toString() }})"
        val out = ArrayList<RouteLine>()
        readableDatabase.rawQuery(
            "SELECT s.ride_id,s.segment,s.lat,s.lon,COALESCE(r.vehicle,0) " +
                "FROM samples s LEFT JOIN rides r ON r.id=s.ride_id $where ORDER BY s.ride_id,s.t_ms",
            null
        ).use { c ->
            var key = ""
            var line = ArrayList<DoubleArray>()
            var vehicle = Vehicle.BIKE
            var lastKept: GeoFix? = null
            while (c.moveToNext()) {
                val k = "${c.getLong(0)}/${c.getInt(1)}"
                if (k != key) {
                    if (line.size > 1) out.add(RouteLine(line, vehicle))
                    line = ArrayList()
                    key = k
                    vehicle = if (c.getInt(4) == 1) Vehicle.CAR else Vehicle.BIKE
                    lastKept = null
                }
                val here = GeoFix(0, c.getDouble(2), c.getDouble(3), 1.0)
                val before = lastKept
                if (before == null || RideEngine.distance(before, here) >= minGapM) {
                    line.add(doubleArrayOf(here.lat, here.lon))
                    lastKept = here
                }
            }
            if (line.size > 1) out.add(RouteLine(line, vehicle))
        }
        return out
    }

    fun routes(rideIds: Set<Long>?, minGapM: Double): List<List<DoubleArray>> =
        routesDetailed(rideIds, minGapM).map { it.points }

    private fun toSample(c: Cursor, i: Int) = Sample(
        c.getLong(i), c.getDouble(i + 1), c.getDouble(i + 2), c.getDouble(i + 3),
        c.getDouble(i + 4), c.getInt(i + 5)
    )

    private fun query(where: String, args: Array<String>?): List<ActiveRide> =
        readableDatabase.query("rides", null, where, args, null, null, "start_ms DESC").use { c ->
            fun long(name: String) = c.getLong(c.getColumnIndexOrThrow(name))
            fun real(name: String) = c.getDouble(c.getColumnIndexOrThrow(name))
            val vehicleIdx = c.getColumnIndex("vehicle")
            val out = ArrayList<ActiveRide>(c.count)
            while (c.moveToNext()) {
                val totals = Totals(
                    real("distance"), long("moving_ms"), real("top_speed"), long("paused_ms"),
                    real("acc_sum"), long("acc_count").toInt(), real("acc_best"), real("acc_worst"),
                    long("rejected").toInt()
                )
                val vehicle = if (vehicleIdx >= 0 && c.getInt(vehicleIdx) == 1) Vehicle.CAR else Vehicle.BIKE
                val ride = Ride(
                    long("id"), c.getString(c.getColumnIndexOrThrow("day")),
                    long("start_ms"), long("end_ms"), totals, vehicle
                )
                out.add(
                    ActiveRide(
                        ride, Mode.values()[long("mode").toInt()], long("paused_since"), long("updated_ms")
                    )
                )
            }
            out
        }

    companion object {
        private const val VERSION = 2
        @Volatile private var instance: RideDb? = null

        fun get(context: Context): RideDb =
            instance ?: synchronized(this) { instance ?: RideDb(context).also { instance = it } }
    }
}

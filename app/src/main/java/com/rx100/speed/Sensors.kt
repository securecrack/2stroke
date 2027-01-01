package com.rx100.speed

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationManager
import android.os.Handler
import android.os.Looper
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlin.math.sqrt

/** Fused Location Provider, falling back to the raw GPS provider without Play services. */
class LocationSource(
    private val context: Context,
    private val onLocation: (Location) -> Unit,
    private val looper: Looper = Looper.getMainLooper(),
    private val intervalMs: Long = 200L
) {
    private val fused = LocationServices.getFusedLocationProviderClient(context)
    private val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private var running = false

    private val callback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            if (running) result.locations.forEach(onLocation)
        }
    }

    private val gpsListener = object : android.location.LocationListener {
        override fun onLocationChanged(location: Location) {
            if (running) onLocation(location)
        }
        // Required on Android versions before 11.
        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
    }

    /** Only call after ACCESS_FINE_LOCATION has been granted. */
    fun start() {
        if (running) return
        running = true
        val playServices = GoogleApiAvailability.getInstance()
            .isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS
        if (playServices) startFused() else startGps()
    }

    @SuppressLint("MissingPermission")
    private fun startFused() {
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, intervalMs)
            .setMinUpdateIntervalMillis(intervalMs / 2)
            .setMaxUpdateDelayMillis(0L)
            .setMinUpdateDistanceMeters(0f)
            .build()
        fused.requestLocationUpdates(request, callback, looper)
            .addOnFailureListener { if (running) startGps() }
    }

    @SuppressLint("MissingPermission")
    private fun startGps() {
        if (manager.allProviders.contains(LocationManager.GPS_PROVIDER)) {
            manager.requestLocationUpdates(
                LocationManager.GPS_PROVIDER, 0L, 0f, gpsListener, looper
            )
        }
    }

    fun stop() {
        if (!running) return
        running = false
        fused.removeLocationUpdates(callback)
        manager.removeUpdates(gpsListener)
    }
}

/**
 * Reports how many satellites the GNSS receiver is using / can see. Used by the warm-up gate
 * and the signal panel so the user sees real constellation status instead of a blank field.
 */
class GnssSource(
    context: Context,
    private val onStatus: (used: Int, visible: Int) -> Unit,
    looper: Looper = Looper.getMainLooper()
) {
    private val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private val handler = Handler(looper)
    private var running = false

    private val callback = object : android.location.GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(status: android.location.GnssStatus) {
            if (!running) return
            var used = 0
            val visible = status.satelliteCount
            for (i in 0 until visible) if (status.usedInFix(i)) used++
            handler.post { if (running) onStatus(used, visible) }
        }
    }

    /** Only call after ACCESS_FINE_LOCATION has been granted. */
    @SuppressLint("MissingPermission")
    fun start() {
        if (running) return
        running = true
        val ok = runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                manager.registerGnssStatusCallback(callback, handler)
            } else {
                manager.registerGnssStatusCallback(callback)
            }
        }.isSuccess
        if (!ok) running = false
    }

    fun stop() {
        if (!running) return
        running = false
        runCatching { manager.unregisterGnssStatusCallback(callback) }
    }
}

/**
 * Reports low-pass filtered linear acceleration magnitude. Android's linear acceleration
 * sensor already uses the gyroscope (where fitted) to remove gravity. Filtering the vector
 * before taking its length cancels engine vibration.
 */
class MotionSource(
    context: Context,
    private val onMotion: (Long, Double) -> Unit,
    private val looper: Looper = Looper.getMainLooper()
) : SensorEventListener {
    private val manager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val linear: Sensor? = manager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
    private val sensor: Sensor? = linear ?: manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    private val gravity = FloatArray(3)
    private val filtered = FloatArray(3)
    private var lastNs = 0L

    fun start() {
        lastNs = 0L
        sensor?.let { manager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME, Handler(looper)) }
    }

    fun stop() = manager.unregisterListener(this)

    override fun onSensorChanged(event: SensorEvent) {
        if (lastNs == 0L) {
            lastNs = event.timestamp
            for (i in 0..2) {
                gravity[i] = if (linear == null) event.values[i] else 0f
                filtered[i] = 0f
            }
            return
        }
        val dt = ((event.timestamp - lastNs) / 1e9f).coerceIn(0f, 0.2f)
        lastNs = event.timestamp
        for (i in 0..2) {
            var value = event.values[i]
            if (linear == null) {
                gravity[i] += dt / (1.0f + dt) * (value - gravity[i])
                value -= gravity[i]
            }
            filtered[i] += dt / (0.15f + dt) * (value - filtered[i])
        }
        val magnitude = sqrt(filtered[0] * filtered[0] + filtered[1] * filtered[1] + filtered[2] * filtered[2])
        onMotion(event.timestamp, magnitude.toDouble())
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}

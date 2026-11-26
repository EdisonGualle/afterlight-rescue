package app.afterlight.rescue.sensors

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import androidx.core.content.ContextCompat
import app.afterlight.protocol.LocationFix
import app.afterlight.protocol.LocationSource
import app.afterlight.rescue.data.AppSettings
import kotlin.math.sqrt

/**
 * Keeps the last known fix up to date while the relay runs (location spec R1–R2). GNSS works
 * without Internet; underground it simply stops updating, and the stored fix keeps its real age.
 */
class LocationClues(private val context: Context, private val settings: AppSettings) {
    private val manager = context.getSystemService(LocationManager::class.java)
    private val registered = mutableSetOf<String>()

    private val listener = LocationListener { location -> remember(location) }

    /** FINE or COARSE: the user may choose "approximate" on Android 12+. */
    fun hasPermission(): Boolean = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        .any { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }

    /**
     * Registers every enabled provider not registered yet. Safe to call repeatedly: the relay calls it
     * on each tick, so a permission granted or a provider switched on later is picked up.
     */
    @SuppressLint("MissingPermission")
    @Synchronized
    fun start() {
        if (!hasPermission() || manager == null) return
        for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            if (provider in registered) continue
            if (!runCatching { manager.isProviderEnabled(provider) }.getOrDefault(false)) continue
            runCatching { manager.getLastKnownLocation(provider)?.let(::remember) }
            runCatching { manager.requestLocationUpdates(provider, UPDATE_MILLIS, 0f, listener, Looper.getMainLooper()) }
                .onSuccess { registered += provider }
        }
    }

    @Synchronized
    fun stop() {
        if (registered.isEmpty()) return
        runCatching { manager?.removeUpdates(listener) }
        registered.clear()
    }

    /** The last fix if it was measured within [freshMillis], else null (the SOS then says "no current fix"). */
    fun currentFix(nowMillis: Long, freshMillis: Long = FRESH_MILLIS): LocationFix? =
        settings.lastKnownFix?.takeIf { nowMillis - it.measuredAtMillis in 0..freshMillis }

    fun lastKnownFix(): LocationFix? = settings.lastKnownFix

    @Synchronized
    private fun remember(location: Location) {
        val previous = settings.lastKnownFix
        if (previous != null && previous.measuredAtMillis >= location.time) return
        val source = if (location.provider == LocationManager.GPS_PROVIDER) LocationSource.GNSS else LocationSource.NETWORK
        settings.lastKnownFix = LocationFix.of(
            location.latitude,
            location.longitude,
            location.accuracy.toInt().coerceIn(0, LocationFix.MAX_ACCURACY_METERS),
            source,
            location.time,
        )
    }

    private companion object {
        const val UPDATE_MILLIS = 60_000L
        const val FRESH_MILLIS = 2 * 60_000L
    }
}

/**
 * Records sustained strong acceleration as context (lifesignal spec R7). It never says
 * "earthquake": walking, running or dropping the phone produce similar readings.
 */
class ShakeMonitor(context: Context) : SensorEventListener {
    private val manager = context.getSystemService(SensorManager::class.java)
    private var strongSince = 0L

    /** Time and peak (milli-g) of the latest sustained shaking, if any. */
    @Volatile var lastShaking: Pair<Long, Int>? = null
        private set
    private var peak = 0

    fun start() {
        val sensor = manager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        manager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_UI)
    }

    fun stop() = manager?.unregisterListener(this) ?: Unit

    override fun onSensorChanged(event: SensorEvent) {
        val (x, y, z) = Triple(event.values[0], event.values[1], event.values[2])
        val milliG = (sqrt(x * x + y * y + z * z) / SensorManager.GRAVITY_EARTH * 1000).toInt()
        val now = System.currentTimeMillis()
        if (milliG >= THRESHOLD_MILLI_G) {
            if (strongSince == 0L) { strongSince = now; peak = 0 }
            peak = maxOf(peak, milliG)
            if (now - strongSince >= SUSTAINED_MILLIS) lastShaking = now to peak
        } else {
            strongSince = 0L
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private companion object {
        const val THRESHOLD_MILLI_G = 1_800
        const val SUSTAINED_MILLIS = 2_000L
    }
}

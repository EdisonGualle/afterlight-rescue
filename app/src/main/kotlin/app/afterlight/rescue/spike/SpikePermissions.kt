package app.afterlight.rescue.spike

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * Runtime permissions Nearby Connections needs on this Android version
 * (developers.google.com/nearby/connections/android/get-started).
 *
 * - Android 12+: BLUETOOTH_SCAN, _ADVERTISE, _CONNECT. Android 13+: NEARBY_WIFI_DEVICES.
 * - Up to Android 12L: location. FINE and COARSE are requested together, as Android requires
 *   (developer.android.com/develop/sensors-and-location/location/permissions/runtime), and
 *   either one counts, because the user may pick "approximate".
 * - Notifications are optional: the foreground service runs without them.
 */
object SpikePermissions {
    private val LOCATION = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

    /** What to request for the radio to work. */
    fun required(): List<String> = buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            add(Manifest.permission.BLUETOOTH_ADVERTISE)
            add(Manifest.permission.BLUETOOTH_CONNECT)
            add(Manifest.permission.BLUETOOTH_SCAN)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.NEARBY_WIFI_DEVICES)
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.S_V2) addAll(LOCATION)
    }

    fun optional(): List<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) listOf(Manifest.permission.POST_NOTIFICATIONS) else emptyList()

    /** Required permissions still missing. The location pair counts as granted if either is granted. */
    fun missing(context: Context): List<String> {
        val denied = required().filterNot { granted(context, it) }
        val locationOk = LOCATION.any { granted(context, it) }
        return if (locationOk) denied - LOCATION.toSet() else denied
    }

    fun granted(context: Context, permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
}

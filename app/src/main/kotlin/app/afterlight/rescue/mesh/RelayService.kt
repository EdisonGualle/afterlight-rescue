package app.afterlight.rescue.mesh

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import app.afterlight.rescue.AfterlightApp
import app.afterlight.rescue.MainActivity
import app.afterlight.rescue.R

/**
 * Keeps the real-mode relay running with the screen off (mesh-network R8.1). Started only from a
 * visible user action, because Android 12+ restricts starting foreground services from the background.
 */
class RelayService : LifecycleService() {
    private val runtime get() = (application as AfterlightApp).meshRuntime

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_STOP) {
            runtime.stop()
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(), foregroundTypes(withLocation = true))
        } catch (_: SecurityException) {
            // The location type also needs location services switched on; fall back to the radio type only.
            try {
                ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(), foregroundTypes(withLocation = false))
            } catch (_: SecurityException) {
                // Radio permissions were revoked meanwhile: do not crash, just stop.
                stopSelf()
                return START_NOT_STICKY
            }
        }
        runtime.start()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        runtime.stop()
        super.onDestroy()
    }

    /** The location type is declared only when the permission is granted; otherwise Android 14+ refuses to start. */
    private fun foregroundTypes(withLocation: Boolean): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return 0
        var types = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        if (withLocation && MeshPermissions.hasLocation(this)) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        return types
    }

    private fun notification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(CHANNEL_ID, getString(R.string.relay_channel_name), NotificationManager.IMPORTANCE_LOW)
        channel.description = getString(R.string.relay_channel_description)
        manager.createNotificationChannel(channel)
        // SINGLE_TOP + CLEAR_TOP: tapping the notification returns to the open screen instead of stacking a new one.
        val launch = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val openApp = PendingIntent.getActivity(this, 0, launch, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_node)
            .setContentTitle(getString(R.string.relay_notification_title))
            .setContentText(getString(R.string.relay_notification_text))
            .setContentIntent(openApp)
            .setOngoing(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "mesh_relay"
        private const val NOTIFICATION_ID = 2
        private const val ACTION_STOP = "app.afterlight.rescue.action.STOP_RELAY"

        fun start(context: Context) = ContextCompat.startForegroundService(context, Intent(context, RelayService::class.java))

        fun stop(context: Context) {
            context.startService(Intent(context, RelayService::class.java).setAction(ACTION_STOP))
        }
    }
}

/**
 * Runtime permissions of real mode.
 * - Required: only what the radio needs on this Android version (see SpikePermissions).
 * - Optional: location for the SOS clues on Android 13+ (FINE and COARSE together), notifications,
 *   and SMS/calls. Without SMS or calls the app opens the SMS app or the dialer instead.
 */
object MeshPermissions {
    private val spike = app.afterlight.rescue.spike.SpikePermissions
    private val LOCATION = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

    fun required(): List<String> = spike.required()

    fun missing(context: Context): List<String> = spike.missing(context)

    /** Optional permissions not granted yet. The location pair counts as granted if either is. */
    fun optionalMissing(context: Context): List<String> {
        val optional = buildList {
            if (LOCATION.none { spike.granted(context, it) }) addAll(LOCATION)
            addAll(spike.optional())
            add(Manifest.permission.SEND_SMS)
            add(Manifest.permission.CALL_PHONE)
        }
        return optional.filterNot { spike.granted(context, it) }.distinct()
    }

    fun hasLocation(context: Context): Boolean = LOCATION.any { spike.granted(context, it) }
}

package app.afterlight.rescue.spike

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import app.afterlight.rescue.AfterlightApp
import app.afterlight.rescue.MainActivity
import app.afterlight.rescue.R
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Foreground service that keeps the spike node alive with the screen off, and sends a test
 * envelope to connected peers every [SEND_INTERVAL_MILLIS] so screen-locked behaviour can be measured.
 *
 * Started only from a visible user action (Android 12+ restricts background starts).
 */
class SpikeNodeService : LifecycleService() {

    private val node get() = (application as AfterlightApp).spikeNode
    private var sender: Job? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_STOP) {
            stopNode()
            return START_NOT_STICKY
        }
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification(),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0,
        )
        node.start()
        if (sender?.isActive != true) {
            sender = lifecycleScope.launch {
                while (isActive) {
                    delay(SEND_INTERVAL_MILLIS)
                    node.sendToAllConnected()
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        node.stop()
        super.onDestroy()
    }

    private fun stopNode() {
        sender?.cancel()
        node.stop()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun buildNotification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(CHANNEL_ID, getString(R.string.notification_channel_name), NotificationManager.IMPORTANCE_LOW)
        channel.description = getString(R.string.notification_channel_description)
        manager.createNotificationChannel(channel)
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_node)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(getString(R.string.notification_text))
            .setContentIntent(openApp)
            .setOngoing(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "relay_node"
        private const val NOTIFICATION_ID = 1
        private const val ACTION_STOP = "app.afterlight.rescue.action.STOP_NODE"
        const val SEND_INTERVAL_MILLIS = 15_000L

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, SpikeNodeService::class.java))
        }

        fun stop(context: Context) {
            context.startService(Intent(context, SpikeNodeService::class.java).setAction(ACTION_STOP))
        }
    }
}

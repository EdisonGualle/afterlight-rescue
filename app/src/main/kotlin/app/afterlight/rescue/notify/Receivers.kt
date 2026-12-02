package app.afterlight.rescue.notify

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.afterlight.lifesignal.Answer
import app.afterlight.rescue.AfterlightApp
import app.afterlight.rescue.MainActivity
import app.afterlight.rescue.R

/** Radio result of the escalation SMS. Only RESULT_OK marks it sent; anything else is retried. */
class SmsSentReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val sosId = intent.getStringExtra(EXTRA_SOS_ID) ?: return
        (context.applicationContext as AfterlightApp).meshRuntime.onSmsResult(sosId, resultCode == Activity.RESULT_OK)
    }

    companion object {
        const val EXTRA_SOS_ID = "sos_id"
    }
}

/** "I'm OK" / "I need help" from the notification, without opening the app. */
class WellbeingAnswerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val answer = intent.getStringExtra(EXTRA_ANSWER)?.let { runCatching { Answer.valueOf(it) }.getOrNull() } ?: return
        (context.applicationContext as AfterlightApp).meshRuntime.answerWellbeing(answer)
    }

    companion object {
        const val EXTRA_ANSWER = "answer"
    }
}

/** High-priority "Are you OK?" notification with answer buttons, and incoming check-ins. */
object WellbeingNotifier {
    private const val CHANNEL_ID = "wellbeing_question"
    private const val QUESTION_ID = 10
    private const val CHECKIN_ID = 11

    fun showQuestion(context: Context, secondsLeft: Long) {
        if (!canNotify(context)) return
        ensureChannel(context)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_node)
            .setContentTitle(context.getString(R.string.wb_notification_title))
            .setContentText(context.getString(R.string.wb_notification_text, secondsLeft))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setOnlyAlertOnce(false)
            .setAutoCancel(false)
            .setOngoing(true)
            .setContentIntent(openApp(context))
            .addAction(0, context.getString(R.string.sim_watch_ok), answer(context, Answer.OK))
            .addAction(0, context.getString(R.string.sim_watch_help), answer(context, Answer.NEED_HELP))
            .build()
        post(context, QUESTION_ID, notification)
    }

    fun clearQuestion(context: Context) = NotificationManagerCompat.from(context).cancel(QUESTION_ID)

    fun showCheckin(context: Context, from: String) {
        if (!canNotify(context)) return
        ensureChannel(context)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_node)
            .setContentTitle(context.getString(R.string.checkin_notification_title, from))
            .setContentText(context.getString(R.string.checkin_notification_text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(openApp(context))
            .build()
        post(context, CHECKIN_ID, notification)
    }

    /**
     * True when "Are you OK?" can reach the person: notifications allowed for the app and the
     * question channel not blocked. The wellbeing loop never sends an automatic SOS without it.
     */
    fun canAsk(context: Context): Boolean {
        val manager = NotificationManagerCompat.from(context)
        if (!canNotify(context) || !manager.areNotificationsEnabled()) return false
        val channel = context.getSystemService(NotificationManager::class.java).getNotificationChannel(CHANNEL_ID)
        return channel == null || channel.importance != NotificationManager.IMPORTANCE_NONE
    }

    private fun canNotify(context: Context) =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** The only place that posts, with the permission check inline where the call happens. */
    private fun post(context: Context, id: Int, notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        try {
            NotificationManagerCompat.from(context).notify(id, notification)
        } catch (_: SecurityException) {
            // Permission revoked between the check and the call: nothing is shown, nothing crashes.
        }
    }

    private fun ensureChannel(context: Context) {
        val channel = NotificationChannel(CHANNEL_ID, context.getString(R.string.wb_channel_name), NotificationManager.IMPORTANCE_HIGH).apply {
            description = context.getString(R.string.wb_channel_description)
            enableVibration(true)
        }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun answer(context: Context, answer: Answer): PendingIntent = PendingIntent.getBroadcast(
        context,
        answer.ordinal + 1,
        Intent(context, WellbeingAnswerReceiver::class.java).putExtra(WellbeingAnswerReceiver.EXTRA_ANSWER, answer.name),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}

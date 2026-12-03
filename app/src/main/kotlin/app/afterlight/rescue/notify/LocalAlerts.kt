package app.afterlight.rescue.notify

import android.Manifest
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.telecom.TelecomManager
import android.telephony.SmsManager
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import app.afterlight.protocol.LocationFix
import app.afterlight.protocol.SosTrigger
import app.afterlight.rescue.R
import app.afterlight.rescue.data.AppSettings
import app.afterlight.rescue.data.FamilyContact
import java.text.DateFormat
import java.util.Date

/** What a direct notification attempt did, shown to the user (sos-management R8.7). */
enum class DirectPath { SMS_SENT, SMS_COMPOSER_OPENED, CALL_STARTED, DIALER_OPENED, FAILED }

/**
 * Direct notifications from the person's own phone when it has a cellular signal (sos-management R8).
 * Emergency numbers are never called automatically: Android forbids it, and a human places that call.
 */
object LocalAlerts {

    /** Emergency number for the button: the user's override, else the network or SIM country, else 112. */
    fun emergencyNumber(context: Context, settings: AppSettings): String {
        settings.emergencyOverride.takeIf(EmergencyNumbers::isValidOverride)?.let { return it }
        val telephony = context.getSystemService(TelephonyManager::class.java)
        val iso = runCatching { telephony?.networkCountryIso?.ifBlank { null } ?: telephony?.simCountryIso }.getOrNull()
        return EmergencyNumbers.forCountry(iso)
    }

    /** Opens the dialer with the emergency number filled in. The person presses call. */
    fun dialEmergency(context: Context, number: String): DirectPath =
        start(context, Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)), DirectPath.DIALER_OPENED)

    /** The family SMS for both the automatic escalation and the manual button, built by [FamilySms]. */
    fun smsText(context: Context, trigger: SosTrigger, displayName: String, sosAtMillis: Long, emergency: String, fix: LocationFix?): String {
        val texts = FamilySmsTexts(
            message = context.getString(R.string.sms_template),
            automaticMessage = context.getString(R.string.sms_template_automatic),
            position = context.getString(R.string.sms_position),
            noPosition = context.getString(R.string.sms_no_position),
            someone = context.getString(R.string.sms_someone),
            sourceGnss = context.getString(R.string.sms_source_gnss),
            sourceNetwork = context.getString(R.string.sms_source_network),
            sourceFixedNode = context.getString(R.string.sms_source_fixed_node),
        )
        val time = DateFormat.getTimeInstance(DateFormat.SHORT)
        // A fix can be hours old, so its measurement time also carries the date.
        val dateTime = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
        return FamilySms.compose(texts, trigger, displayName, time.format(Date(sosAtMillis)), emergency, fix) { dateTime.format(Date(it)) }
    }

    fun canSendSms(context: Context) = granted(context, Manifest.permission.SEND_SMS) && hasTelephony(context)

    fun canCall(context: Context) = granted(context, Manifest.permission.CALL_PHONE) && hasTelephony(context)

    /**
     * Sends the fixed-template SMS in the background and reports the radio's result to
     * [SmsSentReceiver]: success only when the network accepted it, so "no signal" is retried.
     */
    fun sendSmsInBackground(context: Context, family: List<FamilyContact>, text: String, sosId: String): Boolean {
        if (!canSendSms(context) || family.isEmpty()) return false
        return runCatching {
            val sms = smsManager(context)
            family.forEachIndexed { index, contact ->
                val parts = sms.divideMessage(text)
                val sent = PendingIntent.getBroadcast(
                    context,
                    SMS_REQUEST_BASE + index,
                    Intent(context, SmsSentReceiver::class.java).putExtra(SmsSentReceiver.EXTRA_SOS_ID, sosId),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
                sms.sendMultipartTextMessage(contact.phone, null, parts, ArrayList(List(parts.size) { sent }), null)
            }
            true
        }.getOrDefault(false)
    }

    /**
     * Calls a family contact on speaker from the relay service. TelecomManager.placeCall is a system
     * service call, not an activity start, so it works while the app is in the background.
     */
    fun placeCallInBackground(context: Context, contact: FamilyContact): Boolean {
        if (!canCall(context)) return false
        return try {
            val extras = Bundle().apply { putBoolean(TelecomManager.EXTRA_START_CALL_WITH_SPEAKERPHONE, true) }
            context.getSystemService(TelecomManager::class.java).placeCall(Uri.fromParts("tel", contact.phone, null), extras)
            true
        } catch (_: SecurityException) {
            false
        } catch (_: RuntimeException) {
            false
        }
    }

    /** Manual button: automatic with SEND_SMS, otherwise the SMS app opens pre-filled. */
    fun smsFamily(context: Context, family: List<FamilyContact>, text: String): DirectPath {
        if (family.isEmpty()) return DirectPath.FAILED
        if (canSendSms(context)) {
            return runCatching {
                val sms = smsManager(context)
                family.forEach { sms.sendMultipartTextMessage(it.phone, null, sms.divideMessage(text), null, null) }
                DirectPath.SMS_SENT
            }.getOrDefault(DirectPath.FAILED)
        }
        val uri = Uri.parse("smsto:" + family.joinToString(";") { Uri.encode(it.phone) })
        return start(context, Intent(Intent.ACTION_SENDTO, uri).putExtra("sms_body", text), DirectPath.SMS_COMPOSER_OPENED)
    }

    /** Manual button: calls with CALL_PHONE, otherwise opens the dialer. Never an emergency number. */
    fun callFamily(context: Context, contact: FamilyContact): DirectPath {
        // fromParts escapes '#' and '*', which Uri.parse would treat as URI syntax.
        val uri = Uri.fromParts("tel", contact.phone, null)
        return if (canCall(context)) {
            start(context, Intent(Intent.ACTION_CALL, uri), DirectPath.CALL_STARTED)
        } else {
            start(context, Intent(Intent.ACTION_DIAL, uri), DirectPath.DIALER_OPENED)
        }
    }

    private fun smsManager(context: Context): SmsManager =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(SmsManager::class.java)
        } else {
            @Suppress("DEPRECATION")
            SmsManager.getDefault()
        }

    private fun hasTelephony(context: Context) = context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)

    private fun granted(context: Context, permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    private fun start(context: Context, intent: Intent, success: DirectPath): DirectPath = try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        success
    } catch (_: ActivityNotFoundException) {
        DirectPath.FAILED
    } catch (_: SecurityException) {
        DirectPath.FAILED
    }

    private const val SMS_REQUEST_BASE = 4100
}

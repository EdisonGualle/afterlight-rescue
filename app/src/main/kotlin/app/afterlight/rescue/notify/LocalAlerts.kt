package app.afterlight.rescue.notify

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import app.afterlight.rescue.R
import app.afterlight.rescue.data.FamilyContact

/** What a direct notification attempt did, shown to the user (sos-management R8.7). */
enum class DirectPath { SMS_SENT, SMS_COMPOSER_OPENED, CALL_STARTED, DIALER_OPENED, FAILED }

/**
 * Direct notifications from the person's own phone when it has a cellular signal (sos-management R8).
 * Emergency numbers are never called automatically: Android forbids it, and a human places that call.
 */
object LocalAlerts {

    /** Opens the dialer with the emergency number filled in. The person presses call. */
    fun dialEmergency(context: Context): DirectPath = start(context, Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + context.getString(R.string.emergency_number))), DirectPath.DIALER_OPENED)

    /**
     * Sends the fixed-template SMS to every family contact. With SEND_SMS granted it is automatic;
     * otherwise the SMS app opens pre-filled and the person presses send.
     */
    fun smsFamily(context: Context, family: List<FamilyContact>, displayName: String, atText: String): DirectPath {
        if (family.isEmpty()) return DirectPath.FAILED
        val text = context.getString(R.string.sms_template, displayName.ifBlank { context.getString(R.string.sms_someone) }, atText)
        if (granted(context, Manifest.permission.SEND_SMS)) {
            return runCatching {
                val sms = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                    context.getSystemService(SmsManager::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    SmsManager.getDefault()
                }
                family.forEach { sms.sendMultipartTextMessage(it.phone, null, sms.divideMessage(text), null, null) }
                DirectPath.SMS_SENT
            }.getOrDefault(DirectPath.FAILED)
        }
        val uri = Uri.parse("smsto:" + family.joinToString(";") { it.phone })
        return start(context, Intent(Intent.ACTION_SENDTO, uri).putExtra("sms_body", text), DirectPath.SMS_COMPOSER_OPENED)
    }

    /** Calls a family contact (never an emergency number). Falls back to the dialer without CALL_PHONE. */
    fun callFamily(context: Context, contact: FamilyContact): DirectPath {
        // fromParts escapes '#' and '*', which Uri.parse would treat as URI syntax.
        val uri = Uri.fromParts("tel", contact.phone, null)
        return if (granted(context, Manifest.permission.CALL_PHONE)) {
            start(context, Intent(Intent.ACTION_CALL, uri), DirectPath.CALL_STARTED)
        } else {
            start(context, Intent(Intent.ACTION_DIAL, uri), DirectPath.DIALER_OPENED)
        }
    }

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
}

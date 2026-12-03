package app.afterlight.rescue.notify

import app.afterlight.protocol.Evidence
import app.afterlight.protocol.SosTrigger
import app.afterlight.rescue.health.SIMULATED_SOURCE

/** What the escalation should do now for the active SOS. Pure, so it is unit-tested on the JVM. */
enum class EscalationStep { NONE, SEND_SMS, PLACE_CALL }

/** Persisted progress of the direct notifications for one SOS. */
data class EscalationState(
    val sosId: String,
    val smsSent: Boolean = false,
    val lastSmsAttemptMillis: Long = 0,
    val callPlaced: Boolean = false,
)

data class EscalationContext(
    val sosActive: Boolean,
    val trigger: SosTrigger,
    val familyContacts: Int,
    val canSendSms: Boolean,
    val canCall: Boolean,
    val nowMillis: Long,
    /** The SOS is automatic and came only from this app's simulated test reading ([EscalationPlanner.testReadingOnly]). */
    val testReadingOnly: Boolean = false,
)

/**
 * Direct notifications from the person's own phone (sos-management R8.2, R8.3):
 * - SMS to every contact as soon as the phone can send one, retried every [SMS_RETRY_MILLIS]
 *   until the radio confirms it was sent (no signal means it fails and is retried).
 * - After the SMS, one call to the first contact, only for an automatic SOS: the person did not
 *   answer, so someone should hear the room. A manual SOS does not call, because the person may
 *   need to stay silent.
 * - Never an emergency number: Android forbids it and a human places that call.
 * - Nothing for an automatic SOS that only the simulated test reading caused. It still travels the
 *   mesh with that reading labelled as simulated, but no real person is texted or called.
 */
object EscalationPlanner {
    const val SMS_RETRY_MILLIS = 60_000L

    fun next(state: EscalationState, context: EscalationContext): EscalationStep = when {
        !context.sosActive || context.familyContacts == 0 || context.testReadingOnly -> EscalationStep.NONE
        !state.smsSent -> when {
            !context.canSendSms -> EscalationStep.NONE
            context.nowMillis - state.lastSmsAttemptMillis < SMS_RETRY_MILLIS -> EscalationStep.NONE
            else -> EscalationStep.SEND_SMS
        }
        context.trigger == SosTrigger.AUTOMATIC_NO_RESPONSE && !state.callPlaced && context.canCall -> EscalationStep.PLACE_CALL
        else -> EscalationStep.NONE
    }

    /**
     * True for an automatic SOS whose heart-rate evidence all comes from this app's own test
     * reading ([SIMULATED_SOURCE]). False for a manual SOS, without heart-rate evidence, or when
     * any reading comes from another source.
     */
    fun testReadingOnly(trigger: SosTrigger, evidence: List<Evidence>): Boolean {
        if (trigger != SosTrigger.AUTOMATIC_NO_RESPONSE) return false
        val heartRate = evidence.filterIsInstance<Evidence.HeartRate>()
        return heartRate.isNotEmpty() && heartRate.all { it.source == SIMULATED_SOURCE }
    }
}

/**
 * Emergency number shown on the "Call ..." button, from the country of the network or SIM.
 *
 * Only countries with ONE general emergency number are listed. Countries that split police,
 * ambulance and fire across different numbers are left out on purpose, so the app never sends a
 * call to the wrong service: they get 112, which GSM phones route to emergency services in most
 * countries, and the user can set the right number in setup.
 */
object EmergencyNumbers {
    private val byCountry = buildMap {
        listOf("ec", "us", "ca", "mx", "ar", "uy", "py", "cr", "pa", "sv", "hn", "do", "ve").forEach { put(it, "911") }
        listOf("es", "fr", "de", "it", "pt", "ie", "nl", "be", "at", "pl", "se", "fi", "dk", "in").forEach { put(it, "112") }
        put("co", "123")
        put("gb", "999")
        put("au", "000")
        put("nz", "111")
    }

    const val FALLBACK = "112"

    fun forCountry(iso: String?): String = iso?.lowercase()?.let(byCountry::get) ?: FALLBACK

    /** 2 to 6 digits: the shape of a short emergency number. */
    fun isValidOverride(value: String): Boolean = value.matches(Regex("^[0-9]{2,6}$"))
}

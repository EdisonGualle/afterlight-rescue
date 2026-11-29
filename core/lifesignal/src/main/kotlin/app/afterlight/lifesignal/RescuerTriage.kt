package app.afterlight.lifesignal

import app.afterlight.protocol.Evidence
import app.afterlight.protocol.LocationFix
import app.afterlight.protocol.LocationSource
import app.afterlight.protocol.SightingPayload
import app.afterlight.protocol.SosPayload
import app.afterlight.protocol.SosTrigger
import java.util.Locale

/** What the rescuer needs to see for one SOS. [payload] is null when it could not be decrypted. */
data class TriageInput(
    val id: String,
    val createdAtMillis: Long,
    val acknowledged: Boolean,
    val payload: SosPayload?,
    val sightings: List<SightingPayload>,
)

/** Explainable ranking for human follow-up. [reasons] say why; nothing here is a diagnosis. */
data class TriageResult(val id: String, val level: RiskLevel, val reasons: List<String>, val summary: List<String>)

/**
 * Deterministic triage and evidence summary for the rescuer inbox (lifesignal R5.3, sos-management R10).
 *
 * - Ranks: unconfirmed before confirmed, then by level, then the one waiting longest first.
 * - Summarises every clue with its source and age, newest first, in plain sentences.
 * - Never states a health, life or death condition; a property test checks the vocabulary.
 *
 * It is rule-based on purpose: predictable, offline and auditable. A language model could rephrase
 * this summary, but must receive only this evidence and pass the same vocabulary test.
 */
object RescuerTriage {

    fun rank(inputs: List<TriageInput>, nowMillis: Long): List<TriageResult> =
        inputs.map { assess(it, nowMillis) to it }
            .sortedWith(
                compareBy<Pair<TriageResult, TriageInput>> { it.second.acknowledged }
                    .thenByDescending { it.first.level.ordinal }
                    .thenBy { it.second.createdAtMillis },
            )
            .map { it.first }

    fun assess(input: TriageInput, nowMillis: Long): TriageResult {
        val payload = input.payload
        val reasons = mutableListOf<String>()
        val level = when {
            input.acknowledged -> RiskLevel.LOW.also { reasons += "A rescuer already confirmed receipt" }
            payload == null -> RiskLevel.MEDIUM.also { reasons += "Details are encrypted for another rescuer" }
            payload.trigger == SosTrigger.MANUAL -> RiskLevel.HIGH.also { reasons += "The person asked for help" }
            else -> RiskLevel.HIGH.also { reasons += "No answer to \"Are you OK?\" after an out-of-range reading" }
        }
        if (payload != null && !input.acknowledged) {
            if (payload.currentFix == null && input.sightings.none { it.fix != null }) reasons += "No current position: search starts from the last clue"
            if (payload.evidence.any { it is Evidence.Shaking }) reasons += "Strong shaking was measured near the time of the request"
        }
        return TriageResult(input.id, level, reasons, summary(input, nowMillis))
    }

    private fun summary(input: TriageInput, now: Long): List<String> {
        val lines = mutableListOf<Pair<Long, String>>()
        val payload = input.payload
        lines += input.createdAtMillis to when (payload?.trigger) {
            SosTrigger.MANUAL -> "Pressed SOS ${age(now, input.createdAtMillis)}"
            SosTrigger.AUTOMATIC_NO_RESPONSE -> "Automatic SOS ${age(now, input.createdAtMillis)}: no answer to \"Are you OK?\""
            null -> "SOS ${age(now, input.createdAtMillis)}; details not readable on this device"
        }
        if (payload != null) {
            payload.currentFix?.let { lines += it.measuredAtMillis to "Position at SOS time: ${fix(it)}, ${age(now, it.measuredAtMillis)}" }
                ?: run { lines += input.createdAtMillis to "No current position when the SOS was created" }
            payload.lastKnownFix?.let { lines += it.measuredAtMillis to "Last known position: ${fix(it)}, ${age(now, it.measuredAtMillis)} (${source(it.source)})" }
            payload.evidence.forEach { evidence ->
                lines += when (evidence) {
                    is Evidence.HeartRate -> evidence.measuredAtMillis to "Heart rate ${evidence.bpm} bpm, measured ${age(now, evidence.measuredAtMillis)} (${evidence.source})"
                    is Evidence.Steps -> evidence.endMillis to "${evidence.count} steps, measured until ${age(now, evidence.endMillis)} (${evidence.source})"
                    is Evidence.Shaking -> evidence.atMillis to "Strong phone shaking ${age(now, evidence.atMillis)} (context only)"
                }
            }
        }
        input.sightings.forEach { s ->
            val where = s.fix?.let { ", ${fix(it)}" }.orEmpty()
            lines += s.receivedAtMillis to "Received near \"${s.nodeLabel}\" ${age(now, s.receivedAtMillis)}$where"
        }
        return lines.sortedByDescending { it.first }.map { it.second } + DISCLAIMER
    }

    const val DISCLAIMER = "Evidence only, not a diagnosis. Verify in person or call the emergency number."

    private fun age(now: Long, at: Long): String {
        val minutes = (now - at).coerceAtLeast(0) / 60_000
        return when {
            minutes < 1 -> "less than a minute ago"
            minutes < 120 -> "$minutes min ago"
            else -> "${minutes / 60} h ago"
        }
    }

    private fun fix(f: LocationFix) = String.format(Locale.US, "%.5f, %.5f ±%d m", f.latitude, f.longitude, f.accuracyMeters)

    private fun source(s: LocationSource) = when (s) {
        LocationSource.GNSS -> "GPS"
        LocationSource.NETWORK -> "network"
        LocationSource.FIXED_NODE -> "fixed node"
    }
}

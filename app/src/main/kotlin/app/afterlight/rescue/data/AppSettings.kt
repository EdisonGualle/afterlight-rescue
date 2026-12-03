package app.afterlight.rescue.data

import android.content.Context
import android.util.Base64
import app.afterlight.crypto.PayloadSealer
import app.afterlight.crypto.RecipientKeys
import app.afterlight.protocol.LocationFix
import app.afterlight.protocol.LocationSource
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.UUID

enum class Role { CITIZEN, RESCUER, FIXED_NODE }

/**
 * A rescuer's public keys, exchanged once by pairing code: the Ed25519 key that signs ACKs and the
 * X25519 key SOS payloads are encrypted to.
 */
class RescuerPairing(val signingKey: ByteArray, val recipientKey: ByteArray) {
    init {
        require(signingKey.size == 32 && recipientKey.size == 32) { "keys are 32 bytes" }
    }

    val recipientKeyId: ByteArray get() = RecipientKeys.keyId(recipientKey)

    /** "AL1:" + Base64url(signing key | recipient key). Shared offline (copy, Quick Share, message). */
    fun code(): String = PREFIX + Base64.encodeToString(signingKey + recipientKey, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

    /** Short fingerprint both people compare on screen before trusting the code (security-privacy R2.2). */
    fun fingerprint(): String = fingerprintOf(signingKey + recipientKey)

    companion object {
        private const val PREFIX = "AL1:"

        /**
         * Returns null unless the code decodes to two 32-byte keys AND the recipient key actually
         * works for encryption, so a bad code is refused when pasted instead of failing at SOS time.
         */
        fun parseOrNull(code: String): RescuerPairing? {
            val trimmed = code.trim()
            if (!trimmed.startsWith(PREFIX)) return null
            val bytes = runCatching { Base64.decode(trimmed.removePrefix(PREFIX), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING) }.getOrNull()
            if (bytes?.size != 64) return null
            val pairing = RescuerPairing(bytes.copyOfRange(0, 32), bytes.copyOfRange(32, 64))
            val usable = runCatching { PayloadSealer.seal(byteArrayOf(0), listOf(pairing.recipientKey), UUID.randomUUID()) }.isSuccess
            return if (usable) pairing else null
        }

        fun fingerprintOf(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).take(4).joinToString("-") { "%02X".format(it) }
    }
}

/** A family member. Phone numbers stay on this device unless the user registers with the server. */
data class FamilyContact(val name: String, val phone: String) {
    override fun toString(): String = "FamilyContact(redacted)"
}

/** Local settings. Contacts and pairing are personal data and are excluded from backups (manifest). */
class AppSettings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var role: Role?
        get() = prefs.getString("role", null)?.let { runCatching { Role.valueOf(it) }.getOrNull() }
        set(value) = prefs.edit().putString("role", value?.name).apply()

    var displayName: String
        get() = prefs.getString("display_name", "").orEmpty()
        // Byte limit of SosPayload.displayName; counting characters would let accented or CJK names overflow it.
        set(value) = prefs.edit().putString("display_name", truncateUtf8(value, app.afterlight.protocol.SosPayload.MAX_NAME_BYTES)).apply()

    var rescuer: RescuerPairing?
        get() = prefs.getString("rescuer_code", null)?.let(RescuerPairing::parseOrNull)
        set(value) = prefs.edit().putString("rescuer_code", value?.code()).apply()

    var family: List<FamilyContact>
        get() {
            val array = runCatching { JSONArray(prefs.getString("family", "[]")) }.getOrDefault(JSONArray())
            return (0 until array.length()).map { array.getJSONObject(it) }.map { FamilyContact(it.getString("name"), it.getString("phone")) }
        }
        set(value) {
            val array = JSONArray()
            value.take(MAX_FAMILY).forEach { array.put(JSONObject().put("name", it.name).put("phone", it.phone)) }
            prefs.edit().putString("family", array.toString()).apply()
        }

    /** Base URL of the optional sync server, for example https://afterlight.example.org. Blank disables the gateway. */
    var serverUrl: String
        get() = prefs.getString("server_url", "").orEmpty()
        set(value) = prefs.edit().putString("server_url", value.trim().trimEnd('/')).apply()

    /** Consent to sign coarse sightings with this phone's position (mesh-network R9.4). */
    var sightingsConsent: Boolean
        get() = prefs.getBoolean("sightings_consent", false)
        set(value) = prefs.edit().putBoolean("sightings_consent", value).apply()

    var fixedNodeLabel: String
        get() = prefs.getString("fixed_label", "").orEmpty()
        set(value) = prefs.edit().putString("fixed_label", truncateUtf8(value, app.afterlight.protocol.SightingPayload.MAX_LABEL_BYTES)).apply()

    /** Configured position of a fixed node, or null. */
    var fixedNodePosition: LocationFix?
        get() {
            if (!prefs.contains("fixed_lat")) return null
            return LocationFix(prefs.getInt("fixed_lat", 0), prefs.getInt("fixed_lon", 0), prefs.getInt("fixed_acc", 10), LocationSource.FIXED_NODE, prefs.getLong("fixed_at", 0))
        }
        set(value) {
            val edit = prefs.edit()
            if (value == null) {
                edit.remove("fixed_lat").remove("fixed_lon").remove("fixed_acc").remove("fixed_at")
            } else {
                edit.putInt("fixed_lat", value.latitudeE7).putInt("fixed_lon", value.longitudeE7).putInt("fixed_acc", value.accuracyMeters).putLong("fixed_at", value.measuredAtMillis)
            }
            edit.apply()
        }

    /** Last known fix (location spec R2): only the latest one is kept, never a history. */
    var lastKnownFix: LocationFix?
        get() {
            if (!prefs.contains("last_lat")) return null
            val source = LocationSource.fromCode(prefs.getInt("last_src", LocationSource.GNSS.code)) ?: LocationSource.GNSS
            return LocationFix(prefs.getInt("last_lat", 0), prefs.getInt("last_lon", 0), prefs.getInt("last_acc", 0), source, prefs.getLong("last_at", 0))
        }
        set(value) {
            if (value == null) return
            prefs.edit().putInt("last_lat", value.latitudeE7).putInt("last_lon", value.longitudeE7).putInt("last_acc", value.accuracyMeters)
                .putInt("last_src", value.source.code).putLong("last_at", value.measuredAtMillis).apply()
        }

    /**
     * People paired by code (family). Their SOS is sealed to me and mine to them, and we can ask
     * each other "Are you OK?" over the mesh. Up to [MAX_PEOPLE], so with the rescuer an SOS has at
     * most four recipients (PayloadSealer.MAX_RECIPIENTS).
     */
    var people: List<Person>
        get() {
            val array = runCatching { JSONArray(prefs.getString("people", "[]")) }.getOrDefault(JSONArray())
            return (0 until array.length()).mapNotNull { i ->
                val o = array.getJSONObject(i)
                RescuerPairing.parseOrNull(o.optString("code"))?.let { Person(o.optString("name"), it) }
            }
        }
        set(value) {
            val array = JSONArray()
            value.distinctBy { it.pairing.code() }.take(MAX_PEOPLE).forEach { array.put(JSONObject().put("name", it.name).put("code", it.pairing.code())) }
            prefs.edit().putString("people", array.toString()).apply()
        }

    /** Watch monitoring through Health Connect, off until the person turns it on. */
    var watchMonitoring: Boolean
        get() = prefs.getBoolean("watch_monitoring", false)
        set(value) = prefs.edit().putBoolean("watch_monitoring", value).apply()

    var wellbeingMemory: app.afterlight.rescue.wellbeing.WellbeingMemory
        get() {
            val asked = prefs.getLong("wb_asked", -1).takeIf { it >= 0 }
            val answer = prefs.getString("wb_answer", null)?.let { runCatching { app.afterlight.lifesignal.Answer.valueOf(it) }.getOrNull() }
            val answeredAt = prefs.getLong("wb_answered_at", 0)
            val handledUntil = prefs.getLong("wb_handled_until", -1).takeIf { it >= 0 }
            // Absent in values stored by earlier builds: then nothing is pending.
            val pending = prefs.getString("wb_pending_trigger", null)?.let { runCatching { app.afterlight.protocol.SosTrigger.valueOf(it) }.getOrNull() }?.let {
                app.afterlight.rescue.wellbeing.PendingSos(it, app.afterlight.rescue.wellbeing.PendingSos.decodeEvidence(prefs.getString("wb_pending_evidence", null)), prefs.getLong("wb_pending_since", 0))
            }
            return app.afterlight.rescue.wellbeing.WellbeingMemory(asked, answer?.let { app.afterlight.lifesignal.UserAnswer(it, answeredAt) }, handledUntil, pending)
        }
        set(value) {
            val wasPending = prefs.contains("wb_pending_trigger")
            val edit = prefs.edit()
            value.questionAskedAtMillis?.let { edit.putLong("wb_asked", it) } ?: edit.remove("wb_asked")
            value.answer?.let { edit.putString("wb_answer", it.answer.name).putLong("wb_answered_at", it.atMillis) } ?: edit.remove("wb_answer").remove("wb_answered_at")
            value.handledUntilMillis?.let { edit.putLong("wb_handled_until", it) } ?: edit.remove("wb_handled_until")
            value.pendingSos?.let {
                edit.putString("wb_pending_trigger", it.trigger.name).putLong("wb_pending_since", it.sinceMillis)
                    .putString("wb_pending_evidence", app.afterlight.rescue.wellbeing.PendingSos.encodeEvidence(it.evidence))
            } ?: edit.remove("wb_pending_trigger").remove("wb_pending_since").remove("wb_pending_evidence")
            // commit around a pending SOS: it must survive a crash, or the request for help is lost.
            if (wasPending || value.pendingSos != null) edit.commit() else edit.apply()
        }

    var escalation: app.afterlight.rescue.notify.EscalationState?
        get() {
            val id = prefs.getString("esc_sos", null) ?: return null
            return app.afterlight.rescue.notify.EscalationState(id, prefs.getBoolean("esc_sms", false), prefs.getLong("esc_sms_at", 0), prefs.getBoolean("esc_call", false))
        }
        set(value) {
            val edit = prefs.edit()
            if (value == null) {
                edit.remove("esc_sos").remove("esc_sms").remove("esc_sms_at").remove("esc_call")
            } else {
                edit.putString("esc_sos", value.sosId).putBoolean("esc_sms", value.smsSent).putLong("esc_sms_at", value.lastSmsAttemptMillis).putBoolean("esc_call", value.callPlaced)
            }
            // commit: the SMS-sent flag must survive a crash right after sending, or the SMS repeats.
            edit.commit()
        }

    /** User-set emergency number; blank means "from the country of the network or SIM". */
    var emergencyOverride: String
        get() = prefs.getString("emergency_override", "").orEmpty()
        set(value) = prefs.edit().putString("emergency_override", value.trim()).apply()

    /** Id of this person's latest SOS, so its timeline survives restarts. */
    val ownSosId: java.util.UUID?
        get() = prefs.getString("own_sos_id", null)?.let { runCatching { java.util.UUID.fromString(it) }.getOrNull() }

    /**
     * Trigger and creation time of the latest SOS. Kept apart because the SOS itself is sealed to
     * others and this phone may not be able to open it; the escalation needs both.
     */
    val ownSosTrigger: app.afterlight.protocol.SosTrigger?
        get() = prefs.getString("own_sos_trigger", null)?.let { runCatching { app.afterlight.protocol.SosTrigger.valueOf(it) }.getOrNull() }

    val ownSosCreatedAt: Long?
        get() = prefs.getLong("own_sos_at", -1).takeIf { it >= 0 }

    /** The latest SOS is automatic and came only from the simulated test reading, so nobody is texted or called. False for older values. */
    val ownSosTestReadingOnly: Boolean
        get() = prefs.getBoolean("own_sos_test_reading", false)

    fun rememberOwnSos(id: java.util.UUID, trigger: app.afterlight.protocol.SosTrigger, atMillis: Long, testReadingOnly: Boolean) {
        prefs.edit().putString("own_sos_id", id.toString()).putString("own_sos_trigger", trigger.name).putLong("own_sos_at", atMillis)
            .putBoolean("own_sos_test_reading", testReadingOnly).commit()
    }

    fun erase() = prefs.edit().clear().apply()

    companion object {
        const val MAX_FAMILY = 3
        const val MAX_PEOPLE = 3
    }
}

/** A family member paired by code. [name] is what this person typed when adding them. */
data class Person(val name: String, val pairing: RescuerPairing) {
    override fun toString(): String = "Person(redacted)"
}

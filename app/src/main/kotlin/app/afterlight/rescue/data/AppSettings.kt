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

/** Cuts [value] to at most [maxBytes] of UTF-8 without splitting a character. */
fun truncateUtf8(value: String, maxBytes: Int): String {
    val out = StringBuilder()
    var used = 0
    var i = 0
    while (i < value.length) {
        val codePoint = value.codePointAt(i)
        val chars = Character.charCount(codePoint)
        // Lone surrogates cannot be encoded faithfully, so they are dropped.
        if (chars == 1 && Character.isSurrogate(value[i])) { i++; continue }
        val bytes = String(Character.toChars(codePoint)).toByteArray(Charsets.UTF_8).size
        if (used + bytes > maxBytes) break
        out.appendCodePoint(codePoint)
        used += bytes
        i += chars
    }
    return out.toString()
}

/** E.164 check shared with the server (RegistrationContact.PHONE). */
fun isE164(phone: String): Boolean = app.afterlight.protocol.RegistrationContact.PHONE.matches(phone)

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

    /** Id of this person's latest SOS, so its timeline survives restarts. */
    val ownSosId: java.util.UUID?
        get() = prefs.getString("own_sos_id", null)?.let { runCatching { java.util.UUID.fromString(it) }.getOrNull() }

    fun rememberOwnSos(id: java.util.UUID) = prefs.edit().putString("own_sos_id", id.toString()).apply()

    fun erase() = prefs.edit().clear().apply()

    companion object {
        const val MAX_FAMILY = 3
    }
}

package app.afterlight.protocol

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import kotlin.math.roundToInt

/*
 * Plaintext content of SOS and SIGHTING messages. It is always encrypted before it leaves the
 * device (see core:crypto), so relays never see location, names or wearable readings.
 *
 * Every datum carries the time it was MEASURED. Display code computes ages from that time,
 * never from the time the message arrived (clinical-safety steering).
 */

/** Wire codes are part of encrypted content. Never reuse or renumber a code. */
enum class LocationSource(val code: Int) {
    GNSS(1),
    NETWORK(2),
    FIXED_NODE(3);

    companion object {
        fun fromCode(code: Int): LocationSource? = entries.firstOrNull { it.code == code }
    }
}

/** A position in degrees x 10^7, so encoding is exact and deterministic. */
data class LocationFix(
    val latitudeE7: Int,
    val longitudeE7: Int,
    val accuracyMeters: Int,
    val source: LocationSource,
    val measuredAtMillis: Long,
) {
    init {
        require(latitudeE7 in -MAX_LAT_E7..MAX_LAT_E7) { "latitude out of range" }
        require(longitudeE7 in -MAX_LON_E7..MAX_LON_E7) { "longitude out of range" }
        require(accuracyMeters in 0..MAX_ACCURACY_METERS) { "accuracy out of range" }
    }

    val latitude: Double get() = latitudeE7 / E7
    val longitude: Double get() = longitudeE7 / E7

    /**
     * Rounds the position to a grid of [gridE7] units (100_000 is about 1.1 km of latitude) and widens
     * the accuracy accordingly. Used for passenger sightings so a relay's exact position is not revealed.
     */
    fun coarsened(gridE7: Int = PASSENGER_GRID_E7): LocationFix {
        require(gridE7 > 0) { "grid must be positive" }
        fun snap(value: Int) = (Math.floorDiv(value, gridE7) * gridE7.toLong() + gridE7 / 2).toInt()
        val gridMeters = (gridE7 / E7 * METERS_PER_DEGREE).roundToInt()
        return copy(
            latitudeE7 = snap(latitudeE7).coerceIn(-MAX_LAT_E7, MAX_LAT_E7),
            longitudeE7 = snap(longitudeE7).coerceIn(-MAX_LON_E7, MAX_LON_E7),
            accuracyMeters = maxOf(accuracyMeters, gridMeters).coerceAtMost(MAX_ACCURACY_METERS),
        )
    }

    companion object {
        const val MAX_LAT_E7 = 900_000_000
        const val MAX_LON_E7 = 1_800_000_000
        const val MAX_ACCURACY_METERS = 100_000
        const val PASSENGER_GRID_E7 = 100_000
        private const val E7 = 10_000_000.0
        private const val METERS_PER_DEGREE = 111_320.0

        fun of(latitude: Double, longitude: Double, accuracyMeters: Int, source: LocationSource, measuredAtMillis: Long) =
            LocationFix((latitude * E7).roundToInt(), (longitude * E7).roundToInt(), accuracyMeters, source, measuredAtMillis)
    }
}

enum class SosTrigger(val code: Int) {
    /** The person pressed the SOS button or answered "I need help". */
    MANUAL(1),

    /** An out-of-range reading AND no answer to "Are you OK?" before the countdown ended. */
    AUTOMATIC_NO_RESPONSE(2);

    companion object {
        fun fromCode(code: Int): SosTrigger? = entries.firstOrNull { it.code == code }
    }
}

/** Observations attached to an SOS. Evidence only: none of them states a health condition. */
sealed interface Evidence {
    data class HeartRate(val bpm: Int, val measuredAtMillis: Long, val source: String) : Evidence {
        init {
            require(bpm in 0..MAX_BPM) { "bpm out of range" }
            requireText(source, MAX_SOURCE_BYTES, "source")
        }
    }

    data class Steps(val count: Int, val startMillis: Long, val endMillis: Long, val source: String) : Evidence {
        init {
            require(count >= 0) { "count must not be negative" }
            require(endMillis >= startMillis) { "end before start" }
            requireText(source, MAX_SOURCE_BYTES, "source")
        }
    }

    /** Sustained strong acceleration measured by the phone. Context, never "earthquake detected". */
    data class Shaking(val atMillis: Long, val peakMilliG: Int) : Evidence {
        init {
            require(peakMilliG in 0..MAX_MILLI_G) { "peak out of range" }
        }
    }

    companion object {
        const val MAX_BPM = 400
        const val MAX_MILLI_G = 100_000
        const val MAX_SOURCE_BYTES = 32
    }
}

data class SosPayload(
    val trigger: SosTrigger,
    /** Short name the person chose for rescuers, for example "Ana". */
    val displayName: String,
    /** Fix measured within the freshness window when the SOS was created, if any. */
    val currentFix: LocationFix?,
    val lastKnownFix: LocationFix?,
    val evidence: List<Evidence> = emptyList(),
    val note: String = "",
) {
    init {
        requireText(displayName, MAX_NAME_BYTES, "displayName")
        requireText(note, MAX_NOTE_BYTES, "note")
        require(evidence.size <= MAX_EVIDENCE) { "too many evidence items" }
    }

    companion object {
        const val MAX_NAME_BYTES = 64
        const val MAX_NOTE_BYTES = 280
        const val MAX_EVIDENCE = 32
    }
}

/** "I received SOS <refersTo> at [receivedAtMillis], and this is where I was." */
data class SightingPayload(
    val receivedAtMillis: Long,
    val nodeLabel: String,
    val fix: LocationFix?,
    val fixedNode: Boolean,
) {
    init {
        requireText(nodeLabel, MAX_LABEL_BYTES, "nodeLabel")
    }

    companion object {
        const val MAX_LABEL_BYTES = 64
    }
}

/** "Are you OK?" sent by a family member. [replyKey] is the asker's X25519 key the answer is sealed to. */
class CheckinRequestPayload(val fromName: String, val askedAtMillis: Long, replyKey: ByteArray) {
    private val key = replyKey.copyOf()

    init {
        requireText(fromName, SosPayload.MAX_NAME_BYTES, "fromName")
        require(key.size == REPLY_KEY_SIZE) { "reply key must be $REPLY_KEY_SIZE bytes" }
    }

    val replyKey: ByteArray get() = key.copyOf()

    override fun equals(other: Any?): Boolean =
        other is CheckinRequestPayload && fromName == other.fromName && askedAtMillis == other.askedAtMillis && key.contentEquals(other.key)

    override fun hashCode(): Int = fromName.hashCode() * 31 + askedAtMillis.hashCode()

    override fun toString(): String = "CheckinRequestPayload(askedAt=$askedAtMillis)"

    companion object {
        const val REPLY_KEY_SIZE = 32
    }
}

/** Wire codes are part of encrypted content. Never reuse or renumber a code. */
enum class CheckinAnswer(val code: Int) {
    OK(1),
    NEED_HELP(2),
    LATER(3);

    companion object {
        fun fromCode(code: Int): CheckinAnswer? = entries.firstOrNull { it.code == code }
    }
}

/** The person's own answer, the only thing that confirms anything. [evidence] is context only. */
data class CheckinResponsePayload(val answer: CheckinAnswer, val answeredAtMillis: Long, val evidence: List<Evidence> = emptyList()) {
    init {
        require(evidence.size <= SosPayload.MAX_EVIDENCE) { "too many evidence items" }
    }
}

/**
 * Deterministic binary encoding (big-endian). Layout:
 *
 * - u8 version, u8 kind (1 = SOS, 2 = SIGHTING), then the kind-specific fields.
 * - Strings: u16 byte length + UTF-8. Optional fix: u8 flag (0/1) + fix.
 * - Fix: i32 latE7, i32 lonE7, i32 accuracy, u8 source, i64 measuredAt.
 * - Evidence: u8 count, each u8 tag (1 heart rate, 2 steps, 3 shaking) + fields.
 *
 * Decoding rejects unknown codes, out-of-range values, malformed UTF-8, truncation and trailing bytes.
 */
object PayloadCodec {
    const val VERSION = 1
    private const val KIND_SOS = 1
    private const val KIND_SIGHTING = 2
    private const val KIND_CHECKIN_REQUEST = 3
    private const val KIND_CHECKIN_RESPONSE = 4
    private const val TAG_HEART_RATE = 1
    private const val TAG_STEPS = 2
    private const val TAG_SHAKING = 3

    fun encode(payload: SosPayload): ByteArray = Writer().apply {
        u8(VERSION); u8(KIND_SOS)
        u8(payload.trigger.code)
        text(payload.displayName)
        optionalFix(payload.currentFix)
        optionalFix(payload.lastKnownFix)
        u8(payload.evidence.size)
        payload.evidence.forEach(::evidence)
        text(payload.note)
    }.bytes()

    fun encode(payload: SightingPayload): ByteArray = Writer().apply {
        u8(VERSION); u8(KIND_SIGHTING)
        i64(payload.receivedAtMillis)
        text(payload.nodeLabel)
        optionalFix(payload.fix)
        u8(if (payload.fixedNode) 1 else 0)
    }.bytes()

    fun encode(payload: CheckinRequestPayload): ByteArray = Writer().apply {
        u8(VERSION); u8(KIND_CHECKIN_REQUEST)
        text(payload.fromName)
        i64(payload.askedAtMillis)
        raw(payload.replyKey)
    }.bytes()

    fun encode(payload: CheckinResponsePayload): ByteArray = Writer().apply {
        u8(VERSION); u8(KIND_CHECKIN_RESPONSE)
        u8(payload.answer.code)
        i64(payload.answeredAtMillis)
        u8(payload.evidence.size)
        payload.evidence.forEach(::evidence)
    }.bytes()

    fun decodeCheckinRequestOrNull(bytes: ByteArray): CheckinRequestPayload? = decodeOrNull(bytes, KIND_CHECKIN_REQUEST) {
        CheckinRequestPayload(text(), i64(), raw(CheckinRequestPayload.REPLY_KEY_SIZE))
    }

    fun decodeCheckinResponseOrNull(bytes: ByteArray): CheckinResponsePayload? = decodeOrNull(bytes, KIND_CHECKIN_RESPONSE) {
        val answer = CheckinAnswer.fromCode(u8()) ?: fail()
        val at = i64()
        CheckinResponsePayload(answer, at, List(u8()) { evidence() })
    }

    fun decodeSosOrNull(bytes: ByteArray): SosPayload? = decodeOrNull(bytes, KIND_SOS) {
        val trigger = SosTrigger.fromCode(u8()) ?: fail()
        val name = text()
        val current = optionalFix()
        val lastKnown = optionalFix()
        val evidence = List(u8()) { evidence() }
        SosPayload(trigger, name, current, lastKnown, evidence, text())
    }

    fun decodeSightingOrNull(bytes: ByteArray): SightingPayload? = decodeOrNull(bytes, KIND_SIGHTING) {
        val receivedAt = i64()
        val label = text()
        val fix = optionalFix()
        val fixed = when (u8()) { 0 -> false; 1 -> true; else -> fail() }
        SightingPayload(receivedAt, label, fix, fixed)
    }

    private fun <T> decodeOrNull(bytes: ByteArray, kind: Int, body: Reader.() -> T): T? = try {
        val reader = Reader(ByteBuffer.wrap(bytes))
        if (reader.u8() != VERSION || reader.u8() != kind) null
        else reader.body().takeIf { reader.done() }
    } catch (_: MalformedPayload) {
        null
    } catch (_: java.nio.BufferUnderflowException) {
        null
    } catch (_: IllegalArgumentException) {
        // A constructor rejected an out-of-range value.
        null
    }

    private class MalformedPayload : RuntimeException()

    private fun fail(): Nothing = throw MalformedPayload()

    private class Writer {
        private val out = java.io.ByteArrayOutputStream(256)
        private val data = java.io.DataOutputStream(out)
        fun u8(value: Int) = data.writeByte(value)
        fun i32(value: Int) = data.writeInt(value)
        fun i64(value: Long) = data.writeLong(value)
        fun raw(value: ByteArray) = data.write(value)
        fun text(value: String) {
            val utf8 = value.toByteArray(Charsets.UTF_8)
            data.writeShort(utf8.size)
            data.write(utf8)
        }
        fun optionalFix(fix: LocationFix?) {
            if (fix == null) { u8(0); return }
            u8(1)
            i32(fix.latitudeE7); i32(fix.longitudeE7); i32(fix.accuracyMeters)
            u8(fix.source.code); i64(fix.measuredAtMillis)
        }
        fun evidence(item: Evidence) = when (item) {
            is Evidence.HeartRate -> { u8(TAG_HEART_RATE); i32(item.bpm); i64(item.measuredAtMillis); text(item.source) }
            is Evidence.Steps -> { u8(TAG_STEPS); i32(item.count); i64(item.startMillis); i64(item.endMillis); text(item.source) }
            is Evidence.Shaking -> { u8(TAG_SHAKING); i64(item.atMillis); i32(item.peakMilliG) }
        }
        fun bytes(): ByteArray { data.flush(); return out.toByteArray() }
    }

    private class Reader(private val buffer: ByteBuffer) {
        fun u8(): Int = buffer.get().toInt() and 0xFF
        fun i32(): Int = buffer.getInt()
        fun i64(): Long = buffer.getLong()
        fun raw(size: Int): ByteArray = ByteArray(size).also { buffer.get(it) }
        fun text(): String {
            val length = buffer.getShort().toInt() and 0xFFFF
            if (length > buffer.remaining()) fail()
            val bytes = ByteArray(length).also { buffer.get(it) }
            return try {
                Charsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes)).toString()
            } catch (_: CharacterCodingException) {
                fail()
            }
        }
        fun optionalFix(): LocationFix? = when (u8()) {
            0 -> null
            1 -> {
                val lat = i32(); val lon = i32(); val accuracy = i32()
                val source = LocationSource.fromCode(u8()) ?: fail()
                LocationFix(lat, lon, accuracy, source, i64())
            }
            else -> fail()
        }
        fun evidence(): Evidence = when (u8()) {
            TAG_HEART_RATE -> Evidence.HeartRate(i32(), i64(), text())
            TAG_STEPS -> Evidence.Steps(i32(), i64(), i64(), text())
            TAG_SHAKING -> Evidence.Shaking(i64(), i32())
            else -> fail()
        }
        fun done(): Boolean = !buffer.hasRemaining()
    }
}

/** Rejects text that is too long in UTF-8 or that cannot round-trip (for example a lone surrogate). */
internal fun requireText(value: String, maxBytes: Int, name: String) {
    val encoder = Charsets.UTF_8.newEncoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
    val bytes = try {
        encoder.encode(java.nio.CharBuffer.wrap(value))
    } catch (_: CharacterCodingException) {
        throw IllegalArgumentException("$name is not valid text")
    }
    require(bytes.remaining() <= maxBytes) { "$name is longer than $maxBytes bytes" }
}

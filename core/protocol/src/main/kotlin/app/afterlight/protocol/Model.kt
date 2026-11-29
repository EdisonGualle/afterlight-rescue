package app.afterlight.protocol

import java.util.UUID

/** Wire codes are part of the signed bytes. Never reuse or renumber a code. */
enum class MessageType(val code: Int) {
    SOS(1),
    ACK(2),
    CHECKIN_REQUEST(3),
    CHECKIN_RESPONSE(4),

    /** Signed by the node that received an SOS: "I received SOS [EnvelopeHeader.refersTo] here, at this time". */
    SIGHTING(5);

    /**
     * ACK and SIGHTING point at an SOS, CHECKIN_RESPONSE at its CHECKIN_REQUEST, through
     * [EnvelopeHeader.refersTo]. Other types must not carry a reference.
     */
    val requiresReference: Boolean get() = this == ACK || this == SIGHTING || this == CHECKIN_RESPONSE

    companion object {
        fun fromCode(code: Int): MessageType? = entries.firstOrNull { it.code == code }
    }
}

/** Declared by the sender. Untrusted: it must never bypass rate limits. */
enum class Priority(val code: Int) {
    LOW(0),
    NORMAL(1),
    HIGH(2);

    companion object {
        fun fromCode(code: Int): Priority? = entries.firstOrNull { it.code == code }
    }
}

/**
 * Immutable, signed part of a message. It travels as the exact bytes produced by
 * [HeaderCodec.encode], so receivers verify the signature over what was sent and never
 * over a re-serialization.
 */
class EnvelopeHeader(
    val version: Int,
    val id: UUID,
    val type: MessageType,
    originPseudonym: ByteArray,
    recipientKeyId: ByteArray,
    val createdAtMillis: Long,
    val expiresAtMillis: Long,
    val priority: Priority,
    val maxHops: Int,
    /** Id of the SOS that an ACK or SIGHTING refers to. Null for every other type. */
    val refersTo: UUID?,
    senderSigningKey: ByteArray,
) {
    private val origin = originPseudonym.copyOf()
    private val recipient = recipientKeyId.copyOf()
    private val signingKey = senderSigningKey.copyOf()

    val originPseudonym: ByteArray get() = origin.copyOf()
    val recipientKeyId: ByteArray get() = recipient.copyOf()

    /** Raw 32-byte Ed25519 public key of the sender. */
    val senderSigningKey: ByteArray get() = signingKey.copyOf()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is EnvelopeHeader) return false
        return version == other.version &&
            id == other.id &&
            type == other.type &&
            origin.contentEquals(other.origin) &&
            recipient.contentEquals(other.recipient) &&
            createdAtMillis == other.createdAtMillis &&
            expiresAtMillis == other.expiresAtMillis &&
            priority == other.priority &&
            maxHops == other.maxHops &&
            refersTo == other.refersTo &&
            signingKey.contentEquals(other.signingKey)
    }

    override fun hashCode(): Int = id.hashCode()

    override fun toString(): String = "EnvelopeHeader(id=$id, type=$type, version=$version)"
}

/**
 * A message as it travels between nodes.
 *
 * [headerBytes], [encryptedPayload] and [signature] never change after creation.
 * [hopCount] is mutable transit data and is deliberately outside the signed bytes.
 */
class Envelope(
    headerBytes: ByteArray,
    encryptedPayload: ByteArray,
    signature: ByteArray,
    val hopCount: Int,
) {
    private val header = headerBytes.copyOf()
    private val payload = encryptedPayload.copyOf()
    private val sig = signature.copyOf()

    val headerBytes: ByteArray get() = header.copyOf()
    val encryptedPayload: ByteArray get() = payload.copyOf()
    val signature: ByteArray get() = sig.copyOf()

    /** Bytes covered by the sender's signature. */
    fun signedBytes(): ByteArray = SignedBytes.of(header, payload)

    fun withHopCount(newHopCount: Int): Envelope = Envelope(header, payload, sig, newHopCount)

    override fun toString(): String = "Envelope(headerSize=${header.size}, payloadSize=${payload.size}, hopCount=$hopCount)"
}

/** Domain-separated, length-prefixed encoding so no two (header, payload) pairs share signed bytes. */
object SignedBytes {
    private val DOMAIN = "AFTERLIGHT-ENVELOPE-V1".toByteArray(Charsets.US_ASCII)

    fun of(headerBytes: ByteArray, encryptedPayload: ByteArray): ByteArray {
        val out = java.io.ByteArrayOutputStream(DOMAIN.size + 8 + headerBytes.size + encryptedPayload.size)
        java.io.DataOutputStream(out).use { data ->
            data.write(DOMAIN)
            data.writeInt(headerBytes.size)
            data.write(headerBytes)
            data.writeInt(encryptedPayload.size)
            data.write(encryptedPayload)
        }
        return out.toByteArray()
    }
}

package app.afterlight.mesh

import app.afterlight.protocol.Envelope
import app.afterlight.protocol.EnvelopeHeader
import app.afterlight.protocol.HeaderCodec
import app.afterlight.protocol.MessageType
import app.afterlight.protocol.Priority
import app.afterlight.protocol.SignedBytes
import java.util.UUID

/** Ed25519 signing, implemented per platform (Tink, keys in Android Keystore on the device). */
interface MessageSigner {
    /** Raw 32-byte Ed25519 public key. */
    val publicKey: ByteArray
    fun sign(data: ByteArray): ByteArray
}

/** Creates signed envelopes. Payloads must already be encrypted for the recipient. */
class EnvelopeFactory(
    private val signer: MessageSigner,
    private val originPseudonym: () -> ByteArray,
) {
    fun sos(
        recipientKeyId: ByteArray,
        encryptedPayload: ByteArray,
        nowMillis: Long,
        ttlMillis: Long = DEFAULT_SOS_TTL_MILLIS,
        maxHops: Int = DEFAULT_MAX_HOPS,
        id: UUID = UUID.randomUUID(),
    ): Envelope = build(
        header(id, MessageType.SOS, recipientKeyId, nowMillis, ttlMillis, Priority.HIGH, maxHops, refersTo = null),
        encryptedPayload,
    )

    /** ACK for [sos], addressed back to the SOS origin pseudonym. It expires with the SOS. */
    fun ack(sos: EnvelopeHeader, nowMillis: Long, maxHops: Int = DEFAULT_MAX_HOPS): Envelope {
        val ttl = (sos.expiresAtMillis - nowMillis).coerceAtLeast(MIN_ACK_TTL_MILLIS)
        return build(
            header(UUID.randomUUID(), MessageType.ACK, sos.originPseudonym, nowMillis, ttl, Priority.HIGH, maxHops, refersTo = sos.id),
            ByteArray(0),
        )
    }

    /**
     * SIGHTING for [sos]: "this node received it here, at this time". Signed by this node, addressed
     * to the same recipient as the SOS, and never longer-lived than the SOS (mesh-network R9).
     * [encryptedPayload] must be a sealed [app.afterlight.protocol.SightingPayload] bound to [id].
     */
    fun sighting(
        sos: EnvelopeHeader,
        encryptedPayload: ByteArray,
        nowMillis: Long,
        maxHops: Int = DEFAULT_MAX_HOPS,
        id: UUID = UUID.randomUUID(),
    ): Envelope {
        val ttl = (sos.expiresAtMillis - nowMillis).coerceAtLeast(MIN_ACK_TTL_MILLIS)
        return build(
            header(id, MessageType.SIGHTING, sos.recipientKeyId, nowMillis, ttl, Priority.NORMAL, maxHops, refersTo = sos.id),
            encryptedPayload,
        )
    }

    /** "Are you OK?" to the person whose recipient key id is [toKeyId]. Payload: sealed CheckinRequestPayload. */
    fun checkinRequest(
        toKeyId: ByteArray,
        encryptedPayload: ByteArray,
        nowMillis: Long,
        ttlMillis: Long = DEFAULT_CHECKIN_TTL_MILLIS,
        id: UUID = UUID.randomUUID(),
    ): Envelope = build(
        header(id, MessageType.CHECKIN_REQUEST, toKeyId, nowMillis, ttlMillis, Priority.NORMAL, DEFAULT_MAX_HOPS, refersTo = null),
        encryptedPayload,
    )

    /** The person's answer to [request], addressed to the asker's reply key id. It never outlives the request. */
    fun checkinResponse(
        request: EnvelopeHeader,
        replyKeyId: ByteArray,
        encryptedPayload: ByteArray,
        nowMillis: Long,
        id: UUID = UUID.randomUUID(),
    ): Envelope {
        val ttl = (request.expiresAtMillis - nowMillis).coerceAtLeast(MIN_ACK_TTL_MILLIS)
        return build(
            header(id, MessageType.CHECKIN_RESPONSE, replyKeyId, nowMillis, ttl, Priority.HIGH, DEFAULT_MAX_HOPS, refersTo = request.id),
            encryptedPayload,
        )
    }

    private fun header(
        id: UUID,
        type: MessageType,
        recipientKeyId: ByteArray,
        nowMillis: Long,
        ttlMillis: Long,
        priority: Priority,
        maxHops: Int,
        refersTo: UUID?,
    ) = EnvelopeHeader(
        version = HeaderCodec.CURRENT_VERSION,
        id = id,
        type = type,
        originPseudonym = originPseudonym(),
        recipientKeyId = recipientKeyId,
        createdAtMillis = nowMillis,
        expiresAtMillis = nowMillis + ttlMillis,
        priority = priority,
        maxHops = maxHops,
        refersTo = refersTo,
        senderSigningKey = signer.publicKey,
    )

    private fun build(header: EnvelopeHeader, payload: ByteArray): Envelope {
        val headerBytes = HeaderCodec.encode(header)
        return Envelope(headerBytes, payload, signer.sign(SignedBytes.of(headerBytes, payload)), hopCount = 0)
    }

    companion object {
        const val DEFAULT_SOS_TTL_MILLIS = 24L * 60 * 60 * 1000
        const val DEFAULT_MAX_HOPS = 10
        const val DEFAULT_CHECKIN_TTL_MILLIS = 6L * 60 * 60 * 1000
        private const val MIN_ACK_TTL_MILLIS = 60_000L
    }
}

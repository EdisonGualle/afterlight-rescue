package app.afterlight.protocol

/** Verifies an Ed25519 signature. Implemented per platform (Tink on JVM and Android). */
fun interface SignatureVerifier {
    /** Must return `false`, never throw, for malformed keys or signatures. */
    fun verify(publicKey: ByteArray, message: ByteArray, signature: ByteArray): Boolean
}

data class ProtocolLimits(
    val maxPayloadBytes: Int = 16 * 1024,
    val maxTtlMillis: Long = 24L * 60 * 60 * 1000,
    val maxClockSkewMillis: Long = 5L * 60 * 1000,
    val maxHopsCap: Int = 16,
)

enum class RejectionReason {
    MALFORMED_HEADER,
    UNSUPPORTED_VERSION,
    PAYLOAD_TOO_LARGE,
    INVALID_TIMESTAMPS,
    TTL_TOO_LONG,
    CREATED_IN_FUTURE,
    EXPIRED,
    INVALID_MAX_HOPS,
    HOP_LIMIT_EXCEEDED,
    /** An ACK or SIGHTING without a reference, or another type with one. Name kept for API stability. */
    INVALID_ACK_REFERENCE,
    INVALID_SIGNATURE,
}

sealed interface ValidationResult {
    data class Valid(val header: EnvelopeHeader) : ValidationResult
    data class Invalid(val reason: RejectionReason) : ValidationResult
}

/**
 * Stateless acceptance checks from the mesh-network spec (R4, R5). Deduplication and rate
 * limiting depend on stored state and are applied by the caller after a [ValidationResult.Valid].
 *
 * Cheap checks run before the signature check so malformed traffic costs little CPU.
 */
class EnvelopeValidator(
    private val verifier: SignatureVerifier,
    private val limits: ProtocolLimits = ProtocolLimits(),
) {
    fun validate(envelope: Envelope, nowMillis: Long): ValidationResult {
        val header = HeaderCodec.decodeOrNull(envelope.headerBytes)
            ?: return invalid(RejectionReason.MALFORMED_HEADER)

        return when {
            header.version != HeaderCodec.CURRENT_VERSION -> invalid(RejectionReason.UNSUPPORTED_VERSION)
            envelope.encryptedPayload.size > limits.maxPayloadBytes -> invalid(RejectionReason.PAYLOAD_TOO_LARGE)
            header.expiresAtMillis <= header.createdAtMillis -> invalid(RejectionReason.INVALID_TIMESTAMPS)
            header.expiresAtMillis - header.createdAtMillis > limits.maxTtlMillis -> invalid(RejectionReason.TTL_TOO_LONG)
            header.createdAtMillis > nowMillis + limits.maxClockSkewMillis -> invalid(RejectionReason.CREATED_IN_FUTURE)
            header.expiresAtMillis <= nowMillis -> invalid(RejectionReason.EXPIRED)
            header.maxHops !in 1..limits.maxHopsCap -> invalid(RejectionReason.INVALID_MAX_HOPS)
            envelope.hopCount !in 0..header.maxHops -> invalid(RejectionReason.HOP_LIMIT_EXCEEDED)
            header.type.requiresReference != (header.refersTo != null) -> invalid(RejectionReason.INVALID_ACK_REFERENCE)
            !verifier.verify(header.senderSigningKey, envelope.signedBytes(), envelope.signature) ->
                invalid(RejectionReason.INVALID_SIGNATURE)
            else -> ValidationResult.Valid(header)
        }
    }

    /** A node may forward only while this is true; the receiver then increments [Envelope.hopCount]. */
    fun canForward(header: EnvelopeHeader, envelope: Envelope, nowMillis: Long): Boolean =
        envelope.hopCount < header.maxHops && header.expiresAtMillis > nowMillis

    private fun invalid(reason: RejectionReason) = ValidationResult.Invalid(reason)
}

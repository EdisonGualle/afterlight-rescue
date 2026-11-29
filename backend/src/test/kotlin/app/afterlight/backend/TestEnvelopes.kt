package app.afterlight.backend

import app.afterlight.backend.sync.EnvelopeDto
import app.afterlight.protocol.EnvelopeHeader
import app.afterlight.protocol.HeaderCodec
import app.afterlight.protocol.MessageType
import app.afterlight.protocol.Priority
import app.afterlight.protocol.SignedBytes
import com.google.crypto.tink.subtle.Ed25519Sign
import java.time.Instant
import java.util.Base64
import java.util.UUID

/** Builds envelopes signed with a fresh Ed25519 key, exactly as a device would. */
class TestEnvelopes(private val now: Instant) {
    private val keyPair = Ed25519Sign.KeyPair.newKeyPair()
    private val signer = Ed25519Sign(keyPair.privateKey)
    private val base64 = Base64.getEncoder()

    /** The device's public signing key, as it would register with the server. */
    val publicKey: ByteArray get() = keyPair.publicKey.copyOf()

    fun signRaw(bytes: ByteArray): ByteArray = signer.sign(bytes)

    /** ACK or SIGHTING for [sosId], signed by this device. */
    fun referring(type: MessageType, sosId: UUID): EnvelopeDto = sos(type = type, refersTo = sosId)

    fun sos(
        id: UUID = UUID.randomUUID(),
        expiresInMillis: Long = 60 * 60 * 1000,
        hopCount: Int = 0,
        type: MessageType = MessageType.SOS,
        refersTo: UUID? = null,
    ): EnvelopeDto {
        val header = EnvelopeHeader(
            version = HeaderCodec.CURRENT_VERSION,
            id = id,
            type = type,
            originPseudonym = byteArrayOf(1, 2, 3, 4),
            recipientKeyId = byteArrayOf(5, 6, 7, 8),
            createdAtMillis = now.toEpochMilli() - 1_000,
            expiresAtMillis = now.toEpochMilli() + expiresInMillis,
            priority = Priority.HIGH,
            maxHops = 10,
            refersTo = refersTo,
            senderSigningKey = keyPair.publicKey,
        )
        val headerBytes = HeaderCodec.encode(header)
        val payload = ByteArray(48) { it.toByte() }
        val signature = signer.sign(SignedBytes.of(headerBytes, payload))
        return EnvelopeDto(base64.encodeToString(headerBytes), base64.encodeToString(payload), base64.encodeToString(signature), hopCount)
    }
}

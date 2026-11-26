package app.afterlight.protocol

import com.google.crypto.tink.subtle.Ed25519Sign
import com.google.crypto.tink.subtle.Ed25519Verify
import io.kotest.property.Arb
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.byte
import io.kotest.property.arbitrary.byteArray
import io.kotest.property.arbitrary.enum
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.long
import io.kotest.property.arbitrary.orNull
import io.kotest.property.arbitrary.uuid
import java.security.GeneralSecurityException
import java.util.UUID

/** Tink-backed verifier, the same implementation the backend uses. */
object TinkTestVerifier : SignatureVerifier {
    override fun verify(publicKey: ByteArray, message: ByteArray, signature: ByteArray): Boolean = try {
        Ed25519Verify(publicKey).verify(signature, message)
        true
    } catch (_: GeneralSecurityException) {
        false
    } catch (_: IllegalArgumentException) {
        false
    }
}

class TestSigner {
    private val keyPair = Ed25519Sign.KeyPair.newKeyPair()
    private val signer = Ed25519Sign(keyPair.privateKey)
    val publicKey: ByteArray get() = keyPair.publicKey.copyOf()

    fun sign(headerBytes: ByteArray, payload: ByteArray): ByteArray = signer.sign(SignedBytes.of(headerBytes, payload))
}

const val NOW: Long = 1_795_471_200_000L
const val HOUR: Long = 60L * 60 * 1000

fun sampleHeader(
    signingKey: ByteArray,
    type: MessageType = MessageType.SOS,
    createdAt: Long = NOW - 1_000,
    expiresAt: Long = NOW + HOUR,
    maxHops: Int = 10,
    refersTo: UUID? = if (type.requiresReference) UUID.randomUUID() else null,
    version: Int = HeaderCodec.CURRENT_VERSION,
) = EnvelopeHeader(
    version = version,
    id = UUID.randomUUID(),
    type = type,
    originPseudonym = byteArrayOf(1, 2, 3, 4),
    recipientKeyId = byteArrayOf(9, 8, 7, 6),
    createdAtMillis = createdAt,
    expiresAtMillis = expiresAt,
    priority = Priority.HIGH,
    maxHops = maxHops,
    refersTo = refersTo,
    senderSigningKey = signingKey,
)

fun signedEnvelope(
    signer: TestSigner,
    header: EnvelopeHeader = sampleHeader(signer.publicKey),
    payload: ByteArray = ByteArray(64) { it.toByte() },
    hopCount: Int = 0,
): Envelope {
    val headerBytes = HeaderCodec.encode(header)
    return Envelope(headerBytes, payload, signer.sign(headerBytes, payload), hopCount)
}

private val idField = Arb.byteArray(Arb.int(1..HeaderCodec.MAX_ID_FIELD_SIZE), Arb.byte())

val arbHeader: Arb<EnvelopeHeader> = Arb.bind(
    Arb.int(0..255),
    Arb.uuid(),
    Arb.enum<MessageType>(),
    idField,
    idField,
    Arb.long(),
    Arb.long(),
    Arb.enum<Priority>(),
    Arb.int(0..255),
    Arb.uuid().orNull(),
    Arb.byteArray(Arb.int(HeaderCodec.SIGNING_KEY_SIZE..HeaderCodec.SIGNING_KEY_SIZE), Arb.byte()),
) { version, id, type, origin, recipient, created, expires, priority, maxHops, refersTo, key ->
    EnvelopeHeader(version, id, type, origin, recipient, created, expires, priority, maxHops, refersTo, key)
}

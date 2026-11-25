package app.afterlight.mesh

import app.afterlight.protocol.EnvelopeValidator
import app.afterlight.protocol.SignatureVerifier
import com.google.crypto.tink.subtle.Ed25519Sign
import com.google.crypto.tink.subtle.Ed25519Verify
import java.security.GeneralSecurityException

object TinkVerifier : SignatureVerifier {
    override fun verify(publicKey: ByteArray, message: ByteArray, signature: ByteArray): Boolean = try {
        Ed25519Verify(publicKey).verify(signature, message)
        true
    } catch (_: GeneralSecurityException) {
        false
    } catch (_: IllegalArgumentException) {
        false
    }
}

class TinkSigner : MessageSigner {
    private val keyPair = Ed25519Sign.KeyPair.newKeyPair()
    private val signer = Ed25519Sign(keyPair.privateKey)
    override val publicKey: ByteArray get() = keyPair.publicKey.copyOf()
    override fun sign(data: ByteArray): ByteArray = signer.sign(data)
}

const val T0: Long = 1_795_471_200_000L
const val MINUTE: Long = 60_000L

val RESCUER_KEY_ID: ByteArray = "RESCUE-01".toByteArray()

/** A citizen, relay or rescuer device with its own signing identity. */
class TestDevice(
    val name: String,
    trustedRescuerKeys: Collection<ByteArray>,
    ownRecipientKeyIds: Collection<ByteArray> = emptyList(),
    limits: MeshLimits = MeshLimits(),
    val signer: TinkSigner = TinkSigner(),
) {
    val factory = EnvelopeFactory(signer) { name.toByteArray() }
    val node = MeshNode(
        name = name,
        validator = EnvelopeValidator(TinkVerifier),
        trustedRescuerKeys = trustedRescuerKeys,
        ownRecipientKeyIds = ownRecipientKeyIds,
        limits = limits,
    )

    fun sendSos(now: Long, maxHops: Int = 10, ttl: Long = 60 * MINUTE) =
        node.originate(factory.sos(RESCUER_KEY_ID, ByteArray(32) { 7 }, now, ttl, maxHops), now)
}

/** Builds a citizen A, relay B and rescuer C where everyone trusts C's signing key. */
class Scenario {
    private val rescuerSigner = TinkSigner()
    private val trusted = listOf(rescuerSigner.publicKey)
    val citizen = TestDevice("A", trusted)
    val relay = TestDevice("B", trusted)
    val rescuer = TestDevice("C", trusted, ownRecipientKeyIds = listOf(RESCUER_KEY_ID), signer = rescuerSigner)
}

fun MeshNode.storedIds() = stored().map { it.id }.toSet()

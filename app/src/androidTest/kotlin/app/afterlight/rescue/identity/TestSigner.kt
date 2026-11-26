package app.afterlight.rescue.identity

import app.afterlight.mesh.MessageSigner
import com.google.crypto.tink.subtle.Ed25519Sign

/** A throwaway Ed25519 identity for a second virtual phone in instrumented tests. */
class TestSigner : MessageSigner {
    private val keyPair = Ed25519Sign.KeyPair.newKeyPair()
    private val signer = Ed25519Sign(keyPair.privateKey)
    override val publicKey: ByteArray get() = keyPair.publicKey.copyOf()
    override fun sign(data: ByteArray): ByteArray = signer.sign(data)
}

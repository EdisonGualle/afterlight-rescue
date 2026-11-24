package app.afterlight.backend.crypto

import app.afterlight.protocol.SignatureVerifier
import com.google.crypto.tink.subtle.Ed25519Verify
import java.security.GeneralSecurityException

/** Ed25519 verification with Tink, the same library the Android app uses. */
object TinkSignatureVerifier : SignatureVerifier {
    override fun verify(publicKey: ByteArray, message: ByteArray, signature: ByteArray): Boolean = try {
        Ed25519Verify(publicKey).verify(signature, message)
        true
    } catch (_: GeneralSecurityException) {
        false
    } catch (_: IllegalArgumentException) {
        false
    }
}

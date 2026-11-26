package app.afterlight.backend.users

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Clock
import java.time.Duration
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Encrypts contact data at rest with AES-256-GCM. The associated data binds each value to its
 * user and field, so ciphertexts cannot be swapped between rows or columns.
 */
class ContactCipher(key: ByteArray) {
    private val keySpec = SecretKeySpec(key.copyOf().also { require(it.size == 32) { "key must be 32 bytes" } }, "AES")
    private val random = SecureRandom()

    fun encrypt(plaintext: String, associatedData: ByteArray): ByteArray {
        val nonce = ByteArray(NONCE_SIZE).also(random::nextBytes)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, keySpec, GCMParameterSpec(TAG_BITS, nonce))
        cipher.updateAAD(associatedData)
        return nonce + cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
    }

    /** Throws [AEADBadTagException] if the value was altered or moved. */
    fun decrypt(blob: ByteArray, associatedData: ByteArray): String {
        require(blob.size > NONCE_SIZE) { "ciphertext too short" }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, keySpec, GCMParameterSpec(TAG_BITS, blob, 0, NONCE_SIZE))
        cipher.updateAAD(associatedData)
        return String(cipher.doFinal(blob, NONCE_SIZE, blob.size - NONCE_SIZE), Charsets.UTF_8)
    }

    private companion object {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val NONCE_SIZE = 12
        const val TAG_BITS = 128
    }
}

/**
 * Stateless registration challenges: `issuedAt (8) | random (16) | HMAC-SHA256(secret, first 24 bytes)`.
 * Nothing is stored; a challenge is valid while it is younger than [ttl]. Replaying one within the
 * window only re-registers the same key with the same signed contacts.
 */
class ChallengeService(secret: ByteArray, private val clock: Clock, private val ttl: Duration) {
    private val macKey = SecretKeySpec(secret.copyOf().also { require(it.size == 32) }, "HmacSHA256")
    private val random = SecureRandom()

    fun issue(): ByteArray {
        val body = ByteBuffer.allocate(BODY_SIZE).putLong(clock.millis()).put(ByteArray(16).also(random::nextBytes)).array()
        return body + mac(body)
    }

    fun isValid(challenge: ByteArray): Boolean {
        if (challenge.size != BODY_SIZE + MAC_SIZE) return false
        val body = challenge.copyOf(BODY_SIZE)
        if (!MessageDigest.isEqual(mac(body), challenge.copyOfRange(BODY_SIZE, challenge.size))) return false
        val age = clock.millis() - ByteBuffer.wrap(body).getLong()
        return age in 0..ttl.toMillis()
    }

    private fun mac(body: ByteArray): ByteArray = Mac.getInstance("HmacSHA256").run { init(macKey); doFinal(body) }

    private companion object {
        const val BODY_SIZE = 24
        const val MAC_SIZE = 32
    }
}

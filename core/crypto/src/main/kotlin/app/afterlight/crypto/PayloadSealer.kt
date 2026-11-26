package app.afterlight.crypto

import com.google.crypto.tink.HybridDecrypt
import com.google.crypto.tink.HybridEncrypt
import com.google.crypto.tink.InsecureSecretKeyAccess
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.hybrid.HpkeParameters
import com.google.crypto.tink.hybrid.HpkePrivateKey
import com.google.crypto.tink.hybrid.HpkePublicKey
import com.google.crypto.tink.hybrid.HybridConfig
import com.google.crypto.tink.subtle.X25519
import com.google.crypto.tink.util.Bytes
import com.google.crypto.tink.util.SecretBytes
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.util.UUID

/**
 * X25519 key pair of a recipient (rescuer or family member). The public key is shared at pairing;
 * the private key never leaves the recipient's device.
 */
class RecipientKeyPair(publicKey: ByteArray, privateKey: ByteArray) {
    private val pub = publicKey.copyOf()
    private val priv = privateKey.copyOf()

    init {
        require(pub.size == KEY_SIZE && priv.size == KEY_SIZE) { "X25519 keys are $KEY_SIZE bytes" }
    }

    val publicKey: ByteArray get() = pub.copyOf()

    /** Exposed only so the app can wrap it with an Android Keystore key before storing it. */
    val privateKey: ByteArray get() = priv.copyOf()

    val keyId: ByteArray get() = RecipientKeys.keyId(pub)

    override fun toString(): String = "RecipientKeyPair(keyId=${keyId.joinToString("") { "%02x".format(it) }})"

    companion object {
        const val KEY_SIZE = 32
    }
}

object RecipientKeys {
    const val KEY_ID_SIZE = 8

    fun generate(): RecipientKeyPair {
        val private = X25519.generatePrivateKey()
        return RecipientKeyPair(X25519.publicFromPrivate(private), private)
    }

    /** Short public identifier: the first 8 bytes of SHA-256(public key). Used as `recipientKeyId`. */
    fun keyId(publicKey: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(publicKey).copyOf(KEY_ID_SIZE)
}

/**
 * Encrypts a payload separately for each recipient with HPKE (RFC 9180,
 * DHKEM(X25519, HKDF-SHA256), HKDF-SHA256, AES-256-GCM), via Tink.
 *
 * The message id is bound as HPKE context info, so a sealed payload cannot be moved into another
 * envelope. Sealed layout:
 *
 * `u8 version | u8 count | count x (8-byte keyId | u16 length | HPKE ciphertext)`
 *
 * One ciphertext per recipient keeps the construction standard; SOS payloads are a few hundred
 * bytes, so the size cost is small.
 */
object PayloadSealer {
    const val VERSION = 1
    const val MAX_RECIPIENTS = 4
    private val CONTEXT = "AFTERLIGHT-PAYLOAD-V1".toByteArray(Charsets.US_ASCII)

    private val parameters: HpkeParameters by lazy {
        HybridConfig.register()
        HpkeParameters.builder()
            .setKemId(HpkeParameters.KemId.DHKEM_X25519_HKDF_SHA256)
            .setKdfId(HpkeParameters.KdfId.HKDF_SHA256)
            .setAeadId(HpkeParameters.AeadId.AES_256_GCM)
            .setVariant(HpkeParameters.Variant.NO_PREFIX)
            .build()
    }

    fun seal(plaintext: ByteArray, recipientPublicKeys: List<ByteArray>, messageId: UUID): ByteArray {
        require(recipientPublicKeys.size in 1..MAX_RECIPIENTS) { "1..$MAX_RECIPIENTS recipients" }
        require(recipientPublicKeys.all { it.size == RecipientKeyPair.KEY_SIZE }) { "X25519 public keys are 32 bytes" }
        val context = contextFor(messageId)
        val out = ByteArrayOutputStream(plaintext.size * recipientPublicKeys.size + 64)
        DataOutputStream(out).use { data ->
            data.writeByte(VERSION)
            data.writeByte(recipientPublicKeys.size)
            for (key in recipientPublicKeys) {
                val ciphertext = encrypter(key).encrypt(plaintext, context)
                data.write(RecipientKeys.keyId(key))
                data.writeShort(ciphertext.size)
                data.write(ciphertext)
            }
        }
        return out.toByteArray()
    }

    /** Returns the plaintext, or `null` if [recipient] is not a recipient or anything was altered. */
    fun openOrNull(sealed: ByteArray, recipient: RecipientKeyPair, messageId: UUID): ByteArray? {
        val entries = parse(sealed) ?: return null
        val ownId = recipient.keyId
        val mine = entries.firstOrNull { it.first.contentEquals(ownId) }?.second ?: return null
        return try {
            decrypter(recipient).decrypt(mine, contextFor(messageId))
        } catch (_: GeneralSecurityException) {
            null
        }
    }

    /** Key ids listed in a sealed payload, without decrypting anything. */
    fun recipientKeyIds(sealed: ByteArray): List<ByteArray>? = parse(sealed)?.map { it.first }

    /** (keyId, ciphertext) pairs, or `null` if the layout is malformed. */
    private fun parse(sealed: ByteArray): List<Pair<ByteArray, ByteArray>>? {
        val buffer = ByteBuffer.wrap(sealed)
        return try {
            if ((buffer.get().toInt() and 0xFF) != VERSION) return null
            val count = buffer.get().toInt() and 0xFF
            if (count !in 1..MAX_RECIPIENTS) return null
            val entries = ArrayList<Pair<ByteArray, ByteArray>>(count)
            repeat(count) {
                val keyId = ByteArray(RecipientKeys.KEY_ID_SIZE).also { buffer.get(it) }
                val length = buffer.getShort().toInt() and 0xFFFF
                if (length > buffer.remaining()) return null
                entries += keyId to ByteArray(length).also { buffer.get(it) }
            }
            if (buffer.hasRemaining()) null else entries
        } catch (_: java.nio.BufferUnderflowException) {
            null
        }
    }

    private fun contextFor(messageId: UUID): ByteArray =
        ByteBuffer.allocate(CONTEXT.size + 16).put(CONTEXT)
            .putLong(messageId.mostSignificantBits).putLong(messageId.leastSignificantBits).array()

    private fun hpkePublicKey(publicKey: ByteArray): HpkePublicKey =
        HpkePublicKey.create(parameters, Bytes.copyFrom(publicKey), null)

    private fun encrypter(publicKey: ByteArray): HybridEncrypt =
        KeysetHandle.newBuilder()
            .addEntry(KeysetHandle.importKey(hpkePublicKey(publicKey)).withRandomId().makePrimary())
            .build()
            .getPrimitive(RegistryConfiguration.get(), HybridEncrypt::class.java)

    private fun decrypter(recipient: RecipientKeyPair): HybridDecrypt {
        val privateKey = HpkePrivateKey.create(
            hpkePublicKey(recipient.publicKey),
            SecretBytes.copyFrom(recipient.privateKey, InsecureSecretKeyAccess.get()),
        )
        return KeysetHandle.newBuilder()
            .addEntry(KeysetHandle.importKey(privateKey).withRandomId().makePrimary())
            .build()
            .getPrimitive(RegistryConfiguration.get(), HybridDecrypt::class.java)
    }
}

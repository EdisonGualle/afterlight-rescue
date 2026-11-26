package app.afterlight.rescue.identity

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import app.afterlight.crypto.RecipientKeyPair
import app.afterlight.crypto.RecipientKeys
import app.afterlight.mesh.MessageSigner
import com.google.crypto.tink.subtle.Ed25519Sign
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The device's long-lived keys (security-privacy R1):
 * - Ed25519 signing key: signs every message this phone creates.
 * - X25519 recipient key: lets this phone open SOS payloads addressed to it (rescuer or family).
 *
 * Android Keystore does not offer Ed25519/X25519 on every supported version, so the private keys
 * are wrapped with a non-exportable AES-256-GCM key that lives in Android Keystore. Backups are
 * disabled in the manifest, so the wrapped keys never leave the device.
 *
 * Thread-safe. [erase] takes effect immediately: the next use creates new keys.
 */
class DeviceIdentity(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val random = SecureRandom()
    private val lock = Any()

    private class Keys(val signing: Ed25519Sign.KeyPair, val sign: Ed25519Sign, val recipient: RecipientKeyPair)

    @Volatile private var keys: Keys? = null

    /**
     * True when stored keys could not be unwrapped (for example the Keystore key was lost) and new
     * ones were created. Pairing codes shared before that no longer match this device.
     */
    @Volatile var keysWereReset: Boolean = false
        private set

    val recipientKeys: RecipientKeyPair get() = keys().recipient

    /** Always signs with the current keys, also after [erase]. */
    val signer: MessageSigner = object : MessageSigner {
        override val publicKey: ByteArray get() = keys().signing.publicKey.copyOf()
        override fun sign(data: ByteArray): ByteArray = keys().sign.sign(data)
    }

    /** Random, short-lived identifier for `originPseudonym` (security-privacy R5.1). Rotates hourly. */
    fun currentPseudonym(nowMillis: Long): ByteArray {
        val slot = nowMillis / PSEUDONYM_PERIOD_MILLIS
        synchronized(lock) {
            if (slot != pseudonymSlot) {
                pseudonymSlot = slot
                pseudonym = ByteArray(8).also(random::nextBytes)
            }
            return pseudonym.copyOf()
        }
    }

    /** Erases the keys (sos-management R4.2). New keys are created on next use. */
    fun erase() = synchronized(lock) {
        prefs.edit().clear().apply()
        runCatching { KeyStore.getInstance(KEYSTORE).apply { load(null) }.deleteEntry(WRAP_ALIAS) }
        keys = null
    }

    private var pseudonymSlot = -1L
    private var pseudonym = ByteArray(8)

    private fun keys(): Keys = keys ?: synchronized(lock) { keys ?: load().also { keys = it } }

    private fun load(): Keys = try {
        loadOrCreate()
    } catch (_: GeneralSecurityException) {
        recover()
    } catch (_: IllegalArgumentException) {
        recover()
    } catch (_: java.security.ProviderException) {
        // Some Keystore implementations report a lost or invalidated key this way.
        recover()
    }

    /** The wrapped keys are unreadable: start over instead of crashing on every launch. */
    private fun recover(): Keys {
        keysWereReset = true
        prefs.edit().clear().commit()
        runCatching { KeyStore.getInstance(KEYSTORE).apply { load(null) }.deleteEntry(WRAP_ALIAS) }
        return loadOrCreate()
    }

    private fun loadOrCreate(): Keys {
        val seed = unwrapStored(SIGNING_SEED) ?: Ed25519Sign.KeyPair.newKeyPair().privateKey.also { store(SIGNING_SEED, it) }
        val signing = Ed25519Sign.KeyPair.newKeyPairFromSeed(seed)
        val private = unwrapStored(RECIPIENT_PRIVATE)
        val public = prefs.getString(RECIPIENT_PUBLIC, null)?.let { Base64.decode(it, Base64.NO_WRAP) }
        val recipient = if (private != null && public != null) {
            RecipientKeyPair(public, private)
        } else {
            RecipientKeys.generate().also {
                store(RECIPIENT_PRIVATE, it.privateKey)
                prefs.edit().putString(RECIPIENT_PUBLIC, Base64.encodeToString(it.publicKey, Base64.NO_WRAP)).commit()
            }
        }
        return Keys(signing, Ed25519Sign(signing.privateKey), recipient)
    }

    private fun store(name: String, secret: ByteArray) {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, wrapKey()) }
        val blob = cipher.iv + cipher.doFinal(secret)
        // commit, not apply: a key must be on disk before anything is signed with it.
        prefs.edit().putString(name, Base64.encodeToString(blob, Base64.NO_WRAP)).commit()
    }

    private fun unwrapStored(name: String): ByteArray? {
        val blob = prefs.getString(name, null)?.let { Base64.decode(it, Base64.NO_WRAP) } ?: return null
        if (blob.size <= IV_SIZE) throw GeneralSecurityException("stored key too short")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, wrapKey(), GCMParameterSpec(128, blob, 0, IV_SIZE))
        return cipher.doFinal(blob, IV_SIZE, blob.size - IV_SIZE)
    }

    private fun wrapKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getKey(WRAP_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(WRAP_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val PREFS = "identity"
        const val KEYSTORE = "AndroidKeyStore"
        const val WRAP_ALIAS = "afterlight-identity-wrap"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
        const val SIGNING_SEED = "signing_seed"
        const val RECIPIENT_PRIVATE = "recipient_private"
        const val RECIPIENT_PUBLIC = "recipient_public"
        const val PSEUDONYM_PERIOD_MILLIS = 60L * 60 * 1000
    }
}

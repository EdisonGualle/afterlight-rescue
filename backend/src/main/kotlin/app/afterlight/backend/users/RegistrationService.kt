package app.afterlight.backend.users

import app.afterlight.protocol.RegistrationContact
import app.afterlight.protocol.RegistrationMessage
import app.afterlight.protocol.SignatureVerifier
import org.slf4j.LoggerFactory
import java.time.Clock

enum class RegistrationOutcome { REGISTERED, INVALID_CHALLENGE, INVALID_SIGNATURE, INVALID_REQUEST }

class RegisterCommand(
    val signingKey: ByteArray,
    val challenge: ByteArray,
    val signature: ByteArray,
    val displayName: String,
    val contacts: List<RegistrationContact>,
)

/** Plain contact data after decryption. Never logged. */
data class Contact(val name: String, val phone: String) {
    override fun toString(): String = "Contact(redacted)"
}

/** Associated data for encrypted fields: the user's key plus the field name. */
internal fun fieldContext(signingKey: ByteArray, field: String): ByteArray = signingKey + field.toByteArray(Charsets.US_ASCII)

class RegistrationService(
    private val challenges: ChallengeService,
    private val verifier: SignatureVerifier,
    private val cipher: ContactCipher,
    private val users: UserStore,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun register(command: RegisterCommand): RegistrationOutcome {
        if (!challenges.isValid(command.challenge)) return RegistrationOutcome.INVALID_CHALLENGE
        val signed = try {
            RegistrationMessage.bytes(command.challenge, command.signingKey, command.displayName, command.contacts)
        } catch (_: IllegalArgumentException) {
            return RegistrationOutcome.INVALID_REQUEST
        }
        if (!verifier.verify(command.signingKey, signed, command.signature)) return RegistrationOutcome.INVALID_SIGNATURE

        val key = command.signingKey
        val contacts = command.contacts.mapIndexed { i, c ->
            EncryptedContact(cipher.encrypt(c.name, fieldContext(key, "name$i")), cipher.encrypt(c.phone, fieldContext(key, "phone$i")))
        }
        users.upsert(key, cipher.encrypt(command.displayName, fieldContext(key, "displayName")), contacts, clock.instant())
        log.info("user registered contacts={}", contacts.size)
        return RegistrationOutcome.REGISTERED
    }

    /** Decrypted view of a user, for notifications only. */
    fun contactsOf(user: StoredUser): Pair<String, List<Contact>> {
        val key = user.signingKey
        val name = cipher.decrypt(user.displayNameEnc, fieldContext(key, "displayName"))
        val contacts = user.contacts.mapIndexed { i, c ->
            Contact(cipher.decrypt(c.nameEnc, fieldContext(key, "name$i")), cipher.decrypt(c.phoneEnc, fieldContext(key, "phone$i")))
        }
        return name to contacts
    }
}

package app.afterlight.protocol

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

data class RegistrationContact(val name: String, val phone: String) {
    init {
        requireText(name, MAX_NAME_BYTES, "name")
        require(PHONE.matches(phone)) { "phone must be in E.164 format, for example +593991234567" }
    }

    override fun toString(): String = "RegistrationContact(redacted)"

    companion object {
        const val MAX_NAME_BYTES = 64
        val PHONE = Regex("^\\+[1-9][0-9]{6,14}$")
    }
}

/**
 * Bytes a device signs to register its signing key with the server (security-privacy R8).
 * Binds the server challenge, the key, the display name and every contact, so nobody can register
 * someone else's key or swap the contacts in transit. Shared by the app and the backend.
 */
object RegistrationMessage {
    private val DOMAIN = "AFTERLIGHT-REGISTER-V1".toByteArray(Charsets.US_ASCII)
    const val MAX_CONTACTS = 5

    fun bytes(challenge: ByteArray, signingKey: ByteArray, displayName: String, contacts: List<RegistrationContact>): ByteArray {
        require(signingKey.size == HeaderCodec.SIGNING_KEY_SIZE) { "signing key must be 32 bytes" }
        require(contacts.size in 1..MAX_CONTACTS) { "1..$MAX_CONTACTS contacts" }
        requireText(displayName, SosPayload.MAX_NAME_BYTES, "displayName")
        val out = ByteArrayOutputStream(256)
        DataOutputStream(out).use { data ->
            data.write(DOMAIN)
            data.field(challenge)
            data.write(signingKey)
            data.field(displayName.toByteArray(Charsets.UTF_8))
            data.writeByte(contacts.size)
            contacts.forEach {
                data.field(it.name.toByteArray(Charsets.UTF_8))
                data.field(it.phone.toByteArray(Charsets.US_ASCII))
            }
        }
        return out.toByteArray()
    }

    private fun DataOutputStream.field(value: ByteArray) {
        writeShort(value.size)
        write(value)
    }
}

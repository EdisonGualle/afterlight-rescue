package app.afterlight.backend.config

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration
import java.util.Base64

/**
 * Secrets come from the environment only (see docker/.env.example); there are no defaults for them.
 * Both keys are 32 random bytes, Base64-encoded.
 */
@ConfigurationProperties("afterlight")
data class AfterlightProperties(
    val contactsKey: String,
    val challengeSecret: String,
    val challengeTtl: Duration = Duration.ofMinutes(5),
    val notifications: Notifications = Notifications(),
    val rescueCenter: RescueCenter = RescueCenter(),
) {
    data class Notifications(val dailyLimitPerUser: Int = 5)

    /** Default contact added to every notification. Blank phone means none is configured. */
    data class RescueCenter(val name: String = "", val phone: String = "")

    fun contactsKeyBytes(): ByteArray = decode32(contactsKey, "afterlight.contacts-key")

    fun challengeSecretBytes(): ByteArray = decode32(challengeSecret, "afterlight.challenge-secret")

    override fun toString(): String = "AfterlightProperties(redacted)"

    private fun decode32(value: String, name: String): ByteArray {
        val bytes = try {
            Base64.getDecoder().decode(value)
        } catch (_: IllegalArgumentException) {
            throw IllegalStateException("$name must be Base64")
        }
        check(bytes.size == 32) { "$name must decode to 32 bytes" }
        return bytes
    }
}

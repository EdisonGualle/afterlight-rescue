package app.afterlight.backend.users

import app.afterlight.backend.TestEnvelopes
import app.afterlight.backend.crypto.TinkSignatureVerifier
import app.afterlight.backend.notify.NotificationService
import app.afterlight.backend.notify.NotificationStatus
import app.afterlight.backend.notify.NotificationStore
import app.afterlight.backend.notify.SosAlert
import app.afterlight.protocol.HeaderCodec
import app.afterlight.protocol.RegistrationContact
import app.afterlight.protocol.RegistrationMessage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.Base64
import java.util.UUID
import javax.crypto.AEADBadTagException

class RegistrationAndNotificationTest {
    private val now = Instant.parse("2026-11-25T15:00:00Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)
    private val challenges = ChallengeService(ByteArray(32) { 1 }, clock, Duration.ofMinutes(5))
    private val cipher = ContactCipher(ByteArray(32) { 2 })
    private val users = InMemoryUserStore()
    private val registration = RegistrationService(challenges, TinkSignatureVerifier, cipher, users, clock)
    private val notifications = InMemoryNotificationStore()
    private val sent = mutableListOf<SosAlert>()
    private val rescueCenter = Contact("Rescue center", "+593990000000")
    private val notifier = NotificationService(users, registration, notifications, { sent += it; true }, clock, dailyLimit = 2, rescueCenter = rescueCenter)

    private val device = TestEnvelopes(now)
    private val family = listOf(RegistrationContact("Mom", "+593991234567"))

    private fun register(
        contacts: List<RegistrationContact> = family,
        signedContacts: List<RegistrationContact> = contacts,
        challenge: ByteArray = challenges.issue(),
        key: ByteArray = device.publicKey,
    ): RegistrationOutcome {
        val signature = device.signRaw(RegistrationMessage.bytes(challenge, key, "Ana", signedContacts))
        return registration.register(RegisterCommand(key, challenge, signature, "Ana", contacts))
    }

    private fun sosHeader(envelopes: TestEnvelopes = device) =
        HeaderCodec.decode(Base64.getDecoder().decode(envelopes.sos().headerBytes))

    @Test
    fun `a device registers its own key with a valid challenge and signature`() {
        assertEquals(RegistrationOutcome.REGISTERED, register())
        val (name, contacts) = registration.contactsOf(users.findBySigningKey(device.publicKey)!!)
        assertEquals("Ana", name)
        assertEquals(listOf(Contact("Mom", "+593991234567")), contacts)
    }

    @Test
    fun `nobody can register a key they do not hold`() {
        val someoneElse = TestEnvelopes(now).publicKey
        assertEquals(RegistrationOutcome.INVALID_SIGNATURE, register(key = someoneElse))
    }

    @Test
    fun `contacts swapped in transit are rejected`() {
        val swapped = listOf(RegistrationContact("Attacker", "+15550001111"))
        assertEquals(RegistrationOutcome.INVALID_SIGNATURE, register(contacts = swapped, signedContacts = family))
    }

    @Test
    fun `forged or expired challenges are rejected`() {
        assertEquals(RegistrationOutcome.INVALID_CHALLENGE, register(challenge = ByteArray(56)))
        val old = ChallengeService(ByteArray(32) { 1 }, Clock.fixed(now.minusSeconds(600), ZoneOffset.UTC), Duration.ofMinutes(5)).issue()
        assertEquals(RegistrationOutcome.INVALID_CHALLENGE, register(challenge = old))
    }

    @Test
    fun `contact data is stored encrypted and bound to its user and field`() {
        register()
        val stored = users.findBySigningKey(device.publicKey)!!
        assertFalse(String(stored.contacts[0].phoneEnc, Charsets.ISO_8859_1).contains("+593991234567"))
        // Moving the phone ciphertext into the name column must fail.
        assertThrows(AEADBadTagException::class.java) { cipher.decrypt(stored.contacts[0].phoneEnc, fieldContext(device.publicKey, "name0")) }
    }

    @Test
    fun `a registered user's SOS notifies the rescue center and the family once`() {
        register()
        val header = sosHeader()
        notifier.onNewEnvelope(header)
        notifier.onNewEnvelope(header)
        assertEquals(1, sent.size)
        assertEquals(listOf(rescueCenter, Contact("Mom", "+593991234567")), sent.single().contacts)
        assertEquals(NotificationStatus.SENT, notifications.status[header.id])
    }

    @Test
    fun `an unregistered key gets no notification`() {
        notifier.onNewEnvelope(sosHeader(TestEnvelopes(now)))
        assertTrue(sent.isEmpty())
    }

    @Test
    fun `the daily limit stops notification floods from one user`() {
        register()
        repeat(4) { notifier.onNewEnvelope(sosHeader()) }
        assertEquals(2, sent.size)
        assertEquals(2, notifications.status.values.count { it == NotificationStatus.RATE_LIMITED })
    }

    @Test
    fun `the SMS template has no free text, no location and no health claim`() {
        val text = SosAlert(UUID.randomUUID(), "Ana", now, emptyList()).smsText()
        assertEquals("AFTERLIGHT: Ana sent an SOS at 2026-11-25 15:00 UTC. If you cannot reach them, call your local emergency number. This is an automatic message.", text)
        listOf("safe", "injur", "dead", "alive", "unconscious").forEach { assertFalse(text.lowercase().contains(it)) }
    }

    @Test
    fun `alerts and contacts never print personal data`() {
        val alert = SosAlert(UUID.randomUUID(), "Ana", now, listOf(Contact("Mom", "+593991234567")))
        assertFalse(alert.toString().contains("+593"))
        assertFalse(alert.contacts.toString().contains("+593"))
    }

    private class InMemoryUserStore : UserStore {
        private val rows = mutableMapOf<String, StoredUser>()
        override fun upsert(signingKey: ByteArray, displayNameEnc: ByteArray, contacts: List<EncryptedContact>, now: Instant): UUID {
            val key = signingKey.toList().toString()
            val id = rows[key]?.id ?: UUID.randomUUID()
            rows[key] = StoredUser(id, signingKey, displayNameEnc, contacts)
            return id
        }
        override fun findBySigningKey(signingKey: ByteArray): StoredUser? = rows[signingKey.toList().toString()]
    }

    private class InMemoryNotificationStore : NotificationStore {
        val status = mutableMapOf<UUID, NotificationStatus>()
        private val owner = mutableMapOf<UUID, UUID>()
        override fun claim(sosId: UUID, userId: UUID, status: NotificationStatus, now: Instant): Boolean {
            if (sosId in this.status) return false
            this.status[sosId] = status
            owner[sosId] = userId
            return true
        }
        override fun mark(sosId: UUID, status: NotificationStatus) { this.status[sosId] = status }
        override fun attemptsSince(userId: UUID, since: Instant): Int =
            status.count { (id, s) -> owner[id] == userId && s != NotificationStatus.RATE_LIMITED }
    }
}

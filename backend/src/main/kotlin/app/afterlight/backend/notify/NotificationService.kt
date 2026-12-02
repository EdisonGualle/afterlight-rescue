package app.afterlight.backend.notify

import app.afterlight.backend.users.Contact
import app.afterlight.backend.users.RegistrationService
import app.afterlight.backend.users.UserStore
import app.afterlight.protocol.EnvelopeHeader
import app.afterlight.protocol.MessageType
import org.slf4j.LoggerFactory
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID

/** Called by the sync service, inside its transaction, for every envelope stored for the first time. */
fun interface NewEnvelopeListener {
    fun onNewEnvelope(header: EnvelopeHeader)
}

/** What a provider (SMS, push, voice) needs. Contains personal data: never log it. */
class SosAlert(val sosId: UUID, val displayName: String, val createdAt: Instant, val contacts: List<Contact>) {
    /** Fixed template: no free text from the sender, no health data, no location. */
    fun smsText(): String =
        "AFTERLIGHT: $displayName sent an SOS at ${TIME.format(createdAt)} UTC. " +
            // The server does not know the person's country, so it names no specific number.
            "If you cannot reach them, call your local emergency number. This is an automatic message."

    override fun toString(): String = "SosAlert(sosId=$sosId, contacts=${contacts.size})"

    private companion object {
        val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneOffset.UTC)
    }
}

/** Delivers an alert through a provider. Returns `true` when the provider accepted it. */
fun interface NotificationDispatcher {
    fun dispatch(alert: SosAlert): Boolean

    /** Shown on the dashboard so it never claims more than the provider does. */
    val provider: String get() = "custom"

    /** False when nothing reaches a person (the log-only default). */
    val reachesPeople: Boolean get() = true
}

/**
 * Default dispatcher until an SMS or push provider is configured: records that an alert would be
 * sent, with counts only. Real providers need credentials and are wired by configuration.
 * Nobody is contacted, and the dashboard says so.
 */
class LoggingNotificationDispatcher : NotificationDispatcher {
    private val log = LoggerFactory.getLogger(javaClass)

    override val provider: String = "log"
    override val reachesPeople: Boolean = false

    override fun dispatch(alert: SosAlert): Boolean {
        log.info("notification ready sos={} contacts={} provider=log", alert.sosId, alert.contacts.size)
        return true
    }
}

enum class NotificationStatus { PENDING, SENT, FAILED, RATE_LIMITED }

interface NotificationStore {
    /** Records the SOS once. Returns `false` if it was already recorded, so it is never sent twice. */
    fun claim(sosId: UUID, userId: UUID, status: NotificationStatus, now: Instant): Boolean

    fun mark(sosId: UUID, status: NotificationStatus)

    /** Notifications actually attempted (not rate-limited) for [userId] since [since]. */
    fun attemptsSince(userId: UUID, since: Instant): Int
}

@Repository
class JdbcNotificationStore(private val jdbc: JdbcClient) : NotificationStore {
    override fun claim(sosId: UUID, userId: UUID, status: NotificationStatus, now: Instant): Boolean =
        jdbc.sql(
            "INSERT INTO sos_notifications (sos_id, user_id, status, created_at) VALUES (:sos, :user, :status, :now) ON CONFLICT (sos_id) DO NOTHING",
        )
            .param("sos", sosId).param("user", userId).param("status", status.name).param("now", now.atOffset(ZoneOffset.UTC))
            .update() == 1

    override fun mark(sosId: UUID, status: NotificationStatus) {
        jdbc.sql("UPDATE sos_notifications SET status = :status WHERE sos_id = :sos").param("status", status.name).param("sos", sosId).update()
    }

    override fun attemptsSince(userId: UUID, since: Instant): Int =
        jdbc.sql("SELECT count(*) FROM sos_notifications WHERE user_id = :user AND created_at > :since AND status <> 'RATE_LIMITED'")
            .param("user", userId).param("since", since.atOffset(ZoneOffset.UTC))
            .query(Int::class.java).single()
}

/**
 * Notifies the emergency contacts of a registered user when one of their SOS messages reaches the
 * server for the first time (sos-management R8.5–R8.6, security-privacy R8.3–R8.4).
 *
 * - Unregistered keys get no notification: their SOS still travels the mesh.
 * - The configured rescue center is always added as a default contact.
 * - At most [dailyLimit] notifications per user per 24 h, to limit abuse with a stolen phone.
 */
class NotificationService(
    private val users: UserStore,
    private val registration: RegistrationService,
    private val store: NotificationStore,
    private val dispatcher: NotificationDispatcher,
    private val clock: Clock,
    private val dailyLimit: Int,
    private val rescueCenter: Contact?,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** Idempotent: the same SOS delivered twice (Kafka is at-least-once) notifies once. */
    fun onNewEnvelope(header: EnvelopeHeader) {
        if (header.type != MessageType.SOS) return
        val user = users.findBySigningKey(header.senderSigningKey) ?: return
        val now = clock.instant()
        val limited = store.attemptsSince(user.id, now.minus(Duration.ofHours(24))) >= dailyLimit
        val claimed = store.claim(header.id, user.id, if (limited) NotificationStatus.RATE_LIMITED else NotificationStatus.PENDING, now)
        if (!claimed) return
        if (limited) {
            log.warn("notification rate-limited sos={}", header.id)
            return
        }
        val (name, contacts) = registration.contactsOf(user)
        val alert = SosAlert(header.id, name, Instant.ofEpochMilli(header.createdAtMillis), listOfNotNull(rescueCenter) + contacts)
        val sent = try {
            dispatcher.dispatch(alert)
        } catch (e: RuntimeException) {
            log.warn("notification dispatch failed sos={} error={}", header.id, e.javaClass.simpleName)
            false
        }
        store.mark(header.id, if (sent) NotificationStatus.SENT else NotificationStatus.FAILED)
    }
}

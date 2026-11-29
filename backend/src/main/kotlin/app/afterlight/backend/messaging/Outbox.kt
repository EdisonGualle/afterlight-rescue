package app.afterlight.backend.messaging

import app.afterlight.backend.notify.NewEnvelopeListener
import app.afterlight.backend.notify.NotificationService
import app.afterlight.protocol.EnvelopeHeader
import app.afterlight.protocol.HeaderCodec
import app.afterlight.protocol.MessageType
import org.slf4j.LoggerFactory
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Repository
import org.springframework.transaction.support.TransactionOperations
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

/** Topic for "an SOS was stored for the first time". Key: message id. Value: the signed header bytes. */
const val ENVELOPES_ACCEPTED_TOPIC = "afterlight.envelopes.accepted"

class OutboxEvent(val id: Long, val topic: String, val key: String, val payload: ByteArray)

interface OutboxStore {
    fun add(topic: String, key: String, payload: ByteArray, now: Instant)

    /** Locks up to [limit] unpublished events (skipping ones locked by another instance). Call inside a transaction. */
    fun lockUnpublished(limit: Int): List<OutboxEvent>

    fun markPublished(ids: List<Long>, now: Instant)

    fun pendingCount(): Int

    fun deletePublishedBefore(cutoff: Instant): Int
}

@Repository
class JdbcOutboxStore(private val jdbc: JdbcClient) : OutboxStore {
    override fun add(topic: String, key: String, payload: ByteArray, now: Instant) {
        jdbc.sql("INSERT INTO outbox_events (topic, event_key, payload, created_at) VALUES (:topic, :key, :payload, :now)")
            .param("topic", topic).param("key", key).param("payload", payload).param("now", now.atOffset(ZoneOffset.UTC))
            .update()
    }

    override fun lockUnpublished(limit: Int): List<OutboxEvent> =
        jdbc.sql("SELECT id, topic, event_key, payload FROM outbox_events WHERE published_at IS NULL ORDER BY id LIMIT :limit FOR UPDATE SKIP LOCKED")
            .param("limit", limit)
            .query { rs, _ -> OutboxEvent(rs.getLong("id"), rs.getString("topic"), rs.getString("event_key"), rs.getBytes("payload")) }
            .list()

    override fun markPublished(ids: List<Long>, now: Instant) {
        if (ids.isEmpty()) return
        jdbc.sql("UPDATE outbox_events SET published_at = :now WHERE id IN (:ids)")
            .param("now", now.atOffset(ZoneOffset.UTC)).param("ids", ids)
            .update()
    }

    override fun pendingCount(): Int =
        jdbc.sql("SELECT count(*) FROM outbox_events WHERE published_at IS NULL").query(Int::class.java).single()

    override fun deletePublishedBefore(cutoff: Instant): Int =
        jdbc.sql("DELETE FROM outbox_events WHERE published_at IS NOT NULL AND published_at < :cutoff")
            .param("cutoff", cutoff.atOffset(ZoneOffset.UTC))
            .update()
}

/**
 * Called by SyncService inside the transaction that stores a new envelope, so the event exists
 * exactly when the envelope does. Only SOS messages produce an event (they are what notifies).
 */
class OutboxEnvelopeListener(private val outbox: OutboxStore, private val clock: Clock) : NewEnvelopeListener {
    override fun onNewEnvelope(header: EnvelopeHeader) {
        if (header.type != MessageType.SOS) return
        outbox.add(ENVELOPES_ACCEPTED_TOPIC, header.id.toString(), HeaderCodec.encode(header), clock.instant())
    }
}

/** Where outbox events go: Kafka in production, straight to the handler without a broker. */
fun interface EventSink {
    /** Must throw if the event was not durably handed over; the outbox then retries it. */
    fun publish(event: OutboxEvent)
}

/** Turns an "SOS accepted" event into notifications. Idempotent: NotificationService records each SOS once. */
class EnvelopeEventHandler(private val notifications: NotificationService) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun handle(payload: ByteArray) {
        val header = HeaderCodec.decodeOrNull(payload)
        if (header == null) {
            // A malformed event can never succeed: drop it instead of retrying forever.
            log.warn("dropping malformed envelope event size={}", payload.size)
            return
        }
        notifications.onNewEnvelope(header)
    }
}

/** No-broker mode: events are handled in-process. Used by tests and by small single-node setups. */
class DirectEventSink(private val handler: EnvelopeEventHandler) : EventSink {
    override fun publish(event: OutboxEvent) = handler.handle(event.payload)
}

/**
 * Publishes outbox events in order. A failed publish stops the batch and leaves the rest
 * unpublished, so the next run retries them; delivery is at least once.
 */
class OutboxRelay(
    private val outbox: OutboxStore,
    private val sink: EventSink,
    private val tx: TransactionOperations,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Scheduled(fixedDelayString = "\${afterlight.outbox.poll-interval:PT0.5S}", initialDelayString = "PT1S")
    fun publishPending() {
        var more = true
        while (more) more = tx.execute { publishBatch() } ?: false
    }

    /** Returns true when a full batch was published, i.e. there may be more. */
    fun publishBatch(): Boolean {
        val events = outbox.lockUnpublished(BATCH_SIZE)
        if (events.isEmpty()) return false
        val published = ArrayList<Long>(events.size)
        for (event in events) {
            try {
                sink.publish(event)
                published += event.id
            } catch (e: Exception) {
                log.warn("outbox publish failed id={} error={}; will retry", event.id, e.javaClass.simpleName)
                break
            }
        }
        outbox.markPublished(published, clock.instant())
        return published.size == events.size && events.size == BATCH_SIZE
    }

    @Scheduled(fixedDelayString = "PT1H", initialDelayString = "PT5M")
    fun cleanUp() {
        val deleted = outbox.deletePublishedBefore(clock.instant().minus(RETENTION))
        if (deleted > 0) log.info("outbox cleanup deleted={}", deleted)
    }

    private companion object {
        const val BATCH_SIZE = 100
        val RETENTION: Duration = Duration.ofDays(7)
    }
}

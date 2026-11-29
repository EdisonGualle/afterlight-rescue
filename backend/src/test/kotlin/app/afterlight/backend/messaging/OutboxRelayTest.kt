package app.afterlight.backend.messaging

import app.afterlight.backend.TestEnvelopes
import app.afterlight.protocol.HeaderCodec
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.transaction.support.TransactionOperations
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Base64

class OutboxRelayTest {
    private val now = Instant.parse("2026-11-26T15:00:00Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)
    private val outbox = InMemoryOutbox()

    @Test
    fun `only SOS envelopes create an outbox event, carrying the signed header`() {
        val header = HeaderCodec.decode(Base64.getDecoder().decode(TestEnvelopes(now).sos().headerBytes))
        OutboxEnvelopeListener(outbox, clock).onNewEnvelope(header)
        val event = outbox.rows.single()
        assertEquals(ENVELOPES_ACCEPTED_TOPIC, event.topic)
        assertEquals(header.id.toString(), event.key)
        assertEquals(header, HeaderCodec.decode(event.payload))
    }

    @Test
    fun `events are published in order and marked`() {
        repeat(3) { outbox.add(ENVELOPES_ACCEPTED_TOPIC, "k$it", byteArrayOf(it.toByte()), now) }
        val seen = mutableListOf<String>()
        OutboxRelay(outbox, { seen += it.key }, TransactionOperations.withoutTransaction(), clock).publishPending()
        assertEquals(listOf("k0", "k1", "k2"), seen)
        assertEquals(0, outbox.pendingCount())
    }

    @Test
    fun `a broker failure stops the batch and the events are retried later`() {
        repeat(3) { outbox.add(ENVELOPES_ACCEPTED_TOPIC, "k$it", byteArrayOf(it.toByte()), now) }
        var brokerUp = false
        val seen = mutableListOf<String>()
        val relay = OutboxRelay(outbox, { if (!brokerUp && it.key == "k1") error("broker down"); seen += it.key }, TransactionOperations.withoutTransaction(), clock)

        relay.publishPending()
        assertEquals(listOf("k0"), seen)
        assertEquals(2, outbox.pendingCount())

        brokerUp = true
        relay.publishPending()
        assertEquals(listOf("k0", "k1", "k2"), seen)
        assertEquals(0, outbox.pendingCount())
    }

    private class InMemoryOutbox : OutboxStore {
        val rows = mutableListOf<OutboxEvent>()
        private val published = mutableSetOf<Long>()
        override fun add(topic: String, key: String, payload: ByteArray, now: Instant) { rows += OutboxEvent(rows.size + 1L, topic, key, payload) }
        override fun lockUnpublished(limit: Int) = rows.filter { it.id !in published }.take(limit)
        override fun markPublished(ids: List<Long>, now: Instant) { published += ids }
        override fun pendingCount() = rows.count { it.id !in published }
        override fun deletePublishedBefore(cutoff: Instant) = 0
    }
}

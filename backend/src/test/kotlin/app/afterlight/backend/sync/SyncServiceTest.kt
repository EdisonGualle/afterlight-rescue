package app.afterlight.backend.sync

import app.afterlight.backend.TestEnvelopes
import app.afterlight.backend.crypto.TinkSignatureVerifier
import app.afterlight.protocol.Envelope
import app.afterlight.protocol.EnvelopeHeader
import app.afterlight.protocol.EnvelopeValidator
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.springframework.transaction.support.TransactionOperations
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

/** Runs the real service and validator; only storage is replaced by an in-memory store. */
class SyncServiceTest {

    private val now = Instant.parse("2026-11-24T15:00:00Z")
    private val store = InMemoryEnvelopeStore()
    private val notified = mutableListOf<UUID>()
    private val clock = Clock.fixed(now, ZoneOffset.UTC)
    private val noTx = TransactionOperations.withoutTransaction()
    private val service = SyncService(EnvelopeValidator(TinkSignatureVerifier), store, clock, { notified += it.id }, noTx)

    @Test
    fun `the listener runs once per new envelope, never for duplicates`() {
        val envelope = envelopes.sos()
        service.ingest(listOf(envelope, envelope))
        service.ingest(listOf(envelope))
        assertEquals(1, notified.size)
    }

    @Test
    fun `a failing listener fails the upload so the phone retries`() {
        val failing = SyncService(EnvelopeValidator(TinkSignatureVerifier), InMemoryEnvelopeStore(), clock, { error("outbox down") }, noTx)
        assertThrows(IllegalStateException::class.java) { failing.ingest(listOf(envelopes.sos())) }
    }
    private val envelopes = TestEnvelopes(now)

    @Test
    fun `valid envelope is accepted and stored`() {
        val result = service.ingest(listOf(envelopes.sos())).single()

        assertEquals(SyncStatus.ACCEPTED, result.status)
        assertEquals(1, store.size)
    }

    @Test
    fun `uploading the same envelope again is a duplicate and stores nothing new`() {
        val envelope = envelopes.sos()

        service.ingest(listOf(envelope))
        val second = service.ingest(listOf(envelope, envelope))

        assertEquals(listOf(SyncStatus.DUPLICATE, SyncStatus.DUPLICATE), second.map { it.status })
        assertEquals(1, store.size)
    }

    @Test
    fun `tampered signature is rejected with a reason and not stored`() {
        val valid = envelopes.sos()
        val tampered = valid.copy(signature = valid.signature.reversed())

        val result = service.ingest(listOf(tampered)).single()

        assertEquals(SyncStatus.REJECTED, result.status)
        assertEquals(0, store.size)
    }

    @Test
    fun `invalid base64 is rejected without failing the whole batch`() {
        val results = service.ingest(listOf(envelopes.sos().copy(headerBytes = "not base64!"), envelopes.sos()))

        assertEquals(listOf(SyncStatus.REJECTED, SyncStatus.ACCEPTED), results.map { it.status })
        assertEquals("MALFORMED_ENCODING", results[0].reason)
    }

    @Test
    fun `expired envelope is rejected`() {
        val result = service.ingest(listOf(envelopes.sos(expiresInMillis = -1))).single()

        assertEquals(SyncStatus.REJECTED, result.status)
    }

    private class InMemoryEnvelopeStore : EnvelopeStore {
        private val rows = mutableMapOf<UUID, Long>()
        val size: Int get() = rows.size

        override fun insertIfAbsent(header: EnvelopeHeader, envelope: Envelope, receivedAt: Instant): Boolean =
            rows.putIfAbsent(header.id, header.expiresAtMillis) == null

        override fun deleteExpired(now: Instant): Int {
            val expired = rows.filterValues { it <= now.toEpochMilli() }.keys
            expired.forEach(rows::remove)
            return expired.size
        }
    }
}

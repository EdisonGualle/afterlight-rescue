package app.afterlight.backend.sync

import app.afterlight.backend.notify.NewEnvelopeListener
import app.afterlight.protocol.Envelope
import app.afterlight.protocol.EnvelopeValidator
import app.afterlight.protocol.ValidationResult
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionOperations
import java.time.Clock
import java.util.Base64

@Service
class SyncService(
    private val validator: EnvelopeValidator,
    private val store: EnvelopeStore,
    private val clock: Clock,
    /**
     * Runs only for envelopes stored for the first time, inside the same transaction as the insert
     * (it writes the outbox event). If it fails, the insert is rolled back and the upload fails, so
     * the phone retries later; an SOS is never stored without its notification event.
     */
    private val listener: NewEnvelopeListener,
    private val tx: TransactionOperations,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun ingest(items: List<EnvelopeDto>): List<SyncResult> {
        val results = items.mapIndexed(::ingestOne)
        // Counts only: never log payloads, keys or message contents.
        log.info(
            "sync batch size={} accepted={} duplicate={} rejected={}",
            results.size,
            results.count { it.status == SyncStatus.ACCEPTED },
            results.count { it.status == SyncStatus.DUPLICATE },
            results.count { it.status == SyncStatus.REJECTED },
        )
        return results
    }

    private fun ingestOne(index: Int, dto: EnvelopeDto): SyncResult {
        val envelope = dto.toEnvelopeOrNull()
            ?: return SyncResult(index, null, SyncStatus.REJECTED, MALFORMED_ENCODING)

        val now = clock.instant()
        return when (val result = validator.validate(envelope, now.toEpochMilli())) {
            is ValidationResult.Invalid -> SyncResult(index, null, SyncStatus.REJECTED, result.reason.name)
            is ValidationResult.Valid -> {
                val id = result.header.id.toString()
                val inserted = tx.execute {
                    store.insertIfAbsent(result.header, envelope, now).also { if (it) listener.onNewEnvelope(result.header) }
                } == true
                SyncResult(index, id, if (inserted) SyncStatus.ACCEPTED else SyncStatus.DUPLICATE)
            }
        }
    }

    private fun EnvelopeDto.toEnvelopeOrNull(): Envelope? = try {
        val decoder = Base64.getDecoder()
        Envelope(
            headerBytes = decoder.decode(headerBytes),
            encryptedPayload = decoder.decode(encryptedPayload),
            signature = decoder.decode(signature),
            hopCount = hopCount,
        )
    } catch (_: IllegalArgumentException) {
        null
    }

    private companion object {
        const val MALFORMED_ENCODING = "MALFORMED_ENCODING"
    }
}

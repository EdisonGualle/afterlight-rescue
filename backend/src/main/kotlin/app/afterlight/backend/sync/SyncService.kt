package app.afterlight.backend.sync

import app.afterlight.backend.notify.NewEnvelopeListener
import app.afterlight.protocol.Envelope
import app.afterlight.protocol.EnvelopeHeader
import app.afterlight.protocol.EnvelopeValidator
import app.afterlight.protocol.ValidationResult
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Clock
import java.util.Base64

@Service
class SyncService(
    private val validator: EnvelopeValidator,
    private val store: EnvelopeStore,
    private val clock: Clock,
    /** Runs only for envelopes stored for the first time, so many uploads of one SOS notify once. */
    private val listener: NewEnvelopeListener,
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
                if (store.insertIfAbsent(result.header, envelope, now)) {
                    notifySafely(result.header)
                    SyncResult(index, id, SyncStatus.ACCEPTED)
                } else {
                    SyncResult(index, id, SyncStatus.DUPLICATE)
                }
            }
        }
    }

    /** A failing notification never makes the upload fail: the envelope is already stored. */
    private fun notifySafely(header: EnvelopeHeader) {
        try {
            listener.onNewEnvelope(header)
        } catch (e: RuntimeException) {
            log.warn("new-envelope listener failed error={}", e.javaClass.simpleName)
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

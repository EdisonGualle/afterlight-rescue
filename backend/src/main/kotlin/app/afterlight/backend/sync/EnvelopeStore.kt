package app.afterlight.backend.sync

import app.afterlight.protocol.Envelope
import app.afterlight.protocol.EnvelopeHeader
import org.slf4j.LoggerFactory
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.stereotype.Repository
import java.sql.Types
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

interface EnvelopeStore {
    /** Stores the envelope unless its id already exists. Returns `true` when it was inserted. */
    fun insertIfAbsent(header: EnvelopeHeader, envelope: Envelope, receivedAt: Instant): Boolean

    /** Deletes envelopes whose expiry is at or before [now]. Returns the number deleted. */
    fun deleteExpired(now: Instant): Int
}

@Repository
class JdbcEnvelopeStore(private val jdbc: JdbcClient) : EnvelopeStore {

    override fun insertIfAbsent(header: EnvelopeHeader, envelope: Envelope, receivedAt: Instant): Boolean =
        jdbc.sql(
            """
            INSERT INTO envelopes (
                id, message_type, recipient_key_id, created_at, expires_at, priority,
                max_hops, hop_count, ack_for, header_bytes, encrypted_payload, signature, received_at
            ) VALUES (
                :id, :type, :recipient, :createdAt, :expiresAt, :priority,
                :maxHops, :hopCount, :refersTo, :header, :payload, :signature, :receivedAt
            )
            ON CONFLICT (id) DO NOTHING
            """.trimIndent(),
        )
            .param("id", header.id)
            .param("type", header.type.code)
            .param("recipient", header.recipientKeyId)
            .param("createdAt", utc(header.createdAtMillis))
            .param("expiresAt", utc(header.expiresAtMillis))
            .param("priority", header.priority.code)
            .param("maxHops", header.maxHops)
            .param("hopCount", envelope.hopCount)
            .param("refersTo", header.refersTo, Types.OTHER)
            .param("header", envelope.headerBytes)
            .param("payload", envelope.encryptedPayload)
            .param("signature", envelope.signature)
            .param("receivedAt", receivedAt.atOffset(ZoneOffset.UTC))
            .update() == 1

    override fun deleteExpired(now: Instant): Int =
        jdbc.sql("DELETE FROM envelopes WHERE expires_at <= :now")
            .param("now", now.atOffset(ZoneOffset.UTC))
            .update()

    private fun utc(epochMillis: Long): OffsetDateTime = Instant.ofEpochMilli(epochMillis).atOffset(ZoneOffset.UTC)
}

@Component
class ExpiredEnvelopePurger(private val store: EnvelopeStore, private val clock: Clock) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Scheduled(fixedDelayString = "\${afterlight.purge-interval:PT10M}", initialDelayString = "PT1M")
    fun purge() {
        val deleted = store.deleteExpired(clock.instant())
        if (deleted > 0) log.info("purged expired envelopes count={}", deleted)
    }
}

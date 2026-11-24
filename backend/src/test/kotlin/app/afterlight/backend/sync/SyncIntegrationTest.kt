package app.afterlight.backend.sync

import app.afterlight.backend.TestEnvelopes
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.TestPropertySource
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.time.Instant

/** Full stack against a real PostgreSQL: Flyway migration, JDBC insert, conflict handling, purge. */
@Tag("integration")
@Testcontainers
@SpringBootTest
@TestPropertySource(properties = ["afterlight.purge-interval=PT1H"])
class SyncIntegrationTest {

    companion object {
        @Container
        @ServiceConnection
        @JvmStatic
        val postgres = PostgreSQLContainer("postgres:17-alpine")
    }

    @Autowired lateinit var service: SyncService
    @Autowired lateinit var store: EnvelopeStore
    @Autowired lateinit var jdbc: JdbcClient

    @Test
    fun `envelope is persisted once and duplicates are detected by the database`() {
        val envelope = TestEnvelopes(Instant.now()).sos()

        val first = service.ingest(listOf(envelope)).single()
        val second = service.ingest(listOf(envelope)).single()

        assertEquals(SyncStatus.ACCEPTED, first.status)
        assertEquals(SyncStatus.DUPLICATE, second.status)
        assertEquals(1, countRows(first.messageId!!))
    }

    @Test
    fun `purge removes only expired envelopes`() {
        val envelope = TestEnvelopes(Instant.now()).sos(expiresInMillis = 60_000)
        val id = service.ingest(listOf(envelope)).single().messageId!!

        store.deleteExpired(Instant.now())
        assertEquals(1, countRows(id))

        store.deleteExpired(Instant.now().plusSeconds(120))
        assertEquals(0, countRows(id))
    }

    private fun countRows(id: String): Int =
        jdbc.sql("SELECT count(*) FROM envelopes WHERE id = CAST(:id AS uuid)")
            .param("id", id)
            .query(Int::class.java)
            .single()
}

package app.afterlight.backend.users

import app.afterlight.backend.TestEnvelopes
import app.afterlight.backend.notify.NotificationDispatcher
import app.afterlight.backend.notify.SosAlert
import app.afterlight.backend.sync.SyncService
import app.afterlight.backend.sync.SyncStatus
import app.afterlight.protocol.RegistrationContact
import app.afterlight.protocol.RegistrationMessage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.post
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.time.Instant
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Full path against a real PostgreSQL: register over HTTP, upload the same SOS from several
 * "gateway" phones, and check that exactly one alert is dispatched.
 */
@Tag("integration")
@Testcontainers
@SpringBootTest
@AutoConfigureMockMvc
@Import(UsersIntegrationTest.CapturingDispatcher::class)
class UsersIntegrationTest {
    companion object {
        @Container
        @ServiceConnection
        @JvmStatic
        val postgres = PostgreSQLContainer("postgres:17-alpine")
    }

    @TestConfiguration
    class CapturingDispatcher {
        val alerts = CopyOnWriteArrayList<SosAlert>()

        @Bean
        fun dispatcher(): NotificationDispatcher = NotificationDispatcher { alerts += it; true }
    }

    @Autowired lateinit var mvc: MockMvc
    @Autowired lateinit var sync: SyncService
    @Autowired lateinit var captured: CapturingDispatcher
    @Autowired lateinit var jdbc: JdbcClient

    private val b64 = Base64.getEncoder()

    @Test
    fun `register, upload one SOS through three gateways, notify once`() {
        val device = TestEnvelopes(Instant.now())
        val challengeJson = mvc.post("/api/v1/users/challenge").andExpect { status { isOk() } }.andReturn().response.contentAsString
        val challenge = Base64.getDecoder().decode(Regex("\"challenge\":\"([^\"]+)\"").find(challengeJson)!!.groupValues[1])
        val contacts = listOf(RegistrationContact("Mom", "+593991234567"))
        val signature = device.signRaw(RegistrationMessage.bytes(challenge, device.publicKey, "Ana", contacts))

        mvc.post("/api/v1/users") {
            contentType = MediaType.APPLICATION_JSON
            content = """
                {"signingKey":"${b64.encodeToString(device.publicKey)}","challenge":"${b64.encodeToString(challenge)}",
                 "signature":"${b64.encodeToString(signature)}","displayName":"Ana",
                 "contacts":[{"name":"Mom","phone":"+593991234567"}]}
            """.trimIndent()
        }.andExpect {
            status { isOk() }
            jsonPath("$.status") { value("REGISTERED") }
        }

        val sos = device.sos()
        val statuses = (1..3).map { sync.ingest(listOf(sos)).single().status }
        assertEquals(listOf(SyncStatus.ACCEPTED, SyncStatus.DUPLICATE, SyncStatus.DUPLICATE), statuses)

        // Notifications go through the outbox relay, so they arrive shortly after the upload.
        val sosId = Base64.getDecoder().decode(sos.headerBytes).let { app.afterlight.protocol.HeaderCodec.decode(it).id }
        awaitTrue { captured.alerts.any { it.sosId == sosId } }
        Thread.sleep(1_000)
        assertEquals(1, captured.alerts.count { it.sosId == sosId })
        assertEquals("Ana", captured.alerts.first { it.sosId == sosId }.displayName)
        // Phone numbers are not stored in clear text.
        val clear = jdbc.sql("SELECT count(*) FROM contacts WHERE position('+593991234567' in encode(phone_enc, 'escape')) > 0")
            .query(Int::class.java).single()
        assertEquals(0, clear)
    }

    private fun awaitTrue(timeoutMillis: Long = 10_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (!condition()) {
            check(System.currentTimeMillis() < deadline) { "condition not met within $timeoutMillis ms" }
            Thread.sleep(100)
        }
    }

    @Test
    fun `registration with a signature from another key is refused with 401`() {
        val device = TestEnvelopes(Instant.now())
        val other = TestEnvelopes(Instant.now())
        val challengeJson = mvc.post("/api/v1/users/challenge").andReturn().response.contentAsString
        val challenge = Base64.getDecoder().decode(Regex("\"challenge\":\"([^\"]+)\"").find(challengeJson)!!.groupValues[1])
        val signature = other.signRaw(RegistrationMessage.bytes(challenge, device.publicKey, "Ana", listOf(RegistrationContact("Mom", "+593991234567"))))
        mvc.post("/api/v1/users") {
            contentType = MediaType.APPLICATION_JSON
            content = """
                {"signingKey":"${b64.encodeToString(device.publicKey)}","challenge":"${b64.encodeToString(challenge)}",
                 "signature":"${b64.encodeToString(signature)}","displayName":"Ana",
                 "contacts":[{"name":"Mom","phone":"+593991234567"}]}
            """.trimIndent()
        }.andExpect { status { isUnauthorized() } }
    }
}

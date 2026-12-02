package app.afterlight.backend.messaging

import app.afterlight.backend.TestEnvelopes
import app.afterlight.backend.dashboard.DashboardQueries
import app.afterlight.backend.notify.NotificationDispatcher
import app.afterlight.backend.notify.SosAlert
import app.afterlight.backend.sync.SyncService
import app.afterlight.backend.users.RegisterCommand
import app.afterlight.backend.users.RegistrationOutcome
import app.afterlight.backend.users.RegistrationService
import app.afterlight.backend.users.ChallengeService
import app.afterlight.protocol.HeaderCodec
import app.afterlight.protocol.MessageType
import app.afterlight.protocol.RegistrationContact
import app.afterlight.protocol.RegistrationMessage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.kafka.core.KafkaTemplate
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.kafka.KafkaContainer
import org.testcontainers.postgresql.PostgreSQLContainer
import java.time.Instant
import java.util.Base64
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The production event path against a real Kafka broker and PostgreSQL:
 * upload -> outbox -> Kafka -> consumer -> notification, plus the dashboard API on top.
 */
@Tag("integration")
@Testcontainers
@SpringBootTest(properties = ["afterlight.messaging.mode=kafka"])
@AutoConfigureMockMvc
@Import(KafkaIntegrationTest.Capture::class)
class KafkaIntegrationTest {
    companion object {
        @Container
        @ServiceConnection
        @JvmStatic
        val postgres = PostgreSQLContainer("postgres:17-alpine")

        @Container
        @ServiceConnection
        @JvmStatic
        val kafka = KafkaContainer("apache/kafka:4.4.0")
    }

    @TestConfiguration
    class Capture {
        val alerts = CopyOnWriteArrayList<SosAlert>()

        @Bean
        fun dispatcher(): NotificationDispatcher = NotificationDispatcher { alerts += it; true }
    }

    @Autowired lateinit var sync: SyncService
    @Autowired lateinit var registration: RegistrationService
    @Autowired lateinit var challenges: ChallengeService
    @Autowired lateinit var capture: Capture
    @Autowired lateinit var kafkaTemplate: KafkaTemplate<String, ByteArray>
    @Autowired lateinit var outbox: OutboxStore
    @Autowired lateinit var dashboard: DashboardQueries
    @Autowired lateinit var mvc: MockMvc

    @Test
    fun `an SOS uploaded by three gateways is notified once through Kafka`() {
        val device = register("Ana")
        val sos = device.sos()
        val id = idOf(sos.headerBytes)
        repeat(3) { sync.ingest(listOf(sos)) }

        awaitTrue { capture.alerts.any { it.sosId == id } }
        Thread.sleep(2_000)
        assertEquals(1, capture.alerts.count { it.sosId == id })
        awaitTrue { outbox.pendingCount() == 0 }
    }

    @Test
    fun `a malformed record on the topic is dropped and does not block later events`() {
        kafkaTemplate.send(ENVELOPES_ACCEPTED_TOPIC, "garbage", byteArrayOf(1, 2, 3)).get()
        val device = register("Luis")
        val sos = device.sos()
        sync.ingest(listOf(sos))
        val id = idOf(sos.headerBytes)
        awaitTrue { capture.alerts.any { it.sosId == id } }
    }

    @Test
    fun `the dashboard shows sightings and the rescuer ACK, and requires the token`() {
        val citizen = register("Eva")
        val sos = citizen.sos()
        val id = idOf(sos.headerBytes)
        val platformNode = TestEnvelopes(Instant.now())
        val rescuer = TestEnvelopes(Instant.now())
        sync.ingest(listOf(sos, platformNode.referring(MessageType.SIGHTING, id), rescuer.referring(MessageType.ACK, id)))

        awaitTrue { dashboard.recentSos(200, Instant.now()).firstOrNull { it.id == id.toString() }?.notification == "SENT" }
        val row = dashboard.recentSos(200, Instant.now()).first { it.id == id.toString() }
        assertEquals(1, row.sightings)
        assertTrue(row.acknowledged)
        assertTrue(row.registeredSender)

        mvc.get("/api/v1/dashboard/sos").andExpect { status { isUnauthorized() } }
        mvc.get("/api/v1/dashboard/sos") { header("Authorization", "Bearer wrong") }.andExpect { status { isUnauthorized() } }
        val body = mvc.get("/api/v1/dashboard/sos") { header("Authorization", "Bearer test-only-dashboard-token") }
            .andExpect { status { isOk() } }
            .andReturn().response.contentAsString
        assertTrue(body.contains(id.toString()))
        // Metadata only: no name, phone or position ever leaves through the dashboard API.
        listOf("Eva", "+593", "displayName", "phone", "latitude").forEach { assertTrue(!body.contains(it), "dashboard leaked $it") }
        mvc.get("/api/v1/dashboard/summary") { header("Authorization", "Bearer test-only-dashboard-token") }
            .andExpect {
                status { isOk() }
                jsonPath("$.activeSos") { exists() }
                jsonPath("$.outboxPending") { exists() }
                // The test dispatcher is a plain provider, so the dashboard may say "notified".
                jsonPath("$.notificationProvider") { value("custom") }
                jsonPath("$.notificationsReachPeople") { value(true) }
            }
    }

    private fun register(name: String): TestEnvelopes {
        val device = TestEnvelopes(Instant.now())
        val challenge = challenges.issue()
        val contacts = listOf(RegistrationContact("Family", "+593991234567"))
        val signature = device.signRaw(RegistrationMessage.bytes(challenge, device.publicKey, name, contacts))
        assertEquals(RegistrationOutcome.REGISTERED, registration.register(RegisterCommand(device.publicKey, challenge, signature, name, contacts)))
        return device
    }

    private fun idOf(headerB64: String): UUID = HeaderCodec.decode(Base64.getDecoder().decode(headerB64)).id

    private fun awaitTrue(timeoutMillis: Long = 30_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (!condition()) {
            check(System.currentTimeMillis() < deadline) { "condition not met within $timeoutMillis ms" }
            Thread.sleep(200)
        }
    }
}

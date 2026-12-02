package app.afterlight.backend.dashboard

import app.afterlight.backend.messaging.OutboxStore
import app.afterlight.backend.notify.NotificationDispatcher
import app.afterlight.protocol.MessageType
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Configuration
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.servlet.HandlerInterceptor
import org.springframework.web.servlet.config.annotation.InterceptorRegistry
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer
import java.security.MessageDigest
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/**
 * One SOS as the rescue center sees it. Only routing metadata: the server cannot read the
 * encrypted payload, so there is no name, location or health data here by construction.
 */
data class SosRow(
    val id: String,
    val createdAt: Instant,
    val receivedAt: Instant,
    val expiresAt: Instant,
    val hops: Int,
    /** Sighting envelopes for this SOS. Their signers are not checked against registered nodes. */
    val sightings: Int,
    /** An ACK envelope exists. Its signer is NOT checked against registered rescuers yet. */
    val acknowledged: Boolean,
    val registeredSender: Boolean,
    /** SENT, FAILED, RATE_LIMITED, PENDING, or null when the sender is not registered. */
    val notification: String?,
)

data class DashboardSummary(
    val activeSos: Int,
    /** SOS with at least one ACK envelope, signer not verified. */
    val acknowledgedSos: Int,
    /** Accepted by [notificationProvider]; with the log provider nobody was contacted. */
    val notificationsSent: Int,
    val notificationsFailed: Int,
    val outboxPending: Int,
    val registeredUsers: Int,
    val generatedAt: Instant,
    val notificationProvider: String,
    val notificationsReachPeople: Boolean,
)

@Repository
class DashboardQueries(private val jdbc: JdbcClient) {
    fun recentSos(limit: Int, now: Instant): List<SosRow> = jdbc.sql(
        """
        SELECT e.id, e.created_at, e.received_at, e.expires_at, e.hop_count,
               (SELECT count(*) FROM envelopes s WHERE s.message_type = :sighting AND s.ack_for = e.id) AS sightings,
               EXISTS (SELECT 1 FROM envelopes a WHERE a.message_type = :ack AND a.ack_for = e.id) AS acknowledged,
               n.status AS notification
        FROM envelopes e
        LEFT JOIN sos_notifications n ON n.sos_id = e.id
        WHERE e.message_type = :sos AND e.expires_at > :now
        ORDER BY e.received_at DESC
        LIMIT :limit
        """.trimIndent(),
    )
        .param("sos", MessageType.SOS.code).param("ack", MessageType.ACK.code).param("sighting", MessageType.SIGHTING.code)
        .param("now", now.atOffset(ZoneOffset.UTC)).param("limit", limit)
        .query { rs, _ ->
            val notification = rs.getString("notification")
            SosRow(
                id = rs.getString("id"),
                createdAt = rs.getTimestamp("created_at").toInstant(),
                receivedAt = rs.getTimestamp("received_at").toInstant(),
                expiresAt = rs.getTimestamp("expires_at").toInstant(),
                hops = rs.getInt("hop_count"),
                sightings = rs.getInt("sightings"),
                acknowledged = rs.getBoolean("acknowledged"),
                registeredSender = notification != null,
                notification = notification,
            )
        }
        .list()

    fun counts(now: Instant): Map<String, Int> = jdbc.sql(
        """
        SELECT
          (SELECT count(*) FROM envelopes WHERE message_type = :sos AND expires_at > :now) AS active,
          (SELECT count(DISTINCT ack_for) FROM envelopes WHERE message_type = :ack) AS acked,
          (SELECT count(*) FROM sos_notifications WHERE status = 'SENT') AS sent,
          (SELECT count(*) FROM sos_notifications WHERE status = 'FAILED') AS failed,
          (SELECT count(*) FROM users) AS users
        """.trimIndent(),
    )
        .param("sos", MessageType.SOS.code).param("ack", MessageType.ACK.code).param("now", now.atOffset(ZoneOffset.UTC))
        .query { rs, _ -> mapOf("active" to rs.getInt("active"), "acked" to rs.getInt("acked"), "sent" to rs.getInt("sent"), "failed" to rs.getInt("failed"), "users" to rs.getInt("users")) }
        .single()
}

@RestController
@RequestMapping("/api/v1/dashboard")
class DashboardController(
    private val queries: DashboardQueries,
    private val outbox: OutboxStore,
    private val dispatcher: NotificationDispatcher,
    private val clock: Clock,
) {

    @GetMapping("/summary")
    fun summary(): DashboardSummary {
        val now = clock.instant()
        val c = queries.counts(now)
        return DashboardSummary(
            activeSos = c.getValue("active"),
            acknowledgedSos = c.getValue("acked"),
            notificationsSent = c.getValue("sent"),
            notificationsFailed = c.getValue("failed"),
            outboxPending = outbox.pendingCount(),
            registeredUsers = c.getValue("users"),
            generatedAt = now,
            notificationProvider = dispatcher.provider,
            notificationsReachPeople = dispatcher.reachesPeople,
        )
    }

    @GetMapping("/sos")
    fun sos(@RequestParam(defaultValue = "50") limit: Int): List<SosRow> = queries.recentSos(limit.coerceIn(1, 200), clock.instant())
}

/**
 * Bearer-token check for the dashboard API (DASHBOARD_TOKEN). Without a configured token the
 * dashboard API is disabled (503), so it is never accidentally open.
 */
class DashboardTokenInterceptor(token: String) : HandlerInterceptor {
    private val expected = token.toByteArray(Charsets.UTF_8)

    override fun preHandle(request: HttpServletRequest, response: HttpServletResponse, handler: Any): Boolean {
        if (expected.isEmpty()) {
            response.sendError(HttpServletResponse.SC_SERVICE_UNAVAILABLE)
            return false
        }
        val given = request.getHeader("Authorization")?.removePrefix("Bearer ")?.trim()?.toByteArray(Charsets.UTF_8)
        if (given == null || !MessageDigest.isEqual(given, expected)) {
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED)
            return false
        }
        return true
    }
}

@Configuration(proxyBeanMethods = false)
class DashboardWebConfig(@Value("\${afterlight.dashboard-token:}") private val token: String) : WebMvcConfigurer {
    override fun addInterceptors(registry: InterceptorRegistry) {
        registry.addInterceptor(DashboardTokenInterceptor(token)).addPathPatterns("/api/v1/dashboard/**")
    }
}

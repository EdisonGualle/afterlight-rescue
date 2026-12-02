package app.afterlight.backend.web

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID

/**
 * Rejected requests over real HTTP (Tomcat, Spring MVC, error pages), as a phone sends them:
 * status codes stay as they were, and rejected values never reach the backend log or the
 * response body (security-privacy R5.2, R8.2).
 */
@Tag("integration")
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class RejectedRequestTest {
    companion object {
        @Container
        @ServiceConnection
        @JvmStatic
        val postgres = PostgreSQLContainer("postgres:17-alpine")

        private const val SYNC = "/api/v1/sync/messages"
        private const val USERS = "/api/v1/users"
        private const val DASHBOARD_TOKEN = "test-only-dashboard-token"
        private val random = SecureRandom()

        @JvmStatic
        fun rejectedRequests() = listOf(
            rejected("invalid registration with a marker name and phone", "displayName:Size", "contacts[0].phone:Pattern") {
                post(USERS, invalidRegistration(it))
            },
            rejected("the same registration from a client that accepts only text", "displayName:Size", "contacts[0].phone:Pattern") {
                post(USERS, invalidRegistration(it), "Accept" to "text/plain")
            },
            rejected("oversized encrypted payload", "envelopes[0].encryptedPayload:Size") {
                post(SYNC, batch(envelope(payload = it + "A".repeat(22_100))))
            },
            rejected("text where hopCount needs a number", "envelopes[0].hopCount:invalidValue") {
                post(SYNC, batch(envelope(hopCount = "\"$it\"")))
            },
            rejected("unknown property named after the marker", "envelopes[0]:unknownProperty") {
                post(SYNC, batch(envelope(extra = ",\"$it\":1")))
            },
            // A syntax error stops Jackson before it binds the value to its property, so the path it
            // reports ends at the enclosing element. The value itself is still kept out.
            rejected("unquoted token in the JSON", "envelopes[0]:malformedJson") {
                post(SYNC, """{"envelopes":[{"headerBytes":$it}]}""")
            },
            rejected("non-numeric dashboard limit", "limit:typeMismatch") {
                Request("GET", "/api/v1/dashboard/sos?limit=$it", headers = mapOf("Authorization" to "Bearer $DASHBOARD_TOKEN"))
            },
        )

        @JvmStatic
        fun unchangedStatuses() = listOf(
            Expected("empty batch", post(SYNC, batch()), 400),
            Expected("101 envelopes", post(SYNC, batch(*Array(101) { envelope() })), 400),
            Expected("unknown field", post(SYNC, """{"envelopes":[${envelope()}],"extra":1}"""), 400),
            Expected("broken JSON", post(SYNC, """{"envelopes":[{"""), 400),
            Expected("hopCount -1", post(SYNC, batch(envelope(hopCount = "-1"))), 400),
            Expected("hopCount 256", post(SYNC, batch(envelope(hopCount = "256"))), 400),
            Expected("hopCount 999", post(SYNC, batch(envelope(hopCount = "999"))), 400),
            Expected("headerBytes over 512 chars", post(SYNC, batch(envelope(header = "A".repeat(516)))), 400),
            Expected("invalid phone", post(USERS, registration(contacts = listOf(contact(phone = "0991234567")))), 400),
            Expected("no contacts", post(USERS, registration(contacts = emptyList())), 400),
            Expected("six contacts", post(USERS, registration(contacts = List(6) { contact() })), 400),
            Expected("wrong content type", post(SYNC, "hello", "Content-Type" to "text/plain"), 415),
            Expected("GET on the sync endpoint", Request("GET", SYNC), 405),
            Expected("invalid Base64 in an item", post(SYNC, batch(envelope(header = "!!!!"))), 200, "\"reason\":\"MALFORMED_ENCODING\""),
            Expected("garbage header", post(SYNC, batch(envelope(header = "AQID"))), 200, "\"reason\":\"MALFORMED_HEADER\""),
            Expected("bad Base64 key", post(USERS, registration(key = "@@@@")), 400, "\"status\":\"INVALID_REQUEST\""),
            Expected("forged challenge", post(USERS, registration()), 401, "\"status\":\"INVALID_CHALLENGE\""),
        )

        private fun rejected(name: String, vararg expected: String, build: (marker: String) -> Request): Rejected {
            val marker = "QA" + UUID.randomUUID().toString().replace("-", "").take(16)
            return Rejected(name, marker, build(marker), expected.toList())
        }

        private fun post(path: String, body: String, vararg headers: Pair<String, String>) = Request("POST", path, body, headers.toMap())

        private fun invalidRegistration(marker: String) =
            registration(name = marker + "x".repeat(70), contacts = listOf(contact(name = "${marker}name", phone = "${marker}phone")))

        private fun registration(name: String = "QA", contacts: List<String> = listOf(contact()), key: String = b64(32)) =
            """{"signingKey":"$key","challenge":"${b64(56)}","signature":"${b64(64)}","displayName":"$name","contacts":[${contacts.joinToString(",")}]}"""

        private fun contact(name: String = "Test", phone: String = "+593991234567") = """{"name":"$name","phone":"$phone"}"""

        private fun envelope(header: String = "AAAA", payload: String = "", hopCount: String = "0", extra: String = "") =
            """{"headerBytes":"$header","encryptedPayload":"$payload","signature":"AAAA","hopCount":$hopCount$extra}"""

        private fun batch(vararg envelopes: String) = """{"envelopes":[${envelopes.joinToString(",")}]}"""

        private fun b64(size: Int): String = Base64.getEncoder().encodeToString(ByteArray(size).also(random::nextBytes))
    }

    class Request(val method: String, val path: String, val body: String? = null, val headers: Map<String, String> = emptyMap())

    /** A request carrying [marker] that the server must reject without repeating it. */
    class Rejected(private val name: String, val marker: String, val request: Request, val expected: List<String>) {
        override fun toString() = name
    }

    class Expected(private val name: String, val request: Request, val status: Int, val bodyContains: String? = null) {
        override fun toString() = name
    }

    @LocalServerPort
    private var port = 0
    private val http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()

    @ParameterizedTest(name = "{0}")
    @MethodSource("rejectedRequests")
    @ExtendWith(OutputCaptureExtension::class)
    fun `a rejected request keeps its values out of the body and the log`(case: Rejected, output: CapturedOutput) {
        val response = send(case.request)
        val body = response.body()

        assertEquals(400, response.statusCode(), body)
        assertFalse(body.contains(case.marker), "the body repeats the rejected value: $body")
        // The Android client reads "status" after a registration and "results" after an upload.
        assertTrue(body.contains("\"status\":400"), body)
        assertFalse(body.contains("\"results\""), body)
        case.expected.map { it.split(':') }.forEach { (field, code) ->
            assertTrue(body.contains("{\"field\":\"$field\",\"code\":\"$code\"}"), "missing $field:$code in $body")
        }

        // Only the output of this invocation: the extension is registered on the method.
        val log = output.all
        assertFalse(log.contains(case.marker), "the log contains the rejected value")
        assertFalse(log.contains("Resolved ["), "Spring's default resolver logged the exception")
        val lines = log.lines().filter { "request rejected" in it }
        assertEquals(1, lines.size, log)
        case.expected.forEach { assertTrue(lines.single().contains(it), lines.single()) }
        // Other cached test contexts may log scheduler errors here; a rejection would show web frames.
        assertFalse(log.lines().any { it.trimStart().startsWith("at org.springframework.web.") }, "stack trace for a client error")
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("unchangedStatuses")
    fun `status codes stay as they were`(case: Expected) {
        val response = send(case.request)

        assertEquals(case.status, response.statusCode(), response.body())
        case.bodyContains?.let { assertTrue(response.body().contains(it), response.body()) }
    }

    private fun send(request: Request): HttpResponse<String> {
        val builder = HttpRequest.newBuilder(URI("http://127.0.0.1:$port${request.path}"))
            .method(request.method, request.body?.let(HttpRequest.BodyPublishers::ofString) ?: HttpRequest.BodyPublishers.noBody())
        if (request.body != null && "Content-Type" !in request.headers) builder.header("Content-Type", "application/json")
        request.headers.forEach(builder::header)
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString())
    }
}

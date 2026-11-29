package app.afterlight.backend

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant

/**
 * End-to-end check of the running Docker stack (scripts/up.ps1), as a phone and a rescue center
 * would use it: upload a signed SOS with a sighting and an ACK, then read it through the dashboard
 * (nginx) with the token. Run with: ./gradlew :backend:liveTest
 */
@Tag("live")
class LiveStackTest {
    private val env: Map<String, String> = readEnv()
    private val backend = "http://127.0.0.1:${env["BACKEND_PORT"] ?: "8180"}"
    private val dashboard = "http://127.0.0.1:${env["DASHBOARD_PORT"] ?: "8181"}"
    private val token = env["DASHBOARD_TOKEN"] ?: error("DASHBOARD_TOKEN missing in docker/.env")
    private val http = HttpClient.newHttpClient()

    @Test
    fun `phone upload reaches the dashboard through nginx, Kafka and PostgreSQL`() {
        val citizen = TestEnvelopes(Instant.now())
        val sos = citizen.sos()
        val id = app.afterlight.protocol.HeaderCodec.decode(java.util.Base64.getDecoder().decode(sos.headerBytes)).id
        val sighting = TestEnvelopes(Instant.now()).referring(app.afterlight.protocol.MessageType.SIGHTING, id)
        val ack = TestEnvelopes(Instant.now()).referring(app.afterlight.protocol.MessageType.ACK, id)

        val upload = post("$backend/api/v1/sync/messages", """{"envelopes":[${json(sos)},${json(sighting)},${json(ack)}]}""")
        assertEquals(200, upload.statusCode(), upload.body())
        assertEquals(3, Regex("\"ACCEPTED\"").findAll(upload.body()).count(), upload.body())

        assertEquals(401, get("$dashboard/api/v1/dashboard/sos", null).statusCode())
        val list = get("$dashboard/api/v1/dashboard/sos?limit=200", token)
        assertEquals(200, list.statusCode())
        val row = Regex("\\{[^{}]*\"id\":\"$id\"[^{}]*}").find(list.body())?.value ?: error("SOS not on the dashboard: ${list.body()}")
        assertTrue(row.contains("\"sightings\":1"), row)
        assertTrue(row.contains("\"acknowledged\":true"), row)

        val page = get("$dashboard/", null)
        assertEquals(200, page.statusCode())
        assertTrue(page.headers().firstValue("Content-Security-Policy").isPresent)
        // The registration and sync APIs are not reachable through the dashboard port.
        assertTrue(post("$dashboard/api/v1/sync/messages", "{}").statusCode() in setOf(404, 405))
    }

    private fun json(dto: app.afterlight.backend.sync.EnvelopeDto) =
        """{"headerBytes":"${dto.headerBytes}","encryptedPayload":"${dto.encryptedPayload}","signature":"${dto.signature}","hopCount":${dto.hopCount}}"""

    private fun post(url: String, body: String): HttpResponse<String> = http.send(
        HttpRequest.newBuilder(URI(url)).header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build(),
        HttpResponse.BodyHandlers.ofString(),
    )

    private fun get(url: String, bearer: String?): HttpResponse<String> = http.send(
        HttpRequest.newBuilder(URI(url)).GET().apply { if (bearer != null) header("Authorization", "Bearer $bearer") }.build(),
        HttpResponse.BodyHandlers.ofString(),
    )

    private fun readEnv(): Map<String, String> {
        val file = generateSequence(Path.of("").toAbsolutePath()) { it.parent }.map { it.resolve("docker/.env") }.firstOrNull(Files::exists)
            ?: error("docker/.env not found: start the stack with scripts/up.ps1 first")
        return Files.readAllLines(file).mapNotNull { line -> Regex("^([A-Z_][A-Z0-9_]*)=(.*)$").find(line)?.destructured?.let { (k, v) -> k to v } }.toMap()
    }
}
